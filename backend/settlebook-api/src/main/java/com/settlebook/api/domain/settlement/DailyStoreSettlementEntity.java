// ---
// title: settlebook-api/domain/settlement/DailyStoreSettlementEntity
// description: '매장·영업일·플랫폼별 정산 합계를 구체화해 저장하는 일일 정산 집계 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] 매장·영업일·배달 플랫폼 단위 정산 리포트를 매번 전체 주문·분개 테이블 스캔 없이 빠르게 조회할
//   수 있도록 구체화된 일일 정산 집계 스키마를 도메인 계층에 명시해야 한다.
// [동작] daily_store_settlements 테이블에 매핑되며 (tenant_id, store_id, business_date, platform_code)
//   기준의 주문·취소 건수와 원화 정수(long / BIGINT) 매출·수수료·로열티·배달비·쿠폰·부가세·순정산액
//   컬럼을 선언한다. 데이터베이스에는 강제 행 수준 보안과 복합 유일 제약이 적용된다.
// [확인] SettlebookApiApplicationTests 및 통합 테스트 기동 시 Hibernate 7 ddl-auto=validate로 스키마
//   정합성이 검증되며, ArchitectureBoundaryTest로 부동소수점 필드 금지 및 도메인 경계가 확인됨. (실제
//   업서트와 취소 상계 0원 검증·일일 정산 조회는 jOOQ 경로로 M3EndToEndPipelineIntegrationTest와
//   M4ReconciliationAndQueryOptimizationTest에서 검증되며, 이 JPA 엔티티 자체는 인스턴스화되지 않음.)
// [한계] 공개 생성자와 금액 컬럼 getter가 없는 스키마 검증 전용 매핑 클래스이며, 실제 누적 업서트와
//   리포트 조회는 DeliveryEventIngestionService와 SettlementReportService가 jOOQ로 수행한다.

package com.settlebook.api.domain.settlement;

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
public class DailyStoreSettlementEntity {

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
