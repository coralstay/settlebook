// ---
// title: settlebook-api/analytics/infra/persistence/UxTelemetryEventEntity
// description: '프론트엔드 클릭·스크롤·Web Vitals·전환 이벤트와 OpenFeature A/B 변형을 불변 영속화하는 JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 프론트엔드 UX 태깅 이벤트를 개인정보(PII) 없이 테넌트 격리(RLS)된 추가 전용(append-only) 원장에 기록해
//   OpenFeature A/B 실험 리포트의 재현 가능한 단일 정본으로 사용해야 한다.
// [동작] AssignedIdEntity<UUID>와 @Immutable을 상속·선언해 SELECT-before-INSERT와 dirty checking을 생략하고,
//   모든 컬럼을 updatable=false 및 정수·문자열 값으로만 매핑한다.
// [확인] Hibernate ddl-auto=validate, ArchitectureBoundaryTest(36규칙) 및 UxAnalyticsIntegrationTest로 검증한다.
// [한계] 웹 바이탈 CLS 값은 도메인 내 부동소수점 금지 불변식을 지키기 위해 milli-CLS(정수 = round(CLS * 1000))로 저장한다.

package com.settlebook.api.analytics.infra.persistence;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

@Getter
@ToString
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Immutable
@Entity
@Table(name = "ux_telemetry_events")
public class UxTelemetryEventEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Nullable
	@Column(name = "actor_user_id", updatable = false)
	private UUID actorUserId;

	@Column(name = "session_id", nullable = false, updatable = false, length = 64)
	private String sessionId;

	@Column(name = "cohort_id", nullable = false, updatable = false, length = 64)
	private String cohortId;

	@Column(name = "route_path", nullable = false, updatable = false, length = 160)
	private String routePath;

	@Column(name = "event_type", nullable = false, updatable = false, length = 32)
	private String eventType;

	@Nullable
	@Column(name = "track_id", updatable = false, length = 96)
	private String trackId;

	@Nullable
	@Column(name = "track_section", updatable = false, length = 64)
	private String trackSection;

	@Nullable
	@Column(name = "element_role", updatable = false, length = 32)
	private String elementRole;

	@Nullable
	@Column(name = "scroll_depth_pct", updatable = false)
	private Short scrollDepthPct;

	@Nullable
	@Column(name = "vital_name", updatable = false, length = 16)
	private String vitalName;

	@Nullable
	@Column(name = "vital_value_millis", updatable = false)
	private Long vitalValueMillis;

	@Column(name = "experiment_key", nullable = false, updatable = false, length = 64)
	private String experimentKey;

	@Column(name = "experiment_variant", nullable = false, updatable = false, length = 32)
	private String experimentVariant;

	@Column(name = "viewport_bucket", nullable = false, updatable = false, length = 16)
	private String viewportBucket;

	@Nullable
	@Column(name = "exposure_stage", updatable = false, length = 16)
	private String exposureStage;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public UxTelemetryEventEntity(
		UUID id,
		UUID tenantId,
		@Nullable UUID actorUserId,
		String sessionId,
		String cohortId,
		String routePath,
		String eventType,
		@Nullable String trackId,
		@Nullable String trackSection,
		@Nullable String elementRole,
		@Nullable Short scrollDepthPct,
		@Nullable String vitalName,
		@Nullable Long vitalValueMillis,
		String experimentKey,
		String experimentVariant,
		String viewportBucket,
		Instant createdAt
	) {
		this(
			id,
			tenantId,
			actorUserId,
			sessionId,
			cohortId,
			routePath,
			eventType,
			trackId,
			trackSection,
			elementRole,
			scrollDepthPct,
			vitalName,
			vitalValueMillis,
			experimentKey,
			experimentVariant,
			viewportBucket,
			null,
			createdAt
		);
	}

	public UxTelemetryEventEntity(
		UUID id,
		UUID tenantId,
		@Nullable UUID actorUserId,
		String sessionId,
		String cohortId,
		String routePath,
		String eventType,
		@Nullable String trackId,
		@Nullable String trackSection,
		@Nullable String elementRole,
		@Nullable Short scrollDepthPct,
		@Nullable String vitalName,
		@Nullable Long vitalValueMillis,
		String experimentKey,
		String experimentVariant,
		String viewportBucket,
		@Nullable String exposureStage,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.actorUserId = actorUserId;
		this.sessionId = sessionId;
		this.cohortId = cohortId;
		this.routePath = routePath;
		this.eventType = eventType;
		this.trackId = trackId;
		this.trackSection = trackSection;
		this.elementRole = elementRole;
		this.scrollDepthPct = scrollDepthPct;
		this.vitalName = vitalName;
		this.vitalValueMillis = vitalValueMillis;
		this.experimentKey = experimentKey;
		this.experimentVariant = experimentVariant;
		this.viewportBucket = viewportBucket;
		this.exposureStage = exposureStage;
		this.createdAt = createdAt;
	}
}
