// ---
// title: settlebook-api/analytics/application/TenantExperimentRegistryService
// description: '테넌트별 동적 A/B 실험 설계 레지스트리(V16~V18) 수명 주기 CRUD 및 OpenFeature 조회 포트 구현 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 실험 설계 CRUD(등록·수정·보관·복구)와 런타임 롤아웃 비율 제어(V14)를 분리하고,
//   JSONB 슬롯 코덱·뷰 매핑은 TenantExperimentPayloadCodec으로 위임해 응집도와 가독성을 높인다.
// [동작] TenantExperimentRegistryLookup 포트를 2초 상한 캐시로 구현해 OpenFeature 코호트 평가에 활성 커스텀 실험을
//   공급하고, list/create/update/archive/restore 트랜잭션마다 행 수준 보안·자문 잠금·SecurityAuditService를 원자 실행한다.
// [확인] UxAnalyticsIntegrationTest, ArchitectureBoundaryTest, DtoContractGuardTest 및 OpenApiContractSnapshotTest로 검증한다.
// [한계] 테넌트당 커스텀 A/B 실험 등록 상한은 50건이며 다중 인스턴스 간 캐시 무효화 지연은 최대 2초이다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.audit.application.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.analytics.infra.persistence.ExperimentRolloutOverrideEntity;
import com.settlebook.api.analytics.infra.persistence.ExperimentRolloutOverrideJpaRepository;
import com.settlebook.api.analytics.infra.persistence.TenantAbExperimentEntity;
import com.settlebook.api.analytics.infra.persistence.TenantAbExperimentJpaRepository;
import com.settlebook.api.feature.domain.FeatureFlagDefinition;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.domain.FeatureKey;
import com.settlebook.api.feature.domain.TenantExperimentRegistryLookup;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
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

@Service
@RequiredArgsConstructor
public class TenantExperimentRegistryService implements TenantExperimentRegistryLookup {

	private static final long CACHE_TTL_NANOS = 2_000_000_000L;
	private static final int MAX_CACHE_ENTRIES = 2_000;
	private static final int MAX_CUSTOM_EXPERIMENTS_PER_TENANT = 50;
	private static final ZoneId KST_ZONE = ZoneId.of("Asia/Seoul");

	private final TenantAbExperimentJpaRepository tenantExperimentJpaRepository;
	private final ExperimentRolloutOverrideJpaRepository overrideJpaRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ObjectProvider<FeatureFlagService> featureFlagServiceProvider;
	private final SecurityAuditService securityAuditService;
	private final TenantExperimentPayloadCodec payloadCodec;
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
		CachedTenantExperiments cached = registryCache.get(tenantId);
		if (cached != null && currentNanos < cached.expiresAtNanos()) {
			return cached.experimentDescriptors();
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
		FeatureFlagDefinition builtinDefinition = featureFlagService.definitionRegistry().definitions().get(normalizedExperimentKey);
		if (builtinDefinition != null) {
			return resolveBuiltinExperimentMeta(tenantId, featureFlagService, builtinDefinition, normalizedExperimentKey);
		}
		return resolveCustomExperimentMeta(tenantId, normalizedExperimentKey);
	}

	public List<UxAnalyticsViews.TenantAbExperimentView> listExperiments(UUID tenantId) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		Instant currentInstant = clock.instant();
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			List<UxAnalyticsViews.TenantAbExperimentView> experiments = new ArrayList<>();
			for (FeatureFlagDefinition flagDefinition : featureFlagService.definitionRegistry().definitions().values()) {
				if (flagDefinition.category() != FeatureKey.Category.EXPERIMENT || !flagDefinition.exposeInCapabilities()) {
					continue;
				}
				Optional<ExperimentRolloutOverrideEntity> rolloutOverride =
					overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, flagDefinition.key());
				int defaultRollout = featureFlagService.defaultExperimentRolloutPercentage(flagDefinition.key());
				experiments.add(payloadCodec.toBuiltinCatalogExperimentView(
					tenantId, flagDefinition, rolloutOverride, defaultRollout, currentInstant
				));
			}
			for (TenantAbExperimentEntity customExperiment : tenantExperimentJpaRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)) {
				experiments.add(payloadCodec.toCustomExperimentView(customExperiment));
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
		if (featureFlagService.definitionRegistry().definitions().containsKey(normalizedExperimentKey)) {
			throw new IllegalArgumentException("Experiment key collides with built-in catalog key: " + normalizedExperimentKey);
		}
		String normalizedActorLabel = TenantExperimentPayloadCodec.normalizeActorLabel(actorLabel);
		int initialRolloutPercentage = createRequest.rolloutPercentage() == null ? 50 : createRequest.rolloutPercentage();
		String targetRoute = TenantExperimentPayloadCodec.normalizeTargetRoute(createRequest.targetRoute());
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity savedExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("tenant-experiments:" + tenantId);
			validateCustomExperimentQuotaAndUniqueness(tenantId, normalizedExperimentKey);
			TenantAbExperimentEntity newEntity = buildNewExperimentEntity(
				tenantId, normalizedExperimentKey, targetRoute, initialRolloutPercentage,
				createRequest, normalizedActorLabel, currentInstant
			);
			TenantAbExperimentEntity persisted = tenantExperimentJpaRepository.saveAndFlush(newEntity);
			recordRegistryAudit(
				tenantId, actorUserId, normalizedActorLabel, actorRole,
				"EXPERIMENT_CREATED", normalizedExperimentKey,
				"experimentKey=" + normalizedExperimentKey + ", route=" + targetRoute + ", rollout=" + initialRolloutPercentage + "%"
			);
			return persisted;
		});

		evictTenantCache(tenantId);
		return payloadCodec.toCustomExperimentView(savedExperiment);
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
			tenantId, requestedExperimentKey, "Built-in catalog experiment metadata cannot be modified: "
		);
		String normalizedActorLabel = TenantExperimentPayloadCodec.normalizeActorLabel(actorLabel);
		String targetRoute = TenantExperimentPayloadCodec.normalizeTargetRoute(updateRequest.targetRoute());
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity updatedExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			TenantAbExperimentEntity experimentEntity = lockAndLoadCustomExperiment(tenantId, resolvedExperiment.experimentKey());
			String nextControlPayloadJson = updateRequest.controlPayload() == null
				? experimentEntity.getControlPayloadJson()
				: payloadCodec.serializePayloadMap(updateRequest.controlPayload());
			String nextTreatmentPayloadJson = updateRequest.treatmentPayload() == null
				? experimentEntity.getTreatmentPayloadJson()
				: payloadCodec.serializePayloadMap(updateRequest.treatmentPayload());
			experimentEntity.updateMetadata(
				new TenantAbExperimentEntity.ExperimentDesignSpec(
					updateRequest.name(),
					updateRequest.hypothesis(),
					targetRoute,
					updateRequest.primaryConversionTrackId(),
					updateRequest.expiresAt(),
					nextControlPayloadJson,
					nextTreatmentPayloadJson
				),
				normalizedActorLabel,
				currentInstant
			);
			TenantAbExperimentEntity persisted = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
			recordRegistryAudit(
				tenantId, actorUserId, normalizedActorLabel, actorRole,
				"EXPERIMENT_METADATA_UPDATED", resolvedExperiment.experimentKey(),
				"experimentKey=" + resolvedExperiment.experimentKey() + ", route=" + targetRoute
			);
			return persisted;
		});

		evictTenantCache(tenantId);
		return payloadCodec.toCustomExperimentView(updatedExperiment);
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
			tenantId, requestedExperimentKey, "Built-in catalog experiment cannot be archived: "
		);
		String normalizedActorLabel = TenantExperimentPayloadCodec.normalizeActorLabel(actorLabel);
		String auditReason = TenantExperimentPayloadCodec.extractLifecycleReason(lifecycleRequest, "operator-archive");
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity archivedExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			TenantAbExperimentEntity experimentEntity = lockAndLoadCustomExperiment(tenantId, resolvedExperiment.experimentKey());
			experimentEntity.archive(normalizedActorLabel, currentInstant);
			TenantAbExperimentEntity persisted = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
			recordRegistryAudit(
				tenantId, actorUserId, normalizedActorLabel, actorRole,
				"EXPERIMENT_ARCHIVED", resolvedExperiment.experimentKey(),
				"experimentKey=" + resolvedExperiment.experimentKey() + ", reason=" + auditReason
			);
			return persisted;
		});

		evictTenantCache(tenantId);
		return payloadCodec.toCustomExperimentView(archivedExperiment);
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
			tenantId, requestedExperimentKey, "Built-in catalog experiment cannot be restored: "
		);
		int restoredRolloutPercentage = (lifecycleRequest != null && lifecycleRequest.rolloutPercentage() != null)
			? lifecycleRequest.rolloutPercentage()
			: 50;
		String normalizedActorLabel = TenantExperimentPayloadCodec.normalizeActorLabel(actorLabel);
		String auditReason = TenantExperimentPayloadCodec.extractLifecycleReason(lifecycleRequest, "operator-restore");
		Instant currentInstant = clock.instant();

		TenantAbExperimentEntity restoredExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			TenantAbExperimentEntity experimentEntity = lockAndLoadCustomExperiment(tenantId, resolvedExperiment.experimentKey());
			experimentEntity.restore(restoredRolloutPercentage, normalizedActorLabel, currentInstant);
			TenantAbExperimentEntity persisted = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
			recordRegistryAudit(
				tenantId, actorUserId, normalizedActorLabel, actorRole,
				"EXPERIMENT_RESTORED", resolvedExperiment.experimentKey(),
				"experimentKey=" + resolvedExperiment.experimentKey()
					+ ", rolloutPercentage=" + restoredRolloutPercentage
					+ ", reason=" + auditReason
			);
			return persisted;
		});

		evictTenantCache(tenantId);
		return payloadCodec.toCustomExperimentView(restoredExperiment);
	}

	private ResolvedExperimentMeta resolveBuiltinExperimentMeta(
		UUID tenantId,
		FeatureFlagService featureFlagService,
		FeatureFlagDefinition builtinDefinition,
		String normalizedExperimentKey
	) {
		if (builtinDefinition.category() != FeatureKey.Category.EXPERIMENT || !builtinDefinition.exposeInCapabilities()) {
			throw new IllegalArgumentException("Unknown experimentKey: " + normalizedExperimentKey);
		}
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

	private ResolvedExperimentMeta resolveCustomExperimentMeta(UUID tenantId, String normalizedExperimentKey) {
		TenantAbExperimentEntity experimentEntity = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedExperimentKey)
				.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + normalizedExperimentKey))
		);
		return new ResolvedExperimentMeta(
			experimentEntity.getExperimentKey(),
			experimentEntity.getControlVariant(),
			experimentEntity.getTreatmentVariant(),
			false,
			experimentEntity.getRolloutPercentage(),
			experimentEntity.getPrimaryConversionTrackId()
		);
	}

	private void validateCustomExperimentQuotaAndUniqueness(UUID tenantId, String normalizedExperimentKey) {
		if (tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedExperimentKey).isPresent()) {
			throw new IllegalArgumentException("Experiment already exists for tenant: " + normalizedExperimentKey);
		}
		if (tenantExperimentJpaRepository.countByTenantId(tenantId) >= MAX_CUSTOM_EXPERIMENTS_PER_TENANT) {
			throw new IllegalStateException(
				"Maximum custom A/B experiments per tenant reached (" + MAX_CUSTOM_EXPERIMENTS_PER_TENANT + ")"
			);
		}
	}

	private TenantAbExperimentEntity buildNewExperimentEntity(
		UUID tenantId,
		String normalizedExperimentKey,
		String targetRoute,
		int initialRolloutPercentage,
		UxAnalyticsViews.CreateTenantExperimentRequest createRequest,
		String normalizedActorLabel,
		Instant currentInstant
	) {
		String controlVariantName = TenantExperimentPayloadCodec.normalizeVariantName(createRequest.controlVariant(), "control");
		String treatmentVariantName = TenantExperimentPayloadCodec.normalizeVariantName(createRequest.treatmentVariant(), "treatment");
		return new TenantAbExperimentEntity(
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
			payloadCodec.serializePayloadMap(createRequest.controlPayload()),
			payloadCodec.serializePayloadMap(createRequest.treatmentPayload()),
			normalizedActorLabel,
			currentInstant
		);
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
			AuditEventCommand.withActor(
				AuditEventCommand.AuditActor.of(actorUserId, normalizedActorLabel, actorRole),
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				actionCode,
				"TENANT_AB_EXPERIMENT",
				experimentKey,
				SecurityAuditService.OUTCOME_SUCCESS,
				detail
			)
		);
	}

	private FeatureFlagService requireFeatureFlagService() {
		FeatureFlagService featureFlagService = featureFlagServiceProvider.getIfAvailable();
		if (featureFlagService == null) {
			throw new IllegalStateException("FeatureFlagService is not available");
		}
		return featureFlagService;
	}
}
