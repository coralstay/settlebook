// ---
// title: settlebook-api/ingestion/domain/NormalizedOrder
// description: '정규화 배달 주문의 순결제액 산출과 취소 상태 전이를 스스로 캡슐화하는 풍부한 도메인 모델'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 주문 생성 시 순결제액 계산과 주문 취소 시 중복 취소 방어·상태 전이 규칙을 값 객체 기반 팩터리로
//   캡슐화해 18개 위치 인자 나열 오류와 절차적 SQL 결합을 제거한다.
// [동작] createCompleted(OrderCreationContext, NormalizedDeliveryCommand, SettlementCalculationResult)로 순결제액을 계산하고,
//   reconstitute(NormalizedOrderSnapshot)로 복원하며 isAlreadyCancelled()·cancel()로 상태 전이를 강제한다.
// [확인] DomainModelInvariantTest, SettlementPropertyBasedTest, M3EndToEndPipelineIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 부분 취소(PARTIALLY_CANCELLED) 비율 안분 상태 전이는 order 패키지의 OrderPartialRefundService가 담당한다.

package com.settlebook.api.ingestion.domain;

import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Rich Domain Model encapsulating canonical delivery order creation, net payment, and cancellation transitions.
 */
@Getter
@Accessors(fluent = true)
public final class NormalizedOrder {

	private final UUID id;
	private final UUID tenantId;
	private final UUID storeId;
	private final UUID rawEventId;
	private final LocalDate businessDate;
	private final String platformCode;
	private final String externalOrderId;
	private final Instant orderedAt;
	private final MoneyKrw grossAmount;
	private final MoneyKrw deliveryFee;
	private final MoneyKrw platformCoupon;
	private final MoneyKrw hqCoupon;
	private final MoneyKrw storeCoupon;
	private final MoneyKrw vatExempt;
	private final MoneyKrw netPayment;
	private final OffsetDateTime createdAt;

	private OrderStatus status;
	private OffsetDateTime updatedAt;

	private NormalizedOrder(NormalizedOrderSnapshot snapshot) {
		Objects.requireNonNull(snapshot, "snapshot must not be null");
		OrderMoneyAmounts amounts = Objects.requireNonNull(snapshot.amounts(), "amounts must not be null");
		this.id = Objects.requireNonNull(snapshot.id(), "id must not be null");
		this.tenantId = Objects.requireNonNull(snapshot.tenantId(), "tenantId must not be null");
		this.storeId = Objects.requireNonNull(snapshot.storeId(), "storeId must not be null");
		this.rawEventId = Objects.requireNonNull(snapshot.rawEventId(), "rawEventId must not be null");
		this.businessDate = Objects.requireNonNull(snapshot.businessDate(), "businessDate must not be null");
		this.platformCode = Objects.requireNonNull(snapshot.platformCode(), "platformCode must not be null");
		this.externalOrderId = Objects.requireNonNull(snapshot.externalOrderId(), "externalOrderId must not be null");
		this.status = Objects.requireNonNull(snapshot.status(), "status must not be null");
		this.orderedAt = Objects.requireNonNull(snapshot.orderedAt(), "orderedAt must not be null");
		this.grossAmount = Objects.requireNonNull(amounts.grossAmount(), "grossAmount must not be null");
		this.deliveryFee = Objects.requireNonNull(amounts.deliveryFee(), "deliveryFee must not be null");
		this.platformCoupon = Objects.requireNonNull(amounts.platformCoupon(), "platformCoupon must not be null");
		this.hqCoupon = Objects.requireNonNull(amounts.hqCoupon(), "hqCoupon must not be null");
		this.storeCoupon = Objects.requireNonNull(amounts.storeCoupon(), "storeCoupon must not be null");
		this.vatExempt = Objects.requireNonNull(amounts.vatExempt(), "vatExempt must not be null");
		this.netPayment = Objects.requireNonNull(amounts.netPayment(), "netPayment must not be null");
		this.createdAt = Objects.requireNonNull(snapshot.createdAt(), "createdAt must not be null");
		this.updatedAt = Objects.requireNonNull(snapshot.updatedAt(), "updatedAt must not be null");
	}

	public static NormalizedOrder createCompleted(
		OrderCreationContext creationContext,
		NormalizedDeliveryCommand cmd,
		SettlementCalculationResult calc
	) {
		Objects.requireNonNull(creationContext, "creationContext must not be null");
		MoneyKrw gross = MoneyKrw.nonNegative(cmd.grossAmountKrw(), "grossAmountKrw");
		MoneyKrw delivery = MoneyKrw.nonNegative(cmd.deliveryFeeKrw(), "deliveryFeeKrw");
		MoneyKrw platformCoupon = MoneyKrw.nonNegative(calc.platformCouponKrw(), "platformCouponKrw");
		MoneyKrw hqCoupon = MoneyKrw.nonNegative(calc.hqCouponKrw(), "hqCouponKrw");
		MoneyKrw storeCoupon = MoneyKrw.nonNegative(calc.storeCouponKrw(), "storeCouponKrw");
		MoneyKrw vatExempt = MoneyKrw.nonNegative(cmd.vatExemptKrw(), "vatExemptKrw");
		MoneyKrw netPayment = gross.plus(delivery).minus(hqCoupon).minus(storeCoupon);
		OrderMoneyAmounts amounts = new OrderMoneyAmounts(
			gross, delivery, platformCoupon, hqCoupon, storeCoupon, vatExempt, netPayment
		);
		return new NormalizedOrder(new NormalizedOrderSnapshot(
			creationContext.id(),
			creationContext.tenantId(),
			creationContext.storeId(),
			creationContext.rawEventId(),
			creationContext.businessDate(),
			cmd.platformCode(),
			cmd.externalOrderId(),
			OrderStatus.COMPLETED,
			cmd.orderedAt(),
			amounts,
			creationContext.createdAt(),
			creationContext.createdAt()
		));
	}

	public static NormalizedOrder reconstitute(NormalizedOrderSnapshot snapshot) {
		return new NormalizedOrder(snapshot);
	}

	public boolean isAlreadyCancelled() {
		return status.isCancelled();
	}

	public void cancel(OffsetDateTime cancelledAt) {
		Objects.requireNonNull(cancelledAt, "cancelledAt must not be null");
		if (this.status.isCancelled()) {
			throw new IllegalStateException("Order is already cancelled: " + id);
		}
		this.status = OrderStatus.CANCELLED;
		this.updatedAt = cancelledAt;
	}

	public record OrderCreationContext(
		UUID id,
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		OffsetDateTime createdAt
	) {
	}

	public record OrderMoneyAmounts(
		MoneyKrw grossAmount,
		MoneyKrw deliveryFee,
		MoneyKrw platformCoupon,
		MoneyKrw hqCoupon,
		MoneyKrw storeCoupon,
		MoneyKrw vatExempt,
		MoneyKrw netPayment
	) {
	}

	public record NormalizedOrderSnapshot(
		UUID id,
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		String platformCode,
		String externalOrderId,
		OrderStatus status,
		Instant orderedAt,
		OrderMoneyAmounts amounts,
		OffsetDateTime createdAt,
		OffsetDateTime updatedAt
	) {
	}
}
