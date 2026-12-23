// ---
// title: settlebook-api/analytics/TenantExperimentRegistryService
// description: '테넌트별 동적 A/B 실험 설계 레지스트리(V16~V18) 수명 주기 CRUD·JSONB 슬롯 페이로드 관리 및 OpenFeature 조회 포트 구현 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-23'
// ---
// [왜] 실험 설계 CRUD(등록·수정·보관·복구·JSONB 슬롯 페이로드 직렬화)와 런타임 롤아웃 비율 제어(V14)를
//   단일 대형 서비스에 혼합하면 응집도가 낮아지고 가독성이 떨어지므로 테넌트 실험 레지스트리 책임을 전담 서비스로 분리한다.
// [동작] TenantExperimentRegistryLookup 포트를 2초 상한 캐시로 구현해 OpenFeature 코호트 평가에 활성 커스텀 실험을
//   공급하고, list/create/update/archive/restore 트랜잭션마다 행 수준 보안·자문 잠금·SecurityAuditService를 원자 실행한다.
// [확인] UxAnalyticsIntegrationTest, ArchitectureBoundaryTest, DtoContractGuardTest 및 OpenApiContractSnapshotTest로 검증한다.
// [한계] 테넌트당 커스텀 A/B 실험 등록 상한은 50건이며 다중 인스턴스 간 캐시 무효화 지연은 최대 2초이다.

package com.settlebook.api.analytics;

import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.analytics.ExperimentRolloutOverrideEntity;
import com.settlebook.api.domain.analytics.ExperimentRolloutOverrideJpaRepository;
import com.settlebook.api.domain.analytics.TenantAbExperimentEntity;
import com.settlebook.api.domain.analytics.TenantAbExperimentJpaRepository;
import com.settlebook.api.feature.FeatureFlagDefinition;
import com.settlebook.api.feature.FeatureFlagService;
import com.settlebook.api.feature.FeatureKey;
import com.settlebook.api.feature.TenantExperimentRegistryLookup;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class TenantExperimentRegistryService implements TenantExperimentRegistryLookup {

	private static final long CACHE_TTL_NANOS = 2_000_000_000L;
	private static final int MAX_CACHE_ENTRIES = 2_000;
	private static final int MAX_CUSTOM_EXPERIMENTS_PER_TENANT = 50;
	private static final ZoneId KST_ZONE = ZoneId.of("Asia/Seoul");
	private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {
	};

	private final TenantAbExperimentJpaRepository tenantExperimentJpaRepository;
	private final ExperimentRolloutOverrideJpaRepository overrideJpaRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ObjectProvider<FeatureFlagService> featureFlagServiceProvider;
	private final SecurityAuditService securityAuditService;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	private final Map<UUID, CachedTenantExperiments> registryCache = new ConcurrentHashMap<>();

	private record CachedTenantExperiments(
		List<TenantExperimentDescriptor> experimentDescriptors,
		long expiresAtNanos
	) {
	}

	public record ResolvedExperimentMeta(
		String experimentKey,
		String controlVariant,
		String treatmentVariant,
		boolean builtinCatalog,
		int rolloutPercentage,
		@Nullable String primaryConversionTrackId
	) {
	}

	@Override
	public List<TenantExperimentDescriptor> findActiveExperimentsForTenant(UUID tenantId) {
		if (tenantId == null) {
			return List.of();
		}
		long currentNanos = System.nanoTime();
		CachedTenantExperiments cachedTenantExperiments = registryCache.get(tenantId);
		if (cachedTenantExperiments != null && currentNanos < cachedTenantExperiments.expiresAtNanos()) {
			return cachedTenantExperiments.experimentDescriptors();
		}
		LocalDate currentDateKst = LocalDate.ofInstant(clock.instant(), KST_ZONE);
		List<TenantExperimentDescriptor> activeDescriptors = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> tenantExperimentJpaRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
				.filter(experimentEntity -> experimentEntity.isActiveForAssignment(currentDateKst))
				.map(experimentEntity -> new TenantExperimentDescriptor(
					experimentEntity.getExperimentKey(),
					experimentEntity.getControlVariant(),
					experimentEntity.getTreatmentVariant(),
					experimentEntity.getRolloutPercentage()
				))
				.toList()
		);
		if (registryCache.size() >= MAX_CACHE_ENTRIES) {
			registryCache.clear();
		}
		registryCache.put(tenantId, new CachedTenantExperiments(activeDescriptors, currentNanos + CACHE_TTL_NANOS));
		return activeDescriptors;
	}

	public void evictTenantCache(UUID tenantId) {
		registryCache.remove(tenantId);
	}

	public ResolvedExperimentMeta resolveExperimentForTenant(UUID tenantId, @Nullable String requestedExperimentKey) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		String normalizedExperimentKey = (requestedExperimentKey == null || requestedExperimentKey.isBlank())
			? UxAnalyticsService.DEFAULT_EXPERIMENT_KEY
			: requestedExperimentKey.trim().toLowerCase(Locale.ROOT);
		FeatureFlagDefinition builtinDefinition = featureFlagService.provider().definitions().get(normalizedExperimentKey);
		if (builtinDefinition != null) {
			if (builtinDefinition.category() == FeatureKey.Category.EXPERIMENT && builtinDefinition.exposeInCapabilities()) {
				int effectiveRolloutPercentage = tenantTransactionExecutor.executeAsTenantReadOnly(
					tenantId,
					() -> overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedExperimentKey)
						.map(ExperimentRolloutOverrideEntity::getRolloutPercentage)
						.orElseGet(() -> featureFlagService.defaultExperimentRolloutPercentage(normalizedExperimentKey))
				);
				return new ResolvedExperimentMeta(
					normalizedExperimentKey,
					builtinDefinition.disabledVariant(),
					builtinDefinition.enabledVariant(),
					true,
					effectiveRolloutPercentage,
					null
				);
			}
			throw new IllegalArgumentException("Unknown experimentKey: " + normalizedExperimentKey);
		}
		Optional<TenantAbExperimentEntity> customExperiment = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedExperimentKey)
		);
		if (customExperiment.isPresent()) {
			TenantAbExperimentEntity experimentEntity = customExperiment.get();
			return new ResolvedExperimentMeta(
				experimentEntity.getExperimentKey(),
				experimentEntity.getControlVariant(),
				experimentEntity.getTreatmentVariant(),
				false,
				experimentEntity.getRolloutPercentage(),
				experimentEntity.getPrimaryConversionTrackId()
			);
		}
		throw new IllegalArgumentException("Unknown experimentKey: " + normalizedExperimentKey);
	}

	public List<UxAnalyticsViews.TenantAbExperimentView> listExperiments(UUID tenantId) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		Instant currentInstant = clock.instant();
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			List<UxAnalyticsViews.TenantAbExperimentView> experiments = new ArrayList<>();
			for (FeatureFlagDefinition flagDefinition : featureFlagService.provider().definitions().values()) {
				if (flagDefinition.category() != FeatureKey.Category.EXPERIMENT || !flagDefinition.exposeInCapabilities()) {
					continue;
				}
				experiments.add(buildBuiltinCatalogExperimentView(tenantId, featureFlagService, flagDefinition, currentInstant));
			}
			for (TenantAbExperimentEntity customExperiment : tenantExperimentJpaRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)) {
				experiments.add(toExperimentView(customExperiment));
			}
			return List.copyOf(experiments);
		});
	}

	public UxAnalyticsViews.TenantAbExperimentView createExperiment(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorLabel,
		String actorRole,
		UxAnalyticsViews.CreateTenantExperimentRequest createRequest
	) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		String normalizedExperimentKey = createRequest.experimentKey().trim().toLowerCase(Locale.ROOT);
		if (featureFlagService.provider().definitions().containsKey(normalizedExperimentKey)) {
			throw new IllegalArgumentException("Experiment key collides with built-in catalog key: " + normalizedExperimentKey);
		}
		int initialRolloutPercentage = createRequest.rolloutPercentage() == null ? 50 : createRequest.rolloutPercentage();
		String targetRoute = normalizeTargetRoute(createRequest.targetRoute());
		String controlVariantName = normalizeVariantName(createRequest.controlVariant(), "control");
		String treatmentVariantName = normalizeVariantName(createRequest.treatmentVariant(), "treatment");
		String controlPayloadJson = serializePayloadMap(createRequest.controlPayload());
		String treatmentPayloadJson = serializePayloadMap(createRequest.treatmentPayload());
		String normalizedActorLabel = normalizeActorLabel(actorLabel);
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity savedExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("tenant-experiments:" + tenantId);
			if (tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedExperimentKey).isPresent()) {
				throw new IllegalArgumentException("Experiment already exists for tenant: " + normalizedExperimentKey);
			}
			if (tenantExperimentJpaRepository.countByTenantId(tenantId) >= MAX_CUSTOM_EXPERIMENTS_PER_TENANT) {
				throw new IllegalStateException(
					"Maximum custom A/B experiments per tenant reached (" + MAX_CUSTOM_EXPERIMENTS_PER_TENANT + ")"
				);
			}
			TenantAbExperimentEntity newExperimentEntity = new TenantAbExperimentEntity(
				UUID.randomUUID(),
				tenantId,
				normalizedExperimentKey,
				createRequest.name(),
				createRequest.hypothesis(),
				targetRoute,
				createRequest.primaryConversionTrackId(),
				controlVariantName,
				treatmentVariantName,
				initialRolloutPercentage,
				createRequest.expiresAt(),
				controlPayloadJson,
				treatmentPayloadJson,
				normalizedActorLabel,
				currentInstant
			);
			TenantAbExperimentEntity persistedExperiment = tenantExperimentJpaRepository.saveAndFlush(newExperimentEntity);
			recordRegistryAudit(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				"EXPERIMENT_CREATED",
				normalizedExperimentKey,
				"experimentKey=" + normalizedExperimentKey + ", route=" + targetRoute + ", rollout=" + initialRolloutPercentage + "%"
			);
			return persistedExperiment;
		});

		evictTenantCache(tenantId);
		return toExperimentView(savedExperiment);
	}

	public UxAnalyticsViews.TenantAbExperimentView updateExperiment(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorLabel,
		String actorRole,
		String requestedExperimentKey,
		UxAnalyticsViews.UpdateTenantExperimentRequest updateRequest
	) {
		ResolvedExperimentMeta resolvedExperiment = requireMutableCustomExperiment(
			tenantId,
			requestedExperimentKey,
			"Built-in catalog experiment metadata cannot be modified: "
		);
		String normalizedActorLabel = normalizeActorLabel(actorLabel);
		String targetRoute = normalizeTargetRoute(updateRequest.targetRoute());
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity updatedExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			TenantAbExperimentEntity experimentEntity = lockAndLoadCustomExperiment(tenantId, resolvedExperiment.experimentKey());
			String nextControlPayloadJson = updateRequest.controlPayload() == null
				? experimentEntity.getControlPayloadJson()
				: serializePayloadMap(updateRequest.controlPayload());
			String nextTreatmentPayloadJson = updateRequest.treatmentPayload() == null
				? experimentEntity.getTreatmentPayloadJson()
				: serializePayloadMap(updateRequest.treatmentPayload());
			experimentEntity.updateMetadata(
				updateRequest.name(),
				updateRequest.hypothesis(),
				targetRoute,
				updateRequest.primaryConversionTrackId(),
				updateRequest.expiresAt(),
				nextControlPayloadJson,
				nextTreatmentPayloadJson,
				normalizedActorLabel,
				currentInstant
			);
			TenantAbExperimentEntity persistedExperiment = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
			recordRegistryAudit(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				"EXPERIMENT_METADATA_UPDATED",
				resolvedExperiment.experimentKey(),
				"experimentKey=" + resolvedExperiment.experimentKey() + ", route=" + targetRoute
			);
			return persistedExperiment;
		});

		evictTenantCache(tenantId);
		return toExperimentView(updatedExperiment);
	}

	public UxAnalyticsViews.TenantAbExperimentView archiveExperiment(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorLabel,
		String actorRole,
		String requestedExperimentKey,
		UxAnalyticsViews.@Nullable ExperimentLifecycleRequest lifecycleRequest
	) {
		ResolvedExperimentMeta resolvedExperiment = requireMutableCustomExperiment(
			tenantId,
			requestedExperimentKey,
			"Built-in catalog experiment cannot be archived: "
		);
		String normalizedActorLabel = normalizeActorLabel(actorLabel);
		String auditReason = extractLifecycleReason(lifecycleRequest, "operator-archive");
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity archivedExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			TenantAbExperimentEntity experimentEntity = lockAndLoadCustomExperiment(tenantId, resolvedExperiment.experimentKey());
			experimentEntity.archive(normalizedActorLabel, currentInstant);
			TenantAbExperimentEntity persistedExperiment = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
			recordRegistryAudit(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				"EXPERIMENT_ARCHIVED",
				resolvedExperiment.experimentKey(),
				"experimentKey=" + resolvedExperiment.experimentKey() + ", reason=" + auditReason
			);
			return persistedExperiment;
		});

		evictTenantCache(tenantId);
		return toExperimentView(archivedExperiment);
	}

	public UxAnalyticsViews.TenantAbExperimentView restoreExperiment(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorLabel,
		String actorRole,
		String requestedExperimentKey,
		UxAnalyticsViews.@Nullable ExperimentLifecycleRequest lifecycleRequest
	) {
		ResolvedExperimentMeta resolvedExperiment = requireMutableCustomExperiment(
			tenantId,
			requestedExperimentKey,
			"Built-in catalog experiment cannot be restored: "
		);
		int restoredRolloutPercentage = (lifecycleRequest != null && lifecycleRequest.rolloutPercentage() != null)
			? lifecycleRequest.rolloutPercentage()
			: 50;
		String normalizedActorLabel = normalizeActorLabel(actorLabel);
		String auditReason = extractLifecycleReason(lifecycleRequest, "operator-restore");
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity restoredExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			TenantAbExperimentEntity experimentEntity = lockAndLoadCustomExperiment(tenantId, resolvedExperiment.experimentKey());
			experimentEntity.restore(restoredRolloutPercentage, normalizedActorLabel, currentInstant);
			TenantAbExperimentEntity persistedExperiment = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
			recordRegistryAudit(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				"EXPERIMENT_RESTORED",
				resolvedExperiment.experimentKey(),
				"experimentKey=" + resolvedExperiment.experimentKey()
					+ ", rolloutPercentage=" + restoredRolloutPercentage
					+ ", reason=" + auditReason
			);
			return persistedExperiment;
		});

		evictTenantCache(tenantId);
		return toExperimentView(restoredExperiment);
	}

	private ResolvedExperimentMeta requireMutableCustomExperiment(
		UUID tenantId,
		String requestedExperimentKey,
		String builtinErrorPrefix
	) {
		ResolvedExperimentMeta resolvedExperiment = resolveExperimentForTenant(tenantId, requestedExperimentKey);
		if (resolvedExperiment.builtinCatalog()) {
			throw new IllegalArgumentException(builtinErrorPrefix + resolvedExperiment.experimentKey());
		}
		return resolvedExperiment;
	}

	private TenantAbExperimentEntity lockAndLoadCustomExperiment(UUID tenantId, String experimentKey) {
		tenantTransactionExecutor.acquireAdvisoryXactLock("experiment-rollout:" + tenantId + ":" + experimentKey);
		return tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, experimentKey)
			.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + experimentKey));
	}

	private UxAnalyticsViews.TenantAbExperimentView buildBuiltinCatalogExperimentView(
		UUID tenantId,
		FeatureFlagService featureFlagService,
		FeatureFlagDefinition flagDefinition,
		Instant currentInstant
	) {
		Optional<ExperimentRolloutOverrideEntity> rolloutOverride =
			overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, flagDefinition.key());
		int rolloutPercentage = rolloutOverride.map(ExperimentRolloutOverrideEntity::getRolloutPercentage)
			.orElseGet(() -> featureFlagService.defaultExperimentRolloutPercentage(flagDefinition.key()));
		String rolloutStatus = rolloutOverride.map(ExperimentRolloutOverrideEntity::getStatus)
			.orElse(ExperimentRolloutOverrideEntity.STATUS_RUNNING);
		String updatedBy = rolloutOverride.map(ExperimentRolloutOverrideEntity::getUpdatedBy).orElse("system-config");
		Instant updatedAt = rolloutOverride.map(ExperimentRolloutOverrideEntity::getUpdatedAt).orElse(currentInstant);
		long version = rolloutOverride.map(ExperimentRolloutOverrideEntity::getVersion).orElse(0L);
		UUID deterministicCatalogId = UUID.nameUUIDFromBytes(
			(tenantId + ":" + flagDefinition.key()).getBytes(StandardCharsets.UTF_8)
		);
		String experimentHypothesis = flagDefinition.description().isBlank()
			? "대시보드 정산 인사이트 배너·빠른 작업 카드 노출에 따른 전환율 비교"
			: flagDefinition.description();
		return new UxAnalyticsViews.TenantAbExperimentView(
			deterministicCatalogId,
			tenantId,
			flagDefinition.key(),
			"대시보드 정산 인사이트 레이아웃 기본 실험",
			experimentHypothesis,
			"/",
			"ab-treatment-recon-cta",
			flagDefinition.disabledVariant(),
			flagDefinition.enabledVariant(),
			rolloutPercentage,
			rolloutStatus,
			"BUILTIN_CATALOG",
			flagDefinition.expiresAt(),
			Map.of(),
			Map.of(),
			"system-config",
			updatedBy,
			rolloutOverride.map(ExperimentRolloutOverrideEntity::getCreatedAt).orElse(currentInstant),
			updatedAt,
			version
		);
	}

	private void recordRegistryAudit(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String normalizedActorLabel,
		String actorRole,
		String actionCode,
		String experimentKey,
		String detail
	) {
		securityAuditService.recordWithinTenantTransaction(
			tenantId,
			actorUserId,
			normalizedActorLabel,
			actorRole,
			SecurityAuditService.CATEGORY_ACCESS_CONTROL,
			actionCode,
			"TENANT_AB_EXPERIMENT",
			experimentKey,
			SecurityAuditService.OUTCOME_SUCCESS,
			detail
		);
	}

	private FeatureFlagService requireFeatureFlagService() {
		FeatureFlagService featureFlagService = featureFlagServiceProvider.getIfAvailable();
		if (featureFlagService == null) {
			throw new IllegalStateException("FeatureFlagService is not available");
		}
		return featureFlagService;
	}

	private UxAnalyticsViews.TenantAbExperimentView toExperimentView(TenantAbExperimentEntity experimentEntity) {
		return new UxAnalyticsViews.TenantAbExperimentView(
			experimentEntity.getId(),
			experimentEntity.getTenantId(),
			experimentEntity.getExperimentKey(),
			experimentEntity.getName(),
			experimentEntity.getHypothesis(),
			experimentEntity.getTargetRoute(),
			experimentEntity.getPrimaryConversionTrackId(),
			experimentEntity.getControlVariant(),
			experimentEntity.getTreatmentVariant(),
			experimentEntity.getRolloutPercentage(),
			experimentEntity.getStatus(),
			"TENANT_CUSTOM",
			experimentEntity.getExpiresAt(),
			deserializePayloadMap(experimentEntity.getControlPayloadJson()),
			deserializePayloadMap(experimentEntity.getTreatmentPayloadJson()),
			experimentEntity.getCreatedBy(),
			experimentEntity.getUpdatedBy(),
			experimentEntity.getCreatedAt(),
			experimentEntity.getUpdatedAt(),
			experimentEntity.getVersion()
		);
	}

	private String serializePayloadMap(@Nullable Map<String, String> payloadMap) {
		if (payloadMap == null || payloadMap.isEmpty()) {
			return "{}";
		}
		return objectMapper.writeValueAsString(new LinkedHashMap<>(payloadMap));
	}

	private Map<String, String> deserializePayloadMap(@Nullable String rawPayloadJson) {
		if (rawPayloadJson == null || rawPayloadJson.isBlank() || "{}".equals(rawPayloadJson.trim())) {
			return Map.of();
		}
		try {
			Map<String, String> parsedMap = objectMapper.readValue(rawPayloadJson, STRING_MAP_TYPE);
			return parsedMap == null ? Map.of() : Map.copyOf(parsedMap);
		} catch (RuntimeException ignored) {
			return Map.of();
		}
	}

	private static String normalizeTargetRoute(@Nullable String rawTargetRoute) {
		return (rawTargetRoute == null || rawTargetRoute.isBlank()) ? "/" : rawTargetRoute.trim();
	}

	private static String normalizeVariantName(@Nullable String rawVariantName, String fallbackVariant) {
		return (rawVariantName == null || rawVariantName.isBlank())
			? fallbackVariant
			: rawVariantName.trim().toLowerCase(Locale.ROOT);
	}

	private static String normalizeActorLabel(@Nullable String rawActorLabel) {
		return (rawActorLabel == null || rawActorLabel.isBlank()) ? "tenant-admin" : rawActorLabel.trim();
	}

	private static String extractLifecycleReason(
		UxAnalyticsViews.@Nullable ExperimentLifecycleRequest lifecycleRequest,
		String defaultReason
	) {
		if (lifecycleRequest != null && lifecycleRequest.reason() != null && !lifecycleRequest.reason().isBlank()) {
			return lifecycleRequest.reason().trim();
		}
		return defaultReason;
	}
}
