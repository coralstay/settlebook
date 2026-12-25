// ---
// title: settlebook-api/admin/application/TenantUiProfileService
// description: '테넌트별 UI 프로필·메뉴 기능 권한(V19) 조회·저장·캐시 무효화·보안 감사 및 TenantUiProfileLookup 포트 구현 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 각 테넌트 관리자가 코드 재배포 없이 자체 브랜드 표시명·강조색·공개 포털 문구·기본 홈 경로·메뉴 ON/OFF 권한을
//   안전하게 갱신하고, OpenFeature 기능 평가와 공개 진입 포털에 즉시 반영할 수 있어야 한다.
// [동작] TenantUiProfileLookup 포트를 2초 상한 캐시로 구현하고, getProfile()과 upsertProfile()은 행 수준 보안(RLS)
//   트랜잭션 및 자문 락 아래에서 프로필을 조회·갱신한 뒤 SecurityAuditService 감사 기록 후 캐시를 즉시 무효화한다.
// [확인] TenantUiProfileIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 기능 권한 맵에는 FeatureKey에 등록된 7종 키만 허용하며, 알 수 없는 기능 키 입력은 HTTP 400으로 거부한다.

package com.settlebook.api.admin.application;

import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.CdnTagPurgePort;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.TenantUiProfileEntity;
import com.settlebook.api.domain.tenant.TenantUiProfileJpaRepository;
import com.settlebook.api.feature.domain.FeatureKey;
import com.settlebook.api.feature.domain.TenantUiProfileLookup;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class TenantUiProfileService implements TenantUiProfileLookup {

	private static final String PROFILE_CACHE_ENTITY_KEY = "profile";
	private static final Set<String> ALLOWED_FEATURE_KEYS = Arrays.stream(FeatureKey.values())
		.map(FeatureKey::key)
		.collect(Collectors.toUnmodifiableSet());
	private static final TypeReference<Map<String, Boolean>> BOOLEAN_MAP_TYPE = new TypeReference<>() {
	};

	private final TenantUiProfileJpaRepository uiProfileJpaRepository;
	private final TenantRepository tenantRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final SecurityAuditService securityAuditService;
	private final TwoTierCacheService twoTierCacheService;
	private final CdnTagPurgePort cdnTagPurgePort;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public record ActorMetadata(
		@Nullable UUID userId,
		@Nullable String label,
		String role
	) {
	}

	public record UpsertTenantUiProfileCommand(
		String displayName,
		String brandAccentToken,
		String landingHeadline,
		String landingSubheadline,
		String defaultHomeRoute,
		Map<String, Boolean> featureEntitlements
	) {
	}

	@Override
	public Optional<TenantUiProfileSnapshot> findUiProfileForTenant(UUID tenantId) {
		if (tenantId == null) {
			return Optional.empty();
		}
		CacheLookupResult<TenantUiProfileSnapshot> lookupResult = twoTierCacheService.getOrLoad(
			CacheNamespace.TENANT_UI_PROFILE,
			tenantId,
			PROFILE_CACHE_ENTITY_KEY,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> uiProfileJpaRepository.findById(tenantId).map(this::toSnapshot)
			),
			objectMapper::writeValueAsString,
			rawJson -> objectMapper.readValue(rawJson, TenantUiProfileSnapshot.class)
		);
		return Optional.ofNullable(lookupResult.value());
	}

	public AdminViews.TenantUiProfileView getProfile(UUID tenantId) {
		TenantEntity tenant = requireActiveOrExistingTenant(tenantId);
		Optional<TenantUiProfileEntity> existingProfile = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> uiProfileJpaRepository.findById(tenantId)
		);
		if (existingProfile.isPresent()) {
			return toView(tenant.getCode(), existingProfile.get());
		}
		return defaultViewForTenant(tenant);
	}

	public AdminViews.TenantUiProfileView upsertProfile(
		UUID tenantId,
		ActorMetadata actor,
		UpsertTenantUiProfileCommand command
	) {
		TenantEntity tenant = requireActiveOrExistingTenant(tenantId);
		Map<String, Boolean> validatedEntitlements = validateFeatureEntitlements(command.featureEntitlements());
		String entitlementsJson = objectMapper.writeValueAsString(validatedEntitlements);
		String normalizedActorLabel = (actor.label() == null || actor.label().isBlank())
			? "tenant-admin"
			: actor.label().trim();
		Instant currentInstant = clock.instant();

		TenantUiProfileEntity savedProfile = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("tenant-ui-profile:" + tenantId);
			TenantUiProfileEntity profileEntity = buildOrUpdateProfileEntity(
				tenantId,
				command,
				entitlementsJson,
				normalizedActorLabel,
				currentInstant
			);
			TenantUiProfileEntity persistedProfile = uiProfileJpaRepository.saveAndFlush(profileEntity);
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				com.settlebook.api.audit.application.AuditEventCommand.withActor(
					com.settlebook.api.audit.application.AuditEventCommand.AuditActor.of(
						actor.userId(), normalizedActorLabel, actor.role()
					),
					SecurityAuditService.CATEGORY_ACCESS_CONTROL,
					"TENANT_UI_PROFILE_UPDATED",
					"TENANT_UI_PROFILE",
					tenant.getCode(),
					SecurityAuditService.OUTCOME_SUCCESS,
					"accent=" + persistedProfile.getBrandAccentToken()
						+ ", defaultHomeRoute=" + persistedProfile.getDefaultHomeRoute()
						+ ", entitlementKeys=" + validatedEntitlements.size()
				)
			);
			twoTierCacheService.invalidateAfterCommit(
				CacheNamespace.TENANT_UI_PROFILE,
				tenantId,
				PROFILE_CACHE_ENTITY_KEY
			);
			return persistedProfile;
		});

		cdnTagPurgePort.purgeTags(
			List.of(CacheKeyPolicy.buildTenantPortalCdnTag(tenant.getCode())),
			"tenant_ui_profile_updated"
		);
		return toView(tenant.getCode(), savedProfile);
	}

	private TenantUiProfileEntity buildOrUpdateProfileEntity(
		UUID tenantId,
		UpsertTenantUiProfileCommand command,
		String entitlementsJson,
		String normalizedActorLabel,
		Instant currentInstant
	) {
		Optional<TenantUiProfileEntity> existingProfile = uiProfileJpaRepository.findById(tenantId);
		if (existingProfile.isPresent()) {
			TenantUiProfileEntity profileEntity = existingProfile.get();
			profileEntity.updateProfile(
				new TenantUiProfileEntity.UiProfileSpec(
					command.displayName(),
					command.brandAccentToken(),
					command.landingHeadline(),
					command.landingSubheadline(),
					command.defaultHomeRoute(),
					entitlementsJson
				),
				normalizedActorLabel,
				currentInstant
			);
			return profileEntity;
		}
		return new TenantUiProfileEntity(
			tenantId,
			command.displayName(),
			command.brandAccentToken(),
			command.landingHeadline(),
			command.landingSubheadline(),
			command.defaultHomeRoute(),
			entitlementsJson,
			normalizedActorLabel,
			currentInstant
		);
	}

	private TenantEntity requireActiveOrExistingTenant(UUID tenantId) {
		return tenantTransactionExecutor.executeSystemTransaction(
			() -> tenantRepository.findById(tenantId)
				.orElseThrow(() -> new IllegalArgumentException("Unknown tenantId: " + tenantId))
		);
	}

	private static Map<String, Boolean> validateFeatureEntitlements(@Nullable Map<String, Boolean> rawEntitlements) {
		Map<String, Boolean> normalizedMap = defaultEnabledFeatureMap();
		if (rawEntitlements != null) {
			rawEntitlements.forEach((key, value) -> applyEntitlementOverride(normalizedMap, key, value));
		}
		return normalizedMap;
	}

	private static Map<String, Boolean> defaultEnabledFeatureMap() {
		Map<String, Boolean> defaults = new LinkedHashMap<>();
		for (FeatureKey featureKey : FeatureKey.values()) {
			defaults.put(featureKey.key(), true);
		}
		return defaults;
	}

	private static void applyEntitlementOverride(
		Map<String, Boolean> targetMap,
		@Nullable String key,
		@Nullable Boolean value
	) {
		if (key == null || !ALLOWED_FEATURE_KEYS.contains(key)) {
			throw new IllegalArgumentException("Unsupported feature entitlement key: " + key);
		}
		if (value != null) {
			targetMap.put(key, value);
		}
	}

	private Map<String, Boolean> parseEntitlements(@Nullable String rawJson) {
		Map<String, Boolean> merged = new LinkedHashMap<>();
		for (FeatureKey featureKey : FeatureKey.values()) {
			merged.put(featureKey.key(), true);
		}
		if (rawJson == null || rawJson.isBlank() || "{}".equals(rawJson.trim())) {
			return Map.copyOf(merged);
		}
		mergeStoredEntitlements(merged, rawJson);
		return Map.copyOf(merged);
	}

	private void mergeStoredEntitlements(Map<String, Boolean> merged, String rawJson) {
		try {
			Map<String, Boolean> stored = objectMapper.readValue(rawJson, BOOLEAN_MAP_TYPE);
			if (stored == null) {
				return;
			}
			stored.forEach((key, value) -> {
				if (ALLOWED_FEATURE_KEYS.contains(key) && value != null) {
					merged.put(key, value);
				}
			});
		} catch (RuntimeException ignored) {
			// Fall back to default all-enabled entitlement map if malformed JSON is present
		}
	}

	private TenantUiProfileSnapshot toSnapshot(TenantUiProfileEntity profileEntity) {
		return new TenantUiProfileSnapshot(
			profileEntity.getDisplayName(),
			profileEntity.getBrandAccentToken(),
			profileEntity.getLandingHeadline(),
			profileEntity.getLandingSubheadline(),
			profileEntity.getDefaultHomeRoute(),
			parseEntitlements(profileEntity.getFeatureEntitlementsJson())
		);
	}

	private AdminViews.TenantUiProfileView toView(String tenantCode, TenantUiProfileEntity profileEntity) {
		return new AdminViews.TenantUiProfileView(
			profileEntity.getTenantId(),
			tenantCode,
			profileEntity.getDisplayName(),
			profileEntity.getBrandAccentToken(),
			profileEntity.getLandingHeadline(),
			profileEntity.getLandingSubheadline(),
			profileEntity.getDefaultHomeRoute(),
			parseEntitlements(profileEntity.getFeatureEntitlementsJson()),
			"TENANT_DB_PROFILE",
			profileEntity.getUpdatedBy(),
			profileEntity.getUpdatedAt(),
			profileEntity.getVersion()
		);
	}

	private AdminViews.TenantUiProfileView defaultViewForTenant(TenantEntity tenant) {
		return new AdminViews.TenantUiProfileView(
			tenant.getId(),
			tenant.getCode(),
			tenant.getName(),
			"indigo",
			tenant.getName() + " 정산 · 운영 포털",
			"실시간 배달 정산, 복식부기 원장, 3자 대사 및 UX 실험 콘솔로 안전하게 진입합니다.",
			"/",
			parseEntitlements("{}"),
			"DEFAULT_PROFILE",
			"system-default",
			clock.instant(),
			0L
		);
	}
}
