// ---
// title: settlebook-api/domain/order/NormalizedOrderEntity
// description: '배달 플랫폼별 원본 이벤트를 단일 표준 주문 모델로 정규화한 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 배달 플랫폼마다 상이한 주문 페이로드 구조를 공통 정산 모델로 통합해 저장하고,
//   (tenant_id, platform_code, external_order_id) 유일 제약으로 중복 주문을 방지하며 원본 이벤트와의
//   추적 연결을 유지해야 한다.
// [동작] normalized_orders 테이블에 매핑되며 모든 금액 컬럼(총주문액·배달비·플랫폼/본사/매장 쿠폰·
//   면세액·실결제액)을 원화 정수(long / BIGINT)로 표현한다. 식별·원본 이벤트 참조·영업일·주문시각은
//   불변(updatable = false)이고 orderStatus와 금액·updatedAt은 취소·조정 갱신을 허용한다. 데이터베이스
//   계층에는 강제 행 수준 보안과 raw_delivery_events 복합 외래 키가 적용된다.
// [확인] SettlebookApiApplicationTests 및 통합 테스트 기동 시 Hibernate 7 ddl-auto=validate로 스키마
//   매핑이 검증되며, ArchitectureBoundaryTest로 부동소수점 필드 금지 및 도메인 계층 격리가 확인됨.
//   (실제 normalized_orders 테이블 쓰기·조회는 jOOQ로 M3EndToEndPipelineIntegrationTest·
//   M3HardeningAndEdgeCaseTest·M4ReconciliationAndQueryOptimizationTest에서 검증되며, 이 JPA 엔티티의
//   직접 영속화 경로는 실행되지 않음.)
// [한계] 전용 Spring Data JPA 저장소와 상태 전이 메서드가 없어 운영 수집·대사 경로에서는 jOOQ 생성
//   테이블로 직접 접근하며, 이 클래스는 스키마 정합성 검증과 도메인 컬럼 계약 유지 역할에 머문다.

package com.settlebook.api.domain.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "normalized_orders")
public class NormalizedOrderEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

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

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected NormalizedOrderEntity() {
	}

	public NormalizedOrderEntity(
		UUID id,
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		String platformCode,
		String externalOrderId,
		String orderStatus,
		Instant orderedAt,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long platformCouponKrw,
		long hqCouponKrw,
		long storeCouponKrw,
		long vatExemptKrw,
		long netPaymentKrw,
		Instant createdAt,
		Instant updatedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.storeId = storeId;
		this.rawEventId = rawEventId;
		this.businessDate = businessDate;
		this.platformCode = platformCode;
		this.externalOrderId = externalOrderId;
		this.orderStatus = orderStatus;
		this.orderedAt = orderedAt;
		this.grossAmountKrw = grossAmountKrw;
		this.deliveryFeeKrw = deliveryFeeKrw;
		this.platformCouponKrw = platformCouponKrw;
		this.hqCouponKrw = hqCouponKrw;
		this.storeCouponKrw = storeCouponKrw;
		this.vatExemptKrw = vatExemptKrw;
		this.netPaymentKrw = netPaymentKrw;
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public LocalDate getBusinessDate() {
		return businessDate;
	}

	public long getNetPaymentKrw() {
		return netPaymentKrw;
	}
}
