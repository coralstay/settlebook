// ---
// title: settlebook-api/domain/analytics/TenantAbExperimentEntity
// description: '테넌트 ID별로 동적 설계·등록하는 A/B 실험 정의·비율·생명주기를 관리하는 JPA 애그리거트 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 각 B2B 테넌트가 서로 다른 UX 가설·경로·전환 목표·변형명·트래픽 비율을 독립적으로 설계하고
//   낙관적 잠금(@Version) 하에서 안전하게 승격·롤백·보관할 수 있어야 한다.
// [동작] AssignedIdEntity<UUID>를 상속해 불필요한 SELECT를 제거하고, 실험 키·변형명 정규식 및
//   상태별 비율 불변식을 생성자와 applyRollout() 도메인 메서드에서 강제한다.
// [확인] UxAnalyticsIntegrationTest 및 ArchitectureBoundaryTest(37규칙)으로 검증한다.
// [한계] 실험 키의 전역 기본 카탈로그 충돌 여부와 테넌트당 50개 상한은 응용 서비스에서 검증한다.

package com.settlebook.api.domain.analytics;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "tenant_ab_experiments")
public class TenantAbExperimentEntity extends AssignedIdEntity<UUID> {

	public static final String STATUS_DRAFT = "DRAFT";
	public static final String STATUS_RUNNING = "RUNNING";
	public static final String STATUS_PROMOTED_TREATMENT = "PROMOTED_TREATMENT";
	public static final String STATUS_ROLLED_BACK_CONTROL = "ROLLED_BACK_CONTROL";
	public static final String STATUS_PAUSED = "PAUSED";
	public static final String STATUS_ARCHIVED = "ARCHIVED";

	private static final Set<String> ALLOWED_STATUSES = Set.of(
		STATUS_DRAFT,
		STATUS_RUNNING,
		STATUS_PROMOTED_TREATMENT,
		STATUS_ROLLED_BACK_CONTROL,
		STATUS_PAUSED,
		STATUS_ARCHIVED
	);
	private static final Pattern KEY_RE = Pattern.compile("^[a-z][a-z0-9_]{2,63}$");
	private static final Pattern VARIANT_RE = Pattern.compile("^[a-z][a-z0-9_-]{1,31}$");

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "experiment_key", nullable = false, updatable = false, length = 64)
	private String experimentKey;

	@Column(name = "name", nullable = false, length = 120)
	private String name;

	@Column(name = "hypothesis", nullable = false, length = 400)
	private String hypothesis;

	@Column(name = "target_route", nullable = false, length = 160)
	private String targetRoute;

	@Column(name = "primary_conversion_track_id", length = 96)
	private @Nullable String primaryConversionTrackId;

	@Column(name = "control_variant", nullable = false, updatable = false, length = 32)
	private String controlVariant;

	@Column(name = "treatment_variant", nullable = false, updatable = false, length = 32)
	private String treatmentVariant;

	@Column(name = "rollout_percentage", nullable = false)
	private short rolloutPercentage;

	@Column(name = "status", nullable = false, length = 24)
	private String status;

	@Column(name = "expires_at")
	private @Nullable LocalDate expiresAt;

	@Column(name = "created_by", nullable = false, updatable = false, length = 120)
	private String createdBy;

	@Column(name = "updated_by", nullable = false, length = 120)
	private String updatedBy;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected TenantAbExperimentEntity() {
	}

	public TenantAbExperimentEntity(
		UUID id,
		UUID tenantId,
		String experimentKey,
		String name,
		String hypothesis,
		String targetRoute,
		@Nullable String primaryConversionTrackId,
		String controlVariant,
		String treatmentVariant,
		int rolloutPercentage,
		@Nullable LocalDate expiresAt,
		String actor,
		Instant now
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		String normKey = experimentKey == null ? "" : experimentKey.trim().toLowerCase(Locale.ROOT);
		if (!KEY_RE.matcher(normKey).matches()) {
			throw new IllegalArgumentException("experimentKey must match ^[a-z][a-z0-9_]{2,63}$");
		}
		this.experimentKey = normKey;
		if (name == null || name.isBlank() || name.trim().length() > 120) {
			throw new IllegalArgumentException("name must be 1..120 non-blank characters");
		}
		this.name = name.trim();
		if (hypothesis == null || hypothesis.isBlank() || hypothesis.trim().length() > 400) {
			throw new IllegalArgumentException("hypothesis must be 1..400 non-blank characters");
		}
		this.hypothesis = hypothesis.trim();
		String normRoute = (targetRoute == null || targetRoute.isBlank()) ? "/" : targetRoute.trim();
		if (!normRoute.startsWith("/") || normRoute.length() > 160) {
			throw new IllegalArgumentException("targetRoute must start with '/' and be <= 160 characters");
		}
		this.targetRoute = normRoute;
		String normTrack = (primaryConversionTrackId == null || primaryConversionTrackId.isBlank())
			? null
			: primaryConversionTrackId.trim();
		if (normTrack != null && normTrack.length() > 96) {
			throw new IllegalArgumentException("primaryConversionTrackId length must be <= 96");
		}
		this.primaryConversionTrackId = normTrack;

		String normControl = (controlVariant == null || controlVariant.isBlank())
			? "control"
			: controlVariant.trim().toLowerCase(Locale.ROOT);
		String normTreatment = (treatmentVariant == null || treatmentVariant.isBlank())
			? "treatment"
			: treatmentVariant.trim().toLowerCase(Locale.ROOT);
		if (!VARIANT_RE.matcher(normControl).matches() || !VARIANT_RE.matcher(normTreatment).matches()) {
			throw new IllegalArgumentException("controlVariant and treatmentVariant must match ^[a-z][a-z0-9_-]{1,31}$");
		}
		if (normControl.equals(normTreatment)) {
			throw new IllegalArgumentException("controlVariant and treatmentVariant must differ");
		}
		this.controlVariant = normControl;
		this.treatmentVariant = normTreatment;
		this.expiresAt = expiresAt;
		String safeActor = normalizeActor(actor);
		this.createdBy = safeActor;
		this.createdAt = Objects.requireNonNull(now, "now must not be null");
		String initialStatus = rolloutPercentage == 100
			? STATUS_PROMOTED_TREATMENT
			: (rolloutPercentage == 0 ? STATUS_PAUSED : STATUS_RUNNING);
		applyRollout(rolloutPercentage, initialStatus, safeActor, now);
	}

	public void applyRollout(int percentage, String nextStatus, String actor, Instant now) {
		if (percentage < 0 || percentage > 100) {
			throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100");
		}
		if (nextStatus == null || !ALLOWED_STATUSES.contains(nextStatus)) {
			throw new IllegalArgumentException("Unsupported experiment status: " + nextStatus);
		}
		if (STATUS_PROMOTED_TREATMENT.equals(nextStatus) && percentage != 100) {
			throw new IllegalArgumentException("PROMOTED_TREATMENT requires rolloutPercentage == 100");
		}
		if (STATUS_ROLLED_BACK_CONTROL.equals(nextStatus) && percentage != 0) {
			throw new IllegalArgumentException("ROLLED_BACK_CONTROL requires rolloutPercentage == 0");
		}
		this.rolloutPercentage = (short) percentage;
		this.status = nextStatus;
		this.updatedBy = normalizeActor(actor);
		this.updatedAt = Objects.requireNonNull(now, "now must not be null");
	}

	public boolean isActiveForAssignment(LocalDate today) {
		if (STATUS_DRAFT.equals(status) || STATUS_ARCHIVED.equals(status)) {
			return false;
		}
		return expiresAt == null || !today.isAfter(expiresAt);
	}

	private static String normalizeActor(String actor) {
		if (actor == null || actor.isBlank()) {
			throw new IllegalArgumentException("actor must not be blank");
		}
		String trimmed = actor.trim();
		return trimmed.length() > 120 ? trimmed.substring(0, 120) : trimmed;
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

	public String getName() {
		return name;
	}

	public String getHypothesis() {
		return hypothesis;
	}

	public String getTargetRoute() {
		return targetRoute;
	}

	public @Nullable String getPrimaryConversionTrackId() {
		return primaryConversionTrackId;
	}

	public String getControlVariant() {
		return controlVariant;
	}

	public String getTreatmentVariant() {
		return treatmentVariant;
	}

	public int getRolloutPercentage() {
		return rolloutPercentage;
	}

	public String getStatus() {
		return status;
	}

	public @Nullable LocalDate getExpiresAt() {
		return expiresAt;
	}

	public String getCreatedBy() {
		return createdBy;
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
