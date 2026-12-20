// ---
// title: settlebook-api/domain/settlement/ExternalReconciliationDiffEntity
// description: '2계층 외부 정본 대사 실행 결과와 6종 키 단위 차집합을 불변 영속화하는 Spring Data JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] POST /api/v1/reconciliations/verify-external 실행 결과가 응답 후 유실되지 않고 누락 주문·고아 전표·단가 차이 이력을
//   영업일별 불변 감사 원장으로 조회·검토할 수 있어야 한다.
// [동작] external_reconciliation_diffs 테이블에 매핑되며 모든 컬럼이 updatable = false이고 JSONB로 원인 코드와 6종 차집합 목록을 보존한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 차집합 목록이 매우 큰 경우 저장 전 호출 측에서 상한을 두어 단일 JSONB 행 비대화를 방지한다.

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
@Table(name = "external_reconciliation_diffs")
public class ExternalReconciliationDiffEntity implements Persistable<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "status", nullable = false, length = 32, updatable = false)
	private String status;

	@Column(name = "alertable", nullable = false, updatable = false)
	private boolean alertable;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "reason_codes", nullable = false, columnDefinition = "jsonb", updatable = false)
	private String reasonCodesJson;

	@Column(name = "internal_run_id", nullable = false, updatable = false)
	private UUID internalRunId;

	@Column(name = "external_platform_order_count", nullable = false, updatable = false)
	private int externalPlatformOrderCount;

	@Column(name = "internal_order_count", nullable = false, updatable = false)
	private int internalOrderCount;

	@Column(name = "external_erp_voucher_count", nullable = false, updatable = false)
	private int externalErpVoucherCount;

	@Column(name = "internal_sent_voucher_count", nullable = false, updatable = false)
	private int internalSentVoucherCount;

	@Column(name = "missing_in_settlebook_count", nullable = false, updatable = false)
	private int missingInSettlebookCount;

	@Column(name = "extra_in_settlebook_count", nullable = false, updatable = false)
	private int extraInSettlebookCount;

	@Column(name = "platform_amount_drift_count", nullable = false, updatable = false)
	private int platformAmountDriftCount;

	@Column(name = "missing_in_erp_count", nullable = false, updatable = false)
	private int missingInErpCount;

	@Column(name = "orphan_in_erp_count", nullable = false, updatable = false)
	private int orphanInErpCount;

	@Column(name = "erp_amount_drift_count", nullable = false, updatable = false)
	private int erpAmountDriftCount;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "details", nullable = false, columnDefinition = "jsonb", updatable = false)
	private String detailsJson;

	@Column(name = "executed_by_email", nullable = false, length = 160, updatable = false)
	private String executedByEmail;

	@Column(name = "executed_at", nullable = false, updatable = false)
	private Instant executedAt;

	@Transient
	private boolean isNew = true;

	public ExternalReconciliationDiffEntity(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		String status,
		boolean alertable,
		String reasonCodesJson,
		UUID internalRunId,
		int externalPlatformOrderCount,
		int internalOrderCount,
		int externalErpVoucherCount,
		int internalSentVoucherCount,
		int missingInSettlebookCount,
		int extraInSettlebookCount,
		int platformAmountDriftCount,
		int missingInErpCount,
		int orphanInErpCount,
		int erpAmountDriftCount,
		String detailsJson,
		String executedByEmail,
		Instant executedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.businessDate = businessDate;
		this.status = status;
		this.alertable = alertable;
		this.reasonCodesJson = reasonCodesJson;
		this.internalRunId = internalRunId;
		this.externalPlatformOrderCount = externalPlatformOrderCount;
		this.internalOrderCount = internalOrderCount;
		this.externalErpVoucherCount = externalErpVoucherCount;
		this.internalSentVoucherCount = internalSentVoucherCount;
		this.missingInSettlebookCount = missingInSettlebookCount;
		this.extraInSettlebookCount = extraInSettlebookCount;
		this.platformAmountDriftCount = platformAmountDriftCount;
		this.missingInErpCount = missingInErpCount;
		this.orphanInErpCount = orphanInErpCount;
		this.erpAmountDriftCount = erpAmountDriftCount;
		this.detailsJson = detailsJson;
		this.executedByEmail = executedByEmail;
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
