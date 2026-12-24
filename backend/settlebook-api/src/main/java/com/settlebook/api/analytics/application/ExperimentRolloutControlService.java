// ---
// title: settlebook-api/analytics/application/ExperimentRolloutControlService
// description: '런타임 OpenFeature A/B 트래픽 비율(0~100%)·승격·롤백 제어(V14/V16) 및 ExperimentRolloutOverrideLookup 포트 구현 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 기본 카탈로그 실험(V14)과 테넌트 커스텀 실험(V16) 모두에 대해 코드 재배포 없이 런타임 트래픽 비율 변경,
//   승격(100%), 롤백(0%), 일시 정지를 원자적으로 제어·감사해야 하며, 실험 CRUD 책임은 TenantExperimentRegistryService와 분리한다.
// [동작] ExperimentRolloutOverrideLookup 포트를 2초 상한 캐시로 구현해 OpenFeature 평가에 주입하고,
//   getControl/updateControl에서 자문 잠금·JPA 낙관적 잠금·SecurityAuditService 감사 기록 후 캐시를 즉시 무효화한다.
// [확인] UxAnalyticsIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 Cloud Run 인스턴스 간 캐시 무효화 지연은 최대 2초이며 실험 등록·수정은 TenantExperimentRegistryService가 담당한다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.analytics.infra.persistence.ExperimentRolloutOverrideEntity;
import com.settlebook.api.analytics.infra.persistence.ExperimentRolloutOverrideJpaRepository;
import com.settlebook.api.analytics.infra.persistence.TenantAbExperimentEntity;
import com.settlebook.api.analytics.infra.persistence.TenantAbExperimentJpaRepository;
import com.settlebook.api.feature.domain.ExperimentRolloutOverrideLookup;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ExperimentRolloutControlService implements ExperimentRolloutOverrideLookup {

	private final ExperimentRolloutOverrideJpaRepository overrideJpaRepository;
	private final TenantAbExperimentJpaRepository tenantExperimentJpaRepository;
	private final TenantExperimentRegistryService experimentRegistryService;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ObjectProvider<FeatureFlagService> featureFlagServiceProvider;
	private final SecurityAuditService securityAuditService;
	private final TwoTierCacheService twoTierCacheService;
	private final Clock clock;

	private record ResolvedRolloutAction(int rolloutPercentage, String status, String auditAction) {
	}

	@Override
	public OptionalInt findRolloutPercentage(UUID tenantId, String experimentKey) {
		if (tenantId == null || experimentKey == null || experimentKey.isBlank()) {
			return OptionalInt.empty();
		}
		String normalizedExperimentKey = experimentKey.trim().toLowerCase(Locale.ROOT);
		CacheLookupResult<Integer> lookupResult = twoTierCacheService.getOrLoad(
			CacheNamespace.AB_ROLLOUT_OVERRIDE,
			tenantId,
			normalizedExperimentKey,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedExperimentKey)
					.map(ExperimentRolloutOverrideEntity::getRolloutPercentage)
			),
			String::valueOf,
			Integer::valueOf
		);
		Integer percentage = lookupResult.value();
		return percentage == null ? OptionalInt.empty() : OptionalInt.of(percentage);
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

		RolloutMutationContext mutationContext = new RolloutMutationContext(
			tenantId,
			actorUserId,
			normalizedActorLabel,
			actorRole,
			resolvedExperiment.experimentKey(),
			updateRequest,
			resolvedAction,
			currentInstant
		);
		if (!resolvedExperiment.builtinCatalog()) {
			return updateCustomExperimentRollout(mutationContext);
		}
		return updateBuiltinOverrideRollout(mutationContext);
	}

	private UxAnalyticsViews.ExperimentRolloutControlView updateCustomExperimentRollout(
		RolloutMutationContext context
	) {
		TenantAbExperimentEntity updatedCustomExperiment = tenantTransactionExecutor.executeAsTenant(
			context.tenantId(),
			() -> {
				tenantTransactionExecutor.acquireAdvisoryXactLock(
					"experiment-rollout:" + context.tenantId() + ":" + context.experimentKey()
				);
				TenantAbExperimentEntity experimentEntity = tenantExperimentJpaRepository
					.findByTenantIdAndExperimentKey(context.tenantId(), context.experimentKey())
					.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + context.experimentKey()));
				experimentEntity.applyRollout(
					context.resolvedAction().rolloutPercentage(),
					context.resolvedAction().status(),
					context.actorLabel(),
					context.currentInstant()
				);
				TenantAbExperimentEntity persistedExperiment = tenantExperimentJpaRepository.saveAndFlush(experimentEntity);
				recordRolloutAudit(context);
				return persistedExperiment;
			}
		);
		experimentRegistryService.evictTenantCache(context.tenantId());
		return toControlView(updatedCustomExperiment);
	}

	private UxAnalyticsViews.ExperimentRolloutControlView updateBuiltinOverrideRollout(
		RolloutMutationContext context
	) {
		ExperimentRolloutOverrideEntity savedOverride = tenantTransactionExecutor.executeAsTenant(
			context.tenantId(),
			() -> {
				tenantTransactionExecutor.acquireAdvisoryXactLock(
					"experiment-rollout:" + context.tenantId() + ":" + context.experimentKey()
				);
				ExperimentRolloutOverrideEntity overrideEntity = loadOrCreateOverrideEntity(context);
				ExperimentRolloutOverrideEntity persistedOverride = overrideJpaRepository.saveAndFlush(overrideEntity);
				recordRolloutAudit(context);
				twoTierCacheService.invalidateAfterCommit(
					CacheNamespace.AB_ROLLOUT_OVERRIDE,
					context.tenantId(),
					context.experimentKey()
				);
				return persistedOverride;
			}
		);
		return toControlView(savedOverride);
	}

	private ExperimentRolloutOverrideEntity loadOrCreateOverrideEntity(RolloutMutationContext context) {
		Optional<ExperimentRolloutOverrideEntity> existingOverride =
			overrideJpaRepository.findByTenantIdAndExperimentKey(context.tenantId(), context.experimentKey());
		if (existingOverride.isPresent()) {
			ExperimentRolloutOverrideEntity overrideEntity = existingOverride.get();
			overrideEntity.applyRollout(
				context.resolvedAction().rolloutPercentage(),
				context.resolvedAction().status(),
				context.updateRequest().reason(),
				context.actorLabel(),
				context.currentInstant()
			);
			return overrideEntity;
		}
		return new ExperimentRolloutOverrideEntity(
			UUID.randomUUID(),
			context.tenantId(),
			context.experimentKey(),
			context.resolvedAction().rolloutPercentage(),
			context.resolvedAction().status(),
			context.updateRequest().reason(),
			context.actorLabel(),
			context.currentInstant()
		);
	}

	private void recordRolloutAudit(RolloutMutationContext context) {
		String reason = context.updateRequest().reason();
		String auditDetail = "experimentKey=" + context.experimentKey()
			+ ", action=" + context.updateRequest().action()
			+ ", rolloutPercentage=" + context.resolvedAction().rolloutPercentage()
			+ ", status=" + context.resolvedAction().status()
			+ (reason != null && !reason.isBlank() ? ", reason=" + reason.trim() : "");
		securityAuditService.recordWithinTenantTransaction(
			context.tenantId(),
			com.settlebook.api.audit.application.AuditEventCommand.withActor(
				com.settlebook.api.audit.application.AuditEventCommand.AuditActor.of(
					context.actorUserId(), context.actorLabel(), context.actorRole()
				),
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				context.resolvedAction().auditAction(),
				"EXPERIMENT_ROLLOUT",
				context.experimentKey(),
				SecurityAuditService.OUTCOME_SUCCESS,
				auditDetail
			)
		);
	}

	private record RolloutMutationContext(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorLabel,
		String actorRole,
		String experimentKey,
		UxAnalyticsViews.UpdateExperimentRolloutRequest updateRequest,
		ResolvedRolloutAction resolvedAction,
		Instant currentInstant
	) {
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
