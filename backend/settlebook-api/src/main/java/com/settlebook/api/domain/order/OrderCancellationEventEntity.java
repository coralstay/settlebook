// ---
// title: settlebook-api/domain/order/OrderCancellationEventEntity
// description: '원장(ledger_entries)과 독립된 주문부 전액 취소 불변 감사 이력(order_cancellation_events) JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] 1계층·2계층 대사가 전액 취소(REVERSAL)를 ledger_entries에서 자기참조하던 결함과 교차월 취소가
//   전월 누진 로열티 모수를 소급 오염시키던 결함을 주문부 독립 불변 이벤트로 해결해야 한다.
// [동작] V20 order_cancellation_events 불변 RLS 테이블에 매핑되며 취소 영업일>=원주문 영업일, 비음수 취소 순결제액,
//   비공백 멱등 키 불변식을 생성 시점에 검증한다.
// [확인] SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest(43규칙)로 검증한다.
// [한계] 행 수준 보안 테이블이므로 반드시 TenantTransactionExecutor 트랜잭션 경계 안에서 영속화해야 한다.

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
@Table(name = "order_cancellation_events")
public class OrderCancellationEventEntity extends AssignedIdEntity<UUID> {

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

	@Column(name = "cancelled_net_payment_krw", nullable = false, updatable = false)
	private long cancelledNetPaymentKrw;

	@Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
	private String idempotencyKey;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public OrderCancellationEventEntity(
		UUID id,
		UUID tenantId,
		UUID orderId,
		UUID storeId,
		LocalDate businessDate,
		LocalDate orderBusinessDate,
		long cancelledNetPaymentKrw,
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
			throw new IllegalArgumentException("Cancellation businessDate cannot precede orderBusinessDate");
		}
		if (cancelledNetPaymentKrw < 0L) {
			throw new IllegalArgumentException("cancelledNetPaymentKrw must be non-negative");
		}
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new IllegalArgumentException("idempotencyKey must not be blank");
		}
		this.cancelledNetPaymentKrw = cancelledNetPaymentKrw;
		this.idempotencyKey = idempotencyKey.trim();
		this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
	}
}
