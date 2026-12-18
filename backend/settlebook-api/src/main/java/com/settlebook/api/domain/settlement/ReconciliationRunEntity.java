// ---
// title: settlebook-api/domain/settlement/ReconciliationRunEntity
// description: '배달 플랫폼·복식부기 원장·외부 회계 전표 3자 대사 실행 결과 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] 일별 3자 대사(배달 플랫폼 집계 대 원장 대 외부 회계 전표)의 일치·불일치 판정과 차액·상세
//   진단 정보를 불변 감사 이력으로 보존하는 스키마 계약을 도메인 계층에 정의해야 한다.
// [동작] reconciliation_runs 테이블에 매핑되며 모든 컬럼이 updatable = false다. 상태(MATCHED 또는
//   MISMATCHED), 3자 합계 금액과 차액(원화 정수 long / BIGINT), 세부 원인 JSONB(details), 실행 시각을
//   매핑하며 데이터베이스 계층에 강제 행 수준 보안이 적용된다.
// [확인] SettlebookApiApplicationTests 및 통합 테스트 기동 시 Hibernate 7 ddl-auto=validate로 스키마
//   정합성이 검증되며 ArchitectureBoundaryTest를 통과함. (실제 3자 대사 실행·불일치 감지·전송 후 0원
//   일치 판정은 jOOQ 경로로 M4ReconciliationAndQueryOptimizationTest에서 검증되며, 이 JPA 엔티티 자체는
//   런타임에 인스턴스화되지 않음.)
// [한계] 공개 생성자와 대사 결과 필드 getter가 없는 스키마 매핑 전용 클래스이며, 실제 대사 결과 저장과
//   이력 조회는 ReconciliationService가 jOOQ로 수행한다.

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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "reconciliation_runs")
public class ReconciliationRunEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "status", nullable = false, length = 32, updatable = false)
	private String status;

	@Column(name = "platform_total_krw", nullable = false, updatable = false)
	private long platformTotalKrw;

	@Column(name = "ledger_total_krw", nullable = false, updatable = false)
	private long ledgerTotalKrw;

	@Column(name = "erp_voucher_total_krw", nullable = false, updatable = false)
	private long erpVoucherTotalKrw;

	@Column(name = "discrepancy_krw", nullable = false, updatable = false)
	private long discrepancyKrw;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "details", nullable = false, columnDefinition = "jsonb", updatable = false)
	private String details;

	@Column(name = "executed_at", nullable = false, updatable = false)
	private Instant executedAt;
}
