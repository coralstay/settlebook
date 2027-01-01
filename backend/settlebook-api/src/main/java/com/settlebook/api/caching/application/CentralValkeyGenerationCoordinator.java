// ---
// title: settlebook-api/caching/application/CentralValkeyGenerationCoordinator
// description: '중앙 Valkey 세대 카운터 조회·Fail-Open 미전파 바닥값 복구·재기동 0->1 오염 차단 조건부 적재 조율기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2027-01-01'
// ---
// [왜] 중앙 Valkey 회로 차단기가 열린 동안 발생한 회계 기간 재개방·규칙 변경 무효화가 유실되거나,
//   Valkey 재기동으로 세대가 0으로 초기화된 뒤 구버전 비행 읽기가 세대 1을 오염시키는 반례를
//   TwoTierCacheService 비대화 없이 단일 응집 컴포넌트로 분리해 봉쇄해야 한다.
// [동작] 미전파 세대 바닥값(pendingGenerationFloors)과 관측된 최소 세대(knownMinimumGenerations)를 추적하며,
//   읽기 전 보류 바닥값 재동기화·재기동 0 복귀 감지·Lua 조건부 적재(putIfGenerationMatches)를 수행한다.
// [확인] RuntimeResilienceAndValkeyHardeningIntegrationTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 보류 바닥값 맵은 인스턴스 메모리 상한(MAX_EPOCH_MARKERS)으로 관리되며 영속 바닥값은 PostgreSQL V21 cache_versions에 위임한다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Coordinates monotonic Valkey generation counters, single-RTT MGET reads, fail-open invalidation recovery,
 * restart-reset detection, and generation-verified conditional cache writes.
 */
@Slf4j
final class CentralValkeyGenerationCoordinator {

	record GenerationResolution(long generation, boolean unavailable) {
	}

	record SharedPullOutcome<T>(boolean hit, @Nullable T value, boolean fallbackTriggered) {
	}

	record CentralReadOutcome<T>(
		long generation,
		String sharedStorageKey,
		boolean hit,
		@Nullable T value,
		boolean unavailable
	) {
	}

	private final SharedKeyValueCachePort sharedCachePort;
	private final CacheTelemetryRecorder telemetryRecorder;
	private final Map<String, Long> pendingGenerationFloors = new ConcurrentHashMap<>();
	private final Map<String, Long> knownMinimumGenerations = new ConcurrentHashMap<>();

	CentralValkeyGenerationCoordinator(
		SharedKeyValueCachePort sharedCachePort,
		CacheTelemetryRecorder telemetryRecorder
	) {
		this.sharedCachePort = sharedCachePort;
		this.telemetryRecorder = telemetryRecorder;
	}

	<T> CentralReadOutcome<T> fetchGenerationAndPayloadFailOpen(
		CacheNamespace namespace,
		UUID tenantId,
		String cacheKey,
		long durableDatabaseEpochFloor,
		String negativeSentinel,
		Function<String, T> deserializer
	) {
		String generationKey = NamespaceEpochTracker.buildGenerationKey(namespace, tenantId);
		if (durableDatabaseEpochFloor > 0L) {
			recordKnownMinimumGeneration(generationKey, durableDatabaseEpochFloor);
		}
		if (pendingGenerationFloors.containsKey(generationKey)) {
			return resolveAfterPendingFloorFlush(namespace, tenantId, cacheKey, generationKey, negativeSentinel, deserializer);
		}
		long hintedGeneration = Math.max(
			knownMinimumGenerations.getOrDefault(generationKey, 0L),
			durableDatabaseEpochFloor
		);
		String hintedStorageKey = NamespaceEpochTracker.resolveClusterSlotStorageKey(cacheKey, tenantId, hintedGeneration);
		Map<String, String> batchValues;
		try {
			batchValues = sharedCachePort.getBatch(List.of(generationKey, hintedStorageKey));
		} catch (RuntimeException sharedError) {
			log.warn("Central Valkey MGET fallback to L6 for namespace={}: {}", namespace.namespaceKey(), sharedError.getMessage());
			telemetryRecorder.recordSharedFallback(namespace);
			return new CentralReadOutcome<>(hintedGeneration, hintedStorageKey, false, null, true);
		}
		long actualGeneration = parseNonNegativeGeneration(batchValues.get(generationKey));
		if (actualGeneration < hintedGeneration) {
			return recoverRestartedGeneration(namespace, tenantId, cacheKey, generationKey, hintedGeneration);
		}
		recordKnownMinimumGeneration(generationKey, actualGeneration);
		if (actualGeneration == hintedGeneration) {
			return evaluateInlinePayload(
				actualGeneration, hintedStorageKey, batchValues.get(hintedStorageKey), namespace, negativeSentinel, deserializer
			);
		}
		String latestStorageKey = NamespaceEpochTracker.resolveClusterSlotStorageKey(cacheKey, tenantId, actualGeneration);
		SharedPullOutcome<T> pullOutcome = pullAndDeserializeOrHeal(latestStorageKey, namespace, negativeSentinel, deserializer);
		return new CentralReadOutcome<>(
			actualGeneration, latestStorageKey, pullOutcome.hit(), pullOutcome.value(), pullOutcome.fallbackTriggered()
		);
	}

	private <T> CentralReadOutcome<T> resolveAfterPendingFloorFlush(
		CacheNamespace namespace,
		UUID tenantId,
		String cacheKey,
		String generationKey,
		String negativeSentinel,
		Function<String, T> deserializer
	) {
		OptionalLong reconciledPending = flushPendingGenerationFloor(generationKey);
		if (reconciledPending == null) {
			telemetryRecorder.recordSharedFallback(namespace);
			String fallbackKey = NamespaceEpochTracker.resolveClusterSlotStorageKey(cacheKey, tenantId, 0L);
			return new CentralReadOutcome<>(0L, fallbackKey, false, null, true);
		}
		long activeGeneration = reconciledPending.isPresent()
			? reconciledPending.getAsLong()
			: knownMinimumGenerations.getOrDefault(generationKey, 0L);
		String storageKey = NamespaceEpochTracker.resolveClusterSlotStorageKey(cacheKey, tenantId, activeGeneration);
		SharedPullOutcome<T> pullOutcome = pullAndDeserializeOrHeal(storageKey, namespace, negativeSentinel, deserializer);
		return new CentralReadOutcome<>(
			activeGeneration, storageKey, pullOutcome.hit(), pullOutcome.value(), pullOutcome.fallbackTriggered()
		);
	}

	private <T> CentralReadOutcome<T> recoverRestartedGeneration(
		CacheNamespace namespace,
		UUID tenantId,
		String cacheKey,
		String generationKey,
		long minimumKnownGeneration
	) {
		OptionalLong restored = sharedCachePort.tryAdvanceGeneration(generationKey, minimumKnownGeneration);
		if (restored.isEmpty()) {
			telemetryRecorder.recordSharedFallback(namespace);
			String fallbackKey = NamespaceEpochTracker.resolveClusterSlotStorageKey(cacheKey, tenantId, minimumKnownGeneration);
			return new CentralReadOutcome<>(minimumKnownGeneration, fallbackKey, false, null, true);
		}
		long restoredGeneration = restored.getAsLong();
		recordKnownMinimumGeneration(generationKey, restoredGeneration);
		String restoredKey = NamespaceEpochTracker.resolveClusterSlotStorageKey(cacheKey, tenantId, restoredGeneration);
		telemetryRecorder.recordSharedMiss(namespace);
		return new CentralReadOutcome<>(restoredGeneration, restoredKey, false, null, false);
	}

	private <T> CentralReadOutcome<T> evaluateInlinePayload(
		long activeGeneration,
		String sharedStorageKey,
		@Nullable String rawPayload,
		CacheNamespace namespace,
		String negativeSentinel,
		Function<String, T> deserializer
	) {
		if (rawPayload == null) {
			telemetryRecorder.recordSharedMiss(namespace);
			return new CentralReadOutcome<>(activeGeneration, sharedStorageKey, false, null, false);
		}
		SharedPullOutcome<T> decoded = decodeOrEvictCorruptedPayload(
			sharedStorageKey, rawPayload, namespace, negativeSentinel, deserializer
		);
		return new CentralReadOutcome<>(
			activeGeneration, sharedStorageKey, decoded.hit(), decoded.value(), decoded.fallbackTriggered()
		);
	}

	private static long parseNonNegativeGeneration(@Nullable String rawValue) {
		if (rawValue == null || rawValue.isBlank()) {
			return 0L;
		}
		try {
			return Math.max(0L, Long.parseLong(rawValue.trim()));
		} catch (NumberFormatException ignored) {
			return 0L;
		}
	}

	GenerationResolution resolveGenerationFailOpen(CacheNamespace namespace, UUID tenantId) {
		String generationKey = NamespaceEpochTracker.buildGenerationKey(namespace, tenantId);
		OptionalLong reconciledPending = flushPendingGenerationFloor(generationKey);
		if (reconciledPending == null) {
			telemetryRecorder.recordSharedFallback(namespace);
			return new GenerationResolution(0L, true);
		}
		try {
			long activeGeneration = reconciledPending.isPresent()
				? reconciledPending.getAsLong()
				: sharedCachePort.currentGeneration(generationKey);
			return ensureMonotonicGeneration(namespace, generationKey, activeGeneration);
		} catch (RuntimeException sharedError) {
			log.warn(
				"Central Valkey generation fallback to L6 for namespace={}: {}",
				namespace.namespaceKey(),
				sharedError.getMessage()
			);
			telemetryRecorder.recordSharedFallback(namespace);
			return new GenerationResolution(0L, true);
		}
	}

	long advanceGenerationWithRecovery(CacheNamespace namespace, UUID tenantId, long durableDatabaseEpoch) {
		String generationKey = NamespaceEpochTracker.buildGenerationKey(namespace, tenantId);
		long previousMinimum = knownMinimumGenerations.getOrDefault(generationKey, 0L);
		long targetFloor = Math.max(1L, Math.max(durableDatabaseEpoch, previousMinimum + 1L));
		recordKnownMinimumGeneration(generationKey, targetFloor);
		OptionalLong advanced = sharedCachePort.tryAdvanceGeneration(generationKey, targetFloor);
		if (advanced.isEmpty()) {
			pendingGenerationFloors.merge(generationKey, targetFloor, Math::max);
			return targetFloor;
		}
		long committedGeneration = advanced.getAsLong();
		recordKnownMinimumGeneration(generationKey, committedGeneration);
		clearCommittedPendingFloor(generationKey, committedGeneration);
		return committedGeneration;
	}

	void populateConditionally(
		CacheNamespace namespace,
		UUID tenantId,
		long expectedGeneration,
		String storageKey,
		String serializedPayload,
		Duration ttlDuration
	) {
		String generationKey = NamespaceEpochTracker.buildGenerationKey(namespace, tenantId);
		sharedCachePort.putIfGenerationMatches(
			generationKey,
			expectedGeneration,
			storageKey,
			serializedPayload,
			ttlDuration
		);
	}

	<T> SharedPullOutcome<T> pullAndDeserializeOrHeal(
		String sharedStorageKey,
		CacheNamespace namespace,
		String negativeSentinel,
		Function<String, T> deserializer
	) {
		Optional<String> rawPayload;
		try {
			rawPayload = sharedCachePort.get(sharedStorageKey);
		} catch (RuntimeException sharedError) {
			log.warn("Central Valkey fallback to L6 for namespace={}: {}", namespace.namespaceKey(), sharedError.getMessage());
			telemetryRecorder.recordSharedFallback(namespace);
			return new SharedPullOutcome<>(false, null, true);
		}
		if (rawPayload.isEmpty()) {
			telemetryRecorder.recordSharedMiss(namespace);
			return new SharedPullOutcome<>(false, null, false);
		}
		return decodeOrEvictCorruptedPayload(
			sharedStorageKey, rawPayload.get(), namespace, negativeSentinel, deserializer
		);
	}

	private <T> SharedPullOutcome<T> decodeOrEvictCorruptedPayload(
		String sharedStorageKey,
		String payload,
		CacheNamespace namespace,
		String negativeSentinel,
		Function<String, T> deserializer
	) {
		if (negativeSentinel.equals(payload)) {
			return new SharedPullOutcome<>(true, null, false);
		}
		try {
			return new SharedPullOutcome<>(true, deserializer.apply(payload), false);
		} catch (RuntimeException deserializeError) {
			log.warn(
				"Evicting corrupted Valkey entry for namespace={} to allow L6 self-healing: {}",
				namespace.namespaceKey(),
				deserializeError.getMessage()
			);
			sharedCachePort.delete(sharedStorageKey);
			telemetryRecorder.recordSharedMiss(namespace);
			return new SharedPullOutcome<>(false, null, false);
		}
	}

	void clearForTesting() {
		pendingGenerationFloors.clear();
		knownMinimumGenerations.clear();
	}

	private GenerationResolution ensureMonotonicGeneration(
		CacheNamespace namespace,
		String generationKey,
		long activeGeneration
	) {
		long minimumKnown = knownMinimumGenerations.getOrDefault(generationKey, 0L);
		if (activeGeneration < minimumKnown) {
			OptionalLong restored = sharedCachePort.tryAdvanceGeneration(generationKey, minimumKnown);
			if (restored.isEmpty()) {
				telemetryRecorder.recordSharedFallback(namespace);
				return new GenerationResolution(0L, true);
			}
			long restoredGeneration = restored.getAsLong();
			recordKnownMinimumGeneration(generationKey, restoredGeneration);
			return new GenerationResolution(restoredGeneration, false);
		}
		recordKnownMinimumGeneration(generationKey, activeGeneration);
		return new GenerationResolution(activeGeneration, false);
	}

	private @Nullable OptionalLong flushPendingGenerationFloor(String generationKey) {
		Long pendingFloor = pendingGenerationFloors.get(generationKey);
		if (pendingFloor == null) {
			return OptionalLong.empty();
		}
		OptionalLong advanced = sharedCachePort.tryAdvanceGeneration(generationKey, pendingFloor);
		if (advanced.isEmpty()) {
			return null;
		}
		long committedGeneration = advanced.getAsLong();
		clearCommittedPendingFloor(generationKey, committedGeneration);
		recordKnownMinimumGeneration(generationKey, committedGeneration);
		return OptionalLong.of(committedGeneration);
	}

	private void clearCommittedPendingFloor(String generationKey, long committedGeneration) {
		pendingGenerationFloors.computeIfPresent(
			generationKey,
			(ignoredKey, currentFloor) -> currentFloor <= committedGeneration ? null : currentFloor
		);
	}

	private void recordKnownMinimumGeneration(String generationKey, long generation) {
		if (generation <= 0L) {
			return;
		}
		if (knownMinimumGenerations.size() >= NamespaceEpochTracker.MAX_EPOCH_MARKERS
			&& !knownMinimumGenerations.containsKey(generationKey)) {
			knownMinimumGenerations.clear();
		}
		knownMinimumGenerations.merge(generationKey, generation, Math::max);
	}
}
