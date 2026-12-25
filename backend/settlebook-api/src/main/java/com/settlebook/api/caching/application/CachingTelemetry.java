// ---
// title: settlebook-api/caching/application/CachingTelemetry
// description: 'L4 캐시 설정 옵션(CachingOptions) 및 슬라이딩 윈도·원인 분해·건강 판정이 포함된 관측 스냅샷 불변 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] TwoTierCacheService의 책임을 조회·무효화 오케스트레이션으로 집중하고 Checkstyle 파일 길이(480줄) 상한을
//   유지하면서 5분 슬라이딩 윈도 적중률·제거 원인 3분해·건강 판정 상태를 불변 스냅샷으로 전달한다.
// [동작] CachingOptions와 NamespaceTelemetrySnapshot 레코드를 제공한다.
// [확인] CacheKeyPolicyTest, CacheHitRatioHealthEvaluatorTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 관측 수치는 개별 API 인스턴스 기동 이후 누적 통계와 최근 5분 슬라이딩 윈도 기준이다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.HealthStatus;
import com.settlebook.api.caching.domain.CacheNamespace;

/**
 * Immutable configuration options and namespace telemetry snapshots for Settlebook's 2-tier L4 cache.
 */
public final class CachingTelemetry {

	private CachingTelemetry() {
	}

	public record CachingOptions(
		long epochGraceWindowMillis,
		long negativeTtlMillis,
		double jitterRatio
	) {
		public static CachingOptions defaults() {
			return new CachingOptions(2_000L, 2_000L, 0.15d);
		}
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
