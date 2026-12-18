// ---
// title: settlebook-api/ingestion/DeliveryEventIngestionRepository
// description: '매장 조회·원시 이벤트 멱등 삽입·정규화 주문 저장 및 잠금·일별 집계 업서트를 담당하는 jOOQ 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-17'
// ---
// [왜] DeliveryEventIngestionService에서 원시 이벤트·주문·일별 집계 SQL 구현을 분리해 도메인 흐름 가독성과 테스트 용이성을 높인다.
// [동작] 비잠금 매장 조회, 누진 로열티용 FOR NO KEY UPDATE 매장 잠금, ON CONFLICT DO NOTHING 멱등 삽입,
//   FOR UPDATE 주문 취소 잠금, 일별 정산 집계 원자적 업서트를 jOOQ로 수행한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 모든 메서드는 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.ingestion;

import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.RAW_DELIVERY_EVENTS;
import static com.settlebook.api.jooq.Tables.STORES;

import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ persistence adapter for raw events, NormalizedOrder aggregates, and daily settlement projections.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class DeliveryEventIngestionRepository {

	private final DSLContext dsl;

	Optional<UUID> findStoreId(String storeCode) {
		return dsl.select(STORES.ID)
			.from(STORES)
			.where(STORES.STORE_CODE.eq(storeCode))
			.fetchOptional(STORES.ID);
	}

	void lockStoreForNoKeyUpdate(UUID storeId) {
		dsl.select(STORES.ID)
			.from(STORES)
			.where(STORES.ID.eq(storeId))
			.forNoKeyUpdate() // ---- 1
			.fetchOptional(STORES.ID);
	}

	boolean insertRawEventIdempotently(
		UUID rawEventId,
		UUID tenantId,
		LocalDate businessDate,
		NormalizedDeliveryCommand cmd,
		String signatureHeader,
		String rawPayloadJson,
		OffsetDateTime receivedAt
	) {
		int inserted = dsl.insertInto(RAW_DELIVERY_EVENTS)
			.set(RAW_DELIVERY_EVENTS.ID, rawEventId)
			.set(RAW_DELIVERY_EVENTS.TENANT_ID, tenantId)
			.set(RAW_DELIVERY_EVENTS.BUSINESS_DATE, businessDate)
			.set(RAW_DELIVERY_EVENTS.PLATFORM_CODE, cmd.platformCode())
			.set(RAW_DELIVERY_EVENTS.EXTERNAL_EVENT_ID, cmd.externalEventId())
			.set(RAW_DELIVERY_EVENTS.EVENT_TYPE, cmd.eventType().name())
			.set(RAW_DELIVERY_EVENTS.SIGNATURE_HEADER, signatureHeader)
			.set(RAW_DELIVERY_EVENTS.PAYLOAD, JSONB.jsonb(rawPayloadJson))
			.set(RAW_DELIVERY_EVENTS.RECEIVED_AT, receivedAt)
			.onConflict(
				RAW_DELIVERY_EVENTS.TENANT_ID,
				RAW_DELIVERY_EVENTS.PLATFORM_CODE,
				RAW_DELIVERY_EVENTS.EXTERNAL_EVENT_ID,
				RAW_DELIVERY_EVENTS.BUSINESS_DATE
			)
			.doNothing() // ---- 2
			.execute();
		return inserted > 0;
	}

	long findMonthToDateGrossSalesKrw(UUID storeId, LocalDate businessDate) {
		LocalDate monthStart = businessDate.withDayOfMonth(1);
		return dsl.select(DSL.coalesce(DSL.sum(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW), BigDecimal.ZERO))
			.from(DAILY_STORE_SETTLEMENTS)
			.where(DAILY_STORE_SETTLEMENTS.STORE_ID.eq(storeId))
			.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.ge(monthStart))
			.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.le(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	boolean insertNormalizedOrderIdempotently(NormalizedOrder order) {
		int inserted = dsl.insertInto(NORMALIZED_ORDERS)
			.set(NORMALIZED_ORDERS.ID, order.id())
			.set(NORMALIZED_ORDERS.TENANT_ID, order.tenantId())
			.set(NORMALIZED_ORDERS.STORE_ID, order.storeId())
			.set(NORMALIZED_ORDERS.RAW_EVENT_ID, order.rawEventId())
			.set(NORMALIZED_ORDERS.BUSINESS_DATE, order.businessDate())
			.set(NORMALIZED_ORDERS.PLATFORM_CODE, order.platformCode())
			.set(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID, order.externalOrderId())
			.set(NORMALIZED_ORDERS.ORDER_STATUS, order.status().name())
			.set(NORMALIZED_ORDERS.ORDERED_AT, OffsetDateTime.ofInstant(order.orderedAt(), ZoneOffset.UTC))
			.set(NORMALIZED_ORDERS.GROSS_AMOUNT_KRW, order.grossAmount().amountKrw())
			.set(NORMALIZED_ORDERS.DELIVERY_FEE_KRW, order.deliveryFee().amountKrw())
			.set(NORMALIZED_ORDERS.PLATFORM_COUPON_KRW, order.platformCoupon().amountKrw())
			.set(NORMALIZED_ORDERS.HQ_COUPON_KRW, order.hqCoupon().amountKrw())
			.set(NORMALIZED_ORDERS.STORE_COUPON_KRW, order.storeCoupon().amountKrw())
			.set(NORMALIZED_ORDERS.VAT_EXEMPT_KRW, order.vatExempt().amountKrw())
			.set(NORMALIZED_ORDERS.NET_PAYMENT_KRW, order.netPayment().amountKrw())
			.set(NORMALIZED_ORDERS.CREATED_AT, order.createdAt())
			.set(NORMALIZED_ORDERS.UPDATED_AT, order.updatedAt())
			.onConflict(
				NORMALIZED_ORDERS.TENANT_ID,
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID
			)
			.doNothing()
			.execute();
		return inserted > 0;
	}

	Optional<NormalizedOrder> findOrderForUpdate(String platformCode, String externalOrderId) {
		return dsl.selectFrom(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.PLATFORM_CODE.eq(platformCode))
			.and(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID.eq(externalOrderId))
			.forUpdate() // ---- 3
			.fetchOptional(rec -> NormalizedOrder.reconstitute(
				rec.getId(),
				rec.getTenantId(),
				rec.getStoreId(),
				rec.getRawEventId(),
				rec.getBusinessDate(),
				rec.getPlatformCode(),
				rec.getExternalOrderId(),
				OrderStatus.fromCode(rec.getOrderStatus()),
				rec.getOrderedAt().toInstant(),
				MoneyKrw.of(rec.getGrossAmountKrw()),
				MoneyKrw.of(rec.getDeliveryFeeKrw()),
				MoneyKrw.of(rec.getPlatformCouponKrw()),
				MoneyKrw.of(rec.getHqCouponKrw()),
				MoneyKrw.of(rec.getStoreCouponKrw()),
				MoneyKrw.of(rec.getVatExemptKrw()),
				MoneyKrw.of(rec.getNetPaymentKrw()),
				rec.getCreatedAt(),
				rec.getUpdatedAt()
			));
	}

	void saveOrderStatus(NormalizedOrder order) {
		dsl.update(NORMALIZED_ORDERS)
			.set(NORMALIZED_ORDERS.ORDER_STATUS, order.status().name())
			.set(NORMALIZED_ORDERS.UPDATED_AT, order.updatedAt())
			.where(NORMALIZED_ORDERS.ID.eq(order.id()))
			.execute();
	}

	void applyDailySettlementDelta(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		String platformCode,
		DailySettlementDelta delta,
		OffsetDateTime now
	) {
		dsl.insertInto(DAILY_STORE_SETTLEMENTS)
			.set(DAILY_STORE_SETTLEMENTS.ID, UUID.randomUUID())
			.set(DAILY_STORE_SETTLEMENTS.TENANT_ID, tenantId)
			.set(DAILY_STORE_SETTLEMENTS.STORE_ID, storeId)
			.set(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE, businessDate)
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE, platformCode)
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, delta.orderDelta())
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, delta.cancelledDelta())
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, delta.grossDelta().amountKrw())
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, delta.platformFeeDelta().amountKrw())
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, delta.royaltyDelta().amountKrw())
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, delta.deliveryFeeDelta().amountKrw())
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, delta.hqCouponDelta().amountKrw())
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, delta.storeCouponDelta().amountKrw())
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, delta.vatDelta().amountKrw())
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, delta.netSettlementDelta().amountKrw())
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, now)
			.onConflict(
				DAILY_STORE_SETTLEMENTS.TENANT_ID,
				DAILY_STORE_SETTLEMENTS.STORE_ID,
				DAILY_STORE_SETTLEMENTS.BUSINESS_DATE,
				DAILY_STORE_SETTLEMENTS.PLATFORM_CODE
			)
			.doUpdate()
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, DAILY_STORE_SETTLEMENTS.ORDER_COUNT.plus(delta.orderDelta()))
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT.plus(delta.cancelledDelta()))
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW.plus(delta.grossDelta().amountKrw()))
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW.plus(delta.platformFeeDelta().amountKrw()))
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW.plus(delta.royaltyDelta().amountKrw()))
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW.plus(delta.deliveryFeeDelta().amountKrw()))
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW.plus(delta.hqCouponDelta().amountKrw()))
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW.plus(delta.storeCouponDelta().amountKrw()))
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW.plus(delta.vatDelta().amountKrw()))
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW.plus(delta.netSettlementDelta().amountKrw()))
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, now)
			.execute();
	}
}

// ======== 노트 ========
// 1 매장 단위 직렬화 잠금(누진 로열티 Write Skew 방지)
//   설명: 동일 매장의 동시 주문이 같은 월 누적 매출(monthToDateSales)을 읽고 구간 누진 로열티를 과소 산정하는 쓰기 스큐(Write Skew)를 막기 위해
//     중복 이벤트를 선행 제거한 뒤 누진 로열티 규칙일 때만 매장 행에 FOR NO KEY UPDATE 잠금을 건다. 외래 키 FOR KEY SHARE와는 충돌하지 않으며 타 매장·타 고객사 트래픽은 병렬 처리된다.
//   관련: DeliveryEventIngestionService.java, ConcurrencyStressIntegrationTest.java
//   개념: 쓰기 스큐 방지(Write Skew Prevention), 매장 단위 비관적 잠금
// 2 원본 웹훅 멱등 삽입
//   설명: 동일 고객사·플랫폼·외부 이벤트 식별자·영업일 조합의 중복 재전송을 충돌 무시로 흡수해 원장·집계 이중 계상을 원천 차단한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, M3EndToEndPipelineIntegrationTest.java
//   개념: 멱등성(Idempotency), PostgreSQL ON CONFLICT DO NOTHING
// 3 주문 취소 행 배타 잠금
//   설명: 취소 웹훅 처리 시 원본 주문 행에 FOR UPDATE 잠금을 걸어 동시 중복 취소 요청이 역분개를 두 번 생성하는 경합을 막는다.
//   관련: NormalizedOrder.java, M3EndToEndPipelineIntegrationTest.java
//   개념: 비관적 행 잠금(Pessimistic Row Lock), 불변 역분개(Immutable Reversal)
