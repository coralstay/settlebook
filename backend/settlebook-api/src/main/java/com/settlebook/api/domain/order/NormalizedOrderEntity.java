// ---
// title: settlebook-api/domain/order/NormalizedOrderEntity
// description: '배달 플랫폼별 정규화 주문의 취소 비관적 잠금·상태 전이를 JPA로 관리하는 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 취소 웹훅 처리 시 단건 주문의 배타 잠금과 상태 전이(COMPLETED -> CANCELLED)를
//   순수 DDD NormalizedOrder 도메인 규칙과 Spring Data JPA 영속성 컨텍스트로 일관 관리해야 한다.
// [동작] normalized_orders 테이블에 매핑되며 모든 금액 컬럼을 원화 정수(long / BIGINT)로 표현하고,
//   applyOrderStatus() 상태 반영 메서드를 제공한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 동시 중복 주문 멱등 삽입(ON CONFLICT DO NOTHING)과 3자 대사용 일별 주문 합계 집계는 jOOQ 경로가 담당한다.

package com.settlebook.api.domain.order;

import com.settlebook.api.domain.AssignedIdEntity;
import com.settlebook.api.kernel.OrderStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "normalized_orders")
public class NormalizedOrderEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "store_id", nullable = false, updatable = false)
	private UUID storeId;

	@Column(name = "raw_event_id", nullable = false, updatable = false)
	private UUID rawEventId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "platform_code", nullable = false, length = 32, updatable = false)
	private String platformCode;

	@Column(name = "external_order_id", nullable = false, length = 128, updatable = false)
	private String externalOrderId;

	@Column(name = "order_status", nullable = false, length = 32)
	private String orderStatus;

	@Column(name = "ordered_at", nullable = false, updatable = false)
	private Instant orderedAt;

	@Column(name = "gross_amount_krw", nullable = false)
	private long grossAmountKrw;

	@Column(name = "delivery_fee_krw", nullable = false)
	private long deliveryFeeKrw;

	@Column(name = "platform_coupon_krw", nullable = false)
	private long platformCouponKrw;

	@Column(name = "hq_coupon_krw", nullable = false)
	private long hqCouponKrw;

	@Column(name = "store_coupon_krw", nullable = false)
	private long storeCouponKrw;

	@Column(name = "vat_exempt_krw", nullable = false)
	private long vatExemptKrw;

	@Column(name = "net_payment_krw", nullable = false)
	private long netPaymentKrw;

	@Column(name = "refunded_amount_krw", nullable = false)
	private long refundedAmountKrw;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public void applyOrderStatus(String orderStatus, Instant updatedAt) {
		OrderStatus next = OrderStatus.fromCode(orderStatus);
		if (this.orderStatus != null && OrderStatus.fromCode(this.orderStatus) == OrderStatus.CANCELLED
			&& next != OrderStatus.CANCELLED) {
			throw new IllegalStateException("Cannot transition a CANCELLED order to " + next);
		}
		this.orderStatus = next.name();
		this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
	}

	public void applyPartialRefund(long refundAmountKrw, OrderStatus nextStatus, Instant updatedAt) {
		if (refundAmountKrw <= 0L) {
			throw new IllegalArgumentException("refundAmountKrw must be positive");
		}
		Objects.requireNonNull(nextStatus, "nextStatus must not be null");
		if (nextStatus != OrderStatus.PARTIALLY_CANCELLED && nextStatus != OrderStatus.CANCELLED) {
			throw new IllegalArgumentException("Partial refund target status must be PARTIALLY_CANCELLED or CANCELLED");
		}
		long nextRefunded = Math.addExact(this.refundedAmountKrw, refundAmountKrw);
		if (nextRefunded > this.netPaymentKrw) {
			throw new IllegalStateException("Cumulative refunded amount exceeds order netPaymentKrw");
		}
		this.refundedAmountKrw = nextRefunded;
		this.orderStatus = nextStatus.name();
		this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
	}
}
