// ---
// title: settlebook-api/ingestion/NormalizedOrder
// description: '정규화 배달 주문의 순결제액 산출과 취소 상태 전이를 스스로 캡슐화하는 풍부한 도메인 모델'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 주문 생성 시 순결제액 계산과 주문 취소 시 중복 취소 방어·상태 전이 규칙이 수집 서비스의 절차적 SQL에 흩어져 있었다.
// [동작] createCompleted() 팩터리로 순결제액(총매출+배달비-본사/가맹점쿠폰)을 계산하고, isAlreadyCancelled()와 cancel()로 상태 전이를 강제한다.
// [확인] DomainModelInvariantTest, M3EndToEndPipelineIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 부분 취소(PARTIALLY_CANCELLED) 비율 안분 상태 전이는 범위 밖이며 전액 취소 역분개 모델을 따른다.

package com.settlebook.api.ingestion;

import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Rich Domain Model encapsulating canonical delivery order creation, net payment, and cancellation transitions.
 */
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

	private NormalizedOrder(
		UUID id,
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		String platformCode,
		String externalOrderId,
		OrderStatus status,
		Instant orderedAt,
		MoneyKrw grossAmount,
		MoneyKrw deliveryFee,
		MoneyKrw platformCoupon,
		MoneyKrw hqCoupon,
		MoneyKrw storeCoupon,
		MoneyKrw vatExempt,
		MoneyKrw netPayment,
		OffsetDateTime createdAt,
		OffsetDateTime updatedAt
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.storeId = Objects.requireNonNull(storeId, "storeId must not be null");
		this.rawEventId = Objects.requireNonNull(rawEventId, "rawEventId must not be null");
		this.businessDate = Objects.requireNonNull(businessDate, "businessDate must not be null");
		this.platformCode = Objects.requireNonNull(platformCode, "platformCode must not be null");
		this.externalOrderId = Objects.requireNonNull(externalOrderId, "externalOrderId must not be null");
		this.status = Objects.requireNonNull(status, "status must not be null");
		this.orderedAt = Objects.requireNonNull(orderedAt, "orderedAt must not be null");
		this.grossAmount = Objects.requireNonNull(grossAmount, "grossAmount must not be null");
		this.deliveryFee = Objects.requireNonNull(deliveryFee, "deliveryFee must not be null");
		this.platformCoupon = Objects.requireNonNull(platformCoupon, "platformCoupon must not be null");
		this.hqCoupon = Objects.requireNonNull(hqCoupon, "hqCoupon must not be null");
		this.storeCoupon = Objects.requireNonNull(storeCoupon, "storeCoupon must not be null");
		this.vatExempt = Objects.requireNonNull(vatExempt, "vatExempt must not be null");
		this.netPayment = Objects.requireNonNull(netPayment, "netPayment must not be null");
		this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
		this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
	}

	public static NormalizedOrder createCompleted(
		UUID id,
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		NormalizedDeliveryCommand cmd,
		SettlementCalculationResult calc,
		OffsetDateTime now
	) {
		MoneyKrw gross = MoneyKrw.nonNegative(cmd.grossAmountKrw(), "grossAmountKrw");
		MoneyKrw delivery = MoneyKrw.nonNegative(cmd.deliveryFeeKrw(), "deliveryFeeKrw");
		MoneyKrw platformCoupon = MoneyKrw.nonNegative(calc.platformCouponKrw(), "platformCouponKrw");
		MoneyKrw hqCoupon = MoneyKrw.nonNegative(calc.hqCouponKrw(), "hqCouponKrw");
		MoneyKrw storeCoupon = MoneyKrw.nonNegative(calc.storeCouponKrw(), "storeCouponKrw");
		MoneyKrw vatExempt = MoneyKrw.nonNegative(cmd.vatExemptKrw(), "vatExemptKrw");
		MoneyKrw netPayment = gross.plus(delivery).minus(hqCoupon).minus(storeCoupon);

		return new NormalizedOrder(
			id, tenantId, storeId, rawEventId, businessDate,
			cmd.platformCode(), cmd.externalOrderId(), OrderStatus.COMPLETED,
			cmd.orderedAt(), gross, delivery, platformCoupon, hqCoupon, storeCoupon,
			vatExempt, netPayment, now, now
		);
	}

	public static NormalizedOrder reconstitute(
		UUID id,
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		String platformCode,
		String externalOrderId,
		OrderStatus status,
		Instant orderedAt,
		MoneyKrw grossAmount,
		MoneyKrw deliveryFee,
		MoneyKrw platformCoupon,
		MoneyKrw hqCoupon,
		MoneyKrw storeCoupon,
		MoneyKrw vatExempt,
		MoneyKrw netPayment,
		OffsetDateTime createdAt,
		OffsetDateTime updatedAt
	) {
		return new NormalizedOrder(
			id, tenantId, storeId, rawEventId, businessDate, platformCode, externalOrderId,
			status, orderedAt, grossAmount, deliveryFee, platformCoupon, hqCoupon, storeCoupon,
			vatExempt, netPayment, createdAt, updatedAt
		);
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

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public UUID storeId() {
		return storeId;
	}

	public UUID rawEventId() {
		return rawEventId;
	}

	public LocalDate businessDate() {
		return businessDate;
	}

	public String platformCode() {
		return platformCode;
	}

	public String externalOrderId() {
		return externalOrderId;
	}

	public OrderStatus status() {
		return status;
	}

	public Instant orderedAt() {
		return orderedAt;
	}

	public MoneyKrw grossAmount() {
		return grossAmount;
	}

	public MoneyKrw deliveryFee() {
		return deliveryFee;
	}

	public MoneyKrw platformCoupon() {
		return platformCoupon;
	}

	public MoneyKrw hqCoupon() {
		return hqCoupon;
	}

	public MoneyKrw storeCoupon() {
		return storeCoupon;
	}

	public MoneyKrw vatExempt() {
		return vatExempt;
	}

	public MoneyKrw netPayment() {
		return netPayment;
	}

	public OffsetDateTime createdAt() {
		return createdAt;
	}

	public OffsetDateTime updatedAt() {
		return updatedAt;
	}
}
