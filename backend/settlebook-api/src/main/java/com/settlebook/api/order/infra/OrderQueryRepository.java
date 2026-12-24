// ---
// title: settlebook-api/order/infra/OrderQueryRepository
// description: '배달 주문 검색 목록과 주문-원장-전표 1:1 드릴다운 상세 조회를 수행하는 jOOQ 읽기 전용 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 주문 목록 검색과 1:1 원장·전표 드릴다운 조회는 복합 조인과 배치 로딩이 필요한 읽기 전용 경로이므로
//   JPA 부분 환불 쓰기 경로와 분리해 단일 책임과 순환 복잡도 상한을 유지해야 한다.
// [동작] 행 수준 보안 트랜잭션 안에서 필터 조건을 동적 조립해 주문 목록을 조회하고, 단건 상세 조회 시
//   주문 요약·원장 헤더·분개 라인 배치·연결 전표를 단계별 헬퍼로 적재한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.order.infra;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.STORES;
import static com.settlebook.api.jooq.Tables.VOUCHER_LEDGER_LINKS;

import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.order.application.OrderSearchCriteria;
import com.settlebook.api.order.application.OrderService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ read-side adapter for filtered delivery order search and 1:1 order/ledger/voucher drill-down.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class OrderQueryRepository {

	private final DSLContext dsl;

	public List<OrderService.OrderSummaryView> findOrders(OrderSearchCriteria criteria) {
		Condition filterCondition = buildOrderSearchCondition(criteria);
		return dsl.select(
				NORMALIZED_ORDERS.ID,
				NORMALIZED_ORDERS.STORE_ID,
				STORES.STORE_CODE,
				STORES.NAME,
				NORMALIZED_ORDERS.BUSINESS_DATE,
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				NORMALIZED_ORDERS.ORDER_STATUS,
				NORMALIZED_ORDERS.ORDERED_AT,
				NORMALIZED_ORDERS.GROSS_AMOUNT_KRW,
				NORMALIZED_ORDERS.DELIVERY_FEE_KRW,
				NORMALIZED_ORDERS.PLATFORM_COUPON_KRW,
				NORMALIZED_ORDERS.HQ_COUPON_KRW,
				NORMALIZED_ORDERS.STORE_COUPON_KRW,
				NORMALIZED_ORDERS.VAT_EXEMPT_KRW,
				NORMALIZED_ORDERS.NET_PAYMENT_KRW
			)
			.from(NORMALIZED_ORDERS)
			.join(STORES).on(NORMALIZED_ORDERS.STORE_ID.eq(STORES.ID))
			.where(filterCondition)
			.orderBy(NORMALIZED_ORDERS.BUSINESS_DATE.desc(), NORMALIZED_ORDERS.ORDERED_AT.desc(), NORMALIZED_ORDERS.ID.desc())
			.limit(criteria.limit())
			.fetch(OrderQueryRepository::toOrderSummaryView);
	}

	public Optional<OrderService.OrderDetailView> findOrderDetail(UUID orderId) {
		Optional<OrderService.OrderSummaryView> summaryOpt = fetchOrderSummary(orderId);
		if (summaryOpt.isEmpty()) {
			return Optional.empty();
		}
		OrderService.OrderSummaryView summary = summaryOpt.get();
		List<LedgerHeaderRow> ledgerRows = fetchOrderLedgerHeaders(orderId);
		Map<UUID, List<OrderService.OrderLedgerLineView>> linesByEntry = Map.of();
		List<OrderService.OrderVoucherView> vouchers = List.of();
		if (!ledgerRows.isEmpty()) {
			DateBounds dateBounds = computeDateBounds(ledgerRows);
			List<UUID> entryIds = ledgerRows.stream().map(LedgerHeaderRow::id).toList();
			linesByEntry = fetchLinesByEntry(dateBounds, entryIds);
			vouchers = fetchOrderVouchers(dateBounds, entryIds);
		}
		List<OrderService.OrderLedgerView> ledgerViews = assembleLedgerViews(ledgerRows, linesByEntry);
		long totalRefundedKrw = computeTotalRefundedKrw(summary, ledgerRows);
		long remainingRefundableKrw = Math.max(0L, summary.netPaymentKrw() - totalRefundedKrw);

		return Optional.of(new OrderService.OrderDetailView(
			summary,
			totalRefundedKrw,
			remainingRefundableKrw,
			ledgerViews,
			vouchers
		));
	}

	private static Condition buildOrderSearchCondition(OrderSearchCriteria criteria) {
		Condition condition = buildDateAndStoreCondition(criteria);
		if (hasText(criteria.platformCode())) {
			condition = condition.and(
				NORMALIZED_ORDERS.PLATFORM_CODE.eq(criteria.platformCode().trim().toUpperCase(Locale.ROOT))
			);
		}
		if (hasText(criteria.status())) {
			condition = condition.and(
				NORMALIZED_ORDERS.ORDER_STATUS.eq(criteria.status().trim().toUpperCase(Locale.ROOT))
			);
		}
		if (hasText(criteria.externalOrderIdQuery())) {
			String escapedQuery = escapeLikePattern(criteria.externalOrderIdQuery().trim());
			condition = condition.and(
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID.likeIgnoreCase("%" + escapedQuery + "%", '\\')
			);
		}
		return condition;
	}

	private static Condition buildDateAndStoreCondition(OrderSearchCriteria criteria) {
		Condition condition = DSL.trueCondition();
		if (criteria.from() != null) {
			condition = condition.and(NORMALIZED_ORDERS.BUSINESS_DATE.ge(criteria.from()));
		}
		if (criteria.to() != null) {
			condition = condition.and(NORMALIZED_ORDERS.BUSINESS_DATE.le(criteria.to()));
		}
		if (criteria.storeId() != null) {
			condition = condition.and(NORMALIZED_ORDERS.STORE_ID.eq(criteria.storeId()));
		}
		return condition;
	}

	private static boolean hasText(String value) {
		return value != null && !value.isBlank();
	}

	private static String escapeLikePattern(String raw) {
		return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private Optional<OrderService.OrderSummaryView> fetchOrderSummary(UUID orderId) {
		return dsl.select(
				NORMALIZED_ORDERS.ID,
				NORMALIZED_ORDERS.STORE_ID,
				STORES.STORE_CODE,
				STORES.NAME,
				NORMALIZED_ORDERS.BUSINESS_DATE,
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				NORMALIZED_ORDERS.ORDER_STATUS,
				NORMALIZED_ORDERS.ORDERED_AT,
				NORMALIZED_ORDERS.GROSS_AMOUNT_KRW,
				NORMALIZED_ORDERS.DELIVERY_FEE_KRW,
				NORMALIZED_ORDERS.PLATFORM_COUPON_KRW,
				NORMALIZED_ORDERS.HQ_COUPON_KRW,
				NORMALIZED_ORDERS.STORE_COUPON_KRW,
				NORMALIZED_ORDERS.VAT_EXEMPT_KRW,
				NORMALIZED_ORDERS.NET_PAYMENT_KRW
			)
			.from(NORMALIZED_ORDERS)
			.join(STORES).on(NORMALIZED_ORDERS.STORE_ID.eq(STORES.ID))
			.where(NORMALIZED_ORDERS.ID.eq(orderId))
			.fetchOptional(OrderQueryRepository::toOrderSummaryView);
	}

	private List<LedgerHeaderRow> fetchOrderLedgerHeaders(UUID orderId) {
		return dsl.select(
				LEDGER_ENTRIES.ID,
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
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.orderBy(LEDGER_ENTRIES.POSTED_AT.asc(), LEDGER_ENTRIES.ID.asc())
			.fetch(record -> new LedgerHeaderRow(
				record.get(LEDGER_ENTRIES.ID),
				record.get(LEDGER_ENTRIES.BUSINESS_DATE),
				record.get(LEDGER_ENTRIES.RULE_VERSION),
				record.get(LEDGER_ENTRIES.ENTRY_TYPE),
				record.get(LEDGER_ENTRIES.REVERSED_ENTRY_ID),
				record.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW),
				record.get(LEDGER_ENTRIES.TOTAL_CREDIT_KRW),
				record.get(LEDGER_ENTRIES.DESCRIPTION),
				record.get(LEDGER_ENTRIES.POSTED_AT)
			));
	}

	private Map<UUID, List<OrderService.OrderLedgerLineView>> fetchLinesByEntry(
		DateBounds dateBounds,
		List<UUID> entryIds
	) {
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
			.where(LEDGER_LINES.BUSINESS_DATE.between(dateBounds.minDate(), dateBounds.maxDate()))
			.and(LEDGER_LINES.LEDGER_ENTRY_ID.in(entryIds))
			.orderBy(LEDGER_LINES.LINE_NO.asc())
			.fetch()
			.stream()
			.collect(Collectors.groupingBy(
				record -> record.get(LEDGER_LINES.LEDGER_ENTRY_ID),
				Collectors.mapping(
					line -> new OrderService.OrderLedgerLineView(
						line.get(LEDGER_LINES.LINE_NO),
						line.get(LEDGER_LINES.ENTRY_SIDE),
						line.get(LEDGER_LINES.ACCOUNT_CODE),
						line.get(LEDGER_LINES.ACCOUNT_NAME),
						line.get(LEDGER_LINES.AMOUNT_KRW),
						line.get(LEDGER_LINES.MEMO)
					),
					Collectors.toList()
				)
			));
	}

	private List<OrderService.OrderVoucherView> fetchOrderVouchers(DateBounds dateBounds, List<UUID> entryIds) {
		List<UUID> linkedBatchVoucherIds = dsl.selectDistinct(VOUCHER_LEDGER_LINKS.VOUCHER_ID)
			.from(VOUCHER_LEDGER_LINKS)
			.where(VOUCHER_LEDGER_LINKS.BUSINESS_DATE.between(dateBounds.minDate(), dateBounds.maxDate()))
			.and(VOUCHER_LEDGER_LINKS.LEDGER_ENTRY_ID.in(entryIds))
			.fetch(VOUCHER_LEDGER_LINKS.VOUCHER_ID);

		Condition voucherCondition = linkedBatchVoucherIds.isEmpty()
			? ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.in(entryIds)
			: ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.in(entryIds)
				.or(ACCOUNTING_VOUCHERS.ID.in(linkedBatchVoucherIds));

		Field<Long> effectiveTotalField = DSL.coalesce(
			ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
			LEDGER_ENTRIES.TOTAL_DEBIT_KRW
		).as("effective_total_krw");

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
				effectiveTotalField
			)
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(voucherCondition)
			.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.asc())
			.fetch(voucher -> new OrderService.OrderVoucherView(
				voucher.get(ACCOUNTING_VOUCHERS.ID),
				voucher.get(ACCOUNTING_VOUCHERS.BUSINESS_DATE),
				voucher.get(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID),
				voucher.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
				voucher.get(ACCOUNTING_VOUCHERS.ERP_PROVIDER),
				voucher.get(ACCOUNTING_VOUCHERS.STATUS),
				voucher.get(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO),
				voucher.get(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT),
				voucher.get(ACCOUNTING_VOUCHERS.LAST_ERROR),
				voucher.get(ACCOUNTING_VOUCHERS.SENT_AT),
				voucher.get(LEDGER_ENTRIES.ENTRY_TYPE),
				voucher.get(effectiveTotalField)
			));
	}

	private static List<OrderService.OrderLedgerView> assembleLedgerViews(
		List<LedgerHeaderRow> ledgerRows,
		Map<UUID, List<OrderService.OrderLedgerLineView>> linesByEntry
	) {
		return ledgerRows.stream()
			.map(row -> new OrderService.OrderLedgerView(
				row.id(),
				row.businessDate(),
				row.ruleVersion(),
				row.entryType(),
				row.reversedEntryId(),
				row.totalDebitKrw(),
				row.totalCreditKrw(),
				row.description(),
				row.postedAt(),
				linesByEntry.getOrDefault(row.id(), List.of())
			))
			.toList();
	}

	private static long computeTotalRefundedKrw(
		OrderService.OrderSummaryView summary,
		List<LedgerHeaderRow> ledgerRows
	) {
		if (OrderStatus.CANCELLED.name().equals(summary.orderStatus())) {
			return Math.max(0L, summary.netPaymentKrw());
		}
		return ledgerRows.stream()
			.filter(row -> EntryType.ADJUSTMENT.name().equals(row.entryType()))
			.mapToLong(LedgerHeaderRow::totalDebitKrw)
			.sum();
	}

	private static DateBounds computeDateBounds(List<LedgerHeaderRow> ledgerRows) {
		LocalDate minDate = ledgerRows.stream()
			.map(LedgerHeaderRow::businessDate)
			.min(LocalDate::compareTo)
			.orElseThrow();
		LocalDate maxDate = ledgerRows.stream()
			.map(LedgerHeaderRow::businessDate)
			.max(LocalDate::compareTo)
			.orElseThrow();
		return new DateBounds(minDate, maxDate);
	}

	private static OrderService.OrderSummaryView toOrderSummaryView(Record record) {
		return new OrderService.OrderSummaryView(
			record.get(NORMALIZED_ORDERS.ID),
			record.get(NORMALIZED_ORDERS.STORE_ID),
			record.get(STORES.STORE_CODE),
			record.get(STORES.NAME),
			record.get(NORMALIZED_ORDERS.BUSINESS_DATE),
			record.get(NORMALIZED_ORDERS.PLATFORM_CODE),
			record.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID),
			record.get(NORMALIZED_ORDERS.ORDER_STATUS),
			record.get(NORMALIZED_ORDERS.ORDERED_AT),
			record.get(NORMALIZED_ORDERS.GROSS_AMOUNT_KRW),
			record.get(NORMALIZED_ORDERS.DELIVERY_FEE_KRW),
			record.get(NORMALIZED_ORDERS.PLATFORM_COUPON_KRW),
			record.get(NORMALIZED_ORDERS.HQ_COUPON_KRW),
			record.get(NORMALIZED_ORDERS.STORE_COUPON_KRW),
			record.get(NORMALIZED_ORDERS.VAT_EXEMPT_KRW),
			record.get(NORMALIZED_ORDERS.NET_PAYMENT_KRW)
		);
	}

	private record DateBounds(LocalDate minDate, LocalDate maxDate) {
	}

	private record LedgerHeaderRow(
		UUID id,
		LocalDate businessDate,
		int ruleVersion,
		String entryType,
		UUID reversedEntryId,
		long totalDebitKrw,
		long totalCreditKrw,
		String description,
		OffsetDateTime postedAt
	) {
	}
}
