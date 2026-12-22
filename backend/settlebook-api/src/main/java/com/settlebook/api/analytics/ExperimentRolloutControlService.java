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

@Service
@RequiredArgsConstructor
public class ExperimentRolloutControlService implements ExperimentRolloutOverrideLookup, TenantExperimentRegistryLookup {

	private static final long CACHE_TTL_NANOS = 2_000_000_000L;
	private static final int MAX_CACHE_ENTRIES = 2_000;
	private static final int MAX_CUSTOM_EXPERIMENTS_PER_TENANT = 50;
	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	private final ExperimentRolloutOverrideJpaRepository overrideJpaRepository;
	private final TenantAbExperimentJpaRepository tenantExperimentJpaRepository;
	private final TenantTransactionExecutor tenantTx;
	private final ObjectProvider<FeatureFlagService> featureFlagServiceProvider;
	private final SecurityAuditService securityAuditService;
	private final Clock clock;

	private final Map<String, CachedOverride> overrideCache = new ConcurrentHashMap<>();
	private final Map<UUID, CachedTenantExperiments> registryCache = new ConcurrentHashMap<>();

	private record CachedOverride(OptionalInt percentage, long expiresAtNanos) {
	}

	private record CachedTenantExperiments(List<TenantExperimentDescriptor> descriptors, long expiresAtNanos) {
	}

	public record ResolvedExperimentMeta(
		String experimentKey,
		String controlVariant,
		String treatmentVariant,
		boolean builtinCatalog
	) {
	}

	@Override
	public OptionalInt findRolloutPercentage(UUID tenantId, String experimentKey) {
		if (tenantId == null || experimentKey == null || experimentKey.isBlank()) {
			return OptionalInt.empty();
		}
		String normalizedKey = experimentKey.trim().toLowerCase(Locale.ROOT);
		String cacheKey = tenantId + ":" + normalizedKey;
		long nowNanos = System.nanoTime();
		CachedOverride cached = overrideCache.get(cacheKey);
		if (cached != null && nowNanos < cached.expiresAtNanos()) {
			return cached.percentage();
		}
		OptionalInt loaded = tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedKey)
				.map(entity -> OptionalInt.of(entity.getRolloutPercentage()))
				.orElseGet(OptionalInt::empty)
		);
		if (overrideCache.size() >= MAX_CACHE_ENTRIES) {
			overrideCache.clear();
		}
		overrideCache.put(cacheKey, new CachedOverride(loaded, nowNanos + CACHE_TTL_NANOS));
		return loaded;
	}

	@Override
	public List<TenantExperimentDescriptor> findActiveExperimentsForTenant(UUID tenantId) {
		if (tenantId == null) {
			return List.of();
		}
		long nowNanos = System.nanoTime();
		CachedTenantExperiments cached = registryCache.get(tenantId);
		if (cached != null && nowNanos < cached.expiresAtNanos()) {
			return cached.descriptors();
		}
		LocalDate today = LocalDate.ofInstant(clock.instant(), KST);
		List<TenantExperimentDescriptor> loaded = tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> tenantExperimentJpaRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
				.filter(e -> e.isActiveForAssignment(today))
				.map(e -> new TenantExperimentDescriptor(
					e.getExperimentKey(),
					e.getControlVariant(),
					e.getTreatmentVariant(),
					e.getRolloutPercentage()
				))
				.toList()
		);
		if (registryCache.size() >= MAX_CACHE_ENTRIES) {
			registryCache.clear();
		}
		registryCache.put(tenantId, new CachedTenantExperiments(loaded, nowNanos + CACHE_TTL_NANOS));
		return loaded;
	}

	public ResolvedExperimentMeta resolveExperimentForTenant(UUID tenantId, @Nullable String requested) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		if (requested == null || requested.isBlank()) {
			return new ResolvedExperimentMeta(UxAnalyticsService.DEFAULT_EXPERIMENT_KEY, "control", "treatment", true);
		}
		String trimmed = requested.trim().toLowerCase(Locale.ROOT);
		FeatureFlagDefinition builtin = featureFlagService.provider().definitions().get(trimmed);
		if (builtin != null) {
			if (builtin.category() == FeatureKey.Category.EXPERIMENT && builtin.exposeInCapabilities()) {
				return new ResolvedExperimentMeta(trimmed, builtin.disabledVariant(), builtin.enabledVariant(), true);
			}
			throw new IllegalArgumentException("Unknown experimentKey: " + trimmed);
		}
		Optional<TenantAbExperimentEntity> custom = tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, trimmed)
		);
		if (custom.isPresent()) {
			TenantAbExperimentEntity e = custom.get();
			return new ResolvedExperimentMeta(e.getExperimentKey(), e.getControlVariant(), e.getTreatmentVariant(), false);
		}
		throw new IllegalArgumentException("Unknown experimentKey: " + trimmed);
	}

	public List<UxAnalyticsViews.TenantAbExperimentView> listExperiments(UUID tenantId) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		Instant now = clock.instant();
		return tenantTx.executeAsTenantReadOnly(tenantId, () -> {
			List<UxAnalyticsViews.TenantAbExperimentView> result = new ArrayList<>();
			for (FeatureFlagDefinition def : featureFlagService.provider().definitions().values()) {
				if (def.category() != FeatureKey.Category.EXPERIMENT || !def.exposeInCapabilities()) {
					continue;
				}
				Optional<ExperimentRolloutOverrideEntity> ov =
					overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, def.key());
				int pct = ov.map(ExperimentRolloutOverrideEntity::getRolloutPercentage)
					.orElseGet(() -> featureFlagService.defaultExperimentRolloutPercentage(def.key()));
				String status = ov.map(ExperimentRolloutOverrideEntity::getStatus)
					.orElse(ExperimentRolloutOverrideEntity.STATUS_RUNNING);
				String updatedBy = ov.map(ExperimentRolloutOverrideEntity::getUpdatedBy).orElse("system-config");
				Instant updatedAt = ov.map(ExperimentRolloutOverrideEntity::getUpdatedAt).orElse(now);
				long version = ov.map(ExperimentRolloutOverrideEntity::getVersion).orElse(0L);
				UUID stableId = UUID.nameUUIDFromBytes((tenantId + ":" + def.key()).getBytes(StandardCharsets.UTF_8));
				result.add(new UxAnalyticsViews.TenantAbExperimentView(
					stableId,
					tenantId,
					def.key(),
					"대시보드 정산 인사이트 레이아웃 기본 실험",
					def.description().isBlank() ? "대시보드 정산 인사이트 배너·빠른 작업 카드 노출에 따른 전환율 비교" : def.description(),
					"/",
					"ab-treatment-recon-cta",
					def.disabledVariant(),
					def.enabledVariant(),
					pct,
					status,
					"BUILTIN_CATALOG",
					def.expiresAt(),
					"system-config",
					updatedBy,
					ov.map(ExperimentRolloutOverrideEntity::getCreatedAt).orElse(now),
					updatedAt,
					version
				));
			}
			for (TenantAbExperimentEntity custom : tenantExperimentJpaRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)) {
				result.add(toExperimentView(custom));
			}
			return List.copyOf(result);
		});
	}

	public UxAnalyticsViews.TenantAbExperimentView createExperiment(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorLabel,
		String actorRole,
		UxAnalyticsViews.CreateTenantExperimentRequest request
	) {
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		String normalizedKey = request.experimentKey().trim().toLowerCase(Locale.ROOT);
		if (featureFlagService.provider().definitions().containsKey(normalizedKey)) {
			throw new IllegalArgumentException("Experiment key collides with built-in catalog key: " + normalizedKey);
		}
		int rolloutPct = request.rolloutPercentage() == null ? 50 : request.rolloutPercentage();
		String targetRoute = (request.targetRoute() == null || request.targetRoute().isBlank()) ? "/" : request.targetRoute().trim();
		String controlVariant = (request.controlVariant() == null || request.controlVariant().isBlank()) ? "control" : request.controlVariant().trim().toLowerCase(Locale.ROOT);
		String treatmentVariant = (request.treatmentVariant() == null || request.treatmentVariant().isBlank()) ? "treatment" : request.treatmentVariant().trim().toLowerCase(Locale.ROOT);
		String safeActor = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();
		Instant now = clock.instant();

		TenantAbExperimentEntity saved = tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("tenant-experiments:" + tenantId);
			if (tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, normalizedKey).isPresent()) {
				throw new IllegalArgumentException("Experiment already exists for tenant: " + normalizedKey);
			}
			if (tenantExperimentJpaRepository.countByTenantId(tenantId) >= MAX_CUSTOM_EXPERIMENTS_PER_TENANT) {
				throw new IllegalStateException("Maximum custom A/B experiments per tenant reached (" + MAX_CUSTOM_EXPERIMENTS_PER_TENANT + ")");
			}
			TenantAbExperimentEntity entity = new TenantAbExperimentEntity(
				UUID.randomUUID(),
				tenantId,
				normalizedKey,
				request.name(),
				request.hypothesis(),
				targetRoute,
				request.primaryConversionTrackId(),
				controlVariant,
				treatmentVariant,
				rolloutPct,
				request.expiresAt(),
				safeActor,
				now
			);
			TenantAbExperimentEntity persisted = tenantExperimentJpaRepository.saveAndFlush(entity);
			securityAuditService.recordWithinTenantTransaction(
				tenantId,
				actorUserId,
				safeActor,
				actorRole,
				SecurityAuditService.CATEGORY_ACCESS_CONTROL,
				"EXPERIMENT_CREATED",
				"TENANT_AB_EXPERIMENT",
				normalizedKey,
				SecurityAuditService.OUTCOME_SUCCESS,
				"experimentKey=" + normalizedKey + ", route=" + targetRoute + ", rollout=" + rolloutPct + "%"
			);
			return persisted;
		});

		registryCache.remove(tenantId);
		return toExperimentView(saved);
	}

	public UxAnalyticsViews.ExperimentRolloutControlView getControl(
		UUID tenantId,
		@Nullable String requestedExperimentKey
	) {
		ResolvedExperimentMeta meta = resolveExperimentForTenant(tenantId, requestedExperimentKey);
		if (!meta.builtinCatalog()) {
			TenantAbExperimentEntity custom = tenantTx.executeAsTenantReadOnly(
				tenantId,
				() -> tenantExperimentJpaRepository.findByTenantIdAndExperimentKey(tenantId, meta.experimentKey())
					.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + meta.experimentKey()))
			);
			return toControlView(custom);
		}
		FeatureFlagService featureFlagService = requireFeatureFlagService();
		Optional<ExperimentRolloutOverrideEntity> found = tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, meta.experimentKey())
		);
		if (found.isPresent()) {
			return toControlView(found.get());
		}
		int defaultPct = featureFlagService.defaultExperimentRolloutPercentage(meta.experimentKey());
		return new UxAnalyticsViews.ExperimentRolloutControlView(
			meta.experimentKey(),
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
		ResolvedExperimentMeta meta = resolveExperimentForTenant(tenantId, requestedExperimentKey);
		ResolvedAction resolved = resolveAction(request);
		Instant now = clock.instant();
		String safeActor = (actorLabel == null || actorLabel.isBlank()) ? "tenant-admin" : actorLabel.trim();

		if (!meta.builtinCatalog()) {
			TenantAbExperimentEntity updatedCustom = tenantTx.executeAsTenant(tenantId, () -> {
				tenantTx.acquireAdvisoryXactLock("experiment-rollout:" + tenantId + ":" + meta.experimentKey());
				TenantAbExperimentEntity entity = tenantExperimentJpaRepository
					.findByTenantIdAndExperimentKey(tenantId, meta.experimentKey())
					.orElseThrow(() -> new IllegalArgumentException("Unknown experimentKey: " + meta.experimentKey()));
				entity.applyRollout(resolved.percentage(), resolved.status(), safeActor, now);
				TenantAbExperimentEntity persisted = tenantExperimentJpaRepository.saveAndFlush(entity);
				recordRolloutAudit(tenantId, actorUserId, safeActor, actorRole, meta.experimentKey(), request, resolved);
				return persisted;
			});
			registryCache.remove(tenantId);
			return toControlView(updatedCustom);
		}

		ExperimentRolloutOverrideEntity saved = tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("experiment-rollout:" + tenantId + ":" + meta.experimentKey());
			Optional<ExperimentRolloutOverrideEntity> existing =
				overrideJpaRepository.findByTenantIdAndExperimentKey(tenantId, meta.experimentKey());
			ExperimentRolloutOverrideEntity entity;
			if (existing.isPresent()) {
				entity = existing.get();
				entity.applyRollout(resolved.percentage(), resolved.status(), request.reason(), safeActor, now);
			} else {
				entity = new ExperimentRolloutOverrideEntity(
					UUID.randomUUID(),
					tenantId,
					meta.experimentKey(),
					resolved.percentage(),
					resolved.status(),
					request.reason(),
					safeActor,
					now
				);
			}
			ExperimentRolloutOverrideEntity persisted = overrideJpaRepository.saveAndFlush(entity);
			recordRolloutAudit(tenantId, actorUserId, safeActor, actorRole, meta.experimentKey(), request, resolved);
			return persisted;
		});

		overrideCache.remove(tenantId + ":" + meta.experimentKey());
		return toControlView(saved);
	}

	private void recordRolloutAudit(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String safeActor,
		String actorRole,
		String experimentKey,
		UxAnalyticsViews.UpdateExperimentRolloutRequest request,
		ResolvedAction resolved
	) {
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

	private static UxAnalyticsViews.ExperimentRolloutControlView toControlView(ExperimentRolloutOverrideEntity entity) {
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

	private static UxAnalyticsViews.ExperimentRolloutControlView toControlView(TenantAbExperimentEntity entity) {
		String controlStatus = UxAnalyticsViews.ALLOWED_CONTROL_STATUSES.contains(entity.getStatus())
			? entity.getStatus()
			: ExperimentRolloutOverrideEntity.STATUS_PAUSED;
		String hypothesis = entity.getHypothesis();
		String truncatedReason = hypothesis.length() > 240 ? hypothesis.substring(0, 240) : hypothesis;
		return new UxAnalyticsViews.ExperimentRolloutControlView(
			entity.getExperimentKey(),
			entity.getRolloutPercentage(),
			controlStatus,
			"TENANT_DB_OVERRIDE",
			truncatedReason,
			entity.getUpdatedBy(),
			entity.getUpdatedAt(),
			entity.getVersion()
		);
	}

	private static UxAnalyticsViews.TenantAbExperimentView toExperimentView(TenantAbExperimentEntity entity) {
		return new UxAnalyticsViews.TenantAbExperimentView(
			entity.getId(),
			entity.getTenantId(),
			entity.getExperimentKey(),
			entity.getName(),
			entity.getHypothesis(),
			entity.getTargetRoute(),
			entity.getPrimaryConversionTrackId(),
			entity.getControlVariant(),
			entity.getTreatmentVariant(),
			entity.getRolloutPercentage(),
			entity.getStatus(),
			"TENANT_CUSTOM",
			entity.getExpiresAt(),
			entity.getCreatedBy(),
			entity.getUpdatedBy(),
			entity.getCreatedAt(),
			entity.getUpdatedAt(),
			entity.getVersion()
		);
	}
}
