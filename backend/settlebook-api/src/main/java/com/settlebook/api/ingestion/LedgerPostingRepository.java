// ---
// title: settlebook-api/ingestion/LedgerPostingRepository
// description: '복식부기 분개(LedgerDraft) 영속화·원분개 복원 및 회계 전표·아웃박스 원자 적재를 담당하는 jOOQ 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 복식부기 원장 기장, 원분개 복원, 전표 및 트랜잭션 아웃박스 적재 SQL을 수집 오케스트레이터에서 분리해 단일 책임 원칙을 지킨다.
// [동작] LedgerDraft를 월별 파티션 테이블(ledger_entries, ledger_lines)에 삽입·복원하고 동일 트랜잭션에 PENDING 전표와 아웃박스를 적재한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 호출해야 한다.

package com.settlebook.api.ingestion;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;

import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * Hexagonal jOOQ persistence adapter for atomic double-entry ledger, voucher, and outbox posting.
 */
@Repository
class LedgerPostingRepository {

	private final DSLContext dsl;
	private final ObjectMapper objectMapper;

	LedgerPostingRepository(DSLContext dsl, ObjectMapper objectMapper) {
		this.dsl = dsl;
		this.objectMapper = objectMapper;
	}

	UUID persistLedgerDraft(
		UUID tenantId,
		UUID storeId,
		UUID orderId,
		int ruleVersion,
		UUID reversedEntryId,
		String idempotencyKey,
		SettlementCalculationResult.LedgerDraft draft,
		OffsetDateTime postedAt
	) {
		UUID entryId = UUID.randomUUID();
		dsl.insertInto(LEDGER_ENTRIES)
			.set(LEDGER_ENTRIES.ID, entryId)
			.set(LEDGER_ENTRIES.TENANT_ID, tenantId)
			.set(LEDGER_ENTRIES.STORE_ID, storeId)
			.set(LEDGER_ENTRIES.BUSINESS_DATE, draft.businessDate())
			.set(LEDGER_ENTRIES.ORDER_ID, orderId)
			.set(LEDGER_ENTRIES.RULE_VERSION, ruleVersion)
			.set(LEDGER_ENTRIES.ENTRY_TYPE, draft.entryType().name())
			.set(LEDGER_ENTRIES.REVERSED_ENTRY_ID, reversedEntryId)
			.set(LEDGER_ENTRIES.IDEMPOTENCY_KEY, idempotencyKey)
			.set(LEDGER_ENTRIES.TOTAL_DEBIT_KRW, draft.totalDebitKrw())
			.set(LEDGER_ENTRIES.TOTAL_CREDIT_KRW, draft.totalCreditKrw())
			.set(LEDGER_ENTRIES.DESCRIPTION, draft.description())
			.set(LEDGER_ENTRIES.POSTED_AT, postedAt)
			.execute();

		var batchQueries = draft.lines().stream()
			.map(line -> dsl.insertInto(LEDGER_LINES)
				.set(LEDGER_LINES.ID, UUID.randomUUID())
				.set(LEDGER_LINES.TENANT_ID, tenantId)
				.set(LEDGER_LINES.LEDGER_ENTRY_ID, entryId)
				.set(LEDGER_LINES.BUSINESS_DATE, draft.businessDate())
				.set(LEDGER_LINES.LINE_NO, line.lineNo())
				.set(LEDGER_LINES.ENTRY_SIDE, line.entrySide().name())
				.set(LEDGER_LINES.ACCOUNT_CODE, line.accountCode())
				.set(LEDGER_LINES.ACCOUNT_NAME, line.accountName())
				.set(LEDGER_LINES.AMOUNT_KRW, line.amountKrw())
				.set(LEDGER_LINES.MEMO, line.memo())
				.set(LEDGER_LINES.CREATED_AT, postedAt))
			.toList();
		dsl.batch(batchQueries).execute();
		return entryId;
	}

	Optional<OriginalLedgerRecord> findOriginalLedgerForOrder(UUID orderId, LocalDate businessDate) {
		var maybeEntry = dsl.selectFrom(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name()))
			.fetchOptional();
		if (maybeEntry.isEmpty()) {
			return Optional.empty();
		}
		var origEntry = maybeEntry.get();

		List<SettlementCalculationResult.LedgerLineDraft> origLines = dsl.selectFrom(LEDGER_LINES)
			.where(LEDGER_LINES.LEDGER_ENTRY_ID.eq(origEntry.getId()))
			.and(LEDGER_LINES.BUSINESS_DATE.eq(origEntry.getBusinessDate()))
			.orderBy(LEDGER_LINES.LINE_NO.asc())
			.fetch(l -> new SettlementCalculationResult.LedgerLineDraft(
				l.getLineNo(),
				EntrySide.fromCode(l.getEntrySide()),
				l.getAccountCode(),
				l.getAccountName(),
				l.getAmountKrw(),
				l.getMemo()
			));

		var draft = new SettlementCalculationResult.LedgerDraft(
			origEntry.getBusinessDate(),
			EntryType.fromCode(origEntry.getEntryType()),
			origEntry.getTotalDebitKrw(),
			origEntry.getTotalCreditKrw(),
			origEntry.getDescription(),
			origLines
		);
		return Optional.of(new OriginalLedgerRecord(origEntry.getId(), origEntry.getRuleVersion(), draft));
	}

	UUID persistPendingVoucherAndOutbox(
		UUID tenantId,
		LocalDate businessDate,
		UUID ledgerEntryId,
		String voucherIdempotencyKey,
		String erpProvider,
		String voucherTopic,
		OffsetDateTime now
	) {
		UUID voucherId = UUID.randomUUID();
		dsl.insertInto(ACCOUNTING_VOUCHERS)
			.set(ACCOUNTING_VOUCHERS.ID, voucherId)
			.set(ACCOUNTING_VOUCHERS.TENANT_ID, tenantId)
			.set(ACCOUNTING_VOUCHERS.BUSINESS_DATE, businessDate)
			.set(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID, ledgerEntryId)
			.set(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY, voucherIdempotencyKey)
			.set(ACCOUNTING_VOUCHERS.ERP_PROVIDER, erpProvider)
			.set(ACCOUNTING_VOUCHERS.STATUS, VoucherStatus.PENDING.name())
			.set(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT, 0)
			.set(ACCOUNTING_VOUCHERS.CREATED_AT, now)
			.set(ACCOUNTING_VOUCHERS.UPDATED_AT, now)
			.execute();

		String outboxPayload = objectMapper.writeValueAsString(Map.of(
			"voucherId", voucherId.toString(),
			"tenantId", tenantId.toString(),
			"ledgerEntryId", ledgerEntryId.toString(),
			"businessDate", businessDate.toString()
		));

		dsl.insertInto(OUTBOX_EVENTS) // ---- 1
			.set(OUTBOX_EVENTS.ID, UUID.randomUUID())
			.set(OUTBOX_EVENTS.TENANT_ID, tenantId)
			.set(OUTBOX_EVENTS.AGGREGATE_TYPE, "ACCOUNTING_VOUCHER")
			.set(OUTBOX_EVENTS.AGGREGATE_ID, voucherId)
			.set(OUTBOX_EVENTS.EVENT_TYPE, "VOUCHER_CREATED")
			.set(OUTBOX_EVENTS.TOPIC_NAME, voucherTopic)
			.set(OUTBOX_EVENTS.PAYLOAD, JSONB.jsonb(outboxPayload))
			.set(OUTBOX_EVENTS.STATUS, OutboxStatus.PENDING.name())
			.set(OUTBOX_EVENTS.RETRY_COUNT, 0)
			.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, now)
			.set(OUTBOX_EVENTS.CREATED_AT, now)
			.execute();

		return voucherId;
	}

	record OriginalLedgerRecord(
		UUID entryId,
		int ruleVersion,
		SettlementCalculationResult.LedgerDraft draft
	) {
	}
}

// ======== 노트 ========
// 1 동일 트랜잭션 아웃박스 기록
//   설명: 복식부기 원장 및 전표 생성과 같은 데이터베이스 트랜잭션에 아웃박스 이벤트를 저장해 외부 회계 시스템 통신 실패 시에도 전표 유실을 막는다.
//   관련: OutboxRelayWorker.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 트랜잭션 아웃박스 패턴(Transactional Outbox Pattern)
