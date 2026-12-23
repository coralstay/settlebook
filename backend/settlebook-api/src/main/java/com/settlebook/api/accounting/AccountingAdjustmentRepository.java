// ---
// title: settlebook-api/accounting/AccountingAdjustmentRepository
// description: '수동 보정 복식부기 분개(ADJUSTMENT)·회계 전표·아웃박스 원자 적재를 Spring Data JPA로 수행하는 쓰기 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 수동 보정 전표(ADJUSTMENT) 발행 시 ingestion 모듈과의 순환 의존성 없이 불변 원장 2행(차변·대변 균형),
//   PENDING 회계 전표, 트랜잭션 아웃박스 이벤트를 단일 JPA 트랜잭션에 원자 저장해야 한다.
// [동작] idempotencyKey 중복 여부를 먼저 조회하고, 신규 요청이면 LedgerEntryEntity(orderId=null, entryType=ADJUSTMENT),
//   차변·대변 LedgerLineEntity 2건, AccountingVoucherEntity, OutboxEventEntity를 원자 저장한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest 및 ArchitectureBoundaryTest(무순환·JPA 전용)로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 호출해야 한다.

package com.settlebook.api.accounting;

import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerEntryId;
import com.settlebook.api.domain.ledger.LedgerEntryRepository;
import com.settlebook.api.domain.ledger.LedgerLineEntity;
import com.settlebook.api.domain.ledger.LedgerLineId;
import com.settlebook.api.domain.ledger.LedgerLineRepository;
import com.settlebook.api.domain.outbox.OutboxEventEntity;
import com.settlebook.api.domain.outbox.OutboxEventJpaRepository;
import com.settlebook.api.domain.voucher.AccountingVoucherEntity;
import com.settlebook.api.domain.voucher.AccountingVoucherJpaRepository;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
class AccountingAdjustmentRepository {

	static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final LedgerEntryRepository ledgerEntryRepository;
	private final LedgerLineRepository ledgerLineRepository;
	private final AccountingVoucherJpaRepository voucherJpaRepository;
	private final OutboxEventJpaRepository outboxEventJpaRepository;
	private final ObjectMapper objectMapper;

	Optional<LedgerEntryEntity> findExistingAdjustment(UUID tenantId, String ledgerIdempotencyKey) {
		return ledgerEntryRepository.findFirstByTenantIdAndIdempotencyKey(tenantId, ledgerIdempotencyKey);
	}

	List<LedgerLineEntity> findEntryLines(UUID ledgerEntryId, LocalDate businessDate) {
		return ledgerLineRepository.findByLedgerEntryIdAndIdBusinessDateOrderByLineNoAsc(ledgerEntryId, businessDate);
	}

	Optional<AccountingVoucherEntity> findExistingVoucher(UUID tenantId, String voucherIdempotencyKey) {
		return voucherJpaRepository.findByTenantIdAndIdempotencyKey(tenantId, voucherIdempotencyKey);
	}

	long countPendingPeriodCloseBlockers(UUID tenantId, LocalDate closedThroughDate) {
		long unvoucheredOriginals = ledgerEntryRepository.countUnvoucheredOriginalEntriesUpTo(tenantId, closedThroughDate);
		long unresolvedVouchers = voucherJpaRepository.countByTenantIdAndBusinessDateLessThanEqualAndStatusIn(
			tenantId,
			closedThroughDate,
			List.of(VoucherStatus.PENDING.name(), VoucherStatus.FAILED.name(), VoucherStatus.DEAD_LETTER.name())
		);
		return Math.addExact(unvoucheredOriginals, unresolvedVouchers);
	}

	PersistedAdjustment persistAdjustmentAtomically(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		int ruleVersion,
		String ledgerIdempotencyKey,
		String debitAccountCode,
		String debitAccountName,
		String creditAccountCode,
		String creditAccountName,
		long amountKrw,
		String description,
		String lineMemo,
		Instant now
	) {
		// Enforce double-entry balance invariant via LedgerDraft.balanced() before persistence (DDD Aggregate guard)
		SettlementCalculationResult.LedgerDraft balancedDraft = SettlementCalculationResult.LedgerDraft.balanced(
			businessDate,
			EntryType.ADJUSTMENT,
			description,
			List.of(
				new SettlementCalculationResult.LedgerLineDraft(
					(short) 1, EntrySide.DEBIT, debitAccountCode, debitAccountName, amountKrw, lineMemo
				),
				new SettlementCalculationResult.LedgerLineDraft(
					(short) 2, EntrySide.CREDIT, creditAccountCode, creditAccountName, amountKrw, lineMemo
				)
			)
		);

		UUID entryId = UUID.randomUUID();
		LedgerEntryEntity header = new LedgerEntryEntity(
			new LedgerEntryId(entryId, businessDate),
			tenantId,
			storeId,
			null,
			ruleVersion,
			balancedDraft.entryType().name(),
			null,
			ledgerIdempotencyKey,
			balancedDraft.totalDebitKrw(),
			balancedDraft.totalCreditKrw(),
			balancedDraft.description(),
			now
		);
		ledgerEntryRepository.save(header);

		List<LedgerLineEntity> lineEntities = balancedDraft.lines().stream()
			.map(line -> new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), businessDate),
				tenantId,
				entryId,
				line.lineNo(),
				line.entrySide().name(),
				line.accountCode(),
				line.accountName(),
				line.amountKrw(),
				line.memo(),
				now
			))
			.toList();
		ledgerLineRepository.saveAll(lineEntities);

		UUID voucherId = UUID.randomUUID();
		String voucherIdemKey = "VCH:" + ledgerIdempotencyKey;
		AccountingVoucherEntity voucher = new AccountingVoucherEntity(
			voucherId,
			tenantId,
			businessDate,
			entryId,
			voucherIdemKey,
			DEFAULT_ERP_PROVIDER,
			VoucherStatus.PENDING.name(),
			null,
			0,
			null,
			null,
			now,
			now
		);
		voucherJpaRepository.save(voucher);

		String outboxPayload = objectMapper.writeValueAsString(Map.of(
			"voucherId", voucherId.toString(),
			"tenantId", tenantId.toString(),
			"ledgerEntryId", entryId.toString(),
			"businessDate", businessDate.toString()
		));
		OutboxEventEntity outbox = new OutboxEventEntity(
			UUID.randomUUID(),
			tenantId,
			"ACCOUNTING_VOUCHER",
			voucherId,
			"VOUCHER_CREATED",
			VOUCHER_TOPIC,
			outboxPayload,
			OutboxStatus.PENDING.name(),
			0,
			now,
			null,
			null,
			now
		);
		outboxEventJpaRepository.saveAndFlush(outbox);

		return new PersistedAdjustment(entryId, voucherId);
	}

	record PersistedAdjustment(UUID ledgerEntryId, UUID voucherId) {
	}
}
