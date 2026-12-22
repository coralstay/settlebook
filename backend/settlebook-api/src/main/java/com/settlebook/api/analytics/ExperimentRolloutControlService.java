// ---
// title: settlebook-api/analytics/ExperimentRolloutControlService
// description: '테넌트별 동적 A/B 실험 설계 등록(V16)과 런타임 트래픽 비율(0~100%)·승격·롤백 제어(V14/V16) 및 OpenFeature 조회 포트 구현 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 각 B2B 테넌트 ID가 코드 수정·재배포 없이 자체 A/B 실험을 동적으로 설계·등록하고,
//   기본 실험과 커스텀 실험 모두의 트래픽 비율·승격(100%)·롤백(0%)을 즉시 제어·감사할 수 있어야 한다.
// [동작] ExperimentRolloutOverrideLookup과 TenantExperimentRegistryLookup 포트를 모두 구현해 2초 상한 캐시로
//   OpenFeature 평가에 주입하고, listExperiments/createExperiment/getControl/updateControl에서
//   자문 락·JPA 낙관적 잠금·SecurityAuditService 원자 기록 후 캐시를 즉시 무효화한다.
// [확인] UxAnalyticsIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 테넌트당 커스텀 A/B 실험 등록은 최대 50건으로 제한하며 다중 인스턴스 캐시 전파 지연은 최대 2초이다.

package com.settlebook.api.analytics;

import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.analytics.ExperimentRolloutOverrideEntity;
import com.settlebook.api.domain.analytics.ExperimentRolloutOverrideJpaRepository;
import com.settlebook.api.domain.analytics.TenantAbExperimentEntity;
import com.settlebook.api.domain.analytics.TenantAbExperimentJpaRepository;
import com.settlebook.api.feature.ExperimentRolloutOverrideLookup;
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
import java.util.OptionalInt;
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
public class ExperimentRolloutControlService implements ExperimentRolloutOverrideLookup, TenantExperimentRegistryLookup {

	private static final long CACHE_TTL_NANOS = 2_000_000_000L;
	private static final int MAX_CACHE_ENTRIES = 2_000;
	private static final int MAX_CUSTOM_EXPERIMENTS_PER_TENANT = 50;
	private static final ZoneId KST_ZONE = ZoneId.of("Asia/Seoul");

	private final ExperimentRolloutOverrideJpaRepository overrideJpaRepository;
	private final TenantAbExperimentJpaRepository tenantExperimentJpaRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ObjectProvider<FeatureFlagService> featureFlagServiceProvider;
	private final SecurityAuditService securityAuditService;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {
	};

	private final Map<String, CachedRolloutOverride> overrideCache = new ConcurrentHashMap<>();
	private final Map<UUID, CachedTenantExperiments> registryCache = new ConcurrentHashMap<>();

	private record CachedRolloutOverride(OptionalInt rolloutPercentage, long expiresAtNanos) {
	}

	private record CachedTenantExperiments(List<TenantExperimentDescriptor> experimentDescriptors, long expiresAtNanos) {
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
	public OptionalInt findRolloutPercentage(UUID tenantId, String experimentKey) {
		if (tenantId == null || experimentKey == null || experimentKey.isBlank()) {
			return OptionalInt.empty();
		}
		String normalizedExperimentKey = experimentKey.trim().toLowerCase(Locale.ROOT);
		String cacheKey = tenantId + ":" + normalizedExperimentKey;
		long currentNanos = System.nanoTime();
		CachedRolloutOverride cachedOverride = overrideCache.get(cacheKey);
		if (cachedOverride != null && currentNanos < cachedOverride.expiresAtNanos()) {
			return cachedOverride.rolloutPercentage();
		}
		OptionalInt loadedPercentage = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedExperimentKey)
				.map(overrideEntity -> OptionalInt.of(overrideEntity.getRolloutPercentage()))
				.orElseGet(OptionalInt::empty)
		);
		if (overrideCache.size() >= MAX_CACHE_ENTRIES) {
			overrideCache.clear();
		}
		overrideCache.put(cacheKey, new CachedRolloutOverride(loadedPercentage, currentNanos + CACHE_TTL_NANOS));
		return loadedPercentage;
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

	public ResolvedExperimentMeta resolveExperimentForTenant(UUID tenantId, @Nullable String requestedExperimentKey) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		String normalizedExperimentKey = (requestedExperimentKey == null || requestedExperimentKey.isBlank())
			? UxAnalyticsService.DEFAULT_EXPERIMENT_KEY
			: requestedExperimentKey.trim().toLowerCase(Locale.ROOT);
		FeatureFlagDefinition builtinDefinition = featureFlagService.provider().definitions().get(normalizedExperimentKey);
		if (builtinDefinition != null) {
			if (builtinDefinition.category() == FeatureKey.Category.EXPERIMENT && builtinDefinition.exposeInCapabilities()) {
				int effectiveRolloutPercentage = findRolloutPercentage(tenantId, normalizedExperimentKey)
					.orElseGet(() -> featureFlagService.defaultExperimentRolloutPercentage(normalizedExperimentKey));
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
				experiments.add(new UxAnalyticsViews.TenantAbExperimentView(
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
				));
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
		String targetRoute = (createRequest.targetRoute() == null || createRequest.targetRoute().isBlank())
			? "/"
			: createRequest.targetRoute().trim();
		String controlVariantName = (createRequest.controlVariant() == null || createRequest.controlVariant().isBlank())
			? "control"
			: createRequest.controlVariant().trim().toLowerCase(Locale.ROOT);
		String treatmentVariantName = (createRequest.treatmentVariant() == null || createRequest.treatmentVariant().isBlank())
			? "treatment"
			: createRequest.treatmentVariant().trim().toLowerCase(Locale.ROOT);
		String controlPayloadJson = serializePayloadMap(createRequest.controlPayload());
		String treatmentPayloadJson = serializePayloadMap(createRequest.treatmentPayload());
		String normalizedActorLabel = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();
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
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"EXPERIMENT_CREATED",
				"TENANT_AB_EXPERIMENT",
				normalizedExperimentKey,
				SecurityAuditService.OUTCOME_SUCCESS,
				"experimentKey=" + normalizedExperimentKey + ", route=" + targetRoute + ", rollout=" + initialRolloutPercentage + "%"
			);
			return persistedExperiment;
		});

		registryCache.remove(tenantId);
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
		ResolvedExperimentMeta resolvedExperiment = resolveExperimentForTenant(tenantId, requestedExperimentKey);
		if (resolvedExperiment.builtinCatalog()) {
			throw new IllegalArgumentException("Built-in catalog experiment metadata cannot be modified: " + resolvedExperiment.experimentKey());
		}
		String normalizedActorLabel = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();
		String targetRoute = (updateRequest.targetRoute() == null || updateRequest.targetRoute().isBlank())
			? "/"
			: updateRequest.targetRoute().trim();
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity updatedExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock(
				"experiment-rollout:" + tenantId + ":" + resolvedExperiment.experimentKey()
			);
			TenantAbExperimentEntity experimentEntity = tenantExperimentJpaRepository
				.findByTenantIdAndExperimentKey(tenantId, resolvedExperiment.experimentKey())
				.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + resolvedExperiment.experimentKey()));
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
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"EXPERIMENT_METADATA_UPDATED",
				"TENANT_AB_EXPERIMENT",
				resolvedExperiment.experimentKey(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"experimentKey=" + resolvedExperiment.experimentKey() + ", route=" + targetRoute
			);
			return persistedExperiment;
		});

		registryCache.remove(tenantId);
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
		ResolvedExperimentMeta resolvedExperiment = resolveExperimentForTenant(tenantId, requestedExperimentKey);
		if (resolvedExperiment.builtinCatalog()) {
			throw new IllegalArgumentException("Built-in catalog experiment cannot be archived: " + resolvedExperiment.experimentKey());
		}
		String normalizedActorLabel = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();
		String auditReason = (lifecycleRequest != null && lifecycleRequest.reason() != null && !lifecycleRequest.reason().isBlank())
			? lifecycleRequest.reason().trim()
			: "operator-archive";
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity archivedExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock(
				"experiment-rollout:" + tenantId + ":" + resolvedExperiment.experimentKey()
			);
			TenantAbExperimentEntity experimentEntity = tenantExperimentJpaRepository
				.findByTenantIdAndExperimentKey(tenantId, resolvedExperiment.experimentKey())
				.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + resolvedExperiment.experimentKey()));
			experimentEntity.archive(normalizedActorLabel, currentInstant);
			TenantAbExperimentEntity persistedExperiment = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"EXPERIMENT_ARCHIVED",
				"TENANT_AB_EXPERIMENT",
				resolvedExperiment.experimentKey(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"experimentKey=" + resolvedExperiment.experimentKey() + ", reason=" + auditReason
			);
			return persistedExperiment;
		});

		registryCache.remove(tenantId);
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
		ResolvedExperimentMeta resolvedExperiment = resolveExperimentForTenant(tenantId, requestedExperimentKey);
		if (resolvedExperiment.builtinCatalog()) {
			throw new IllegalArgumentException("Built-in catalog experiment cannot be restored: " + resolvedExperiment.experimentKey());
		}
		int restoredRolloutPercentage = (lifecycleRequest != null && lifecycleRequest.rolloutPercentage() != null)
			? lifecycleRequest.rolloutPercentage()
			: 50;
		String normalizedActorLabel = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();
		String auditReason = (lifecycleRequest != null && lifecycleRequest.reason() != null && !lifecycleRequest.reason().isBlank())
			? lifecycleRequest.reason().trim()
			: "operator-restore";
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity restoredExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock(
				"experiment-rollout:" + tenantId + ":" + resolvedExperiment.experimentKey()
			);
			TenantAbExperimentEntity experimentEntity = tenantExperimentJpaRepository
				.findByTenantIdAndExperimentKey(tenantId, resolvedExperiment.experimentKey())
				.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + resolvedExperiment.experimentKey()));
			experimentEntity.restore(restoredRolloutPercentage, normalizedActorLabel, currentInstant);
			TenantAbExperimentEntity persistedExperiment = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"EXPERIMENT_RESTORED",
				"TENANT_AB_EXPERIMENT",
				resolvedExperiment.experimentKey(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"experimentKey=" + resolvedExperiment.experimentKey()
					+ ", rolloutPercentage=" + restoredRolloutPercentage
					+ ", reason=" + auditReason
			);
			return persistedExperiment;
		});

		registryCache.remove(tenantId);
		return toExperimentView(restoredExperiment);
	}

	public UxAnalyticsViews.ExperimentRolloutControlView getControl(
		UUID tenantId,
		@Nullable String requestedExperimentKey
	) {
		ResolvedExperimentMeta resolvedExperiment = resolveExperimentForTenant(tenantId, requestedExperimentKey);
		if (!resolvedExperiment.builtinCatalog()) {
			TenantAbExperimentEntity customExperiment = tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, resolvedExperiment.experimentKey())
					.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + resolvedExperiment.experimentKey()))
			);
			return toControlView(customExperiment);
		}
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		Optional<ExperimentRolloutOverrideEntity> existingOverride = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, resolvedExperiment.experimentKey())
		);
		if (existingOverride.isPresent()) {
			return toControlView(existingOverride.get());
		}
		int defaultRolloutPercentage = featureFlagService.defaultExperimentRolloutPercentage(resolvedExperiment.experimentKey());
		return new UxAnalyticsViews.ExperimentRolloutControlView(
			resolvedExperiment.experimentKey(),
			defaultRolloutPercentage,
			ExperimentRolloutOverrideEntity.STATUS_RUNNING,
			"DEFAULT_CONFIG",
			"기본 OpenFeature 설정 비율 적용 중",
			"system-config",
			clock.instant(),
			0L
		);
	}

	public UxAnalyticsViews.ExperimentRolloutControlView updateControl(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorLabel,
		String actorRole,
		@Nullable String requestedExperimentKey,
		UxAnalyticsViews.UpdateExperimentRolloutRequest updateRequest
	) {
		ResolvedExperimentMeta resolvedExperiment = resolveExperimentForTenant(tenantId, requestedExperimentKey);
		ResolvedRolloutAction resolvedAction = resolveAction(updateRequest);
		Instant currentInstant = clock.instant();
		String normalizedActorLabel = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();

		if (!resolvedExperiment.builtinCatalog()) {
			TenantAbExperimentEntity updatedCustomExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
				tenantTransactionExecutor.acquireAdvisoryXactLock(
					"experiment-rollout:" + tenantId + ":" + resolvedExperiment.experimentKey()
				);
				TenantAbExperimentEntity experimentEntity = tenantExperimentJpaRepository
					.findByTenantIdAndExperimentKey(tenantId, resolvedExperiment.experimentKey())
					.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + resolvedExperiment.experimentKey()));
				experimentEntity.applyRollout(
					resolvedAction.rolloutPercentage(),
					resolvedAction.status(),
					normalizedActorLabel,
					currentInstant
				);
				TenantAbExperimentEntity persistedExperiment = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
				recordRolloutAudit(
					tenantId,
					actorUserId,
					normalizedActorLabel,
					actorRole,
					resolvedExperiment.experimentKey(),
					updateRequest,
					resolvedAction
				);
				return persistedExperiment;
			});
			registryCache.remove(tenantId);
			return toControlView(updatedCustomExperiment);
		}

		ExperimentRolloutOverrideEntity savedOverride = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock(
				"experiment-rollout:" + tenantId + ":" + resolvedExperiment.experimentKey()
			);
			Optional<ExperimentRolloutOverrideEntity> existingOverride =
				overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, resolvedExperiment.experimentKey());
			ExperimentRolloutOverrideEntity overrideEntity;
			if (existingOverride.isPresent()) {
				overrideEntity = existingOverride.get();
				overrideEntity.applyRollout(
					resolvedAction.rolloutPercentage(),
					resolvedAction.status(),
					updateRequest.reason(),
					normalizedActorLabel,
					currentInstant
				);
			} else {
				overrideEntity = new ExperimentRolloutOverrideEntity(
					UUID.randomUUID(),
					tenantId,
					resolvedExperiment.experimentKey(),
					resolvedAction.rolloutPercentage(),
					resolvedAction.status(),
					updateRequest.reason(),
					normalizedActorLabel,
					currentInstant
				);
			}
			ExperimentRolloutOverrideEntity persistedOverride = overrideJpaRepository.saveAndFlush(overrideEntity);
			recordRolloutAudit(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				resolvedExperiment.experimentKey(),
				updateRequest,
				resolvedAction
			);
			return persistedOverride;
		});

		overrideCache.remove(tenantId + ":" + resolvedExperiment.experimentKey());
		return toControlView(savedOverride);
	}

	private void recordRolloutAudit(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String normalizedActorLabel,
		String actorRole,
		String experimentKey,
		UxAnalyticsViews.UpdateExperimentRolloutRequest updateRequest,
		ResolvedRolloutAction resolvedAction
	) {
		String auditDetail = "experimentKey=" + experimentKey
			+ ", action=" + updateRequest.action()
			+ ", rolloutPercentage=" + resolvedAction.rolloutPercentage()
			+ ", status=" + resolvedAction.status()
			+ (updateRequest.reason() != null && !updateRequest.reason().isBlank()
				? ", reason=" + updateRequest.reason().trim()
				: "");
		securityAuditService.recordWithinTenantTransaction(
			tenantId,
			actorUserId,
			normalizedActorLabel,
			actorRole,
			SecurityAuditService.CATEGORY_ACCESS_CONTROL,
			resolvedAction.auditAction(),
			"EXPERIMENT_ROLLOUT",
			experimentKey,
			SecurityAuditService.OUTCOME_SUCCESS,
			auditDetail
		);
	}

	private record ResolvedRolloutAction(int rolloutPercentage, String status, String auditAction) {
	}

	private static ResolvedRolloutAction resolveAction(UxAnalyticsViews.UpdateExperimentRolloutRequest updateRequest) {
		return switch (updateRequest.action()) {
			case "PROMOTE_TREATMENT" -> new ResolvedRolloutAction(
				100,
				ExperimentRolloutOverrideEntity.STATUS_PROMOTED_TREATMENT,
				"EXPERIMENT_PROMOTED"
			);
			case "ROLLBACK_CONTROL" -> new ResolvedRolloutAction(
				0,
				ExperimentRolloutOverrideEntity.STATUS_ROLLED_BACK_CONTROL,
				"EXPERIMENT_ROLLED_BACK"
			);
			case "PAUSE" -> new ResolvedRolloutAction(
				0,
				ExperimentRolloutOverrideEntity.STATUS_PAUSED,
				"EXPERIMENT_PAUSED"
			);
			case "SET_ROLLOUT" -> {
				int targetPercentage = updateRequest.rolloutPercentage() == null ? 50 : updateRequest.rolloutPercentage();
				yield new ResolvedRolloutAction(
					targetPercentage,
					ExperimentRolloutOverrideEntity.STATUS_RUNNING,
					"EXPERIMENT_ROLLOUT_UPDATED"
				);
			}
			default -> throw new IllegalArgumentException("Unsupported control action: " + updateRequest.action());
		};
	}

	private FeatureFlagService requireFeatureFlagService() {
		FeatureFlagService featureFlagService = featureFlagServiceProvider.getIfAvailable();
		if (featureFlagService == null) {
			throw new IllegalStateException("FeatureFlagService is not available");
		}
		return featureFlagService;
	}

	private static UxAnalyticsViews.ExperimentRolloutControlView toControlView(ExperimentRolloutOverrideEntity overrideEntity) {
		return new UxAnalyticsViews.ExperimentRolloutControlView(
			overrideEntity.getExperimentKey(),
			overrideEntity.getRolloutPercentage(),
			overrideEntity.getStatus(),
			"TENANT_DB_OVERRIDE",
			overrideEntity.getReason(),
			overrideEntity.getUpdatedBy(),
			overrideEntity.getUpdatedAt(),
			overrideEntity.getVersion()
		);
	}

	private static UxAnalyticsViews.ExperimentRolloutControlView toControlView(TenantAbExperimentEntity experimentEntity) {
		String controlStatus = UxAnalyticsViews.ALLOWED_CONTROL_STATUSES.contains(experimentEntity.getStatus())
			? experimentEntity.getStatus()
			: ExperimentRolloutOverrideEntity.STATUS_PAUSED;
		String hypothesis = experimentEntity.getHypothesis();
		String truncatedReason = hypothesis.length() > 240 ? hypothesis.substring(0, 240) : hypothesis;
		return new UxAnalyticsViews.ExperimentRolloutControlView(
			experimentEntity.getExperimentKey(),
			experimentEntity.getRolloutPercentage(),
			controlStatus,
			"TENANT_DB_OVERRIDE",
			truncatedReason,
			experimentEntity.getUpdatedBy(),
			experimentEntity.getUpdatedAt(),
			experimentEntity.getVersion()
		);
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
}
