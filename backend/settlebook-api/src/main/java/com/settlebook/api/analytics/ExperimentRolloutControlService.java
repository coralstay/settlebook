// ---
// title: settlebook-api/analytics/ExperimentRolloutControlService
// description: '런타임 OpenFeature A/B 트래픽 비율(0~100%)·승격·롤백 제어(V14/V16) 및 ExperimentRolloutOverrideLookup 포트 구현 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 기본 카탈로그 실험(V14)과 테넌트 커스텀 실험(V16) 모두에 대해 코드 재배포 없이 런타임 트래픽 비율 변경,
//   승격(100%), 롤백(0%), 일시 정지를 원자적으로 제어·감사해야 하며, 실험 CRUD 책임은 TenantExperimentRegistryService와 분리한다.
// [동작] ExperimentRolloutOverrideLookup 포트를 2초 상한 캐시로 구현해 OpenFeature 평가에 주입하고,
//   getControl/updateControl에서 자문 잠금·JPA 낙관적 잠금·SecurityAuditService 감사 기록 후 캐시를 즉시 무효화한다.
// [확인] UxAnalyticsIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 Cloud Run 인스턴스 간 캐시 무효화 지연은 최대 2초이며 실험 등록·수정은 TenantExperimentRegistryService가 담당한다.

package com.settlebook.api.analytics;

import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.analytics.ExperimentRolloutOverrideEntity;
import com.settlebook.api.domain.analytics.ExperimentRolloutOverrideJpaRepository;
import com.settlebook.api.domain.analytics.TenantAbExperimentEntity;
import com.settlebook.api.domain.analytics.TenantAbExperimentJpaRepository;
import com.settlebook.api.feature.ExperimentRolloutOverrideLookup;
import com.settlebook.api.feature.FeatureFlagService;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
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

@Service
@RequiredArgsConstructor
public class ExperimentRolloutControlService implements ExperimentRolloutOverrideLookup {

	private static final long CACHE_TTL_NANOS = 2_000_000_000L;
	private static final int MAX_CACHE_ENTRIES = 2_000;

	private final ExperimentRolloutOverrideJpaRepository overrideJpaRepository;
	private final TenantAbExperimentJpaRepository tenantExperimentJpaRepository;
	private final TenantExperimentRegistryService experimentRegistryService;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ObjectProvider<FeatureFlagService> featureFlagServiceProvider;
	private final SecurityAuditService securityAuditService;
	private final Clock clock;

	private final Map<String, CachedRolloutOverride> overrideCache = new ConcurrentHashMap<>();

	private record CachedRolloutOverride(OptionalInt rolloutPercentage, long expiresAtNanos) {
	}

	private record ResolvedRolloutAction(int rolloutPercentage, String status, String auditAction) {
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

	public UxAnalyticsViews.ExperimentRolloutControlView getControl(
		UUID tenantId,
		@Nullable String requestedExperimentKey
	) {
		TenantExperimentRegistryService.ResolvedExperimentMeta resolvedExperiment =
			experimentRegistryService.resolveExperimentForTenant(tenantId, requestedExperimentKey);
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
		TenantExperimentRegistryService.ResolvedExperimentMeta resolvedExperiment =
			experimentRegistryService.resolveExperimentForTenant(tenantId, requestedExperimentKey);
		ResolvedRolloutAction resolvedAction = resolveAction(updateRequest);
		Instant currentInstant = clock.instant();
		String normalizedActorLabel = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();

		if (!resolvedExperiment.builtinCatalog()) {
			return updateCustomExperimentRollout(
				tenantId,
				actorUserId,
				normalizedActorLabel,
				actorRole,
				resolvedExperiment.experimentKey(),
				updateRequest,
				resolvedAction,
				currentInstant
			);
		}
		return updateBuiltinOverrideRollout(
			tenantId,
			actorUserId,
			normalizedActorLabel,
			actorRole,
			resolvedExperiment.experimentKey(),
			updateRequest,
			resolvedAction,
			currentInstant
		);
	}

	private UxAnalyticsViews.ExperimentRolloutControlView updateCustomExperimentRollout(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String normalizedActorLabel,
		String actorRole,
		String experimentKey,
		UxAnalyticsViews.UpdateExperimentRolloutRequest updateRequest,
		ResolvedRolloutAction resolvedAction,
		Instant currentInstant
	) {
		TenantAbExperimentEntity updatedCustomExperiment = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("experiment-rollout:" + tenantId + ":" + experimentKey);
			TenantAbExperimentEntity experimentEntity = tenantExperimentJpaRepository
				.findByTenantIdAndExperimentKey(tenantId, experimentKey)
				.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + experimentKey));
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
				experimentKey,
				updateRequest,
				resolvedAction
			);
			return persistedExperiment;
		});
		experimentRegistryService.evictTenantCache(tenantId);
		return toControlView(updatedCustomExperiment);
	}

	private UxAnalyticsViews.ExperimentRolloutControlView updateBuiltinOverrideRollout(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String normalizedActorLabel,
		String actorRole,
		String experimentKey,
		UxAnalyticsViews.UpdateExperimentRolloutRequest updateRequest,
		ResolvedRolloutAction resolvedAction,
		Instant currentInstant
	) {
		ExperimentRolloutOverrideEntity savedOverride = tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("experiment-rollout:" + tenantId + ":" + experimentKey);
			Optional<ExperimentRolloutOverrideEntity> existingOverride =
				overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, experimentKey);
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
					experimentKey,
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
				experimentKey,
				updateRequest,
				resolvedAction
			);
			return persistedOverride;
		});
		overrideCache.remove(tenantId + ":" + experimentKey);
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
}
