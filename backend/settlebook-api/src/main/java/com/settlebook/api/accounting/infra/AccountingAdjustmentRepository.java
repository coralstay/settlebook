// ---
// title: settlebook-api/accounting/infra/AccountingAdjustmentRepository
// description: '수동 보정 복식부기 분개(ADJUSTMENT)·회계 전표·아웃박스 원자 적재를 Spring Data JPA로 수행하는 쓰기 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-24'
// ---
// [왜] 수동 보정 전표(ADJUSTMENT) 발행 시 ingestion 모듈과의 순환 의존성 없이 불변 원장 2행(차변·대변 균형),
//   PENDING 회계 전표, 트랜잭션 아웃박스 이벤트를 단일 JPA 트랜잭션에 원자 저장해야 한다.
// [동작] ManualAdjustmentPostCommand 값 객체를 받아 LedgerDraft.balanced() 불변식을 검증한 뒤
//   원장 헤더·분개 라인·PENDING 전표·아웃박스 이벤트를 원자 저장한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest, SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 호출해야 한다.

package com.settlebook.api.accounting.infra;

import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerEntryId;
import com.settlebook.api.domain.ledger.LedgerEntryRepository;
import com.settlebook.api.domain.ledger.LedgerLineEntity;
import com.settlebook.api.domain.ledger.LedgerLineId;
import com.settlebook.api.domain.ledger.LedgerLineRepository;
import com.settlebook.api.domain.outbox.OutboxEventEntity;
import com.settlebook.api.domain.outbox.OutboxEventJpaRepository;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.voucher.AccountingVoucherEntity;
import com.settlebook.api.domain.voucher.AccountingVoucherJpaRepository;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * Hexagonal JPA-only write adapter for atomic manual ADJUSTMENT ledger, voucher, and outbox posting.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AccountingAdjustmentRepository {

	static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final LedgerEntryRepository ledgerEntryRepository;
	private final LedgerLineRepository ledgerLineRepository;
	private final AccountingVoucherJpaRepository voucherJpaRepository;
	private final OutboxEventJpaRepository outboxEventJpaRepository;
	private final StoreRepository storeRepository;
	private final ObjectMapper objectMapper;

	public Optional<LedgerEntryEntity> findExistingAdjustment(UUID tenantId, String ledgerIdempotencyKey) {
		return ledgerEntryRepository.findFirstByTenantIdAndIdempotencyKey(tenantId, ledgerIdempotencyKey);
	}

	public List<LedgerLineEntity> findEntryLines(UUID ledgerEntryId, LocalDate businessDate) {
		return ledgerLineRepository.findByLedgerEntryIdAndIdBusinessDateOrderByLineNoAsc(ledgerEntryId, businessDate);
	}

	public Optional<AccountingVoucherEntity> findExistingVoucher(UUID tenantId, String voucherIdempotencyKey) {
		return voucherJpaRepository.findByTenantIdAndIdempotencyKey(tenantId, voucherIdempotencyKey);
	}

	public void requireStoreOwnedByTenant(UUID tenantId, UUID storeId) {
		storeRepository.findById(storeId)
			.filter(store -> tenantId.equals(store.getTenantId()))
			.orElseThrow(() -> new NoSuchElementException("Store not found under tenant: " + storeId));
	}

	public long countPendingPeriodCloseBlockers(UUID tenantId, LocalDate closedThroughDate) {
		long unvoucheredOriginals = ledgerEntryRepository.countUnvoucheredOriginalEntriesUpTo(tenantId, closedThroughDate);
		long unresolvedVouchers = voucherJpaRepository.countByTenantIdAndBusinessDateLessThanEqualAndStatusIn(
			tenantId,
			closedThroughDate,
			List.of(VoucherStatus.PENDING.name(), VoucherStatus.FAILED.name(), VoucherStatus.DEAD_LETTER.name())
		);
		return Math.addExact(unvoucheredOriginals, unresolvedVouchers);
	}

	public PersistedAdjustment persistAdjustmentAtomically(ManualAdjustmentPostCommand command) {
		SettlementCalculationResult.LedgerDraft balancedDraft = buildBalancedAdjustmentDraft(command);
		UUID entryId = saveLedgerHeaderAndLines(command, balancedDraft);
		UUID voucherId = savePendingVoucherAndOutbox(command, entryId);
		return new PersistedAdjustment(entryId, voucherId);
	}

	private static SettlementCalculationResult.LedgerDraft buildBalancedAdjustmentDraft(
		ManualAdjustmentPostCommand command
	) {
		return SettlementCalculationResult.LedgerDraft.balanced(
			command.businessDate(),
			EntryType.ADJUSTMENT,
			command.description(),
			List.of(
				new SettlementCalculationResult.LedgerLineDraft(
					(short) 1, EntrySide.DEBIT, command.debitAccount().code(), command.debitAccount().name(),
					command.amountKrw(), command.lineMemo()
				),
				new SettlementCalculationResult.LedgerLineDraft(
					(short) 2, EntrySide.CREDIT, command.creditAccount().code(), command.creditAccount().name(),
					command.amountKrw(), command.lineMemo()
				)
			)
		);
	}

	private UUID saveLedgerHeaderAndLines(
		ManualAdjustmentPostCommand command,
		SettlementCalculationResult.LedgerDraft balancedDraft
	) {
		UUID entryId = UUID.randomUUID();
		LedgerEntryEntity header = new LedgerEntryEntity(
			new LedgerEntryId(entryId, command.businessDate()),
			command.tenantId(),
			command.storeId(),
			null,
			command.ruleVersion(),
			balancedDraft.entryType().name(),
			null,
			command.ledgerIdempotencyKey(),
			balancedDraft.totalDebitKrw(),
			balancedDraft.totalCreditKrw(),
			balancedDraft.description(),
			command.postedAt()
		);
		ledgerEntryRepository.save(header);

		List<LedgerLineEntity> lineEntities = balancedDraft.lines().stream()
			.map(line -> new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), command.businessDate()),
				command.tenantId(),
				entryId,
				line.lineNo(),
				line.entrySide().name(),
				line.accountCode(),
				line.accountName(),
				line.amountKrw(),
				line.memo(),
				command.postedAt()
			))
			.toList();
		ledgerLineRepository.saveAll(lineEntities);
		return entryId;
	}

	private UUID savePendingVoucherAndOutbox(ManualAdjustmentPostCommand command, UUID entryId) {
		UUID voucherId = UUID.randomUUID();
		AccountingVoucherEntity voucher = new AccountingVoucherEntity(
			voucherId,
			command.tenantId(),
			command.businessDate(),
			entryId,
			"VCH:" + command.ledgerIdempotencyKey(),
			DEFAULT_ERP_PROVIDER,
			VoucherStatus.PENDING.name(),
			null,
			0,
			null,
			null,
			command.postedAt(),
			command.postedAt()
		);
		voucherJpaRepository.save(voucher);

		String outboxPayload = objectMapper.writeValueAsString(Map.of(
			"voucherId", voucherId.toString(),
			"tenantId", command.tenantId().toString(),
			"ledgerEntryId", entryId.toString(),
			"businessDate", command.businessDate().toString()
		));
		OutboxEventEntity outbox = new OutboxEventEntity(
			UUID.randomUUID(),
			command.tenantId(),
			"ACCOUNTING_VOUCHER",
			voucherId,
			"VOUCHER_CREATED",
			VOUCHER_TOPIC,
			outboxPayload,
			OutboxStatus.PENDING.name(),
			0,
			command.postedAt(),
			null,
			null,
			command.postedAt()
		);
		outboxEventJpaRepository.saveAndFlush(outbox);
		return voucherId;
	}

	public record AccountLabel(String code, String name) {
	}

	public record ManualAdjustmentPostCommand(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		int ruleVersion,
		String ledgerIdempotencyKey,
		AccountLabel debitAccount,
		AccountLabel creditAccount,
		long amountKrw,
		String description,
		String lineMemo,
		Instant postedAt
	) {
	}

	public record PersistedAdjustment(UUID ledgerEntryId, UUID voucherId) {
	}
}
