// ---
// title: settlebook-api/domain/settlement/AccountingPeriodEntity
// description: '고객사별 회계 기간 마감·해제 이력(accounting_periods)을 불변 영속화하는 Spring Data JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-22'
// ---
// [왜] 회계 기간 마감 기준일과 해제 사유·행위자·승인 모드를 덮어쓰기 없이 추가 전용 감사 로그로 보존해야
//   지연 취소 개방일 전기와 수동 보정 전표 가드의 기준 시점을 추적·감사할 수 있다.
// [동작] accounting_periods 테이블에 매핑되며 모든 컬럼이 updatable = false이고 Persistable<UUID>로 SELECT 없는 직접 INSERT를 수행한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 현재 테넌트 마감 기준일은 최신 1건 조회(findTopByTenantIdOrderByCreatedAtDescIdDesc)로 해석한다.

package com.settlebook.api.domain.settlement;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Immutable
@Entity
@Table(name = "accounting_periods")
public class AccountingPeriodEntity extends AssignedIdEntity<UUID> {

	private static final Set<String> ALLOWED_ACTIONS = Set.of("CLOSED", "REOPENED");
	private static final Set<String> ALLOWED_APPROVAL_MODES = Set.of("SOLO_SELF_APPROVED", "DUAL_APPROVED");

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "sequence_no", nullable = false, updatable = false)
	private long sequenceNo;

	@Column(name = "action", nullable = false, length = 24, updatable = false)
	private String action;

	@Column(name = "closed_through_date", updatable = false)
	private LocalDate closedThroughDate;

	@Column(name = "previous_closed_through_date", updatable = false)
	private LocalDate previousClosedThroughDate;

	@Column(name = "reason", nullable = false, length = 500, updatable = false)
	private String reason;

	@Column(name = "actor_user_id", updatable = false)
	private UUID actorUserId;

	@Column(name = "actor_email", nullable = false, length = 160, updatable = false)
	private String actorEmail;

	@Column(name = "approval_mode", nullable = false, length = 32, updatable = false)
	private String approvalMode;

	@Column(name = "approver_user_id", updatable = false)
	private UUID approverUserId;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public AccountingPeriodEntity(
		UUID id,
		UUID tenantId,
		String action,
		LocalDate closedThroughDate,
		LocalDate previousClosedThroughDate,
		String reason,
		UUID actorUserId,
		String actorEmail,
		String approvalMode,
		Instant createdAt
	) {
		this(
			id,
			tenantId,
			0L,
			action,
			closedThroughDate,
			previousClosedThroughDate,
			reason,
			actorUserId,
			actorEmail,
			approvalMode,
			null,
			createdAt
		);
	}

	public AccountingPeriodEntity(
		UUID id,
		UUID tenantId,
		String action,
		LocalDate closedThroughDate,
		LocalDate previousClosedThroughDate,
		String reason,
		UUID actorUserId,
		String actorEmail,
		String approvalMode,
		UUID approverUserId,
		Instant createdAt
	) {
		this(
			id,
			tenantId,
			0L,
			action,
			closedThroughDate,
			previousClosedThroughDate,
			reason,
			actorUserId,
			actorEmail,
			approvalMode,
			approverUserId,
			createdAt
		);
	}

	public AccountingPeriodEntity(
		UUID id,
		UUID tenantId,
		long sequenceNo,
		String action,
		LocalDate closedThroughDate,
		LocalDate previousClosedThroughDate,
		String reason,
		UUID actorUserId,
		String actorEmail,
		String approvalMode,
		UUID approverUserId,
		Instant createdAt
	) {
		if (sequenceNo < 0L) {
			throw new IllegalArgumentException("sequenceNo must be >= 0");
		}
		if (action == null || !ALLOWED_ACTIONS.contains(action)) {
			throw new IllegalArgumentException("Unsupported accounting period action: " + action);
		}
		if (approvalMode == null || !ALLOWED_APPROVAL_MODES.contains(approvalMode)) {
			throw new IllegalArgumentException("Unsupported approvalMode: " + approvalMode);
		}
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.sequenceNo = sequenceNo;
		this.action = action;
		this.closedThroughDate = closedThroughDate;
		this.previousClosedThroughDate = previousClosedThroughDate;
		this.reason = Objects.requireNonNull(reason, "reason must not be null");
		this.actorUserId = actorUserId;
		this.actorEmail = Objects.requireNonNull(actorEmail, "actorEmail must not be null");
		this.approvalMode = approvalMode;
		this.approverUserId = approverUserId;
		this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
	}
}
