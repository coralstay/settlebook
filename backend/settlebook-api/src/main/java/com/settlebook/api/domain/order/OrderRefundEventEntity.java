// ---
// title: settlebook-api/domain/order/OrderRefundEventEntity
// description: '원장(ledger_entries)과 독립된 주문부 부분 환불 불변 감사 이력(order_refund_events) JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 1계층 3자 대사와 2계층 외부 정본 대사가 부분 환불 금액을 원장 테이블 자체에서 다시 읽어 자기참조하는 결함(M1·C2)을
//   제거하고, 교차월 부분 환불이 다음 달 누진 로열티 모수를 오염시키지 않도록(H1) 원 주문 영업일과 환불 영업일을 함께 보존해야 한다.
// [동작] V12 order_refund_events 불변 RLS 테이블에 매핑되며 생성 시점 불변식(양수 환불액·상품+배달비 합 일치·환불일>=원주문일)을 검증한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest, SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 행 수준 보안 테이블이므로 반드시 TenantTransactionExecutor 트랜잭션 경계 내부에서 영속화해야 한다.

package com.settlebook.api.domain.order;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Immutable
@Entity
@Table(name = "order_refund_events")
public class OrderRefundEventEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "order_id", nullable = false, updatable = false)
	private UUID orderId;

	@Column(name = "store_id", nullable = false, updatable = false)
	private UUID storeId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "order_business_date", nullable = false, updatable = false)
	private LocalDate orderBusinessDate;

	@Column(name = "refund_amount_krw", nullable = false, updatable = false)
	private long refundAmountKrw;

	@Column(name = "goods_refund_krw", nullable = false, updatable = false)
	private long goodsRefundKrw;

	@Column(name = "delivery_fee_refund_krw", nullable = false, updatable = false)
	private long deliveryFeeRefundKrw;

	@Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
	private String idempotencyKey;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public OrderRefundEventEntity(
		UUID id,
		UUID tenantId,
		UUID orderId,
		UUID storeId,
		LocalDate businessDate,
		LocalDate orderBusinessDate,
		long refundAmountKrw,
		long goodsRefundKrw,
		long deliveryFeeRefundKrw,
		String idempotencyKey,
		Instant createdAt
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.orderId = Objects.requireNonNull(orderId, "orderId must not be null");
		this.storeId = Objects.requireNonNull(storeId, "storeId must not be null");
		this.businessDate = Objects.requireNonNull(businessDate, "businessDate must not be null");
		this.orderBusinessDate = Objects.requireNonNull(orderBusinessDate, "orderBusinessDate must not be null");
		if (businessDate.isBefore(orderBusinessDate)) {
			throw new IllegalArgumentException("Refund businessDate cannot precede orderBusinessDate");
		}
		validateRefundSplit(refundAmountKrw, goodsRefundKrw, deliveryFeeRefundKrw);
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new IllegalArgumentException("idempotencyKey must not be blank");
		}
		this.refundAmountKrw = refundAmountKrw;
		this.goodsRefundKrw = goodsRefundKrw;
		this.deliveryFeeRefundKrw = deliveryFeeRefundKrw;
		this.idempotencyKey = idempotencyKey.trim();
		this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
	}

	private static void validateRefundSplit(long refundAmountKrw, long goodsRefundKrw, long deliveryFeeRefundKrw) {
		boolean invalidAmounts = refundAmountKrw <= 0L || goodsRefundKrw < 0L || deliveryFeeRefundKrw < 0L;
		if (invalidAmounts || Math.addExact(goodsRefundKrw, deliveryFeeRefundKrw) != refundAmountKrw) {
			throw new IllegalArgumentException("Invalid refund split: goods + delivery must equal positive refundAmountKrw");
		}
	}
}
