// ---
// title: settlebook-api/caching/domain/CacheLookupResult
// description: '캐시 조회 결과와 히트 계층·소요 시간·RFC 9211 Cache-Status 및 Server-Timing 헤더 생성을 캡슐화하는 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 컨트롤러가 내부 캐시 히트·미스·우회 여부를 일관된 RFC 9211 Cache-Status 및 Server-Timing 헤더로
//   노출해 운영 관측성과 /labs/caching 실측 검증에 활용할 수 있어야 한다.
// [동작] 조회 값, 히트 계층(L4A_CAFFEINE·L4B_VALKEY·L6_DATABASE·L4B_FALLBACK_L6·BYPASS_OPEN_FINANCIAL),
//   남은 TTL, 소요 마이크로초를 보관하고 표준 HTTP 헤더 문자열을 포맷한다.
// [확인] CacheKeyPolicyTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 헤더에는 내부 SQL·테넌트 UUID·원본 캐시 키를 절대 노출하지 않는다.

package com.settlebook.api.caching.domain;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Encapsulates a cache-aware lookup outcome with RFC 9211 Cache-Status and Server-Timing header helpers.
 */
public record CacheLookupResult<T>(
	@Nullable T value,
	CacheHitLayer hitLayer,
	long remainingTtlSeconds,
	long durationMicros
) {

	public enum CacheHitLayer {
		L4A_CAFFEINE,
		L4B_VALKEY,
		L6_DATABASE,
		L4B_FALLBACK_L6,
		BYPASS_OPEN_FINANCIAL
	}

	public static <T> CacheLookupResult<T> bypassOpenFinancial(T value, long durationMicros) {
		return new CacheLookupResult<>(value, CacheHitLayer.BYPASS_OPEN_FINANCIAL, 0L, durationMicros);
	}

	public String toRfc9211CacheStatusHeader() {
		return switch (hitLayer) {
			case L4A_CAFFEINE -> "settlebook-l4a; hit; ttl=" + Math.max(0L, remainingTtlSeconds);
			case L4B_VALKEY -> "settlebook-l4b; hit; ttl=" + Math.max(0L, remainingTtlSeconds);
			case L6_DATABASE -> "settlebook-l4a; fwd=miss; detail=\"l6-db\"";
			case L4B_FALLBACK_L6 -> "settlebook-l4b; fwd=miss; detail=\"l4b-fallback\"";
			case BYPASS_OPEN_FINANCIAL -> "settlebook-policy; fwd=bypass; detail=\"open-financial-no-cache\"";
		};
	}

	public String toServerTimingHeader() {
		double durationMillis = durationMicros / 1_000.0d;
		String metricName = switch (hitLayer) {
			case L4A_CAFFEINE -> "l4a-cache";
			case L4B_VALKEY -> "l4b-valkey";
			case L6_DATABASE, L4B_FALLBACK_L6, BYPASS_OPEN_FINANCIAL -> "l6-db";
		};
		return String.format(Locale.ROOT, "%s;dur=%.2f", metricName, durationMillis);
	}
}
