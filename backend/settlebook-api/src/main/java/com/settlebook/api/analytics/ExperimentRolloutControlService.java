// ---
// title: settlebook-api/analytics/ExperimentRolloutControlService
// description: '테넌트별 OpenFeature A/B 실험 트래픽 비율(0~100%)·승격·롤백 런타임 제어 및 짧은 TTL 조회 포트 구현 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] A/B 리포트에서 승자를 확인하거나 UX 회귀를 탐지했을 때 서비스 재배포 없이 트래픽 비율 조정·승격(100%)·
//   즉시 롤백(0%)을 수행하고 변경 이력을 불변 보안 감사 로그에 남겨야 한다.
// [동작] ExperimentRolloutOverrideLookup을 구현해 2초 상한 캐시(최대 2,000키)로 OpenFeature 평가 지연 증가 없이
//   테넌트 오버라이드를 조회하고, updateControl()에서는 자문 락·JPA 낙관적 잠금·SecurityAuditService 원자 기록 후
//   캐시를 즉시 무효화한다.
// [확인] UxAnalyticsIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 Cloud Run 인스턴스 간 전파 지연은 최대 2초이며, 쓰기 요청을 처리한 인스턴스에서는 즉시 반영된다.

package com.settlebook.api.analytics;

import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.analytics.ExperimentRolloutOverrideEntity;
import com.settlebook.api.domain.analytics.ExperimentRolloutOverrideJpaRepository;
import com.settlebook.api.feature.ExperimentRolloutOverrideLookup;
import com.settlebook.api.feature.FeatureFlagDefinition;
import com.settlebook.api.feature.FeatureFlagService;
import com.settlebook.api.feature.FeatureKey;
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
	private final TenantTransactionExecutor tenantTx;
	private final ObjectProvider<FeatureFlagService> featureFlagServiceProvider;
	private final SecurityAuditService securityAuditService;
	private final Clock clock;

	private final Map<String, CachedOverride> cache = new ConcurrentHashMap<>();

	private record CachedOverride(OptionalInt percentage, long expiresAtNanos) {
	}

	@Override
	public OptionalInt findRolloutPercentage(UUID tenantId, String experimentKey) {
		if (tenantId == null || experimentKey == null || experimentKey.isBlank()) {
			return OptionalInt.empty();
		}
		String normalizedKey = experimentKey.trim().toLowerCase(Locale.ROOT);
		String cacheKey = tenantId + ":" + normalizedKey;
		long nowNanos = System.nanoTime();
		CachedOverride cached = cache.get(cacheKey);
		if (cached != null && nowNanos < cached.expiresAtNanos()) {
			return cached.percentage();
		}
		OptionalInt loaded = tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedKey)
				.map(entity -> OptionalInt.of(entity.getRolloutPercentage()))
				.orElseGet(OptionalInt::empty)
		);
		if (cache.size() >= MAX_CACHE_ENTRIES) {
			cache.clear();
		}
		cache.put(cacheKey, new CachedOverride(loaded, nowNanos + CACHE_TTL_NANOS));
		return loaded;
	}

	public UxAnalyticsViews.ExperimentRolloutControlView getControl(
		UUID tenantId,
		@Nullable String requestedExperimentKey
	) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		String experimentKey = normalizeRegisteredExperimentKey(featureFlagService, requestedExperimentKey);
		Optional<ExperimentRolloutOverrideEntity> found = tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, experimentKey)
		);
		if (found.isPresent()) {
			return toView(found.get());
		}
		int defaultPct = featureFlagService.defaultExperimentRolloutPercentage(experimentKey);
		return new UxAnalyticsViews.ExperimentRolloutControlView(
			experimentKey,
			defaultPct,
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
		UxAnalyticsViews.UpdateExperimentRolloutRequest request
	) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		String experimentKey = normalizeRegisteredExperimentKey(featureFlagService, requestedExperimentKey);
		ResolvedAction resolved = resolveAction(request);
		Instant now = clock.instant();
		String safeActor = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();

		ExperimentRolloutOverrideEntity saved = tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("experiment-rollout:" + tenantId + ":" + experimentKey);
			Optional<ExperimentRolloutOverrideEntity> existing =
				overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, experimentKey);
			ExperimentRolloutOverrideEntity entity;
			if (existing.isPresent()) {
				entity = existing.get();
				entity.applyRollout(resolved.percentage(), resolved.status(), request.reason(), safeActor, now);
			} else {
				entity = new ExperimentRolloutOverrideEntity(
					UUID.randomUUID(),
					tenantId,
					experimentKey,
					resolved.percentage(),
					resolved.status(),
					request.reason(),
					safeActor,
					now
				);
			}
			ExperimentRolloutOverrideEntity persisted = overrideJpaRepository.saveAndFlush(entity);
			String detail = "experimentKey=" + experimentKey
				+ ", action=" + request.action()
				+ ", rolloutPercentage=" + resolved.percentage()
				+ ", status=" + resolved.status()
				+ (request.reason() != null && !request.reason().isBlank() ? ", reason=" + request.reason().trim() : "");
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				actorUserId,
				safeActor,
				actorRole,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				resolved.auditAction(),
				"EXPERIMENT_ROLLOUT",
				experimentKey,
				SecurityAuditService.OUTCOME_SUCCESS,
				detail
			);
			return persisted;
		});

		cache.remove(tenantId + ":" + experimentKey);
		return toView(saved);
	}

	private record ResolvedAction(int percentage, String status, String auditAction) {
	}

	private static ResolvedAction resolveAction(UxAnalyticsViews.UpdateExperimentRolloutRequest request) {
		return switch (request.action()) {
			case "PROMOTE_TREATMENT" -> new ResolvedAction(
				100,
				ExperimentRolloutOverrideEntity.STATUS_PROMOTED_TREATMENT,
				"EXPERIMENT_PROMOTED"
			);
			case "ROLLBACK_CONTROL" -> new ResolvedAction(
				0,
				ExperimentRolloutOverrideEntity.STATUS_ROLLED_BACK_CONTROL,
				"EXPERIMENT_ROLLED_BACK"
			);
			case "PAUSE" -> new ResolvedAction(
				0,
				ExperimentRolloutOverrideEntity.STATUS_PAUSED,
				"EXPERIMENT_PAUSED"
			);
			case "SET_ROLLOUT" -> {
				int pct = request.rolloutPercentage() == null ? 50 : request.rolloutPercentage();
				yield new ResolvedAction(
					pct,
					ExperimentRolloutOverrideEntity.STATUS_RUNNING,
					"EXPERIMENT_ROLLOUT_UPDATED"
				);
			}
			default -> throw new IllegalArgumentException("Unsupported control action: " + request.action());
		};
	}

	private FeatureFlagService requireFeatureFlagService() {
		FeatureFlagService svc = featureFlagServiceProvider.getIfAvailable();
		if (svc == null) {
			throw new IllegalStateException("FeatureFlagService is not available");
		}
		return svc;
	}

	private static String normalizeRegisteredExperimentKey(
		FeatureFlagService featureFlagService,
		@Nullable String requested
	) {
		if (requested == null || requested.isBlank()) {
			return UxAnalyticsService.DEFAULT_EXPERIMENT_KEY;
		}
		String trimmed = requested.trim().toLowerCase(Locale.ROOT);
		FeatureFlagDefinition def = featureFlagService.provider().definitions().get(trimmed);
		if (def != null && def.category() == FeatureKey.Category.EXPERIMENT && def.exposeInCapabilities()) {
			return trimmed;
		}
		throw new IllegalArgumentException("Unknown experimentKey: " + trimmed);
	}

	private static UxAnalyticsViews.ExperimentRolloutControlView toView(ExperimentRolloutOverrideEntity entity) {
		return new UxAnalyticsViews.ExperimentRolloutControlView(
			entity.getExperimentKey(),
			entity.getRolloutPercentage(),
			entity.getStatus(),
			"TENANT_DB_OVERRIDE",
			entity.getReason(),
			entity.getUpdatedBy(),
			entity.getUpdatedAt(),
			entity.getVersion()
		);
	}
}
