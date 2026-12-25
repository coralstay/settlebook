// ---
// title: settlebook-api/caching/application/TwoTierCacheService
// description: 'L4a LocalCacheStore + L4b Valkey(세대 기반 O(1) 무효화·폴백) + V21 경량 에포크 풀링 2계층 캐시 오케스트레이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 허용된 저변동 설정·불변 마감 스냅샷 4종에서 최선 0.1~2ms 응답을 달성하고 동시 캐시 미스 폭주·만료 눈사태·
//   다중 인스턴스 와일드카드 스테일 읽기를 차단하면서, L4a 라이브러리 세부 구현을 LocalCacheStore 포트로 분리한다.
// [동작] LocalCacheStore(±15% TTL 지터, 2초 Negative Cache, 인터럽트 안전 단일 비행), L4b Valkey 세대 키 조회·폴백,
//   NamespaceEpochTracker(상한 4,096·병합 갱신), TransactionSynchronization.afterCommit Key-Only 무효화를 조율한다.
// [확인] CacheKeyPolicyTest, CachingStrategyIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 열린 금액·미마감 원장·주문·실시간 대사 서비스에서의 주입은 ArchUnit 규칙 44로 빌드 시점에 차단된다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.application.CachingTelemetry.CachingOptions;
import com.settlebook.api.caching.application.CachingTelemetry.NamespaceTelemetrySnapshot;
import com.settlebook.api.caching.domain.CacheInvalidationSignal;
import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheLookupResult.CacheHitLayer;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.LocalCacheStore;
import com.settlebook.api.caching.domain.LocalCacheStore.LocalCacheEntry;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import com.settlebook.api.caching.infra.CacheVersionRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
public class TwoTierCacheService {

	public record CacheRuntimeCollaborators(
		String instanceId,
		LocalCacheStore localCacheStore,
		SharedKeyValueCachePort sharedCachePort,
		@Nullable CacheVersionRepository cacheVersionRepository,
		@Nullable TenantTransactionExecutor tenantTransactionExecutor,
		@Nullable MeterRegistry meterRegistry,
		Clock clock
	) {
	}

	private record CacheLoadRequest<T>(
		CacheNamespace namespace,
		UUID tenantId,
		String cacheKey,
		String sharedStorageKey,
		long activeEpoch,
		long startNanos,
		Supplier<Optional<T>> databaseLoader,
		Function<T, String> serializer,
		Function<String, T> deserializer
	) {
	}

	private record SharedPullOutcome<T>(boolean hit, @Nullable T value, boolean fallbackTriggered) {
	}

	private final String instanceId;
	private final LocalCacheStore localCacheStore;
	private final SharedKeyValueCachePort sharedCachePort;
	private final @Nullable CacheVersionRepository cacheVersionRepository;
	private final Clock clock;
	private final long negativeTtlNanos;
	private final double jitterRatio;
	private final NamespaceEpochTracker epochTracker;
	private final CacheTelemetryRecorder telemetryRecorder;
	private final Map<String, CompletableFuture<LocalCacheEntry>> inFlightLoads = new ConcurrentHashMap<>();

	public TwoTierCacheService(
		CacheRuntimeCollaborators collaborators,
		CachingOptions cachingOptions
	) {
		this.instanceId = collaborators.instanceId();
		this.localCacheStore = collaborators.localCacheStore();
		this.sharedCachePort = collaborators.sharedCachePort();
		this.cacheVersionRepository = collaborators.cacheVersionRepository();
		this.clock = collaborators.clock();
		long epochGraceWindowNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, cachingOptions.epochGraceWindowMillis()));
		this.epochTracker = new NamespaceEpochTracker(
			this.sharedCachePort,
			this.cacheVersionRepository,
			collaborators.tenantTransactionExecutor(),
			epochGraceWindowNanos
		);
		this.telemetryRecorder = new CacheTelemetryRecorder(
			this.localCacheStore,
			collaborators.meterRegistry(),
			this.clock
		);
		this.negativeTtlNanos = TimeUnit.MILLISECONDS.toNanos(Math.clamp(cachingOptions.negativeTtlMillis(), 200L, 10_000L));
		this.jitterRatio = Math.clamp(cachingOptions.jitterRatio(), 0.0d, 0.30d);
		this.sharedCachePort.subscribeInvalidations(this::handleRemoteInvalidationSignal);
	}

	public <T> CacheLookupResult<T> getOrLoad(
		CacheNamespace namespace, UUID tenantId, String entityKey,
		Supplier<Optional<T>> databaseLoader, Function<T, String> serializer, Function<String, T> deserializer
	) {
		long startNanos = System.nanoTime();
		String cacheKey = CacheKeyPolicy.buildTenantScopedKey(namespace, tenantId, entityKey);
		long activeEpoch = epochTracker.resolveExpectedEpoch(namespace, tenantId);
		LocalCacheEntry existingEntry = localCacheStore.getIfPresent(namespace, cacheKey);
		if (isReusableLocalEntry(existingEntry, activeEpoch, startNanos)) {
			telemetryRecorder.recordLocalHit(namespace);
			return toHitResult(existingEntry, CacheHitLayer.L4A_CAFFEINE, startNanos);
		}
		recordStaleLocalEntryRemoval(namespace, cacheKey, existingEntry, activeEpoch, startNanos);
		String sharedStorageKey = NamespaceEpochTracker.resolveSharedStorageKey(cacheKey, activeEpoch);
		return loadWithSingleFlight(new CacheLoadRequest<>(
			namespace, tenantId, cacheKey, sharedStorageKey, activeEpoch, startNanos, databaseLoader, serializer, deserializer
		));
	}

	private void recordStaleLocalEntryRemoval(
		CacheNamespace namespace,
		String cacheKey,
		@Nullable LocalCacheEntry existingEntry,
		long activeEpoch,
		long nowNanos
	) {
		if (existingEntry == null) {
			return;
		}
		if (existingEntry.versionEpoch() != activeEpoch) {
			localCacheStore.invalidate(namespace, cacheKey);
		} else if (nowNanos >= existingEntry.expiresAtNanos()) {
			telemetryRecorder.recordExpiredRemoval(namespace);
		}
	}

	@SuppressWarnings("unchecked")
	private <T> CacheLookupResult<T> toHitResult(LocalCacheEntry entry, CacheHitLayer layer, long startNanos) {
		long nowNanos = System.nanoTime();
		long remainingSeconds = Math.max(0L, TimeUnit.NANOSECONDS.toSeconds(entry.expiresAtNanos() - nowNanos));
		long durationMicros = Math.max(1L, TimeUnit.NANOSECONDS.toMicros(nowNanos - startNanos));
		return new CacheLookupResult<>((T) entry.value(), layer, remainingSeconds, durationMicros);
	}

	private boolean isReusableLocalEntry(@Nullable LocalCacheEntry entry, long activeEpoch, long nowNanos) {
		return entry != null && entry.versionEpoch() == activeEpoch && nowNanos < entry.expiresAtNanos();
	}

	private <T> CacheLookupResult<T> loadWithSingleFlight(CacheLoadRequest<T> loadRequest) {
		CompletableFuture<LocalCacheEntry> newFlight = new CompletableFuture<>();
		CompletableFuture<LocalCacheEntry> existingFlight = inFlightLoads.putIfAbsent(loadRequest.sharedStorageKey(), newFlight);
		if (existingFlight != null) {
			LocalCacheEntry coalescedEntry = awaitSingleFlightResult(existingFlight);
			telemetryRecorder.recordCoalescedHit(loadRequest.namespace());
			return toHitResult(coalescedEntry, CacheHitLayer.L4A_CAFFEINE, loadRequest.startNanos());
		}
		try {
			return executeSingleFlightPull(loadRequest, newFlight);
		} finally {
			inFlightLoads.remove(loadRequest.sharedStorageKey(), newFlight);
		}
	}

	private <T> CacheLookupResult<T> executeSingleFlightPull(
		CacheLoadRequest<T> loadRequest,
		CompletableFuture<LocalCacheEntry> flightPromise
	) {
		try {
			SharedPullOutcome<T> sharedOutcome = tryPullFromSharedCache(
				loadRequest.sharedStorageKey(), loadRequest.namespace(), loadRequest.deserializer()
			);
			if (sharedOutcome.hit()) {
				LocalCacheEntry cachedEntry = storeLocal(
					loadRequest.namespace(), loadRequest.cacheKey(), sharedOutcome.value(), loadRequest.activeEpoch()
				);
				completeFlightAfterRemoval(loadRequest.sharedStorageKey(), flightPromise, cachedEntry);
				telemetryRecorder.recordSharedHit(loadRequest.namespace());
				return toHitResult(cachedEntry, CacheHitLayer.L4B_VALKEY, loadRequest.startNanos());
			}
			T resolvedValue = loadRequest.databaseLoader().get().orElse(null);
			LocalCacheEntry cachedEntry = storeLocal(
				loadRequest.namespace(), loadRequest.cacheKey(), resolvedValue, loadRequest.activeEpoch()
			);
			populateSharedCacheIfPresent(
				loadRequest.sharedStorageKey(), resolvedValue, loadRequest.namespace(), loadRequest.serializer()
			);
			completeFlightAfterRemoval(loadRequest.sharedStorageKey(), flightPromise, cachedEntry);
			telemetryRecorder.recordDatabaseMiss(loadRequest.namespace());
			CacheHitLayer missLayer = sharedOutcome.fallbackTriggered()
				? CacheHitLayer.L4B_FALLBACK_L6
				: CacheHitLayer.L6_DATABASE;
			return toHitResult(cachedEntry, missLayer, loadRequest.startNanos());
		} catch (Throwable loadError) {
			inFlightLoads.remove(loadRequest.sharedStorageKey(), flightPromise);
			flightPromise.completeExceptionally(loadError);
			throw rethrowAsRuntimeOrError(loadError);
		}
	}

	private void completeFlightAfterRemoval(
		String flightKey,
		CompletableFuture<LocalCacheEntry> flightPromise,
		LocalCacheEntry cachedEntry
	) {
		inFlightLoads.remove(flightKey, flightPromise);
		flightPromise.complete(cachedEntry);
	}

	private static LocalCacheEntry awaitSingleFlightResult(CompletableFuture<LocalCacheEntry> existingFlight) {
		try {
			return existingFlight.get();
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while awaiting single-flight cache load", interrupted);
		} catch (ExecutionException executionException) {
			throw rethrowAsRuntimeOrError(executionException.getCause());
		}
	}

	private static RuntimeException rethrowAsRuntimeOrError(Throwable failure) {
		if (failure instanceof RuntimeException runtimeException) {
			return runtimeException;
		}
		if (failure instanceof Error error) {
			throw error;
		}
		return new IllegalStateException("Single-flight cache load failed", failure);
	}

	private <T> SharedPullOutcome<T> tryPullFromSharedCache(
		String sharedStorageKey, CacheNamespace namespace, Function<String, T> deserializer
	) {
		if (!sharedCachePort.isEnabled()) {
			return new SharedPullOutcome<>(false, null, false);
		}
		try {
			Optional<String> rawPayload = sharedCachePort.get(sharedStorageKey);
			if (rawPayload.isPresent()) {
				return new SharedPullOutcome<>(true, deserializer.apply(rawPayload.get()), false);
			}
			telemetryRecorder.recordSharedMiss(namespace);
			return new SharedPullOutcome<>(false, null, false);
		} catch (RuntimeException sharedError) {
			log.warn("L4b shared cache fallback to L6 for namespace={}: {}", namespace.namespaceKey(), sharedError.getMessage());
			telemetryRecorder.recordSharedFallback(namespace);
			return new SharedPullOutcome<>(false, null, true);
		}
	}

	private <T> void populateSharedCacheIfPresent(
		String sharedStorageKey, @Nullable T resolvedValue, CacheNamespace namespace, Function<T, String> serializer
	) {
		if (sharedCachePort.isEnabled() && resolvedValue != null) {
			sharedCachePort.put(sharedStorageKey, serializer.apply(resolvedValue), Duration.ofSeconds(namespace.baseTtlSeconds()));
		}
	}

	private <T> LocalCacheEntry storeLocal(
		CacheNamespace namespace, String cacheKey, @Nullable T value, long activeEpoch
	) {
		long ttlNanos = computeJitteredTtlNanos(namespace, value != null);
		LocalCacheEntry entry = new LocalCacheEntry(value, value != null, activeEpoch, System.nanoTime() + ttlNanos);
		localCacheStore.put(namespace, cacheKey, entry);
		return entry;
	}

	private long computeJitteredTtlNanos(CacheNamespace namespace, boolean isPositive) {
		if (!isPositive) {
			return negativeTtlNanos;
		}
		long baseNanos = TimeUnit.SECONDS.toNanos(namespace.baseTtlSeconds());
		double offsetFactor = jitterRatio == 0.0d
			? 1.0d
			: 1.0d + ThreadLocalRandom.current().nextDouble(-jitterRatio, jitterRatio);
		return Math.max(TimeUnit.MILLISECONDS.toNanos(500L), (long) (baseNanos * offsetFactor));
	}

	public void invalidateAfterCommit(CacheNamespace namespace, UUID tenantId, String entityKey) {
		String cacheKey = CacheKeyPolicy.buildTenantScopedKey(namespace, tenantId, entityKey);
		long updatedEpoch = bumpEpochInsideActiveTransaction(namespace, tenantId);
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					executeKeyOnlyInvalidation(namespace, tenantId, cacheKey, updatedEpoch, "after-commit");
				}
			});
			return;
		}
		executeKeyOnlyInvalidation(namespace, tenantId, cacheKey, updatedEpoch, "immediate");
	}

	public void invalidateNamespaceAfterCommit(CacheNamespace namespace, UUID tenantId) {
		String prefixKey = CacheKeyPolicy.buildTenantNamespaceWildcardKey(namespace, tenantId);
		long updatedEpoch = bumpEpochInsideActiveTransaction(namespace, tenantId);
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					executeNamespaceInvalidation(namespace, tenantId, prefixKey, updatedEpoch, "after-commit-prefix");
				}
			});
			return;
		}
		executeNamespaceInvalidation(namespace, tenantId, prefixKey, updatedEpoch, "immediate-prefix");
	}

	private long bumpEpochInsideActiveTransaction(CacheNamespace namespace, UUID tenantId) {
		if (cacheVersionRepository == null || !TransactionSynchronizationManager.isActualTransactionActive()) {
			return 0L;
		}
		return cacheVersionRepository.incrementEpoch(tenantId, namespace);
	}

	private void executeKeyOnlyInvalidation(
		CacheNamespace namespace, UUID tenantId, String cacheKey, long updatedEpoch, String channel
	) {
		localCacheStore.invalidate(namespace, cacheKey);
		long signalEpoch;
		if (sharedCachePort.isEnabled()) {
			long activeGeneration = epochTracker.resolveExpectedEpoch(namespace, tenantId);
			sharedCachePort.delete(NamespaceEpochTracker.resolveSharedStorageKey(cacheKey, activeGeneration));
			signalEpoch = activeGeneration;
		} else {
			epochTracker.recordLocalEpoch(namespace, tenantId, updatedEpoch);
			signalEpoch = updatedEpoch;
		}
		emitInvalidationSignal(namespace, tenantId, cacheKey, signalEpoch, channel);
	}

	private void executeNamespaceInvalidation(
		CacheNamespace namespace, UUID tenantId, String prefixKey, long updatedEpoch, String channel
	) {
		evictTenantPrefixLocally(namespace, tenantId);
		long effectiveEpoch;
		if (sharedCachePort.isEnabled()) {
			effectiveEpoch = epochTracker.advanceSharedGeneration(namespace, tenantId, updatedEpoch);
		} else {
			epochTracker.recordLocalEpoch(namespace, tenantId, updatedEpoch);
			effectiveEpoch = updatedEpoch;
		}
		emitInvalidationSignal(namespace, tenantId, prefixKey, effectiveEpoch, channel);
	}

	private void emitInvalidationSignal(
		CacheNamespace namespace, UUID tenantId, String cacheKey, long effectiveEpoch, String channel
	) {
		CacheInvalidationSignal signal = new CacheInvalidationSignal(
			CacheKeyPolicy.SCHEMA_VERSION, namespace, tenantId, cacheKey, effectiveEpoch,
			instanceId, sharedCachePort.isEnabled() ? "valkey-key-only" : channel, clock.instant()
		);
		telemetryRecorder.recordInvalidationSignal(signal);
		if (sharedCachePort.isEnabled()) {
			sharedCachePort.publishInvalidationKey(signal);
		}
	}

	private void handleRemoteInvalidationSignal(CacheInvalidationSignal signal) {
		if (instanceId.equals(signal.sourceInstanceId())) {
			return;
		}
		if (signal.cacheKey().endsWith(":*")) {
			evictTenantPrefixLocally(signal.namespace(), signal.tenantId());
		} else {
			localCacheStore.invalidate(signal.namespace(), signal.cacheKey());
		}
		epochTracker.recordLocalEpoch(signal.namespace(), signal.tenantId(), signal.versionEpoch());
		telemetryRecorder.recordInvalidationSignal(signal);
	}

	private void evictTenantPrefixLocally(CacheNamespace namespace, UUID tenantId) {
		String tenantPrefix = "sb:" + CacheKeyPolicy.SCHEMA_VERSION + ":" + namespace.namespaceKey() + ":" + tenantId + ":";
		localCacheStore.invalidateByPrefix(namespace, tenantPrefix);
	}

	public String instanceId() {
		return instanceId;
	}

	public SharedKeyValueCachePort sharedCachePort() {
		return sharedCachePort;
	}

	public long totalInvalidationSignalCount() {
		return telemetryRecorder.totalInvalidationSignalCount();
	}

	public List<NamespaceTelemetrySnapshot> snapshotAllNamespaces() {
		return telemetryRecorder.snapshotAllNamespaces();
	}

	public List<CacheInvalidationSignal> recentInvalidationSignals() {
		return telemetryRecorder.recentInvalidationSignals();
	}

	public void clearAllLocalCachesForTesting() {
		localCacheStore.invalidateAll();
		epochTracker.clear();
		telemetryRecorder.resetForTesting();
	}
}
