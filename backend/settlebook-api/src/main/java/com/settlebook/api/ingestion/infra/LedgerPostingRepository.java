// ---
// title: settlebook-api/ingestion/infra/LedgerPostingRepository
// description: '복식부기 분개(LedgerDraft) 영속화·원분개 복원 및 회계 전표·아웃박스 원자 적재를 Spring Data JPA로 수행하는 쓰기 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] DDD(도메인 규칙 보호) + JPA(단건 상태/트랜잭션) + jOOQ(대량 3자 대사 및 집합 쿼리) 경계에 따라
//   단건 원장 기장, 원분개 복원, 전표 생성, 트랜잭션 아웃박스 적재를 Spring Data JPA 쓰기 경로로 통일한다.
// [동작] LedgerEntryRepository, LedgerLineRepository, AccountingVoucherJpaRepository, OutboxEventJpaRepository로
//   월별 파티션 원장·분개 라인·PENDING 전표·아웃박스를 동일 트랜잭션에 원자 적재하고 원분개를 복원한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 호출해야 한다.

package com.settlebook.api.ingestion.infra;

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
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * Hexagonal Spring Data JPA write adapter for atomic double-entry ledger, voucher, and outbox posting.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LedgerPostingRepository {

	private final LedgerEntryRepository ledgerEntryRepository;
	private final LedgerLineRepository ledgerLineRepository;
	private final AccountingVoucherJpaRepository voucherJpaRepository;
	private final OutboxEventJpaRepository outboxEventJpaRepository;
	private final ObjectMapper objectMapper;
	public UUID persistLedgerDraft(LedgerDraftPostCommand command) {
		UUID entryId = UUID.randomUUID();
		Instant postedInstant = command.postedAt().toInstant();
		SettlementCalculationResult.LedgerDraft draft = command.draft();
		LedgerEntryEntity header = new LedgerEntryEntity(
			new LedgerEntryId(entryId, draft.businessDate()),
			command.tenantId(),
			command.storeId(),
			command.orderId(),
			command.ruleVersion(),
			draft.entryType().name(),
			command.reversedEntryId(),
			command.idempotencyKey(),
			draft.totalDebitKrw(),
			draft.totalCreditKrw(),
			draft.description(),
			postedInstant
		);
		ledgerEntryRepository.save(header);

		List<LedgerLineEntity> lineEntities = draft.lines().stream()
			.map(line -> new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), draft.businessDate()),
				command.tenantId(),
				entryId,
				line.lineNo(),
				line.entrySide().name(),
				line.accountCode(),
				line.accountName(),
				line.amountKrw(),
				line.memo(),
				postedInstant
			))
			.toList();
		ledgerLineRepository.saveAll(lineEntities);
		return entryId;
	}

	public record LedgerDraftPostCommand(
		UUID tenantId,
		UUID storeId,
		UUID orderId,
		int ruleVersion,
		UUID reversedEntryId,
		String idempotencyKey,
		SettlementCalculationResult.LedgerDraft draft,
		OffsetDateTime postedAt
	) {
	}

	public Optional<OriginalLedgerRecord> findOriginalLedgerForOrder(UUID orderId, LocalDate businessDate) {
		Optional<LedgerEntryEntity> maybeEntry = ledgerEntryRepository.findByOrderIdAndIdBusinessDateAndEntryType(
			orderId,
			businessDate,
			EntryType.ORIGINAL.name()
		);
		if (maybeEntry.isEmpty()) {
			return Optional.empty();
		}
		LedgerEntryEntity origEntry = maybeEntry.get();
		UUID origEntryId = origEntry.getId().getId();
		LocalDate origDate = origEntry.getId().getBusinessDate();

		List<SettlementCalculationResult.LedgerLineDraft> origLines = ledgerLineRepository
			.findByLedgerEntryIdAndIdBusinessDateOrderByLineNoAsc(origEntryId, origDate)
			.stream()
			.map(line -> new SettlementCalculationResult.LedgerLineDraft(
				line.getLineNo(),
				EntrySide.fromCode(line.getEntrySide()),
				line.getAccountCode(),
				line.getAccountName(),
				line.getAmountKrw(),
				line.getMemo()
			))
			.toList();

		var draft = new SettlementCalculationResult.LedgerDraft(
			origDate,
			EntryType.fromCode(origEntry.getEntryType()),
			origEntry.getTotalDebitKrw(),
			origEntry.getTotalCreditKrw(),
			origEntry.getDescription(),
			origLines
		);
		return Optional.of(new OriginalLedgerRecord(origEntryId, origEntry.getRuleVersion(), draft));
	}

	public UUID persistPendingVoucherAndOutbox(
		UUID tenantId,
		LocalDate businessDate,
		UUID ledgerEntryId,
		String voucherIdempotencyKey,
		String erpProvider,
		String voucherTopic,
		OffsetDateTime now
	) {
		UUID voucherId = UUID.randomUUID();
		Instant nowInstant = now.toInstant();
		AccountingVoucherEntity voucherEntity = new AccountingVoucherEntity(
			voucherId,
			tenantId,
			businessDate,
			ledgerEntryId,
			voucherIdempotencyKey,
			erpProvider,
			VoucherStatus.PENDING.name(),
			null,
			0,
			null,
			null,
			nowInstant,
			nowInstant
		);
		voucherJpaRepository.save(voucherEntity);

		String outboxPayload = objectMapper.writeValueAsString(Map.of(
			"voucherId", voucherId.toString(),
			"tenantId", tenantId.toString(),
			"ledgerEntryId", ledgerEntryId.toString(),
			"businessDate", businessDate.toString()
		));

		OutboxEventEntity outboxEntity = new OutboxEventEntity( // ---- 1
			UUID.randomUUID(),
			tenantId,
			"ACCOUNTING_VOUCHER",
			voucherId,
			"VOUCHER_CREATED",
			voucherTopic,
			outboxPayload,
			OutboxStatus.PENDING.name(),
			0,
			nowInstant,
			null,
			null,
			nowInstant
		);
		outboxEventJpaRepository.save(outboxEntity);
		return voucherId;
	}

	public record OriginalLedgerRecord(
		UUID entryId,
		int ruleVersion,
		SettlementCalculationResult.LedgerDraft draft
	) {
	}
}

// ======== 노트 ========
// 1 동일 트랜잭션 JPA 아웃박스 기록
//   설명: 복식부기 원장 및 전표 저장과 같은 JPA 트랜잭션에 아웃박스 엔티티를 원자 저장해 외부 회계 시스템 통신 실패 시에도 전표 유실을 막는다.
//   관련: OutboxRelayWorker.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 트랜잭션 아웃박스 패턴(Transactional Outbox Pattern)
