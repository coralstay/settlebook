// ---
// title: settlebook-api/caching/application/TwoTierCacheService
// description: 'L4a Caffeine(W-TinyLFU·단일비행·지터) + L4b Valkey(Key-Only 무효화·폴백) + V21 경량 에포크 풀링 2계층 캐시 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 허용된 저변동 설정·불변 마감 스냅샷 4종에서 최선 0.1~2ms 응답을 달성하고 동시 캐시 미스 폭주(Stampede)와
//   만료 눈사태(Avalanche)를 차단하면서, 쓰기 커밋 시 페이로드 Push 없이 키만 전파해 Pull-on-Miss 정합성을 보장해야 한다.
// [동작] 네임스페이스별 Caffeine 캐시(±15% TTL 지터, 2초 Negative Cache, ConcurrentHashMap 단일 비행)를 관리하고,
//   L4b Valkey 조회·장애 시 L6 폴백, Tier 0 V21 cache_versions 8바이트 에포크 검증, TransactionSynchronization.afterCommit
//   Key-Only 무효화(NOLOOP 자기 신호 무시) 및 Micrometer 적중률·관측 스냅샷을 제공한다.
// [확인] CacheKeyPolicyTest 및 CachingStrategyIntegrationTest(Testcontainers PostgreSQL 18 + Valkey 8)로 검증한다.
// [한계] 열린 금액·미마감 원장·주문·실시간 대사 서비스에서의 주입은 ArchUnit 규칙으로 빌드 시점에 차단된다.

package com.settlebook.api.caching.application;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import com.settlebook.api.caching.application.CachingTelemetry.CachingOptions;
import com.settlebook.api.caching.application.CachingTelemetry.NamespaceTelemetrySnapshot;
import com.settlebook.api.caching.domain.CacheInvalidationSignal;
import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheLookupResult.CacheHitLayer;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import com.settlebook.api.caching.infra.CacheVersionRepository;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 2-tier application cache combining L4a Caffeine (W-TinyLFU, jitter, single-flight, negative caching),
 * optional L4b Valkey/Redis (fail-open to L6), V21 8-byte epoch polling, and key-only afterCommit invalidation.
 */
@Slf4j
public class TwoTierCacheService {

	private static final int MAX_RECENT_SIGNALS = 20;

	private record CacheLoadRequest<T>(
		CacheNamespace namespace,
		UUID tenantId,
		String cacheKey,
		long activeEpoch,
		long startNanos,
		Supplier<Optional<T>> databaseLoader,
		Function<T, String> serializer,
		Function<String, T> deserializer
	) {
	}

	private record CachedEntry(
		@Nullable Object value,
		boolean present,
		long versionEpoch,
		long expiresAtNanos
	) {
	}

	private record CachedEpochMarker(long versionEpoch, long verifiedAtNanos) {
	}

	private final String instanceId;
	private final SharedKeyValueCachePort sharedCachePort;
	private final @Nullable CacheVersionRepository cacheVersionRepository;
	private final @Nullable TenantTransactionExecutor tenantTransactionExecutor;
	private final @Nullable MeterRegistry meterRegistry;
	private final Clock clock;
	private final long epochGraceWindowNanos;
	private final long negativeTtlNanos;
	private final double jitterRatio;
	private final Map<CacheNamespace, Cache<String, CachedEntry>> localCaches = new EnumMap<>(CacheNamespace.class);
	private final Map<CacheNamespace, AtomicLong> coalescedCounters = new EnumMap<>(CacheNamespace.class);
	private final Map<String, CompletableFuture<CachedEntry>> inFlightLoads = new ConcurrentHashMap<>();
	private final Map<String, CachedEpochMarker> epochMarkers = new ConcurrentHashMap<>();
	private final Deque<CacheInvalidationSignal> recentInvalidationRing = new ArrayDeque<>();
	private final AtomicLong totalInvalidationSignals = new AtomicLong();

	public TwoTierCacheService(
		String instanceId,
		SharedKeyValueCachePort sharedCachePort,
		@Nullable CacheVersionRepository cacheVersionRepository,
		@Nullable TenantTransactionExecutor tenantTransactionExecutor,
		@Nullable MeterRegistry meterRegistry,
		Clock clock,
		CachingOptions cachingOptions
	) {
		this.instanceId = instanceId;
		this.sharedCachePort = sharedCachePort;
		this.cacheVersionRepository = cacheVersionRepository;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.meterRegistry = meterRegistry;
		this.clock = clock;
		this.epochGraceWindowNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, cachingOptions.epochGraceWindowMillis()));
		this.negativeTtlNanos = TimeUnit.MILLISECONDS.toNanos(Math.clamp(cachingOptions.negativeTtlMillis(), 200L, 10_000L));
		this.jitterRatio = Math.clamp(cachingOptions.jitterRatio(), 0.0d, 0.30d);
		initializeLocalCaches();
		this.sharedCachePort.subscribeInvalidations(this::handleRemoteInvalidationSignal);
	}

	private void initializeLocalCaches() {
		for (CacheNamespace namespace : CacheNamespace.values()) {
			Cache<String, CachedEntry> cache = Caffeine.newBuilder()
				.maximumSize(namespace.maxEntries())
				.expireAfter(buildJitteredExpiry())
				.recordStats()
				.build();
			localCaches.put(namespace, cache);
			coalescedCounters.put(namespace, new AtomicLong());
		}
	}

	private Expiry<String, CachedEntry> buildJitteredExpiry() {
		return new Expiry<>() {
			@Override
			public long expireAfterCreate(String key, CachedEntry value, long currentTime) {
				return Math.max(1L, value.expiresAtNanos() - currentTime);
			}
			@Override
			public long expireAfterUpdate(String key, CachedEntry value, long currentTime, long currentDuration) {
				return Math.max(1L, value.expiresAtNanos() - currentTime);
			}
			@Override
			public long expireAfterRead(String key, CachedEntry value, long currentTime, long currentDuration) {
				return currentDuration;
			}
		};
	}

	public <T> CacheLookupResult<T> getOrLoad(
		CacheNamespace namespace, UUID tenantId, String entityKey,
		Supplier<Optional<T>> databaseLoader, Function<T, String> serializer, Function<String, T> deserializer
	) {
		long startNanos = System.nanoTime();
		String cacheKey = CacheKeyPolicy.buildTenantScopedKey(namespace, tenantId, entityKey);
		long activeEpoch = resolveExpectedEpochIfNeeded(namespace, tenantId);
		CachedEntry existingEntry = localCaches.get(namespace).getIfPresent(cacheKey);
		if (isReusableLocalEntry(existingEntry, activeEpoch, startNanos)) {
			recordMetric("l4a", "hit", namespace);
			return toHitResult(existingEntry, CacheHitLayer.L4A_CAFFEINE, startNanos);
		}
		return loadWithSingleFlight(new CacheLoadRequest<>(
			namespace, tenantId, cacheKey, activeEpoch, startNanos, databaseLoader, serializer, deserializer
		));
	}

	@SuppressWarnings("unchecked")
	private <T> CacheLookupResult<T> toHitResult(CachedEntry entry, CacheHitLayer layer, long startNanos) {
		long nowNanos = System.nanoTime();
		long remainingSeconds = Math.max(0L, TimeUnit.NANOSECONDS.toSeconds(entry.expiresAtNanos() - nowNanos));
		long durationMicros = Math.max(1L, TimeUnit.NANOSECONDS.toMicros(nowNanos - startNanos));
		return new CacheLookupResult<>((T) entry.value(), layer, remainingSeconds, durationMicros);
	}

	private boolean isReusableLocalEntry(@Nullable CachedEntry entry, long activeEpoch, long nowNanos) {
		return entry != null && entry.versionEpoch() == activeEpoch && nowNanos < entry.expiresAtNanos();
	}

	private <T> CacheLookupResult<T> loadWithSingleFlight(CacheLoadRequest<T> loadRequest) {
		CompletableFuture<CachedEntry> newFlight = new CompletableFuture<>();
		CompletableFuture<CachedEntry> existingFlight = inFlightLoads.putIfAbsent(loadRequest.cacheKey(), newFlight);
		if (existingFlight != null) {
			coalescedCounters.get(loadRequest.namespace()).incrementAndGet();
			incrementCounter("settlebook.cache.stampede.coalesced.total", "namespace", loadRequest.namespace().namespaceKey());
			CachedEntry coalescedEntry = existingFlight.join();
			return toHitResult(coalescedEntry, CacheHitLayer.L4A_CAFFEINE, loadRequest.startNanos());
		}
		try {
			return executeSingleFlightPull(loadRequest, newFlight);
		} finally {
			inFlightLoads.remove(loadRequest.cacheKey(), newFlight);
		}
	}

	private <T> CacheLookupResult<T> executeSingleFlightPull(
		CacheLoadRequest<T> loadRequest,
		CompletableFuture<CachedEntry> flightPromise
	) {
		try {
			SharedPullOutcome<T> sharedOutcome = tryPullFromSharedCache(
				loadRequest.cacheKey(), loadRequest.namespace(), loadRequest.deserializer()
			);
			if (sharedOutcome.hit()) {
				CachedEntry cachedEntry = storeLocal(
					loadRequest.namespace(), loadRequest.cacheKey(), sharedOutcome.value(), loadRequest.activeEpoch()
				);
				flightPromise.complete(cachedEntry);
				recordMetric("l4b", "hit", loadRequest.namespace());
				return toHitResult(cachedEntry, CacheHitLayer.L4B_VALKEY, loadRequest.startNanos());
			}
			Optional<T> loadedFromDb = loadRequest.databaseLoader().get();
			T resolvedValue = loadedFromDb.orElse(null);
			CachedEntry cachedEntry = storeLocal(
				loadRequest.namespace(), loadRequest.cacheKey(), resolvedValue, loadRequest.activeEpoch()
			);
			populateSharedCacheIfPresent(
				loadRequest.cacheKey(), resolvedValue, loadRequest.namespace(), loadRequest.serializer()
			);
			flightPromise.complete(cachedEntry);
			recordMetric("l4a", "miss", loadRequest.namespace());
			CacheHitLayer missLayer = sharedOutcome.fallbackTriggered()
				? CacheHitLayer.L4B_FALLBACK_L6
				: CacheHitLayer.L6_DATABASE;
			return toHitResult(cachedEntry, missLayer, loadRequest.startNanos());
		} catch (RuntimeException loadError) {
			flightPromise.completeExceptionally(loadError);
			throw loadError;
		}
	}

	private record SharedPullOutcome<T>(boolean hit, @Nullable T value, boolean fallbackTriggered) {
	}

	private <T> SharedPullOutcome<T> tryPullFromSharedCache(
		String cacheKey, CacheNamespace namespace, Function<String, T> deserializer
	) {
		if (!sharedCachePort.isEnabled()) {
			return new SharedPullOutcome<>(false, null, false);
		}
		try {
			Optional<String> rawPayload = sharedCachePort.get(cacheKey);
			if (rawPayload.isPresent()) {
				return new SharedPullOutcome<>(true, deserializer.apply(rawPayload.get()), false);
			}
			recordMetric("l4b", "miss", namespace);
			return new SharedPullOutcome<>(false, null, false);
		} catch (RuntimeException sharedError) {
			log.warn("L4b shared cache fallback to L6 for namespace={}: {}", namespace.namespaceKey(), sharedError.getMessage());
			incrementCounter("settlebook.cache.l4b.fallback.total", "namespace", namespace.namespaceKey());
			return new SharedPullOutcome<>(false, null, true);
		}
	}

	private <T> void populateSharedCacheIfPresent(
		String cacheKey, @Nullable T resolvedValue, CacheNamespace namespace, Function<T, String> serializer
	) {
		if (sharedCachePort.isEnabled() && resolvedValue != null) {
			sharedCachePort.put(cacheKey, serializer.apply(resolvedValue), Duration.ofSeconds(namespace.baseTtlSeconds()));
		}
	}

	private <T> CachedEntry storeLocal(CacheNamespace namespace, String cacheKey, @Nullable T value, long activeEpoch) {
		long ttlNanos = computeJitteredTtlNanos(namespace, value != null);
		CachedEntry entry = new CachedEntry(value, value != null, activeEpoch, System.nanoTime() + ttlNanos);
		localCaches.get(namespace).put(cacheKey, entry);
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

	/**
	 * Increments the V21 cache_versions epoch inside the caller's active write transaction (when present)
	 * and schedules key-only invalidation strictly on afterCommit so rolled-back writes never pollute caches.
	 */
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

	/**
	 * Invalidates every cached entry belonging to a tenant within the given namespace strictly after commit.
	 */
	public void invalidateNamespaceAfterCommit(CacheNamespace namespace, UUID tenantId) {
		String prefixKey = CacheKeyPolicy.buildTenantNamespaceWildcardKey(namespace, tenantId);
		long updatedEpoch = bumpEpochInsideActiveTransaction(namespace, tenantId);
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					evictTenantPrefixLocally(namespace, tenantId);
					publishSignalAndDeleteShared(namespace, tenantId, prefixKey, updatedEpoch, "after-commit-prefix");
				}
			});
			return;
		}
		evictTenantPrefixLocally(namespace, tenantId);
		publishSignalAndDeleteShared(namespace, tenantId, prefixKey, updatedEpoch, "immediate-prefix");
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
		localCaches.get(namespace).invalidate(cacheKey);
		updateLocalEpochMarker(namespace, tenantId, updatedEpoch);
		publishSignalAndDeleteShared(namespace, tenantId, cacheKey, updatedEpoch, channel);
	}

	private void publishSignalAndDeleteShared(
		CacheNamespace namespace, UUID tenantId, String cacheKey, long updatedEpoch, String channel
	) {
		if (sharedCachePort.isEnabled() && !cacheKey.endsWith(":*")) {
			sharedCachePort.delete(cacheKey);
		}
		CacheInvalidationSignal signal = new CacheInvalidationSignal(
			CacheKeyPolicy.SCHEMA_VERSION, namespace, tenantId, cacheKey, updatedEpoch,
			instanceId, sharedCachePort.isEnabled() ? "valkey-key-only" : channel, clock.instant()
		);
		recordInvalidationSignal(signal);
		if (sharedCachePort.isEnabled()) {
			sharedCachePort.publishInvalidationKey(signal);
		}
	}

	private void handleRemoteInvalidationSignal(CacheInvalidationSignal signal) {
		if (instanceId.equals(signal.sourceInstanceId())) {
			return; // NOLOOP: ignore our own invalidation signal
		}
		if (signal.cacheKey().endsWith(":*")) {
			evictTenantPrefixLocally(signal.namespace(), signal.tenantId());
		} else {
			localCaches.get(signal.namespace()).invalidate(signal.cacheKey());
		}
		updateLocalEpochMarker(signal.namespace(), signal.tenantId(), signal.versionEpoch());
		recordInvalidationSignal(signal);
	}

	private void evictTenantPrefixLocally(CacheNamespace namespace, UUID tenantId) {
		String tenantPrefix = "sb:" + CacheKeyPolicy.SCHEMA_VERSION + ":" + namespace.namespaceKey() + ":" + tenantId + ":";
		Cache<String, CachedEntry> cache = localCaches.get(namespace);
		for (String existingKey : cache.asMap().keySet()) {
			if (existingKey.startsWith(tenantPrefix)) {
				cache.invalidate(existingKey);
			}
		}
	}

	private long resolveExpectedEpochIfNeeded(CacheNamespace namespace, UUID tenantId) {
		if (sharedCachePort.isEnabled() || cacheVersionRepository == null || tenantTransactionExecutor == null) {
			return 0L;
		}
		String markerKey = namespace.namespaceKey() + ":" + tenantId;
		long nowNanos = System.nanoTime();
		CachedEpochMarker marker = epochMarkers.get(markerKey);
		if (marker != null && (nowNanos - marker.verifiedAtNanos()) < epochGraceWindowNanos) {
			return marker.versionEpoch();
		}
		long dbEpoch = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> cacheVersionRepository.findEpoch(tenantId, namespace)
		);
		epochMarkers.put(markerKey, new CachedEpochMarker(dbEpoch, nowNanos));
		return dbEpoch;
	}

	private void updateLocalEpochMarker(CacheNamespace namespace, UUID tenantId, long updatedEpoch) {
		if (updatedEpoch > 0L) {
			epochMarkers.put(namespace.namespaceKey() + ":" + tenantId, new CachedEpochMarker(updatedEpoch, System.nanoTime()));
		}
	}

	private void recordInvalidationSignal(CacheInvalidationSignal signal) {
		synchronized (recentInvalidationRing) {
			if (recentInvalidationRing.size() >= MAX_RECENT_SIGNALS) {
				recentInvalidationRing.removeLast();
			}
			recentInvalidationRing.addFirst(signal);
		}
		totalInvalidationSignals.incrementAndGet();
		incrementCounter("settlebook.cache.invalidation.signals.total", "channel", signal.channel());
	}

	private void recordMetric(String tier, String outcome, CacheNamespace namespace) {
		if (meterRegistry != null) {
			meterRegistry.counter(
				"settlebook.cache.requests.total", "tier", tier, "result", outcome, "namespace", namespace.namespaceKey()
			).increment();
		}
	}

	private void incrementCounter(String metricName, String tagKey, String tagValue) {
		if (meterRegistry != null) {
			meterRegistry.counter(metricName, tagKey, tagValue).increment();
		}
	}

	public String instanceId() { return instanceId; }
	public SharedKeyValueCachePort sharedCachePort() { return sharedCachePort; }
	public long totalInvalidationSignalCount() { return totalInvalidationSignals.get(); }

	public List<NamespaceTelemetrySnapshot> snapshotAllNamespaces() {
		return java.util.Arrays.stream(CacheNamespace.values()).map(this::snapshotNamespace).toList();
	}

	private NamespaceTelemetrySnapshot snapshotNamespace(CacheNamespace namespace) {
		Cache<String, CachedEntry> cache = localCaches.get(namespace);
		CacheStats stats = cache.stats();
		double hitRatePercent = stats.requestCount() == 0L ? 0.0d : Math.round(stats.hitRate() * 10_000.0d) / 100.0d;
		return new NamespaceTelemetrySnapshot(
			namespace, cache.estimatedSize(), stats.hitCount(), stats.missCount(), hitRatePercent,
			stats.evictionCount(), coalescedCounters.get(namespace).get(),
			namespace.baseTtlSeconds(), namespace.maxEntries(), namespace.isImmutableSnapshot()
		);
	}

	public List<CacheInvalidationSignal> recentInvalidationSignals() {
		synchronized (recentInvalidationRing) {
			return List.copyOf(recentInvalidationRing);
		}
	}

	public void clearAllLocalCachesForTesting() {
		localCaches.values().forEach(Cache::invalidateAll);
		epochMarkers.clear();
	}
}
