// ---
// title: settlebook-api/caching/application/CachingTelemetry
// description: '단일 계층 캐시 모드·설정 옵션(CachingOptions)·3대 제어 지표 및 네임스페이스 관측 스냅샷 불변 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 단일 캐시 권위 계층(Tier 0 로컬 Caffeine vs Tier 1 중앙 Valkey)의 런타임 모드, 1,200ms 팔로워 대기 상한,
//   5분 슬라이딩 윈도 캐시 폴스루 비율(cache_fallthrough_ratio), 바이트 무게 상한을 일관된 불변 스냅샷으로 전달해야 한다.
// [동작] CacheRuntimeMode, CachingOptions, CacheControlPlaneSummary, NamespaceTelemetrySnapshot 레코드를 제공한다.
// [확인] CacheKeyPolicyTest, CacheHitRatioHealthEvaluatorTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 관측 수치는 개별 API 인스턴스 기동 이후 누적 통계와 최근 5분 슬라이딩 윈도 기준이며, 플릿 합산은 Micrometer/Cloud Monitoring이 수행한다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.HealthStatus;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.kernel.InFlightReadCoalescer;

/**
 * Immutable configuration options, single-tier runtime mode, and telemetry snapshots for Settlebook's cache plane.
 */
public final class CachingTelemetry {

	private CachingTelemetry() {
	}

	public enum CacheRuntimeMode {
		SINGLE_TIER_LOCAL_CAFFEINE,
		SINGLE_TIER_CENTRAL_VALKEY
	}

	public record CachingOptions(
		long epochGraceWindowMillis,
		long negativeTtlMillis,
		double jitterRatio,
		long followerWaitTimeoutMillis
	) {
		public CachingOptions(
			long epochGraceWindowMillis,
			long negativeTtlMillis,
			double jitterRatio
		) {
			this(
				epochGraceWindowMillis,
				negativeTtlMillis,
				jitterRatio,
				InFlightReadCoalescer.DEFAULT_FOLLOWER_WAIT_TIMEOUT_MILLIS
			);
		}

		public static CachingOptions defaults() {
			return new CachingOptions(
				2_000L,
				2_000L,
				0.15d,
				InFlightReadCoalescer.DEFAULT_FOLLOWER_WAIT_TIMEOUT_MILLIS
			);
		}
	}

	public record CacheFallthroughSummary(
		CacheRuntimeMode cacheMode,
		double fallthroughRatioPercent,
		long windowFallthroughCount,
		long windowRequestCount,
		long localHeapWeightBytes,
		long localHeapMaxWeightBytes,
		int maxSingleEntryBytes,
		long followerWaitTimeoutMillis
	) {
	}

	public record NamespaceTelemetrySnapshot(
		CacheNamespace namespace,
		long estimatedSize,
		long hitCount,
		long missCount,
		double hitRatePercent,
		double windowHitRatePercent,
		long windowRequestCount,
		double targetHitRatePercent,
		long evictionCount,
		long expiredRemovalCount,
		long sizeEvictionCount,
		long explicitInvalidationCount,
		long stampedeCoalescedCount,
		long baseTtlSeconds,
		long maxEntries,
		boolean immutableSnapshot,
		HealthStatus healthStatus,
		String recommendedAction
	) {
	}
}
