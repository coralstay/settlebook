// ---
// title: settlebook-api/domain/settlement/ReconciliationRunEntity
// description: '3자 대사 실행 감사 스냅샷(ReconciliationSnapshot)을 Spring Data JPA로 불변 저장하는 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-19'
// ---
// [왜] jOOQ로 집계하고 순수 DDD ReconciliationSnapshot이 판정한 일별 3자 대사(배달 플랫폼 vs 원장 vs 외부 회계 전표)
//   결과를 Spring Data JPA 단건 트랜잭션 경계로 불변 감사 이력에 영속화해야 한다.
// [동작] reconciliation_runs 테이블에 매핑되며 모든 컬럼이 updatable = false이고,
//   Persistable<UUID>를 구현해 단건 감사 스냅샷 삽입 시 SELECT 없는 직접 INSERT를 수행한다.
// [확인] M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 3자 대사 다중 테이블 합계 집계와 기간별 이력 조회(findRuns)는 jOOQ 읽기 경로(ReconciliationRepository)가 담당한다.

package com.settlebook.api.domain.settlement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "reconciliation_runs")
public class ReconciliationRunEntity implements Persistable<UUID> {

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
	@Transient
	private boolean isNew = true;

	public ReconciliationRunEntity(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		String status,
		long platformTotalKrw,
		long ledgerTotalKrw,
		long erpVoucherTotalKrw,
		long discrepancyKrw,
		String details,
		Instant executedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.businessDate = businessDate;
		this.status = status;
		this.platformTotalKrw = platformTotalKrw;
		this.ledgerTotalKrw = ledgerTotalKrw;
		this.erpVoucherTotalKrw = erpVoucherTotalKrw;
		this.discrepancyKrw = discrepancyKrw;
		this.details = details;
		this.executedAt = executedAt;
		this.isNew = true;
	}

	@Override
	public boolean isNew() {
		return isNew;
	}

	@PostLoad
	@PostPersist
	void markNotNew() {
		this.isNew = false;
	}
}
