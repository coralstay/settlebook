// ---
// title: settlebook-api/caching/application/NamespaceEpochTracker
// description: 'L4a/L4b 네임스페이스 에포크(Tier 0 V21 DB 에포크 · Tier 1 Valkey O(1) 세대 카운터) 상한 맵 및 동시 갱신 병합기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2027-01-01'
// ---
// [왜] Tier 1 Valkey 다중 인스턴스에서 와일드카드(:*) 무효화 시 SCAN/KEYS 없이 L4b 잔류 키를 O(1)로 즉시 무효화하고,
//   Tier 0 V21 에포크 맵의 무제한 메모리 증가와 2초 그레이스 만료 시 동시 DB 조회 스탬피드를 차단해야 한다.
// [동작] 최대 4,096개 상한의 단조 증가 에포크 맵과 InFlightReadCoalescer를 조합해,
//   L4b 활성화 시 Valkey 세대 카운터(sb:v1:gen:...)를, 비활성화 시 V21 cache_versions 에포크를 조회·전진한다.
// [확인] CachingStrategyIntegrationTest(Valkey 8 2인스턴스+콜드 노드 와일드카드 무효화)로 검증한다.
// [한계] L4b 장애 시 Valkey 세대 조회는 Fail-Open으로 직전 로컬 세대(또는 0)를 반환하고, 복구 시 다음 그레이스 창에 재동기화한다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import com.settlebook.api.caching.infra.CacheVersionRepository;
import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Bounded, coalesced tracker for per-tenant namespace epochs (PostgreSQL V21 in Tier 0, Valkey generation in Tier 1).
 */
@Slf4j
final class NamespaceEpochTracker {

	static final int MAX_EPOCH_MARKERS = 4_096;

	private record CachedEpochMarker(long versionEpoch, long verifiedAtNanos) {
	}

	private final SharedKeyValueCachePort sharedCachePort;
	private final @Nullable CacheVersionRepository cacheVersionRepository;
	private final @Nullable TenantTransactionExecutor tenantTransactionExecutor;
	private final long epochGraceWindowNanos;
	private final Map<String, CachedEpochMarker> epochMarkers = new ConcurrentHashMap<>();
	private final InFlightReadCoalescer refreshCoalescer = new InFlightReadCoalescer();

	NamespaceEpochTracker(
		SharedKeyValueCachePort sharedCachePort,
		@Nullable CacheVersionRepository cacheVersionRepository,
		@Nullable TenantTransactionExecutor tenantTransactionExecutor,
		long epochGraceWindowNanos
	) {
		this.sharedCachePort = sharedCachePort;
		this.cacheVersionRepository = cacheVersionRepository;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.epochGraceWindowNanos = epochGraceWindowNanos;
	}

	static String resolveSharedStorageKey(String baseCacheKey, long activeGeneration) {
		return activeGeneration > 0L ? baseCacheKey + "@g" + activeGeneration : baseCacheKey;
	}

	static String resolveClusterSlotStorageKey(String baseCacheKey, UUID tenantId, long activeGeneration) {
		String hashTaggedKey = CacheKeyPolicy.toClusterSlotHashTaggedKey(baseCacheKey, tenantId);
		return resolveSharedStorageKey(hashTaggedKey, activeGeneration);
	}

	static String buildGenerationKey(CacheNamespace namespace, UUID tenantId) {
		return "sb:" + CacheKeyPolicy.SCHEMA_VERSION + ":gen:" + namespace.namespaceKey() + ":{" + tenantId + "}";
	}

	long resolveExpectedEpoch(CacheNamespace namespace, UUID tenantId) {
		if (!sharedCachePort.isEnabled() && (cacheVersionRepository == null || tenantTransactionExecutor == null)) {
			return 0L;
		}
		String markerKey = buildMarkerKey(namespace, tenantId);
		long nowNanos = System.nanoTime();
		CachedEpochMarker existing = epochMarkers.get(markerKey);
		if (existing != null && (nowNanos - existing.verifiedAtNanos()) < epochGraceWindowNanos) {
			return existing.versionEpoch();
		}
		return refreshCoalescer.executeCoalesced(
			tenantId,
			"epoch:" + namespace.namespaceKey(),
			() -> refreshEpochFromAuthority(namespace, tenantId, markerKey, existing)
		);
	}

	long resolveDurableDatabaseEpochFloor(CacheNamespace namespace, UUID tenantId) {
		if (cacheVersionRepository == null || tenantTransactionExecutor == null) {
			return 0L;
		}
		String markerKey = "db-floor:" + buildMarkerKey(namespace, tenantId);
		long nowNanos = System.nanoTime();
		CachedEpochMarker existing = epochMarkers.get(markerKey);
		if (existing != null && (nowNanos - existing.verifiedAtNanos()) < epochGraceWindowNanos) {
			return existing.versionEpoch();
		}
		return refreshCoalescer.executeCoalesced(
			tenantId,
			"db-floor:" + namespace.namespaceKey(),
			() -> refreshDurableDatabaseFloor(namespace, tenantId, markerKey)
		);
	}

	void invalidateDurableDatabaseEpochFloor(CacheNamespace namespace, UUID tenantId) {
		epochMarkers.remove("db-floor:" + buildMarkerKey(namespace, tenantId));
	}

	long advanceSharedGeneration(CacheNamespace namespace, UUID tenantId, long minimumEpoch) {
		String markerKey = buildMarkerKey(namespace, tenantId);
		CachedEpochMarker existing = epochMarkers.get(markerKey);
		long currentKnown = existing == null ? 0L : existing.versionEpoch();
		long targetFloor = Math.max(1L, Math.max(minimumEpoch, currentKnown + 1L));
		long advancedGeneration = sharedCachePort.advanceGeneration(
			buildGenerationKey(namespace, tenantId),
			targetFloor
		);
		recordLocalEpoch(namespace, tenantId, advancedGeneration);
		return advancedGeneration;
	}

	void recordLocalEpoch(CacheNamespace namespace, UUID tenantId, long updatedEpoch) {
		if (updatedEpoch <= 0L) {
			return;
		}
		String markerKey = buildMarkerKey(namespace, tenantId);
		enforceBoundedCapacity(markerKey);
		long nowNanos = System.nanoTime();
		epochMarkers.compute(markerKey, (unusedKey, existing) -> {
			if (existing != null && existing.versionEpoch() > updatedEpoch) {
				return new CachedEpochMarker(existing.versionEpoch(), nowNanos);
			}
			return new CachedEpochMarker(updatedEpoch, nowNanos);
		});
	}

	void clear() {
		epochMarkers.clear();
	}

	private long refreshEpochFromAuthority(
		CacheNamespace namespace,
		UUID tenantId,
		String markerKey,
		@Nullable CachedEpochMarker fallbackMarker
	) {
		long refreshedAtNanos = System.nanoTime();
		long authoritativeEpoch = sharedCachePort.isEnabled()
			? querySharedGenerationFailOpen(namespace, tenantId, fallbackMarker)
			: queryDatabaseEpoch(namespace, tenantId);
		enforceBoundedCapacity(markerKey);
		CachedEpochMarker stored = epochMarkers.compute(markerKey, (unusedKey, current) -> {
			long monotonicEpoch = current == null
				? authoritativeEpoch
				: Math.max(current.versionEpoch(), authoritativeEpoch);
			return new CachedEpochMarker(monotonicEpoch, refreshedAtNanos);
		});
		return stored.versionEpoch();
	}

	private long querySharedGenerationFailOpen(
		CacheNamespace namespace,
		UUID tenantId,
		@Nullable CachedEpochMarker fallbackMarker
	) {
		try {
			return sharedCachePort.currentGeneration(buildGenerationKey(namespace, tenantId));
		} catch (RuntimeException sharedError) {
			log.debug(
				"Valkey generation lookup fallback for namespace={}: {}",
				namespace.namespaceKey(),
				sharedError.getMessage()
			);
			return fallbackMarker == null ? 0L : fallbackMarker.versionEpoch();
		}
	}

	private long refreshDurableDatabaseFloor(CacheNamespace namespace, UUID tenantId, String markerKey) {
		long refreshedAtNanos = System.nanoTime();
		long databaseEpoch = queryDatabaseEpoch(namespace, tenantId);
		enforceBoundedCapacity(markerKey);
		CachedEpochMarker stored = epochMarkers.compute(markerKey, (unusedKey, current) -> {
			long monotonicEpoch = current == null
				? databaseEpoch
				: Math.max(current.versionEpoch(), databaseEpoch);
			return new CachedEpochMarker(monotonicEpoch, refreshedAtNanos);
		});
		return stored.versionEpoch();
	}

	private long queryDatabaseEpoch(CacheNamespace namespace, UUID tenantId) {
		if (cacheVersionRepository == null || tenantTransactionExecutor == null) {
			return 0L;
		}
		return tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> cacheVersionRepository.findEpoch(tenantId, namespace)
		);
	}

	private void enforceBoundedCapacity(String incomingKey) {
		if (epochMarkers.size() < MAX_EPOCH_MARKERS || epochMarkers.containsKey(incomingKey)) {
			return;
		}
		long nowNanos = System.nanoTime();
		epochMarkers.entrySet().removeIf(
			entry -> (nowNanos - entry.getValue().verifiedAtNanos()) >= epochGraceWindowNanos
		);
		if (epochMarkers.size() >= MAX_EPOCH_MARKERS) {
			epochMarkers.clear();
		}
	}

	private static String buildMarkerKey(CacheNamespace namespace, UUID tenantId) {
		return namespace.namespaceKey() + ":" + tenantId;
	}
}
