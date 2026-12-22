// ---
// title: settlebook-api/reconciliation/SettlementReportRepository
// description: '가맹점 목록·일별 정산 집계·키셋 원장 페이지 및 단일 배치 분개 적재를 담당하는 jOOQ 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-22'
// ---
// [왜] SettlementReportService에서 원시 jOOQ 조회 코드를 분리해 모든 응용 서비스가 육각형 영속 어댑터를 통해서만 SQL에 접근하는 일관된 경계를 유지해야 한다.
// [동작] 행 수준 보안 트랜잭션 내부에서 가맹점 목록, 일별 정산 집계(최대 500건), (business_date, id) 키셋 원장 조회와 단일 IN 배치 분개 적재(N+1 0건)를 수행한다.
// [확인] M4ReconciliationAndQueryOptimizationTest와 ArchitectureBoundaryTest(규칙 15)로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.reconciliation;

import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.STORES;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ read-side adapter for stores, daily settlement projections, and partition-pruned keyset ledgers.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class SettlementReportRepository {

	private static final int MAX_DAILY_SETTLEMENT_ROWS = 500;

	private final DSLContext dsl;

	List<SettlementReportService.StoreView> findStores() {
		return dsl.select(STORES.ID, STORES.STORE_CODE, STORES.NAME, STORES.BUSINESS_REGISTRATION_NO, STORES.STATUS)
			.from(STORES)
			.orderBy(STORES.STORE_CODE.asc())
			.fetch(r -> new SettlementReportService.StoreView(
				r.get(STORES.ID),
				r.get(STORES.STORE_CODE),
				r.get(STORES.NAME),
				r.get(STORES.BUSINESS_REGISTRATION_NO),
				r.get(STORES.STATUS)
			));
	}

	List<SettlementReportService.DailySettlementView> findDailyStoreSettlements(
		LocalDate from,
		LocalDate to,
		UUID storeId,
		String platformCode
	) {
		var query = dsl.select(
				DAILY_STORE_SETTLEMENTS.ID,
				DAILY_STORE_SETTLEMENTS.STORE_ID,
				STORES.STORE_CODE,
				STORES.NAME,
				DAILY_STORE_SETTLEMENTS.BUSINESS_DATE,
				DAILY_STORE_SETTLEMENTS.PLATFORM_CODE,
				DAILY_STORE_SETTLEMENTS.ORDER_COUNT,
				DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT,
				DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW,
				DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW,
				DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW,
				DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW,
				DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW,
				DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW,
				DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW,
				DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW
			)
			.from(DAILY_STORE_SETTLEMENTS)
			.join(STORES).on(DAILY_STORE_SETTLEMENTS.STORE_ID.eq(STORES.ID))
			.where(DSL.trueCondition());

		if (from != null) {
			query = query.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.ge(from));
		}
		if (to != null) {
			query = query.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.le(to));
		}
		if (storeId != null) {
			query = query.and(DAILY_STORE_SETTLEMENTS.STORE_ID.eq(storeId));
		}
		if (platformCode != null && !platformCode.isBlank()) {
			query = query.and(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE.eq(platformCode.toUpperCase(Locale.ROOT)));
		}

		return query.orderBy(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.desc(), STORES.STORE_CODE.asc())
			.limit(MAX_DAILY_SETTLEMENT_ROWS)
			.fetch(r -> new SettlementReportService.DailySettlementView(
				r.get(DAILY_STORE_SETTLEMENTS.ID),
				r.get(DAILY_STORE_SETTLEMENTS.STORE_ID),
				r.get(STORES.STORE_CODE),
				r.get(STORES.NAME),
				r.get(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE),
				r.get(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE),
				r.get(DAILY_STORE_SETTLEMENTS.ORDER_COUNT),
				r.get(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT),
				r.get(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW),
				r.get(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW),
				r.get(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW),
				r.get(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW),
				r.get(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW),
				r.get(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW),
				r.get(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW),
				r.get(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW)
			));
	}

	SettlementReportService.KeysetLedgerPage findLedgersKeyset(
		LocalDate from,
		LocalDate to,
		LocalDate cursorBusinessDate,
		UUID cursorId,
		int limit
	) {
		var query = dsl.select(
				LEDGER_ENTRIES.ID,
				LEDGER_ENTRIES.STORE_ID,
				LEDGER_ENTRIES.BUSINESS_DATE,
				LEDGER_ENTRIES.RULE_VERSION,
				LEDGER_ENTRIES.ENTRY_TYPE,
				LEDGER_ENTRIES.REVERSED_ENTRY_ID,
				LEDGER_ENTRIES.TOTAL_DEBIT_KRW,
				LEDGER_ENTRIES.TOTAL_CREDIT_KRW,
				LEDGER_ENTRIES.DESCRIPTION,
				LEDGER_ENTRIES.POSTED_AT
			)
			.from(LEDGER_ENTRIES)
			.where(DSL.trueCondition());
		if (from != null) {
			query = query.and(LEDGER_ENTRIES.BUSINESS_DATE.ge(from));
		}
		if (to != null) {
			query = query.and(LEDGER_ENTRIES.BUSINESS_DATE.le(to));
		}
		if (cursorBusinessDate != null && cursorId != null) {
			query = query.and(
				DSL.row(LEDGER_ENTRIES.BUSINESS_DATE, LEDGER_ENTRIES.ID)
					.lt(cursorBusinessDate, cursorId)
			);
		}

		List<LedgerHeaderRow> fetched = query
			.orderBy(LEDGER_ENTRIES.BUSINESS_DATE.desc(), LEDGER_ENTRIES.ID.desc())
			.limit(limit + 1)
			.fetch(r -> new LedgerHeaderRow(
				r.get(LEDGER_ENTRIES.ID),
				r.get(LEDGER_ENTRIES.STORE_ID),
				r.get(LEDGER_ENTRIES.BUSINESS_DATE),
				r.get(LEDGER_ENTRIES.RULE_VERSION),
				r.get(LEDGER_ENTRIES.ENTRY_TYPE),
				r.get(LEDGER_ENTRIES.REVERSED_ENTRY_ID),
				r.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW),
				r.get(LEDGER_ENTRIES.TOTAL_CREDIT_KRW),
				r.get(LEDGER_ENTRIES.DESCRIPTION),
				r.get(LEDGER_ENTRIES.POSTED_AT)
			));

		boolean hasNext = fetched.size() > limit;
		List<LedgerHeaderRow> pageRecords = hasNext ? fetched.subList(0, limit) : fetched;
		if (pageRecords.isEmpty()) {
			return new SettlementReportService.KeysetLedgerPage(List.of(), false, null, null);
		}

		Map<UUID, List<SettlementReportService.LedgerLineView>> linesByEntry = loadLinesBatch(pageRecords);
		List<SettlementReportService.LedgerEntryView> items = pageRecords.stream()
			.map(e -> new SettlementReportService.LedgerEntryView(
				e.id(),
				e.storeId(),
				e.businessDate(),
				e.ruleVersion(),
				e.entryType(),
				e.reversedEntryId(),
				e.totalDebitKrw(),
				e.totalCreditKrw(),
				e.description(),
				e.postedAt(),
				linesByEntry.getOrDefault(e.id(), List.of())
			))
			.toList();

		var last = items.getLast();
		return new SettlementReportService.KeysetLedgerPage(
			items,
			hasNext,
			hasNext ? last.businessDate() : null,
			hasNext ? last.id() : null
		);
	}

	List<SettlementReportService.LedgerEntryView> findLedgersForExport(
		LocalDate from,
		LocalDate to,
		int limit
	) {
		var query = dsl.select(
				LEDGER_ENTRIES.ID,
				LEDGER_ENTRIES.STORE_ID,
				LEDGER_ENTRIES.BUSINESS_DATE,
				LEDGER_ENTRIES.RULE_VERSION,
				LEDGER_ENTRIES.ENTRY_TYPE,
				LEDGER_ENTRIES.REVERSED_ENTRY_ID,
				LEDGER_ENTRIES.TOTAL_DEBIT_KRW,
				LEDGER_ENTRIES.TOTAL_CREDIT_KRW,
				LEDGER_ENTRIES.DESCRIPTION,
				LEDGER_ENTRIES.POSTED_AT
			)
			.from(LEDGER_ENTRIES)
			.where(DSL.trueCondition());
		if (from != null) {
			query = query.and(LEDGER_ENTRIES.BUSINESS_DATE.ge(from));
		}
		if (to != null) {
			query = query.and(LEDGER_ENTRIES.BUSINESS_DATE.le(to));
		}
		List<LedgerHeaderRow> records = query
			.orderBy(LEDGER_ENTRIES.BUSINESS_DATE.desc(), LEDGER_ENTRIES.ID.desc())
			.limit(limit)
			.fetch(r -> new LedgerHeaderRow(
				r.get(LEDGER_ENTRIES.ID),
				r.get(LEDGER_ENTRIES.STORE_ID),
				r.get(LEDGER_ENTRIES.BUSINESS_DATE),
				r.get(LEDGER_ENTRIES.RULE_VERSION),
				r.get(LEDGER_ENTRIES.ENTRY_TYPE),
				r.get(LEDGER_ENTRIES.REVERSED_ENTRY_ID),
				r.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW),
				r.get(LEDGER_ENTRIES.TOTAL_CREDIT_KRW),
				r.get(LEDGER_ENTRIES.DESCRIPTION),
				r.get(LEDGER_ENTRIES.POSTED_AT)
			));
		if (records.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<SettlementReportService.LedgerLineView>> linesByEntry = loadLinesBatch(records);
		return records.stream()
			.map(e -> new SettlementReportService.LedgerEntryView(
				e.id(),
				e.storeId(),
				e.businessDate(),
				e.ruleVersion(),
				e.entryType(),
				e.reversedEntryId(),
				e.totalDebitKrw(),
				e.totalCreditKrw(),
				e.description(),
				e.postedAt(),
				linesByEntry.getOrDefault(e.id(), List.of())
			))
			.toList();
	}

	private Map<UUID, List<SettlementReportService.LedgerLineView>> loadLinesBatch(List<LedgerHeaderRow> pageRecords) {
		List<UUID> entryIds = pageRecords.stream().map(LedgerHeaderRow::id).toList();
		LocalDate minDate = pageRecords.stream().map(LedgerHeaderRow::businessDate).min(LocalDate::compareTo).orElseThrow();
		LocalDate maxDate = pageRecords.stream().map(LedgerHeaderRow::businessDate).max(LocalDate::compareTo).orElseThrow();

		// Single partition-pruned explicit-column batch fetch for all lines (zero N+1 queries, zero SELECT *)
		return dsl.select(
				LEDGER_LINES.LEDGER_ENTRY_ID,
				LEDGER_LINES.LINE_NO,
				LEDGER_LINES.ENTRY_SIDE,
				LEDGER_LINES.ACCOUNT_CODE,
				LEDGER_LINES.ACCOUNT_NAME,
				LEDGER_LINES.AMOUNT_KRW,
				LEDGER_LINES.MEMO
			)
			.from(LEDGER_LINES)
			.where(LEDGER_LINES.BUSINESS_DATE.between(minDate, maxDate))
			.and(LEDGER_LINES.LEDGER_ENTRY_ID.in(entryIds))
			.orderBy(LEDGER_LINES.LINE_NO.asc())
			.fetch()
			.stream()
			.collect(Collectors.groupingBy(
				r -> r.get(LEDGER_LINES.LEDGER_ENTRY_ID),
				Collectors.mapping(
					l -> new SettlementReportService.LedgerLineView(
						l.get(LEDGER_LINES.LINE_NO),
						l.get(LEDGER_LINES.ENTRY_SIDE),
						l.get(LEDGER_LINES.ACCOUNT_CODE),
						l.get(LEDGER_LINES.ACCOUNT_NAME),
						l.get(LEDGER_LINES.AMOUNT_KRW),
						l.get(LEDGER_LINES.MEMO)
					),
					Collectors.toList()
				)
			));
	}

	private record LedgerHeaderRow(
		UUID id,
		UUID storeId,
		LocalDate businessDate,
		int ruleVersion,
		String entryType,
		UUID reversedEntryId,
		long totalDebitKrw,
		long totalCreditKrw,
		String description,
		java.time.OffsetDateTime postedAt
	) {
	}
}
