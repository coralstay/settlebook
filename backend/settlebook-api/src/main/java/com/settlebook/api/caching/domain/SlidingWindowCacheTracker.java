// ---
// title: settlebook-api/caching/domain/SlidingWindowCacheTracker
// description: '누적 적중률 착시를 차단하기 위해 네임스페이스별 최근 5분(1분 버킷 5개) 히트·미스·제거 원인을 추적하는 순수 도메인 모델'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 인스턴스 기동 이후 누적 히트율은 과거 트래픽에 묻혀 최근 적중률 급락이나 용량 축출 폭주를 놓치므로,
//   고정 메모리 5분 슬라이딩 윈도 버킷으로 최근 히트·미스 및 EXPIRED/SIZE/EXPLICIT 제거 건수를 추적해야 한다.
// [동작] CacheNamespace별 5개 1분 버킷 링 배열에 epochMinute 기준으로 히트·미스·제거 원인을 누적하고,
//   조회 시 만료된 과거 분 버킷을 제외해 최근 5분 WindowMetrics를 반환한다.
// [확인] CacheHitRatioHealthEvaluatorTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 인프로세스 메모리 링 버킷이므로 인스턴스 재기동 시 최근 5분 윈도는 0부터 다시 시작한다.

package com.settlebook.api.caching.domain;

import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.WindowMetrics;
import com.settlebook.api.caching.domain.LocalCacheStore.RemovalCategory;
import java.time.Clock;
import java.util.EnumMap;
import java.util.Map;

/**
 * Fixed-memory 5-minute sliding-window tracker for cache hits, misses, and removal causes per namespace.
 */
public final class SlidingWindowCacheTracker {

	public static final int WINDOW_MINUTES = 5;

	private final Clock clock;
	private final Map<CacheNamespace, MinuteBucket[]> bucketsByNamespace = new EnumMap<>(CacheNamespace.class);

	public SlidingWindowCacheTracker(Clock clock) {
		this.clock = clock;
		for (CacheNamespace namespace : CacheNamespace.values()) {
			MinuteBucket[] ring = new MinuteBucket[WINDOW_MINUTES];
			for (int index = 0; index < WINDOW_MINUTES; index++) {
				ring[index] = new MinuteBucket();
			}
			bucketsByNamespace.put(namespace, ring);
		}
	}

	public void recordHit(CacheNamespace namespace) {
		MinuteBucket[] ring = bucketsByNamespace.get(namespace);
		synchronized (ring) {
			currentBucket(ring).hitCount++;
		}
	}

	public void recordMiss(CacheNamespace namespace) {
		MinuteBucket[] ring = bucketsByNamespace.get(namespace);
		synchronized (ring) {
			currentBucket(ring).missCount++;
		}
	}

	public void recordRemoval(CacheNamespace namespace, RemovalCategory category) {
		MinuteBucket[] ring = bucketsByNamespace.get(namespace);
		synchronized (ring) {
			MinuteBucket bucket = currentBucket(ring);
			switch (category) {
				case EXPIRED -> bucket.expiredRemovals++;
				case SIZE -> bucket.sizeEvictions++;
				case EXPLICIT -> bucket.explicitInvalidations++;
			}
		}
	}

	public WindowMetrics snapshot(CacheNamespace namespace) {
		long currentMinute = currentEpochMinute();
		long minActiveMinute = currentMinute - (WINDOW_MINUTES - 1L);
		MinuteBucket[] ring = bucketsByNamespace.get(namespace);
		long hits = 0L;
		long misses = 0L;
		long expired = 0L;
		long sizeEvictions = 0L;
		long explicitInvalidations = 0L;
		synchronized (ring) {
			for (MinuteBucket bucket : ring) {
				if (bucket.epochMinute >= minActiveMinute && bucket.epochMinute <= currentMinute) {
					hits += bucket.hitCount;
					misses += bucket.missCount;
					expired += bucket.expiredRemovals;
					sizeEvictions += bucket.sizeEvictions;
					explicitInvalidations += bucket.explicitInvalidations;
				}
			}
		}
		return new WindowMetrics(hits, misses, expired, sizeEvictions, explicitInvalidations);
	}

	public void resetAll() {
		for (MinuteBucket[] ring : bucketsByNamespace.values()) {
			synchronized (ring) {
				for (MinuteBucket bucket : ring) {
					bucket.resetTo(-1L);
				}
			}
		}
	}

	private MinuteBucket currentBucket(MinuteBucket[] ring) {
		long epochMinute = currentEpochMinute();
		int slot = Math.floorMod(epochMinute, WINDOW_MINUTES);
		MinuteBucket bucket = ring[slot];
		if (bucket.epochMinute != epochMinute) {
			bucket.resetTo(epochMinute);
		}
		return bucket;
	}

	private long currentEpochMinute() {
		return clock.instant().getEpochSecond() / 60L;
	}

	private static final class MinuteBucket {
		private long epochMinute = -1L;
		private long hitCount;
		private long missCount;
		private long expiredRemovals;
		private long sizeEvictions;
		private long explicitInvalidations;

		private void resetTo(long targetEpochMinute) {
			this.epochMinute = targetEpochMinute;
			this.hitCount = 0L;
			this.missCount = 0L;
			this.expiredRemovals = 0L;
			this.sizeEvictions = 0L;
			this.explicitInvalidations = 0L;
		}
	}
}
