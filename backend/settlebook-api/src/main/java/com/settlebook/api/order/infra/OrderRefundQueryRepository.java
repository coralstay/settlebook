// ---
// title: settlebook-api/order/infra/OrderRefundQueryRepository
// description: '부분 환불 가능액·기환불 부가세·잔여 외상매출금 집계와 일별 정산 차감 업서트를 수행하는 jOOQ 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 부분 환불 계산에 필요한 다중 테이블 원장 합계 조회와 일별 정산 프로젝션 업서트를 JPA 엔티티 쓰기 어댑터에서
//   분리해 jOOQ 집계·프로젝션 책임을 단일화해야 한다.
// [동작] 주문 매장 식별자 조회, 누적 환불액·원 주문 부가세·실과세 총액·기환불 부가세·잔여 양수 외상매출금 합계 조회와
//   daily_store_settlements 차감 업서트를 jOOQ로 실행한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest 및 SettlementIntegrityRegressionTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.order.infra;

import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;

import com.settlebook.api.domain.order.NormalizedOrderEntity;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.order.application.PartialRefundPersistenceCommand;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ adapter for partial refund aggregate lookups and daily settlement projection decrements.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class OrderRefundQueryRepository {

	private final DSLContext dsl;

	public Optional<UUID> findOrderStoreId(UUID orderId) {
		return dsl.select(NORMALIZED_ORDERS.STORE_ID)
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.ID.eq(orderId))
			.fetchOptional(NORMALIZED_ORDERS.STORE_ID);
	}

	public long sumAlreadyRefundedKrw(UUID orderId) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	public long sumOriginalVatKrw(UUID originalEntryId, LocalDate orderBusinessDate, String vatPayableAccountCode) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_LINES.AMOUNT_KRW), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.where(LEDGER_LINES.LEDGER_ENTRY_ID.eq(originalEntryId))
			.and(LEDGER_LINES.BUSINESS_DATE.eq(orderBusinessDate))
			.and(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.CREDIT.name()))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(vatPayableAccountCode))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	public long sumOriginalTaxableGrossKrw(
		UUID originalEntryId,
		LocalDate orderBusinessDate,
		String taxableSalesAccountCode,
		String vatPayableAccountCode
	) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_LINES.AMOUNT_KRW), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.where(LEDGER_LINES.LEDGER_ENTRY_ID.eq(originalEntryId))
			.and(LEDGER_LINES.BUSINESS_DATE.eq(orderBusinessDate))
			.and(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.CREDIT.name()))
			.and(LEDGER_LINES.ACCOUNT_CODE.in(taxableSalesAccountCode, vatPayableAccountCode))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	public long sumAlreadyRefundedVatKrw(UUID orderId, String vatPayableAccountCode) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_LINES.AMOUNT_KRW), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.join(LEDGER_ENTRIES)
			.on(LEDGER_LINES.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(LEDGER_LINES.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()))
			.and(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(vatPayableAccountCode))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	public long sumRemainingPositiveReceivableKrw(UUID orderId, String receivableAccountCode) {
		Field<Long> signedAmount = DSL.when(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()), LEDGER_LINES.AMOUNT_KRW)
			.otherwise(LEDGER_LINES.AMOUNT_KRW.neg());
		long netReceivable = dsl.select(DSL.coalesce(DSL.sum(signedAmount), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.join(LEDGER_ENTRIES)
			.on(LEDGER_LINES.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(LEDGER_LINES.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.in(EntryType.ORIGINAL.name(), EntryType.ADJUSTMENT.name()))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(receivableAccountCode))
			.fetchSingle()
			.value1()
			.longValueExact();
		return Math.max(0L, netReceivable);
	}

	public void upsertDailySettlementRefundDelta(UUID tenantId, PartialRefundPersistenceCommand command) {
		NormalizedOrderEntity lockedOrder = command.lockedOrder();
		OffsetDateTime nowUtc = OffsetDateTime.ofInstant(command.now(), ZoneOffset.UTC);
		int cancelledDelta = OrderStatus.CANCELLED.name().equals(command.newOrderStatus()) ? 1 : 0;
		dsl.insertInto(DAILY_STORE_SETTLEMENTS)
			.set(DAILY_STORE_SETTLEMENTS.ID, UUID.randomUUID())
			.set(DAILY_STORE_SETTLEMENTS.TENANT_ID, tenantId)
			.set(DAILY_STORE_SETTLEMENTS.STORE_ID, lockedOrder.getStoreId())
			.set(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE, command.refundBusinessDate())
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE, lockedOrder.getPlatformCode())
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, 0)
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, cancelledDelta)
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, -command.goodsRefundKrw())
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, -command.deliveryRefundKrw())
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, -command.refundVatKrw())
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, -command.goodsRefundKrw())
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, nowUtc)
			.onConflict(
				DAILY_STORE_SETTLEMENTS.TENANT_ID,
				DAILY_STORE_SETTLEMENTS.STORE_ID,
				DAILY_STORE_SETTLEMENTS.BUSINESS_DATE,
				DAILY_STORE_SETTLEMENTS.PLATFORM_CODE
			)
			.doUpdate()
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT.plus(cancelledDelta))
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW.minus(command.goodsRefundKrw()))
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW.minus(command.deliveryRefundKrw()))
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW.minus(command.refundVatKrw()))
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW.minus(command.goodsRefundKrw()))
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, nowUtc)
			.execute();
	}
}
