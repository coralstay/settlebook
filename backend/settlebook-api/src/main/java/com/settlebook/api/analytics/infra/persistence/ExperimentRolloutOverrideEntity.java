// ---
// title: settlebook-api/analytics/infra/persistence/ExperimentRolloutOverrideEntity
// description: '테넌트별 OpenFeature A/B 실험 트래픽 비율·승격·롤백 상태를 낙관적 잠금(@Version)으로 관리하는 JPA 애그리거트 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 재기동 없는 A/B 트래픽 비율 변경·승격·롤백 시 동시 관리자 요청의 갱신 유실(Lost Update)과
//   무효 상태 조합(예: PROMOTED_TREATMENT인데 50%)을 도메인 애그리거트 불변식으로 차단해야 한다.
// [동작] AssignedIdEntity<UUID>를 상속해 불필요한 사전 SELECT를 제거하고 @Version 낙관적 잠금과
//   applyRollout() 도메인 전이 메서드로만 비율·상태·사유·변경자를 갱신한다.
// [확인] UxAnalyticsIntegrationTest, ArchitectureBoundaryTest(37규칙)으로 검증한다.
// [한계] 실험 키 등록 여부 검증은 응용 계층(ExperimentRolloutControlService)에서 OpenFeature 카탈로그와 대조한다.

package com.settlebook.api.analytics.infra.persistence;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "experiment_rollout_overrides")
public class ExperimentRolloutOverrideEntity extends AssignedIdEntity<UUID> {

	public static final String STATUS_RUNNING = "RUNNING";
	public static final String STATUS_PROMOTED_TREATMENT = "PROMOTED_TREATMENT";
	public static final String STATUS_ROLLED_BACK_CONTROL = "ROLLED_BACK_CONTROL";
	public static final String STATUS_PAUSED = "PAUSED";

	private static final Set<String> ALLOWED_STATUSES = Set.of(
		STATUS_RUNNING,
		STATUS_PROMOTED_TREATMENT,
		STATUS_ROLLED_BACK_CONTROL,
		STATUS_PAUSED
	);

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "experiment_key", nullable = false, updatable = false, length = 64)
	private String experimentKey;

	@Column(name = "rollout_percentage", nullable = false)
	private short rolloutPercentage;

	@Column(name = "status", nullable = false, length = 24)
	private String status;

	@Column(name = "reason", length = 240)
	private String reason;

	@Column(name = "updated_by", nullable = false, length = 120)
	private String updatedBy;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected ExperimentRolloutOverrideEntity() {
	}

	public ExperimentRolloutOverrideEntity(
		UUID id,
		UUID tenantId,
		String experimentKey,
		int rolloutPercentage,
		String status,
		String reason,
		String updatedBy,
		Instant now
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		if (experimentKey == null || experimentKey.isBlank() || experimentKey.length() > 64) {
			throw new IllegalArgumentException("experimentKey must be 1..64 non-blank characters");
		}
		this.experimentKey = experimentKey.trim();
		this.createdAt = Objects.requireNonNull(now, "now must not be null");
		applyRollout(rolloutPercentage, status, reason, updatedBy, now);
	}

	public void applyRollout(int percentage, String nextStatus, String nextReason, String actor, Instant now) {
		validateRolloutTransition(percentage, nextStatus);
		this.rolloutPercentage = (short) percentage;
		this.status = nextStatus;
		this.reason = normalizeOptionalReason(nextReason);
		this.updatedBy = normalizeRequiredActor(actor);
		this.updatedAt = Objects.requireNonNull(now, "now must not be null");
	}

	private static void validateRolloutTransition(int percentage, String nextStatus) {
		if (percentage < 0 || percentage > 100) {
			throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100");
		}
		if (nextStatus == null || !ALLOWED_STATUSES.contains(nextStatus)) {
			throw new IllegalArgumentException("Unsupported experiment status: " + nextStatus);
		}
		validateStatusPercentageInvariant(percentage, nextStatus);
	}

	private static void validateStatusPercentageInvariant(int percentage, String nextStatus) {
		if (STATUS_PROMOTED_TREATMENT.equals(nextStatus) && percentage != 100) {
			throw new IllegalArgumentException("PROMOTED_TREATMENT requires rolloutPercentage == 100");
		}
		if (STATUS_ROLLED_BACK_CONTROL.equals(nextStatus) && percentage != 0) {
			throw new IllegalArgumentException("ROLLED_BACK_CONTROL requires rolloutPercentage == 0");
		}
	}

	private static String normalizeRequiredActor(String actor) {
		if (actor == null || actor.isBlank()) {
			throw new IllegalArgumentException("updatedBy must not be blank");
		}
		String trimmedActor = actor.trim();
		return trimmedActor.length() > 120 ? trimmedActor.substring(0, 120) : trimmedActor;
	}

	private static String normalizeOptionalReason(String nextReason) {
		if (nextReason == null || nextReason.isBlank()) {
			return null;
		}
		String trimmedReason = nextReason.trim();
		return trimmedReason.length() > 240 ? trimmedReason.substring(0, 240) : trimmedReason;
	}

	@Override
	public UUID getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public String getExperimentKey() {
		return experimentKey;
	}

	public int getRolloutPercentage() {
		return rolloutPercentage;
	}

	public String getStatus() {
		return status;
	}

	public String getReason() {
		return reason;
	}

	public String getUpdatedBy() {
		return updatedBy;
	}

	public long getVersion() {
		return version;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
