// ---
// title: settlebook-api/domain/tenant/TenantUiProfileEntity
// description: '테넌트별 브랜드 표시명·강조색 토큰(5종)·공개 포털 문구·기본 홈 경로·메뉴 기능 권한을 영속화하는 JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 설정 주도 단일 UI 원칙 아래 각 테넌트의 공개 포털 브랜딩과 허용 메뉴 구성을 코드 하드코딩 없이
//   PostgreSQL 18 행 수준 보안(RLS)과 낙관적 잠금(@Version)으로 관리해야 한다.
// [동작] tenant_id를 기본 키로 사용해 AssignedIdEntity<UUID>를 상속하고, 허용 강조색 토큰 5종과
//   허용 기본 홈 경로 6종 불변식을 생성자와 updateProfile()에서 강제한다.
// [확인] TenantUiProfileIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] feature_entitlements_json의 개별 기능 키 화이트리스트 검증은 응용 서비스 계층에서 수행한다.

package com.settlebook.api.domain.tenant;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "tenant_ui_profiles")
public class TenantUiProfileEntity extends AssignedIdEntity<UUID> {

	public static final Set<String> ALLOWED_ACCENT_TOKENS = Set.of("indigo", "emerald", "sky", "amber", "rose");
	public static final Set<String> ALLOWED_HOME_ROUTES = Set.of(
		"/", "/ledgers", "/orders", "/rules", "/reconciliation", "/vouchers"
	);

	@Id
	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "display_name", nullable = false, length = 120)
	private String displayName;

	@Column(name = "brand_accent_token", nullable = false, length = 16)
	private String brandAccentToken;

	@Column(name = "landing_headline", nullable = false, length = 160)
	private String landingHeadline;

	@Column(name = "landing_subheadline", nullable = false, length = 320)
	private String landingSubheadline;

	@Column(name = "default_home_route", nullable = false, length = 64)
	private String defaultHomeRoute;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "feature_entitlements_json", nullable = false, columnDefinition = "jsonb")
	private String featureEntitlementsJson;

	@Column(name = "updated_by", nullable = false, length = 120)
	private String updatedBy;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected TenantUiProfileEntity() {
	}

	public TenantUiProfileEntity(
		UUID tenantId,
		String displayName,
		String brandAccentToken,
		String landingHeadline,
		String landingSubheadline,
		String defaultHomeRoute,
		String featureEntitlementsJson,
		String actorLabel,
		Instant currentInstant
	) {
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.createdAt = Objects.requireNonNull(currentInstant, "currentInstant must not be null");
		updateProfile(
			new UiProfileSpec(
				displayName,
				brandAccentToken,
				landingHeadline,
				landingSubheadline,
				defaultHomeRoute,
				featureEntitlementsJson
			),
			actorLabel,
			currentInstant
		);
	}

	public void updateProfile(UiProfileSpec spec, String actorLabel, Instant updatedAtInstant) {
		Objects.requireNonNull(spec, "spec must not be null");
		this.displayName = requireBoundedText(spec.displayName(), 120, "displayName");
		this.brandAccentToken = normalizeAccentToken(spec.brandAccentToken());
		this.landingHeadline = requireBoundedText(spec.landingHeadline(), 160, "landingHeadline");
		this.landingSubheadline = requireBoundedText(spec.landingSubheadline(), 320, "landingSubheadline");
		this.defaultHomeRoute = normalizeHomeRoute(spec.defaultHomeRoute());
		this.featureEntitlementsJson = normalizeEntitlementsJson(spec.featureEntitlementsJson());
		this.updatedBy = requireBoundedText(actorLabel, 120, "actorLabel");
		this.updatedAt = Objects.requireNonNull(updatedAtInstant, "updatedAtInstant must not be null");
	}

	private static String normalizeAccentToken(String nextAccentToken) {
		String normalizedAccent = nextAccentToken == null ? "" : nextAccentToken.trim().toLowerCase(Locale.ROOT);
		if (!ALLOWED_ACCENT_TOKENS.contains(normalizedAccent)) {
			throw new IllegalArgumentException("brandAccentToken must be one of " + ALLOWED_ACCENT_TOKENS);
		}
		return normalizedAccent;
	}

	private static String normalizeHomeRoute(String nextDefaultHomeRoute) {
		String normalizedRoute = nextDefaultHomeRoute == null ? "/" : nextDefaultHomeRoute.trim();
		if (!ALLOWED_HOME_ROUTES.contains(normalizedRoute)) {
			throw new IllegalArgumentException("defaultHomeRoute must be one of " + ALLOWED_HOME_ROUTES);
		}
		return normalizedRoute;
	}

	private static String normalizeEntitlementsJson(String nextFeatureEntitlementsJson) {
		String normalizedJson = (nextFeatureEntitlementsJson == null || nextFeatureEntitlementsJson.isBlank())
			? "{}"
			: nextFeatureEntitlementsJson.trim();
		if (!normalizedJson.startsWith("{") || !normalizedJson.endsWith("}") || normalizedJson.length() > 4096) {
			throw new IllegalArgumentException("featureEntitlementsJson must be a JSON object <= 4096 chars");
		}
		return normalizedJson;
	}

	public record UiProfileSpec(
		String displayName,
		String brandAccentToken,
		String landingHeadline,
		String landingSubheadline,
		String defaultHomeRoute,
		String featureEntitlementsJson
	) {
	}

	private static String requireBoundedText(String rawValue, int maxLength, String fieldName) {
		if (rawValue == null || rawValue.isBlank()) {
			throw new IllegalArgumentException(fieldName + " must not be blank");
		}
		String trimmedValue = rawValue.trim();
		if (trimmedValue.length() > maxLength) {
			throw new IllegalArgumentException(fieldName + " length must be <= " + maxLength);
		}
		return trimmedValue;
	}

	@Override
	public UUID getId() {
		return tenantId;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public String getDisplayName() {
		return displayName;
	}

	public String getBrandAccentToken() {
		return brandAccentToken;
	}

	public String getLandingHeadline() {
		return landingHeadline;
	}

	public String getLandingSubheadline() {
		return landingSubheadline;
	}

	public String getDefaultHomeRoute() {
		return defaultHomeRoute;
	}

	public String getFeatureEntitlementsJson() {
		return featureEntitlementsJson == null ? "{}" : featureEntitlementsJson;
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
