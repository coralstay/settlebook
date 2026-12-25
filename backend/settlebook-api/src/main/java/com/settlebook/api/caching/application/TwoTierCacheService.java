// ---
// title: settlebook-api/caching/application/TwoTierCacheService
// description: '단일 캐시 권위 계층(Tier 0 로컬 Caffeine 32MiB 또는 Tier 1 중앙 Valkey 단독)·1,200ms 팔로워 타임아웃 캐시 오케스트레이터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 다계층(L4a+L4b+Pub/Sub+2초 그레이스) 간 교차 불일치와 힙 메모리 폭증을 제거하기 위해,
//   Tier 1(Valkey 활성화)에서는 중앙 Valkey 단독 단일 장애·제어점으로 동작해 L4a·Pub/Sub·2초 스테일 창을 제거하고,
//   Tier 0($0 서버리스)에서는 32MiB 바이트 상한 로컬 Caffeine 단독으로 동작하게 일원화한다.
// [동작] sharedCachePort 활성화 여부로 SINGLE_TIER_CENTRAL_VALKEY vs SINGLE_TIER_LOCAL_CAFFEINE 모드를 고정 결정하고,
//   ±15% TTL 지터, 2초 Negative Cache, 512KiB 단건 적재 우회, 1,200ms 팔로워 타임아웃 단일 비행,
//   TransactionSynchronization.afterCommit 무효화를 조율한다.
// [확인] CacheKeyPolicyTest, CacheHitRatioHealthEvaluatorTest, CachingStrategyIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] Tier 1 중앙 Valkey 장애 시 로컬 L4a 완충 없이 모든 캐시 가능 조회가 L6 PostgreSQL로 직접 Fail-Open되며,
//   단일 비행과 1,000ms 읽기 타임아웃(503 Retry-After: 2)이 DB를 방어한다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.application.CachingTelemetry.CacheFallthroughSummary;
import com.settlebook.api.caching.application.CachingTelemetry.CacheRuntimeMode;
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
import com.settlebook.api.kernel.CoalescedReadTimeoutException;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
public class TwoTierCacheService {

	private static final String NEGATIVE_CACHE_SENTINEL = "\u0000SB_NEGATIVE_CACHE_V1\u0000";

	public record CacheRuntimeCollaborators(
		String instanceId, LocalCacheStore localCacheStore, SharedKeyValueCachePort sharedCachePort,
		@Nullable CacheVersionRepository cacheVersionRepository,
		@Nullable TenantTransactionExecutor tenantTransactionExecutor,
		@Nullable MeterRegistry meterRegistry, Clock clock
	) {
	}

	private record CacheLoadRequest<T>(
		CacheNamespace namespace, UUID tenantId, String cacheKey, String flightKey,
		long activeEpoch, boolean valkeyAlreadyUnavailable, long startNanos,
		Supplier<Optional<T>> databaseLoader, Function<T, String> serializer, Function<String, T> deserializer
	) {
	}

	private record SharedPullOutcome<T>(boolean hit, @Nullable T value, boolean fallbackTriggered) {
	}

	private record GenerationLookup(long generation, boolean unavailable) {
	}

	private final String instanceId;
	private final LocalCacheStore localCacheStore;
	private final SharedKeyValueCachePort sharedCachePort;
	private final @Nullable CacheVersionRepository cacheVersionRepository;
	private final Clock clock;
	private final CacheRuntimeMode runtimeMode;
	private final long negativeTtlNanos;
	private final double jitterRatio;
	private final long followerWaitTimeoutMillis;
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
		this.runtimeMode = this.sharedCachePort.isEnabled()
			? CacheRuntimeMode.SINGLE_TIER_CENTRAL_VALKEY
			: CacheRuntimeMode.SINGLE_TIER_LOCAL_CAFFEINE;
		long epochGraceWindowNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, cachingOptions.epochGraceWindowMillis()));
		this.followerWaitTimeoutMillis = Math.clamp(cachingOptions.followerWaitTimeoutMillis(), 10L, 15_000L);
		this.epochTracker = new NamespaceEpochTracker(
			this.sharedCachePort, this.cacheVersionRepository,
			collaborators.tenantTransactionExecutor(), epochGraceWindowNanos
		);
		this.telemetryRecorder = new CacheTelemetryRecorder(
			this.localCacheStore, this.runtimeMode, this.followerWaitTimeoutMillis,
			collaborators.meterRegistry(), this.clock
		);
		this.negativeTtlNanos = TimeUnit.MILLISECONDS.toNanos(Math.clamp(cachingOptions.negativeTtlMillis(), 200L, 10_000L));
		this.jitterRatio = Math.clamp(cachingOptions.jitterRatio(), 0.0d, 0.30d);
	}

	public <T> CacheLookupResult<T> getOrLoad(
		CacheNamespace namespace, UUID tenantId, String entityKey,
		Supplier<Optional<T>> databaseLoader, Function<T, String> serializer, Function<String, T> deserializer
	) {
		long startNanos = System.nanoTime();
		String cacheKey = CacheKeyPolicy.buildTenantScopedKey(namespace, tenantId, entityKey);
		if (isCentralValkeySingleTier()) {
			return loadViaCentralValkeySingleTier(
				namespace, tenantId, cacheKey, startNanos, databaseLoader, serializer, deserializer
			);
		}
		return loadViaLocalCaffeineSingleTier(
			namespace, tenantId, cacheKey, startNanos, databaseLoader, serializer, deserializer
		);
	}

	private <T> CacheLookupResult<T> loadViaCentralValkeySingleTier(
		CacheNamespace namespace, UUID tenantId, String cacheKey, long startNanos,
		Supplier<Optional<T>> databaseLoader, Function<T, String> serializer, Function<String, T> deserializer
	) {
		GenerationLookup generationLookup = queryCentralGenerationFailOpen(namespace, tenantId);
		String sharedStorageKey = NamespaceEpochTracker.resolveSharedStorageKey(cacheKey, generationLookup.generation());
		boolean valkeyUnavailable = generationLookup.unavailable();
		if (!valkeyUnavailable) {
			SharedPullOutcome<T> sharedOutcome = tryPullFromSharedCache(sharedStorageKey, namespace, deserializer);
			if (sharedOutcome.hit()) {
				telemetryRecorder.recordSharedHit(namespace);
				long durationMicros = Math.max(1L, TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNanos));
				return new CacheLookupResult<>(
					sharedOutcome.value(), CacheHitLayer.L4B_VALKEY, namespace.baseTtlSeconds(), durationMicros
				);
			}
			valkeyUnavailable = sharedOutcome.fallbackTriggered();
		}
		return loadWithSingleFlight(new CacheLoadRequest<>(
			namespace, tenantId, cacheKey, sharedStorageKey, generationLookup.generation(),
			valkeyUnavailable, startNanos, databaseLoader, serializer, deserializer
		));
	}

	private <T> CacheLookupResult<T> loadViaLocalCaffeineSingleTier(
		CacheNamespace namespace, UUID tenantId, String cacheKey, long startNanos,
		Supplier<Optional<T>> databaseLoader, Function<T, String> serializer, Function<String, T> deserializer
	) {
		long activeEpoch = epochTracker.resolveExpectedEpoch(namespace, tenantId);
		LocalCacheEntry existingEntry = localCacheStore.getIfPresent(namespace, cacheKey);
		if (isReusableLocalEntry(existingEntry, activeEpoch, startNanos)) {
			telemetryRecorder.recordLocalHit(namespace);
			return toHitResult(existingEntry, CacheHitLayer.L4A_CAFFEINE, startNanos);
		}
		recordStaleLocalEntryRemoval(namespace, cacheKey, existingEntry, activeEpoch, startNanos);
		String flightKey = NamespaceEpochTracker.resolveSharedStorageKey(cacheKey, activeEpoch);
		return loadWithSingleFlight(new CacheLoadRequest<>(
			namespace, tenantId, cacheKey, flightKey, activeEpoch,
			false, startNanos, databaseLoader, serializer, deserializer
		));
	}

	private GenerationLookup queryCentralGenerationFailOpen(CacheNamespace namespace, UUID tenantId) {
		try {
			long activeGeneration = sharedCachePort.currentGeneration(
				NamespaceEpochTracker.buildGenerationKey(namespace, tenantId)
			);
			return new GenerationLookup(activeGeneration, false);
		} catch (RuntimeException sharedError) {
			log.warn("Central Valkey generation fallback to L6 for namespace={}: {}",
				namespace.namespaceKey(), sharedError.getMessage());
			telemetryRecorder.recordSharedFallback(namespace);
			return new GenerationLookup(0L, true);
		}
	}

	private void recordStaleLocalEntryRemoval(
		CacheNamespace namespace, String cacheKey, @Nullable LocalCacheEntry existingEntry,
		long activeEpoch, long nowNanos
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
		CompletableFuture<LocalCacheEntry> existingFlight = inFlightLoads.putIfAbsent(loadRequest.flightKey(), newFlight);
		if (existingFlight != null) {
			LocalCacheEntry coalescedEntry = awaitSingleFlightResult(existingFlight, loadRequest.namespace());
			telemetryRecorder.recordCoalescedHit(loadRequest.namespace());
			CacheHitLayer coalescedLayer = isCentralValkeySingleTier()
				? CacheHitLayer.L4B_VALKEY
				: CacheHitLayer.L4A_CAFFEINE;
			return toHitResult(coalescedEntry, coalescedLayer, loadRequest.startNanos());
		}
		try {
			return executeSingleFlightPull(loadRequest, newFlight);
		} finally {
			inFlightLoads.remove(loadRequest.flightKey(), newFlight);
		}
	}

	private <T> CacheLookupResult<T> executeSingleFlightPull(
		CacheLoadRequest<T> loadRequest,
		CompletableFuture<LocalCacheEntry> flightPromise
	) {
		try {
			T resolvedValue = loadRequest.databaseLoader().get().orElse(null);
			String serializedPayload = resolvedValue == null ? null : loadRequest.serializer().apply(resolvedValue);
			int estimatedBytes = serializedPayload == null
				? 64
				: serializedPayload.getBytes(StandardCharsets.UTF_8).length;
			long ttlNanos = computeJitteredTtlNanos(loadRequest.namespace(), resolvedValue != null);
			LocalCacheEntry flightEntry = new LocalCacheEntry(
				resolvedValue, resolvedValue != null, loadRequest.activeEpoch(),
				System.nanoTime() + ttlNanos, estimatedBytes
			);
			if (isCentralValkeySingleTier()) {
				populateCentralValkey(loadRequest, serializedPayload, estimatedBytes, ttlNanos);
			} else {
				localCacheStore.put(loadRequest.namespace(), loadRequest.cacheKey(), flightEntry);
			}
			completeFlightAfterRemoval(loadRequest.flightKey(), flightPromise, flightEntry);
			telemetryRecorder.recordDatabaseMiss(loadRequest.namespace(), loadRequest.valkeyAlreadyUnavailable());
			CacheHitLayer missLayer = loadRequest.valkeyAlreadyUnavailable()
				? CacheHitLayer.L4B_FALLBACK_L6
				: CacheHitLayer.L6_DATABASE;
			return toHitResult(flightEntry, missLayer, loadRequest.startNanos());
		} catch (Throwable loadError) {
			inFlightLoads.remove(loadRequest.flightKey(), flightPromise);
			flightPromise.completeExceptionally(loadError);
			throw rethrowAsRuntimeOrError(loadError);
		}
	}

	private <T> void populateCentralValkey(
		CacheLoadRequest<T> loadRequest,
		@Nullable String serializedPayload,
		int payloadBytes,
		long ttlNanos
	) {
		if (loadRequest.valkeyAlreadyUnavailable()) {
			return;
		}
		if (serializedPayload == null) {
			sharedCachePort.put(loadRequest.flightKey(), NEGATIVE_CACHE_SENTINEL, Duration.ofNanos(ttlNanos));
			return;
		}
		if (payloadBytes > CacheNamespace.MAX_SINGLE_ENTRY_BYTES) {
			telemetryRecorder.recordOversizedBypass(loadRequest.namespace(), "l4b");
			return;
		}
		sharedCachePort.put(loadRequest.flightKey(), serializedPayload, Duration.ofNanos(ttlNanos));
	}

	private void completeFlightAfterRemoval(
		String flightKey, CompletableFuture<LocalCacheEntry> flightPromise, LocalCacheEntry cachedEntry
	) {
		inFlightLoads.remove(flightKey, flightPromise);
		flightPromise.complete(cachedEntry);
	}

	private LocalCacheEntry awaitSingleFlightResult(
		CompletableFuture<LocalCacheEntry> existingFlight, CacheNamespace namespace
	) {
		try {
			return existingFlight.get(followerWaitTimeoutMillis, TimeUnit.MILLISECONDS);
		} catch (TimeoutException timeoutException) {
			throw new CoalescedReadTimeoutException(followerWaitTimeoutMillis, "cache_" + namespace.namespaceKey());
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
		try {
			Optional<String> rawPayload = sharedCachePort.get(sharedStorageKey);
			if (rawPayload.isPresent()) {
				String payload = rawPayload.get();
				if (NEGATIVE_CACHE_SENTINEL.equals(payload)) {
					return new SharedPullOutcome<>(true, null, false);
				}
				return new SharedPullOutcome<>(true, deserializer.apply(payload), false);
			}
			telemetryRecorder.recordSharedMiss(namespace);
			return new SharedPullOutcome<>(false, null, false);
		} catch (RuntimeException sharedError) {
			log.warn("Central Valkey fallback to L6 for namespace={}: {}", namespace.namespaceKey(), sharedError.getMessage());
			telemetryRecorder.recordSharedFallback(namespace);
			return new SharedPullOutcome<>(false, null, true);
		}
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
		runAfterCommitOrImmediately(
			() -> executeKeyOnlyInvalidation(namespace, tenantId, cacheKey, updatedEpoch, "after-commit"),
			() -> executeKeyOnlyInvalidation(namespace, tenantId, cacheKey, updatedEpoch, "immediate")
		);
	}

	public void invalidateNamespaceAfterCommit(CacheNamespace namespace, UUID tenantId) {
		String prefixKey = CacheKeyPolicy.buildTenantNamespaceWildcardKey(namespace, tenantId);
		long updatedEpoch = bumpEpochInsideActiveTransaction(namespace, tenantId);
		runAfterCommitOrImmediately(
			() -> executeNamespaceInvalidation(namespace, tenantId, prefixKey, updatedEpoch, "after-commit-prefix"),
			() -> executeNamespaceInvalidation(namespace, tenantId, prefixKey, updatedEpoch, "immediate-prefix")
		);
	}

	private static void runAfterCommitOrImmediately(Runnable afterCommitAction, Runnable immediateAction) {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					afterCommitAction.run();
				}
			});
			return;
		}
		immediateAction.run();
	}

	private long bumpEpochInsideActiveTransaction(CacheNamespace namespace, UUID tenantId) {
		if (isCentralValkeySingleTier()
			|| cacheVersionRepository == null
			|| !TransactionSynchronizationManager.isActualTransactionActive()) {
			return 0L;
		}
		return cacheVersionRepository.incrementEpoch(tenantId, namespace);
	}

	private void executeKeyOnlyInvalidation(
		CacheNamespace namespace, UUID tenantId, String cacheKey, long updatedEpoch, String channel
	) {
		if (isCentralValkeySingleTier()) {
			GenerationLookup lookup = queryCentralGenerationFailOpen(namespace, tenantId);
			sharedCachePort.delete(NamespaceEpochTracker.resolveSharedStorageKey(cacheKey, lookup.generation()));
			emitInvalidationSignal(namespace, tenantId, cacheKey, lookup.generation(), "valkey-direct-del");
			return;
		}
		localCacheStore.invalidate(namespace, cacheKey);
		epochTracker.recordLocalEpoch(namespace, tenantId, updatedEpoch);
		emitInvalidationSignal(namespace, tenantId, cacheKey, updatedEpoch, channel);
	}

	private void executeNamespaceInvalidation(
		CacheNamespace namespace, UUID tenantId, String prefixKey, long updatedEpoch, String channel
	) {
		if (isCentralValkeySingleTier()) {
			long nextGeneration = sharedCachePort.advanceGeneration(
				NamespaceEpochTracker.buildGenerationKey(namespace, tenantId), Math.max(1L, updatedEpoch)
			);
			emitInvalidationSignal(namespace, tenantId, prefixKey, nextGeneration, "valkey-direct-gen");
			return;
		}
		evictTenantPrefixLocally(namespace, tenantId);
		epochTracker.recordLocalEpoch(namespace, tenantId, updatedEpoch);
		emitInvalidationSignal(namespace, tenantId, prefixKey, updatedEpoch, channel);
	}

	private void emitInvalidationSignal(
		CacheNamespace namespace, UUID tenantId, String cacheKey, long effectiveEpoch, String channel
	) {
		CacheInvalidationSignal signal = new CacheInvalidationSignal(
			CacheKeyPolicy.SCHEMA_VERSION, namespace, tenantId, cacheKey, effectiveEpoch,
			instanceId, channel, clock.instant()
		);
		telemetryRecorder.recordInvalidationSignal(signal);
	}

	private void evictTenantPrefixLocally(CacheNamespace namespace, UUID tenantId) {
		String tenantPrefix = "sb:" + CacheKeyPolicy.SCHEMA_VERSION + ":" + namespace.namespaceKey() + ":" + tenantId + ":";
		localCacheStore.invalidateByPrefix(namespace, tenantPrefix);
	}

	private boolean isCentralValkeySingleTier() {
		return runtimeMode == CacheRuntimeMode.SINGLE_TIER_CENTRAL_VALKEY;
	}

	public CacheRuntimeMode runtimeMode() {
		return runtimeMode;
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

	public CacheFallthroughSummary snapshotFallthroughSummary() {
		return telemetryRecorder.snapshotFallthroughSummary();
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
