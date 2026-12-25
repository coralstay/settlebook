// ---
// title: settlebook-api/analytics/infra/persistence/AcquisitionTouchEntity
// description: '공개 유입 경로 매개변수(UTM)와 유입 호스트(referrer_host)를 추가 전용 불변 원장으로 저장하는 JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 비인증 공개 방문자의 최초 유입 채널(UTM·Referrer)을 개인정보 없이 테넌트 격리(RLS)된 추가 전용 테이블에
//   기록해야 로그인 이후 신원 연결(Identity Stitching)과 유입 퍼널 전환율 집계가 가능하다.
// [동작] AssignedIdEntity<UUID>와 @Immutable을 적용해 SELECT-before-INSERT와 더티 체킹을 생략하고,
//   모든 컬럼을 updatable=false 불변 필드로 매핑한다.
// [확인] AcquisitionAttributionIntegrationTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 90일 경과 데이터는 V17에서 확장된 purge_expired_ux_telemetry_events() SECURITY DEFINER 함수로 배치 파기한다.

package com.settlebook.api.analytics.infra.persistence;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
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
@Table(name = "acquisition_touches")
public class AcquisitionTouchEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "anonymous_visitor_id", nullable = false, updatable = false, length = 64)
	private String anonymousVisitorId;

	@Column(name = "landing_route", nullable = false, updatable = false, length = 160)
	private String landingRoute;

	@Column(name = "utm_source", nullable = false, updatable = false, length = 64)
	private String utmSource;

	@Column(name = "utm_medium", nullable = false, updatable = false, length = 64)
	private String utmMedium;

	@Nullable
	@Column(name = "utm_campaign", updatable = false, length = 96)
	private String utmCampaign;

	@Nullable
	@Column(name = "utm_content", updatable = false, length = 96)
	private String utmContent;

	@Nullable
	@Column(name = "utm_term", updatable = false, length = 96)
	private String utmTerm;

	@Nullable
	@Column(name = "referrer_host", updatable = false, length = 120)
	private String referrerHost;

	@Column(name = "viewport_bucket", nullable = false, updatable = false, length = 16)
	private String viewportBucket;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public AcquisitionTouchEntity(
		UUID id,
		UUID tenantId,
		String anonymousVisitorId,
		String landingRoute,
		String utmSource,
		String utmMedium,
		@Nullable String utmCampaign,
		@Nullable String utmContent,
		@Nullable String utmTerm,
		@Nullable String referrerHost,
		String viewportBucket,
		Instant createdAt
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.anonymousVisitorId = Objects.requireNonNull(anonymousVisitorId, "anonymousVisitorId must not be null");
		this.landingRoute = Objects.requireNonNull(landingRoute, "landingRoute must not be null");
		this.utmSource = Objects.requireNonNull(utmSource, "utmSource must not be null");
		this.utmMedium = Objects.requireNonNull(utmMedium, "utmMedium must not be null");
		this.utmCampaign = utmCampaign;
		this.utmContent = utmContent;
		this.utmTerm = utmTerm;
		this.referrerHost = referrerHost;
		this.viewportBucket = Objects.requireNonNull(viewportBucket, "viewportBucket must not be null");
		this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
	}
}
