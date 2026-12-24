// ---
// title: settlebook-api/caching/application/CachingTelemetry
// description: 'L4 캐시 설정 옵션(CachingOptions) 및 네임스페이스별 관측 스냅샷(NamespaceTelemetrySnapshot) 불변 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] TwoTierCacheService의 책임을 조회·무효화 오케스트레이션으로 집중하고 Checkstyle 파일 길이(480줄) 상한을
//   유지하기 위해 캐시 옵션 및 관측 DTO 레코드를 별도 불변 타입으로 분리한다.
// [동작] CachingOptions와 NamespaceTelemetrySnapshot 레코드를 제공한다.
// [확인] CacheKeyPolicyTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 관측 수치는 개별 API 인스턴스 기동 이후 누적된 로컬 Caffeine 통계 기준이다.

package com.settlebook.api.caching.application;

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
		long evictionCount,
		long stampedeCoalescedCount,
		long baseTtlSeconds,
		long maxEntries,
		boolean immutableSnapshot
	) {
	}
}
