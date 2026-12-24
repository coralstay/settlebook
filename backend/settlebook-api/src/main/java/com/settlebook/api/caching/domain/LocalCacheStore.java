// ---
// title: settlebook-api/caching/domain/LocalCacheStore
// description: 'L4a 인프로세스 로컬 캐시 저장·만료·접두사 무효화·통계 스냅샷을 추상화하는 순수 도메인 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] TwoTierCacheService가 Caffeine 라이브러리 구현 세부에 직접 결합하지 않도록 L4a 저장소 계약을
//   caching.domain 포트로 역전시키고 Caffeine 어댑터를 caching.infra로 분리한다.
// [동작] 네임스페이스별 LocalCacheEntry 조회·저장·단건/접두사/전체 무효화와 LocalCacheStats 스냅샷 계약을 정의한다.
// [확인] CachingStrategyIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 W-TinyLFU 축출과 항목별 만료 타이밍은 caching.infra.CaffeineLocalCacheStore가 구현한다.

package com.settlebook.api.caching.domain;

import org.jspecify.annotations.Nullable;

public interface LocalCacheStore {

	record LocalCacheEntry(
		@Nullable Object value,
		boolean present,
		long versionEpoch,
		long expiresAtNanos
	) {
	}

	record LocalCacheStats(
		long estimatedSize,
		long hitCount,
		long missCount,
		long evictionCount
	) {
		public double hitRatePercent() {
			long totalRequests = hitCount + missCount;
			return totalRequests == 0L
				? 0.0d
				: Math.round(((double) hitCount / (double) totalRequests) * 10_000.0d) / 100.0d;
		}
	}

	@Nullable
	LocalCacheEntry getIfPresent(CacheNamespace namespace, String cacheKey);

	void put(CacheNamespace namespace, String cacheKey, LocalCacheEntry entry);

	void invalidate(CacheNamespace namespace, String cacheKey);

	void invalidateByPrefix(CacheNamespace namespace, String keyPrefix);

	void invalidateAll();

	LocalCacheStats stats(CacheNamespace namespace);
}
