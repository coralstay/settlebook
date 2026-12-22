// ---
// title: settlebook-api/domain/settlement/DailyStoreSettlementEntity
// description: '매장·영업일·플랫폼별 정산 합계를 구체화해 저장하는 일일 정산 집계 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 매장·영업일·배달 플랫폼 단위 CQRS 읽기 전용 정산 집계 모델의 스키마 계약을 Hibernate ddl-auto=validate로
//   검증하고 부동소수점 금지 규칙(ArchUnit)을 유지해야 한다.
// [동작] daily_store_settlements 테이블에 매핑되며 모든 금액 컬럼을 원화 정수(long / BIGINT)로 선언한다.
// [확인] Hibernate 7 ddl-auto=validate, M3EndToEndPipelineIntegrationTest, M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 의도적 CQRS 읽기 투영 테이블이므로 원자적 증감 업서트(ON CONFLICT DO UPDATE)와 대량 집계 리포트 조회는 jOOQ가 담당한다.

package com.settlebook.api.domain.settlement;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "daily_store_settlements")
public class DailyStoreSettlementEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "store_id", nullable = false, updatable = false)
	private UUID storeId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "platform_code", nullable = false, length = 32, updatable = false)
	private String platformCode;

	@Column(name = "order_count", nullable = false)
	private int orderCount;

	@Column(name = "cancelled_count", nullable = false)
	private int cancelledCount;

	@Column(name = "gross_sales_krw", nullable = false)
	private long grossSalesKrw;

	@Column(name = "platform_fee_krw", nullable = false)
	private long platformFeeKrw;

	@Column(name = "royalty_fee_krw", nullable = false)
	private long royaltyFeeKrw;

	@Column(name = "delivery_fee_krw", nullable = false)
	private long deliveryFeeKrw;

	@Column(name = "coupon_hq_krw", nullable = false)
	private long couponHqKrw;

	@Column(name = "coupon_store_krw", nullable = false)
	private long couponStoreKrw;

	@Column(name = "vat_amount_krw", nullable = false)
	private long vatAmountKrw;

	@Column(name = "net_settlement_krw", nullable = false)
	private long netSettlementKrw;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
