// ---
// title: settlebook-api/caching/infra/CaffeineLocalCacheStore
// description: 'Caffeine W-TinyLFU·항목별 지터 만료·RemovalCause 3분해(EXPIRED/SIZE/EXPLICIT) 계측으로 LocalCacheStore를 구현하는 L4a 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] Caffeine 라이브러리 의존성을 caching.infra에 격리하면서 만료(EXPIRED)·용량 축출(SIZE)·명시적 무효화(EXPLICIT)를
//   동기적으로 분해 계측해 적중률 저하 원인을 정확히 판별해야 한다.
// [동작] CacheNamespace별 Caffeine 캐시를 maximumSize·항목별 Expiry·동기 executor·removalListener·recordStats로 초기화하고
//   원인별 제거 카운터와 Micrometer settlebook.cache.evictions.total 메트릭을 갱신한다.
// [확인] CacheHitRatioHealthEvaluatorTest, CachingStrategyIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 인프로세스 JVM 힙 기반이므로 다중 인스턴스 간 동기화는 L4b Valkey 또는 V21 에포크 검증이 담당한다.

package com.settlebook.api.caching.infra;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.RemovalCause;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.LocalCacheStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

public class CaffeineLocalCacheStore implements LocalCacheStore {

	private final @Nullable MeterRegistry meterRegistry;
	private final Map<CacheNamespace, Cache<String, LocalCacheEntry>> localCaches =
		new EnumMap<>(CacheNamespace.class);
	private final Map<CacheNamespace, RemovalCounters> removalCounters =
		new EnumMap<>(CacheNamespace.class);
	private final List<RemovalObserver> removalObservers = new CopyOnWriteArrayList<>();

	public CaffeineLocalCacheStore() {
		this(null);
	}

	public CaffeineLocalCacheStore(@Nullable MeterRegistry meterRegistry) {
		this.meterRegistry = meterRegistry;
		for (CacheNamespace namespace : CacheNamespace.values()) {
			removalCounters.put(namespace, new RemovalCounters());
			Cache<String, LocalCacheEntry> cache = Caffeine.newBuilder()
				.maximumSize(namespace.maxEntries())
				.expireAfter(buildEntryExpiry())
				.executor(Runnable::run)
				.removalListener((String key, LocalCacheEntry value, RemovalCause cause) ->
					recordRemoval(namespace, cause))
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

	private void recordRemoval(CacheNamespace namespace, RemovalCause cause) {
		RemovalCategory category = mapRemovalCategory(cause);
		if (category == null) {
			return;
		}
		RemovalCounters counters = removalCounters.get(namespace);
		String causeTag = switch (category) {
			case EXPIRED -> {
				counters.expired.incrementAndGet();
				yield "expired";
			}
			case SIZE -> {
				counters.size.incrementAndGet();
				yield "size";
			}
			case EXPLICIT -> {
				counters.explicit.incrementAndGet();
				yield "explicit";
			}
		};
		if (meterRegistry != null) {
			meterRegistry.counter(
				"settlebook.cache.evictions.total",
				"namespace", namespace.namespaceKey(),
				"cause", causeTag
			).increment();
		}
		for (RemovalObserver observer : removalObservers) {
			observer.onRemoval(namespace, category);
		}
	}

	private static @Nullable RemovalCategory mapRemovalCategory(RemovalCause cause) {
		return switch (cause) {
			case EXPIRED -> RemovalCategory.EXPIRED;
			case SIZE -> RemovalCategory.SIZE;
			case EXPLICIT -> RemovalCategory.EXPLICIT;
			case REPLACED, COLLECTED -> null;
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
	public void registerRemovalObserver(RemovalObserver observer) {
		removalObservers.add(observer);
	}

	@Override
	public LocalCacheStats stats(CacheNamespace namespace) {
		Cache<String, LocalCacheEntry> cache = localCaches.get(namespace);
		cache.cleanUp();
		CacheStats cacheStats = cache.stats();
		RemovalCounters counters = removalCounters.get(namespace);
		return new LocalCacheStats(
			cache.estimatedSize(),
			cacheStats.hitCount(),
			cacheStats.missCount(),
			cacheStats.evictionCount(),
			counters.expired.get(),
			counters.size.get(),
			counters.explicit.get()
		);
	}

	private static final class RemovalCounters {
		private final AtomicLong expired = new AtomicLong();
		private final AtomicLong size = new AtomicLong();
		private final AtomicLong explicit = new AtomicLong();
	}
}
