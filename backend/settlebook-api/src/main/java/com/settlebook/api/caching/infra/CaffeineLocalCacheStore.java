// ---
// title: settlebook-api/caching/infra/CaffeineLocalCacheStore
// description: 'Caffeine W-TinyLFU 및 항목별 지터 만료 정책으로 LocalCacheStore를 구현하는 L4a 인프라 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] Caffeine 라이브러리 의존성을 caching.infra에 격리해 caching.application의 TwoTierCacheService를
//   순수 조정 오케스트레이션으로 유지하고 파일 크기를 축소한다.
// [동작] CacheNamespace별 Caffeine 캐시를 maximumSize·항목별 Expiry·recordStats로 초기화하고
//   단건 조회·저장·키/접두사/전체 무효화·통계 스냅샷을 제공한다.
// [확인] CachingStrategyIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 인프로세스 JVM 힙 기반이므로 다중 인스턴스 간 동기화는 L4b Valkey 또는 V21 에포크 검증이 담당한다.

package com.settlebook.api.caching.infra;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.LocalCacheStore;
import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public class CaffeineLocalCacheStore implements LocalCacheStore {

	private final Map<CacheNamespace, Cache<String, LocalCacheEntry>> localCaches =
		new EnumMap<>(CacheNamespace.class);

	public CaffeineLocalCacheStore() {
		for (CacheNamespace namespace : CacheNamespace.values()) {
			Cache<String, LocalCacheEntry> cache = Caffeine.newBuilder()
				.maximumSize(namespace.maxEntries())
				.expireAfter(buildEntryExpiry())
				.recordStats()
				.build();
			localCaches.put(namespace, cache);
		}
	}

	private static Expiry<String, LocalCacheEntry> buildEntryExpiry() {
		return new Expiry<>() {
			@Override
			public long expireAfterCreate(String key, LocalCacheEntry value, long currentTime) {
				return Math.max(1L, value.expiresAtNanos() - currentTime);
			}

			@Override
			public long expireAfterUpdate(
				String key,
				LocalCacheEntry value,
				long currentTime,
				long currentDuration
			) {
				return Math.max(1L, value.expiresAtNanos() - currentTime);
			}

			@Override
			public long expireAfterRead(
				String key,
				LocalCacheEntry value,
				long currentTime,
				long currentDuration
			) {
				return currentDuration;
			}
		};
	}

	@Override
	public @Nullable LocalCacheEntry getIfPresent(CacheNamespace namespace, String cacheKey) {
		return localCaches.get(namespace).getIfPresent(cacheKey);
	}

	@Override
	public void put(CacheNamespace namespace, String cacheKey, LocalCacheEntry entry) {
		localCaches.get(namespace).put(cacheKey, entry);
	}

	@Override
	public void invalidate(CacheNamespace namespace, String cacheKey) {
		localCaches.get(namespace).invalidate(cacheKey);
	}

	@Override
	public void invalidateByPrefix(CacheNamespace namespace, String keyPrefix) {
		Cache<String, LocalCacheEntry> cache = localCaches.get(namespace);
		for (String existingKey : cache.asMap().keySet()) {
			if (existingKey.startsWith(keyPrefix)) {
				cache.invalidate(existingKey);
			}
		}
	}

	@Override
	public void invalidateAll() {
		localCaches.values().forEach(Cache::invalidateAll);
	}

	@Override
	public LocalCacheStats stats(CacheNamespace namespace) {
		Cache<String, LocalCacheEntry> cache = localCaches.get(namespace);
		CacheStats cacheStats = cache.stats();
		return new LocalCacheStats(
			cache.estimatedSize(),
			cacheStats.hitCount(),
			cacheStats.missCount(),
			cacheStats.evictionCount()
		);
	}
}
