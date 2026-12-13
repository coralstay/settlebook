// ---
// title: settlebook-api/reconciliation/SettlementReportService
// description: '파티션 프루닝과 키셋 페이지네이션, 단일 배치 분개 적재로 대용량 정산·원장을 조회하는 읽기 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 수십만 건 이상 누적된 월별 파티션 원장에서 깊은 OFFSET 페이지네이션과 N+1 분개 조회로 인한 성능 급락을 막아야 한다.
// [동작] 행 수준 보안 트랜잭션 안에서 매장 목록, 일별 정산 집계(최대 500건), (business_date, id) 행 값 비교 기반
//   limit+1 키셋 원장 페이지 조회와 business_date 범위 조건을 동반한 단일 IN 배치 분개 적재를 수행한다.
// [확인] M4ReconciliationAndQueryOptimizationTest(중복·누락·N+1 부재 및 24만 행 EXPLAIN ANALYZE 벤치마크)와
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 페이지 크기는 1~100건으로 고정 제한되며 전체 건수(COUNT) 합계나 임의 페이지 번호 점프는 제공하지 않는다.

package com.settlebook.api.reconciliation;

import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.STORES;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;

/**
 * High-performance jOOQ read-side reporting service using PostgreSQL monthly partition pruning,
 * composite covering indexes, keyset (seek) pagination, and single-query batch line loading (zero N+1).
 */
@Service
public class SettlementReportService {

	private final DSLContext dsl;
	private final TenantTransactionExecutor tenantTx;

	public SettlementReportService(DSLContext dsl, TenantTransactionExecutor tenantTx) {
		this.dsl = dsl;
		this.tenantTx = tenantTx;
	}

	public List<StoreView> listStores(UUID tenantId) {
		return tenantTx.executeAsTenant(tenantId, () ->
			dsl.select(STORES.ID, STORES.STORE_CODE, STORES.NAME, STORES.BUSINESS_REGISTRATION_NO, STORES.STATUS)
				.from(STORES)
				.orderBy(STORES.STORE_CODE.asc())
				.fetch(r -> new StoreView(
					r.get(STORES.ID),
					r.get(STORES.STORE_CODE),
					r.get(STORES.NAME),
					r.get(STORES.BUSINESS_REGISTRATION_NO),
					r.get(STORES.STATUS)
				))
		);
	}

	public List<DailySettlementView> listDailyStoreSettlements(
		UUID tenantId,
		LocalDate from,
		LocalDate to,
		UUID storeId,
		String platformCode
	) {
		return tenantTx.executeAsTenant(tenantId, () -> {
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
				query = query.and(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE.eq(platformCode.toUpperCase()));
			}

			return query.orderBy(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.desc(), STORES.STORE_CODE.asc())
				.limit(500)
				.fetch(r -> new DailySettlementView(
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
		});
	}

	/**
	 * Keyset-paginated ledger inquiry using index idx_ledger_entries_tenant_date_id (tenant_id, business_date DESC, id DESC).
	 * Fetches limit + 1 rows to compute hasNext without an expensive COUNT(*) query, then batch-loads all ledger lines in 1 query.
	 */
	public KeysetLedgerPage listLedgersKeyset(
		UUID tenantId,
		LocalDate from,
		LocalDate to,
		LocalDate cursorBusinessDate,
		UUID cursorId,
		int requestedLimit
	) {
		int limit = Math.max(1, Math.min(requestedLimit, 100));
		return tenantTx.executeAsTenant(tenantId, () -> {
			var query = dsl.selectFrom(LEDGER_ENTRIES).where(DSL.trueCondition());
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

			var fetched = query
				.orderBy(LEDGER_ENTRIES.BUSINESS_DATE.desc(), LEDGER_ENTRIES.ID.desc())
				.limit(limit + 1)
				.fetch();

			boolean hasNext = fetched.size() > limit;
			var pageRecords = hasNext ? fetched.subList(0, limit) : fetched;
			if (pageRecords.isEmpty()) {
				return new KeysetLedgerPage(List.of(), false, null, null);
			}

			List<UUID> entryIds = pageRecords.stream().map(r -> r.getId()).toList();
			LocalDate minDate = pageRecords.stream().map(r -> r.getBusinessDate()).min(LocalDate::compareTo).orElseThrow();
			LocalDate maxDate = pageRecords.stream().map(r -> r.getBusinessDate()).max(LocalDate::compareTo).orElseThrow();

			// Single partition-pruned batch fetch for all lines (zero N+1 queries)
			Map<UUID, List<LedgerLineView>> linesByEntry = dsl.selectFrom(LEDGER_LINES)
				.where(LEDGER_LINES.BUSINESS_DATE.between(minDate, maxDate))
				.and(LEDGER_LINES.LEDGER_ENTRY_ID.in(entryIds))
				.orderBy(LEDGER_LINES.LINE_NO.asc())
				.fetch()
				.stream()
				.collect(Collectors.groupingBy(
					r -> r.getLedgerEntryId(),
					Collectors.mapping(
						l -> new LedgerLineView(
							l.getLineNo(),
							l.getEntrySide(),
							l.getAccountCode(),
							l.getAccountName(),
							l.getAmountKrw(),
							l.getMemo()
						),
						Collectors.toList()
					)
				));

			List<LedgerEntryView> items = pageRecords.stream()
				.map(e -> new LedgerEntryView(
					e.getId(),
					e.getStoreId(),
					e.getBusinessDate(),
					e.getRuleVersion(),
					e.getEntryType(),
					e.getReversedEntryId(),
					e.getTotalDebitKrw(),
					e.getTotalCreditKrw(),
					e.getDescription(),
					e.getPostedAt(),
					linesByEntry.getOrDefault(e.getId(), List.of())
				))
				.toList();

			LedgerEntryView last = items.get(items.size() - 1);
			return new KeysetLedgerPage(
				items,
				hasNext,
				hasNext ? last.businessDate() : null,
				hasNext ? last.id() : null
			);
		});
	}

	public record StoreView(UUID id, String storeCode, String name, String businessRegistrationNo, String status) {
	}

	public record DailySettlementView(
		UUID id,
		UUID storeId,
		String storeCode,
		String storeName,
		LocalDate businessDate,
		String platformCode,
		int orderCount,
		int cancelledCount,
		long grossSalesKrw,
		long platformFeeKrw,
		long royaltyFeeKrw,
		long deliveryFeeKrw,
		long couponHqKrw,
		long couponStoreKrw,
		long vatAmountKrw,
		long netSettlementKrw
	) {
	}

	public record LedgerLineView(
		short lineNo,
		String entrySide,
		String accountCode,
		String accountName,
		long amountKrw,
		String memo
	) {
	}

	public record LedgerEntryView(
		UUID id,
		UUID storeId,
		LocalDate businessDate,
		int ruleVersion,
		String entryType,
		UUID reversedEntryId,
		long totalDebitKrw,
		long totalCreditKrw,
		String description,
		OffsetDateTime postedAt,
		List<LedgerLineView> lines
	) {
	}

	public record KeysetLedgerPage(
		List<LedgerEntryView> items,
		boolean hasNext,
		LocalDate nextCursorDate,
		UUID nextCursorId
	) {
	}
}
