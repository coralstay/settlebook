// ---
// title: settlebook-api/caching/domain/LocalCacheStore
// description: 'L4a 인프로세스 로컬 캐시 저장·만료·접두사 무효화·원인별 제거(EXPIRED/SIZE/EXPLICIT) 관측을 추상화하는 순수 도메인 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] TwoTierCacheService가 Caffeine 라이브러리 구현 세부에 직접 결합하지 않도록 L4a 저장소 계약과
//   제거 원인(EXPIRED/SIZE/EXPLICIT) 관측 계약을 caching.domain 포트로 역전시킨다.
// [동작] 네임스페이스별 LocalCacheEntry 조회·저장·단건/접두사/전체 무효화, 제거 원인 리스너 등록 및
//   원인 분해 통계가 포함된 LocalCacheStats 스냅샷 계약을 정의한다.
// [확인] CachingStrategyIntegrationTest, CacheHitRatioHealthEvaluatorTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 W-TinyLFU 축출과 항목별 만료 타이밍은 caching.infra.CaffeineLocalCacheStore가 구현한다.

package com.settlebook.api.caching.domain;

import java.util.Collection;
import org.jspecify.annotations.Nullable;

public interface LocalCacheStore {

	enum RemovalCategory {
		EXPIRED,
		SIZE,
		EXPLICIT
	}

	@FunctionalInterface
	interface RemovalObserver {
		void onRemoval(CacheNamespace namespace, RemovalCategory category);
	}

	record LocalCacheEntry(
		@Nullable Object value,
		boolean present,
		long versionEpoch,
		long expiresAtNanos,
		int estimatedBytes
	) {
		public LocalCacheEntry(
			@Nullable Object value,
			boolean present,
			long versionEpoch,
			long expiresAtNanos
		) {
			this(value, present, versionEpoch, expiresAtNanos, estimateDefaultBytes(value));
		}

		public static int estimateDefaultBytes(@Nullable Object value) {
			if (value == null) {
				return 64;
			}
			if (value instanceof CharSequence charSequence) {
				return Math.max(64, Math.min(Integer.MAX_VALUE / 2, charSequence.length()) * 2);
			}
			if (value instanceof byte[] rawBytes) {
				return Math.max(64, rawBytes.length);
			}
			if (value instanceof Collection<?> collection) {
				return Math.max(128, Math.min(4_000_000, collection.size()) * 256);
			}
			return 256;
		}
	}

	record LocalCacheStats(
		long estimatedSize,
		long hitCount,
		long missCount,
		long evictionCount,
		long expiredRemovalCount,
		long sizeEvictionCount,
		long explicitInvalidationCount,
		long estimatedWeightBytes,
		long oversizedBypassCount
	) {
		public LocalCacheStats(
			long estimatedSize,
			long hitCount,
			long missCount,
			long evictionCount,
			long expiredRemovalCount,
			long sizeEvictionCount,
			long explicitInvalidationCount
		) {
			this(
				estimatedSize,
				hitCount,
				missCount,
				evictionCount,
				expiredRemovalCount,
				sizeEvictionCount,
				explicitInvalidationCount,
				0L,
				0L
			);
		}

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

	default void registerRemovalObserver(RemovalObserver observer) {
		// Optional observer hook for sliding-window removal attribution
	}

	LocalCacheStats stats(CacheNamespace namespace);
}
