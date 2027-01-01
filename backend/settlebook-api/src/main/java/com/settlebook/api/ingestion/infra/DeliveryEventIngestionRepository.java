// ---
// title: settlebook-api/ingestion/infra/DeliveryEventIngestionRepository
// description: '매장 잠금·정규화 주문 단건 생애주기는 Spring Data JPA로, 원시 웹훅 멱등 삽입·월매출 집계·CQRS 일별 프로젝션은 jOOQ로 분리한 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2027-01-01'
// ---
// [왜] DDD(NormalizedOrder 도메인 규칙) + JPA(단건 매장/주문 조회·잠금 및 상태 전이) + jOOQ(PostgreSQL FOR NO KEY UPDATE·집합 집계·ON CONFLICT 업서트)
//   책임 분리를 명확히 적용해 단건 쓰기 일관성과 대량 집계·프로젝션 성능을 동시에 확보한다.
// [동작] StoreRepository·NormalizedOrderJpaRepository(JPA)로 비잠금 매장 조회·취소 비관적 잠금 및 상태 전이를 수행하고,
//   jOOQ로 누진 로열티용 FOR NO KEY UPDATE 매장 잠금, raw_delivery_events·normalized_orders ON CONFLICT DO NOTHING 멱등 삽입, 월 누적 매출 SUM, daily_store_settlements 원자 업서트를 처리한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 모든 메서드는 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.ingestion.infra;

import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.ORDER_CANCELLATION_EVENTS;
import static com.settlebook.api.jooq.Tables.ORDER_REFUND_EVENTS;
import static com.settlebook.api.jooq.Tables.RAW_DELIVERY_EVENTS;
import static com.settlebook.api.jooq.Tables.STORES;
import static com.settlebook.api.jooq.Tables.TENANT_SETTLEMENT_RULES;

import com.settlebook.api.domain.order.NormalizedOrderJpaRepository;
import com.settlebook.api.domain.order.OrderCancellationEventEntity;
import com.settlebook.api.domain.order.OrderCancellationEventJpaRepository;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.ingestion.domain.DailySettlementDelta;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.domain.NormalizedOrder;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal persistence adapter splitting single-aggregate Store/NormalizedOrder lifecycle (JPA)
 * from PostgreSQL idempotent raw webhook dedup, MTD sum aggregation, and CQRS projection upserts (jOOQ).
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class DeliveryEventIngestionRepository {

	private final StoreRepository storeRepository;
	private final NormalizedOrderJpaRepository normalizedOrderJpaRepository;
	private final OrderCancellationEventJpaRepository orderCancellationEventJpaRepository;
	private final DSLContext dsl;

	public boolean hasTieredProgressiveRuleEffectiveInMonth(UUID tenantId, LocalDate businessDate) {
		OffsetDateTime monthStartUtc = businessDate.withDayOfMonth(1)
			.atStartOfDay(SettlementCalculationEngine.KOREA_ZONE)
			.toOffsetDateTime()
			.withOffsetSameInstant(ZoneOffset.UTC);
		OffsetDateTime nextMonthStartUtc = businessDate.withDayOfMonth(1)
			.plusMonths(1)
			.atStartOfDay(SettlementCalculationEngine.KOREA_ZONE)
			.toOffsetDateTime()
			.withOffsetSameInstant(ZoneOffset.UTC);
		var newerRule = TENANT_SETTLEMENT_RULES.as("newer_rule");
		Field<String> royaltyType = DSL.jsonbGetAttributeAsText(
			DSL.jsonbGetAttribute(TENANT_SETTLEMENT_RULES.RULE_SPEC, "royaltyPolicy"),
			"type"
		);
		return dsl.fetchExists(
			dsl.selectOne()
				.from(TENANT_SETTLEMENT_RULES)
				.where(TENANT_SETTLEMENT_RULES.TENANT_ID.eq(tenantId))
				.and(royaltyType.eq("TIERED_PROGRESSIVE"))
				.and(TENANT_SETTLEMENT_RULES.EFFECTIVE_FROM.lt(nextMonthStartUtc))
				.andNotExists(
					dsl.selectOne()
						.from(newerRule)
						.where(newerRule.TENANT_ID.eq(tenantId))
						.and(newerRule.EFFECTIVE_FROM.le(monthStartUtc))
						.and(
							newerRule.EFFECTIVE_FROM.gt(TENANT_SETTLEMENT_RULES.EFFECTIVE_FROM)
								.or(
									newerRule.EFFECTIVE_FROM.eq(TENANT_SETTLEMENT_RULES.EFFECTIVE_FROM)
										.and(newerRule.VERSION.gt(TENANT_SETTLEMENT_RULES.VERSION))
								)
						)
				)
		);
	}

	public Optional<UUID> findStoreId(String storeCode) {
		return dsl.select(STORES.ID)
			.from(STORES)
			.where(STORES.STORE_CODE.eq(storeCode))
			.fetchOptional(STORES.ID);
	}

	public void lockStoreForNoKeyUpdate(UUID storeId) {
		// Hibernate 7 PostgreSQLDialect emits SELECT ... FOR NO KEY UPDATE for PESSIMISTIC_WRITE
		storeRepository.findForUpdateById(storeId); // ---- 1
	}

	public Optional<ExistingRawEvent> findExistingRawEvent(String platformCode, String externalEventId, LocalDate businessDate) {
		return dsl.select(RAW_DELIVERY_EVENTS.EVENT_TYPE, RAW_DELIVERY_EVENTS.PAYLOAD)
			.from(RAW_DELIVERY_EVENTS)
			.where(RAW_DELIVERY_EVENTS.PLATFORM_CODE.eq(platformCode))
			.and(RAW_DELIVERY_EVENTS.EXTERNAL_EVENT_ID.eq(externalEventId))
			.and(RAW_DELIVERY_EVENTS.BUSINESS_DATE.eq(businessDate))
			.limit(1)
			.fetchOptional(eventRecord -> new ExistingRawEvent(
				eventRecord.get(RAW_DELIVERY_EVENTS.EVENT_TYPE),
				eventRecord.get(RAW_DELIVERY_EVENTS.PAYLOAD) != null ? eventRecord.get(RAW_DELIVERY_EVENTS.PAYLOAD).data() : ""
			));
	}

	public Optional<ExistingRawEvent> findExistingRawEventById(UUID rawEventId, LocalDate businessDate) {
		return dsl.select(RAW_DELIVERY_EVENTS.EVENT_TYPE, RAW_DELIVERY_EVENTS.PAYLOAD)
			.from(RAW_DELIVERY_EVENTS)
			.where(RAW_DELIVERY_EVENTS.ID.eq(rawEventId))
			.and(RAW_DELIVERY_EVENTS.BUSINESS_DATE.eq(businessDate))
			.limit(1)
			.fetchOptional(eventRecord -> new ExistingRawEvent(
				eventRecord.get(RAW_DELIVERY_EVENTS.EVENT_TYPE),
				eventRecord.get(RAW_DELIVERY_EVENTS.PAYLOAD) != null ? eventRecord.get(RAW_DELIVERY_EVENTS.PAYLOAD).data() : ""
			));
	}

	public record ExistingRawEvent(String eventType, String payloadJson) {
	}

	public boolean insertRawEventIdempotently(
		UUID rawEventId,
		UUID tenantId,
		LocalDate businessDate,
		NormalizedDeliveryCommand deliveryCommand,
		String signatureHeader,
		String rawPayloadJson,
		OffsetDateTime receivedAt
	) {
		int inserted = dsl.insertInto(RAW_DELIVERY_EVENTS)
			.set(RAW_DELIVERY_EVENTS.ID, rawEventId)
			.set(RAW_DELIVERY_EVENTS.TENANT_ID, tenantId)
			.set(RAW_DELIVERY_EVENTS.BUSINESS_DATE, businessDate)
			.set(RAW_DELIVERY_EVENTS.PLATFORM_CODE, deliveryCommand.platformCode())
			.set(RAW_DELIVERY_EVENTS.EXTERNAL_EVENT_ID, deliveryCommand.externalEventId())
			.set(RAW_DELIVERY_EVENTS.EVENT_TYPE, deliveryCommand.eventType().name())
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

	/**
	 * Computes true Month-To-Date progressive royalty base strictly from orders belonging to the target month
	 * (gross - hqCoupon - storeCoupon [+ deliveryFee when !excludeDeliveryFee]), evaluating the full calendar
	 * month (for out-of-order late webhooks), excluding only orders cancelled within that same month (via
	 * order_cancellation_events so next-month cancels never retroactively alter prior-month MTD), and subtracting
	 * same-month partial refunds.
	 */
	public long findMonthToDateRoyaltySalesKrw(UUID storeId, LocalDate businessDate, boolean excludeDeliveryFee) {
		LocalDate monthStart = businessDate.withDayOfMonth(1);
		LocalDate monthEnd = businessDate.withDayOfMonth(businessDate.lengthOfMonth());
		Field<Long> orderRoyaltyBase = excludeDeliveryFee
			? NORMALIZED_ORDERS.GROSS_AMOUNT_KRW
				.minus(NORMALIZED_ORDERS.HQ_COUPON_KRW)
				.minus(NORMALIZED_ORDERS.STORE_COUPON_KRW)
			: NORMALIZED_ORDERS.GROSS_AMOUNT_KRW
				.plus(NORMALIZED_ORDERS.DELIVERY_FEE_KRW)
				.minus(NORMALIZED_ORDERS.HQ_COUPON_KRW)
				.minus(NORMALIZED_ORDERS.STORE_COUPON_KRW);
		Field<Long> clampedOrderBase = DSL.greatest(orderRoyaltyBase, DSL.inline(0L));

		var cancelledInTargetMonth = DSL.exists(
			DSL.selectOne()
				.from(ORDER_CANCELLATION_EVENTS)
				.where(ORDER_CANCELLATION_EVENTS.ORDER_ID.eq(NORMALIZED_ORDERS.ID))
				.and(ORDER_CANCELLATION_EVENTS.BUSINESS_DATE.le(monthEnd))
		);

		long activeOrderBase = dsl.select(DSL.coalesce(DSL.sum(clampedOrderBase), BigDecimal.ZERO))
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.STORE_ID.eq(storeId))
			.and(NORMALIZED_ORDERS.BUSINESS_DATE.between(monthStart, monthEnd))
			.and(DSL.not(cancelledInTargetMonth))
			.fetchSingle()
			.value1()
			.longValueExact();

		Field<Long> refundBase = excludeDeliveryFee
			? ORDER_REFUND_EVENTS.GOODS_REFUND_KRW
			: ORDER_REFUND_EVENTS.REFUND_AMOUNT_KRW;
		long partialRefundReduction = dsl.select(DSL.coalesce(DSL.sum(refundBase), BigDecimal.ZERO))
			.from(ORDER_REFUND_EVENTS)
			.join(NORMALIZED_ORDERS)
			.on(ORDER_REFUND_EVENTS.ORDER_ID.eq(NORMALIZED_ORDERS.ID))
			.where(ORDER_REFUND_EVENTS.STORE_ID.eq(storeId))
			.and(ORDER_REFUND_EVENTS.ORDER_BUSINESS_DATE.between(monthStart, monthEnd))
			.and(ORDER_REFUND_EVENTS.BUSINESS_DATE.le(monthEnd))
			.and(DSL.not(cancelledInTargetMonth))
			.fetchSingle()
			.value1()
			.longValueExact();

		return Math.max(0L, Math.subtractExact(activeOrderBase, partialRefundReduction));
	}

	public boolean insertNormalizedOrderIdempotently(NormalizedOrder order) {
		// PostgreSQL ON CONFLICT DO NOTHING avoids check-then-act TOCTOU races and transaction aborts (25P02)
		// when concurrent webhooks carry distinct external_event_id values for the same external_order_id.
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

	public Optional<NormalizedOrder> findOrderForUpdate(String platformCode, String externalOrderId) {
		return normalizedOrderJpaRepository
			.findForUpdateByPlatformCodeAndExternalOrderId(platformCode, externalOrderId) // ---- 3
			.map(entity -> NormalizedOrder.reconstitute(new NormalizedOrder.NormalizedOrderSnapshot(
				entity.getId(),
				entity.getTenantId(),
				entity.getStoreId(),
				entity.getRawEventId(),
				entity.getBusinessDate(),
				entity.getPlatformCode(),
				entity.getExternalOrderId(),
				OrderStatus.fromCode(entity.getOrderStatus()),
				entity.getOrderedAt(),
				new NormalizedOrder.OrderMoneyAmounts(
					MoneyKrw.of(entity.getGrossAmountKrw()),
					MoneyKrw.of(entity.getDeliveryFeeKrw()),
					MoneyKrw.of(entity.getPlatformCouponKrw()),
					MoneyKrw.of(entity.getHqCouponKrw()),
					MoneyKrw.of(entity.getStoreCouponKrw()),
					MoneyKrw.of(entity.getVatExemptKrw()),
					MoneyKrw.of(entity.getNetPaymentKrw())
				),
				OffsetDateTime.ofInstant(entity.getCreatedAt(), ZoneOffset.UTC),
				OffsetDateTime.ofInstant(entity.getUpdatedAt(), ZoneOffset.UTC)
			)));
	}

	public void saveOrderStatus(NormalizedOrder order) {
		normalizedOrderJpaRepository.findById(order.id()).ifPresent(entity -> {
			entity.applyOrderStatus(order.status().name(), order.updatedAt().toInstant());
			normalizedOrderJpaRepository.saveAndFlush(entity);
		});
	}

	public void recordOrderCancellationEvent(
		UUID tenantId,
		NormalizedOrder cancelledOrder,
		LocalDate effectiveReversalDate,
		String cancellationIdempotencyKey,
		OffsetDateTime postedAt
	) {
		OrderCancellationEventEntity cancellationEvent = new OrderCancellationEventEntity(
			UUID.randomUUID(),
			tenantId,
			cancelledOrder.id(),
			cancelledOrder.storeId(),
			effectiveReversalDate,
			cancelledOrder.businessDate(),
			Math.max(0L, cancelledOrder.netPayment().amountKrw()),
			cancellationIdempotencyKey,
			postedAt.toInstant()
		);
		orderCancellationEventJpaRepository.saveAndFlush(cancellationEvent);
	}

	public void applyDailySettlementDelta(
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
//   설명: 취소 웹훅 처리 시 NormalizedOrderJpaRepository PESSIMISTIC_WRITE 잠금을 걸어 동시 중복 취소 요청이 역분개를 두 번 생성하는 경합을 막는다.
//   관련: NormalizedOrder.java, M3EndToEndPipelineIntegrationTest.java
//   개념: 비관적 행 잠금(Pessimistic Row Lock), 불변 역분개(Immutable Reversal)
