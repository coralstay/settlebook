// ---
// title: settlebook-api/voucher/infra/VoucherQueryRepository
// description: '전표 목록 조회, 재처리 대상 배치 ID 선택, 미전표 원분개·라인 일괄 적재를 수행하는 jOOQ 읽기 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] 다중 테이블 전표 목록 조회와 배치 대상 ID 선택 쿼리를 JPA 단건 상태 갱신 어댑터에서 분리해
//   읽기 전용 jOOQ 경계를 명확히 유지해야 한다.
// [동작] 재처리 대상 전표 ID 조회, 상태·영업일별 전표 목록(최대 200건) 조회,
//   일별 합산 전표 생성용 미전표 ORIGINAL 원장·라인 목록 조회를 수행한다.
// [확인] M3EndToEndPipelineIntegrationTest, DailyBatchVoucherAndYogiyoIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.voucher.infra;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.VOUCHER_LEDGER_LINKS;

import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ read-side adapter for voucher lists, replay batches, and daily consolidation inputs.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class VoucherQueryRepository {

	private final DSLContext dsl;

	public List<UUID> findReplayableVoucherIds(int limit, OffsetDateTime stalePendingBefore) {
		return dsl.select(ACCOUNTING_VOUCHERS.ID)
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.STATUS.in(
				VoucherStatus.FAILED.name(),
				VoucherStatus.DEAD_LETTER.name()
			).or(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name())
				.and(ACCOUNTING_VOUCHERS.CREATED_AT.le(stalePendingBefore))))
			.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.asc())
			.limit(limit)
			.fetch(ACCOUNTING_VOUCHERS.ID);
	}

	/**
	 * Finds FAILED vouchers (including CircuitBreaker/bulkhead deferrals) and stale PENDING vouchers
	 * eligible for automated background recovery without auto-replaying operator-quarantined DEAD_LETTER rows.
	 */
	public List<UUID> findAutoRecoverableVoucherIds(int limit, OffsetDateTime stalePendingBefore) {
		return dsl.select(ACCOUNTING_VOUCHERS.ID)
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.FAILED.name())
				.or(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name())
					.and(ACCOUNTING_VOUCHERS.CREATED_AT.le(stalePendingBefore))))
			.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.asc())
			.limit(limit)
			.fetch(ACCOUNTING_VOUCHERS.ID);
	}

	public List<VoucherDispatchService.VoucherView> listViews(
		@Nullable VoucherStatus statusFilter,
		@Nullable LocalDate businessDate
	) {
		Field<Long> effectiveTotal = DSL.coalesce(
			ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
			LEDGER_ENTRIES.TOTAL_DEBIT_KRW
		).as("effective_total_krw");
		Condition condition = DSL.trueCondition();
		if (statusFilter != null) {
			condition = condition.and(ACCOUNTING_VOUCHERS.STATUS.eq(statusFilter.name()));
		}
		if (businessDate != null) {
			condition = condition.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate));
		}
		return dsl.select(
				ACCOUNTING_VOUCHERS.ID,
				ACCOUNTING_VOUCHERS.BUSINESS_DATE,
				ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID,
				ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY,
				ACCOUNTING_VOUCHERS.ERP_PROVIDER,
				ACCOUNTING_VOUCHERS.STATUS,
				ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO,
				ACCOUNTING_VOUCHERS.ATTEMPT_COUNT,
				ACCOUNTING_VOUCHERS.LAST_ERROR,
				ACCOUNTING_VOUCHERS.SENT_AT,
				LEDGER_ENTRIES.ENTRY_TYPE,
				effectiveTotal
			)
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(condition)
			.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.desc())
			.limit(200)
			.fetch(record -> new VoucherDispatchService.VoucherView(
				record.get(ACCOUNTING_VOUCHERS.ID),
				record.get(ACCOUNTING_VOUCHERS.BUSINESS_DATE),
				record.get(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID),
				record.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
				record.get(ACCOUNTING_VOUCHERS.ERP_PROVIDER),
				record.get(ACCOUNTING_VOUCHERS.STATUS),
				record.get(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO),
				record.get(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT),
				record.get(ACCOUNTING_VOUCHERS.LAST_ERROR),
				record.get(ACCOUNTING_VOUCHERS.SENT_AT),
				record.get(LEDGER_ENTRIES.ENTRY_TYPE),
				record.get(effectiveTotal)
			));
	}

	public List<UnvoucheredEntryRecord> findUnvoucheredOriginalEntries(LocalDate businessDate) {
		return dsl.select(LEDGER_ENTRIES.ID, LEDGER_ENTRIES.STORE_ID, LEDGER_ENTRIES.TOTAL_DEBIT_KRW)
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name()))
			.andNotExists(
				DSL.selectOne()
					.from(ACCOUNTING_VOUCHERS)
					.where(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
						.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			)
			.andNotExists(
				DSL.selectOne()
					.from(VOUCHER_LEDGER_LINKS)
					.where(VOUCHER_LEDGER_LINKS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
						.and(VOUCHER_LEDGER_LINKS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			)
			.orderBy(LEDGER_ENTRIES.STORE_ID.asc(), LEDGER_ENTRIES.ID.asc())
			.fetch(record -> new UnvoucheredEntryRecord(
				record.get(LEDGER_ENTRIES.ID),
				record.get(LEDGER_ENTRIES.STORE_ID),
				record.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW)
			));
	}

	public List<RawLedgerLineRecord> loadLinesForEntries(LocalDate businessDate, List<UUID> entryIds) {
		return dsl.select(
				LEDGER_LINES.LEDGER_ENTRY_ID,
				LEDGER_LINES.ENTRY_SIDE,
				LEDGER_LINES.ACCOUNT_CODE,
				LEDGER_LINES.ACCOUNT_NAME,
				LEDGER_LINES.AMOUNT_KRW
			)
			.from(LEDGER_LINES)
			.where(LEDGER_LINES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_LINES.LEDGER_ENTRY_ID.in(entryIds))
			.orderBy(LEDGER_LINES.ENTRY_SIDE.asc(), LEDGER_LINES.ACCOUNT_CODE.asc(), LEDGER_LINES.LINE_NO.asc())
			.fetch(record -> new RawLedgerLineRecord(
				record.get(LEDGER_LINES.LEDGER_ENTRY_ID),
				record.get(LEDGER_LINES.ENTRY_SIDE),
				record.get(LEDGER_LINES.ACCOUNT_CODE),
				record.get(LEDGER_LINES.ACCOUNT_NAME),
				record.get(LEDGER_LINES.AMOUNT_KRW)
			));
	}

	public record UnvoucheredEntryRecord(UUID entryId, UUID storeId, long totalDebitKrw) {
	}

	public record RawLedgerLineRecord(UUID entryId, String entrySide, String accountCode, String accountName, long amountKrw) {
	}
}
