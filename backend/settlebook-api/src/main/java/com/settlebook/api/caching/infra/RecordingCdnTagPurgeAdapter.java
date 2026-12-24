// ---
// title: settlebook-api/caching/infra/RecordingCdnTagPurgeAdapter
// description: 'Tier 0($0) 환경에서 CDN Cache-Tag Key-Only 무효화 신호를 관측 링 버퍼와 Micrometer에 기록하는 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 유료 외부 로드밸런서·Cloud CDN 없이도 테넌트 공개 프로필 갱신 시 정확한 Cache-Tag 키 무효화 신호가
//   페이로드 0바이트로 발행되는지 자동화 테스트와 /labs/caching 화면에서 검증해야 한다.
// [동작] 발행된 태그 목록을 최근 20건 링 버퍼에 기록하고 Micrometer 카운터를 증가시킨다.
// [확인] CachingStrategyIntegrationTest로 검증한다.
// [한계] 실제 Cloud CDN / Cloudflare 원격 Purge API 호출은 Tier 1 전환 시 별도 HTTP 어댑터로 교체한다.

package com.settlebook.api.caching.infra;

import com.settlebook.api.caching.domain.CdnTagPurgePort;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/**
 * Tier 0 ($0) CDN tag purge adapter recording key-only Cache-Tag purge events for telemetry and verification.
 */
public final class RecordingCdnTagPurgeAdapter implements CdnTagPurgePort {

	private static final int MAX_RECENT_PURGES = 20;

	private final Clock clock;
	private final @Nullable MeterRegistry meterRegistry;
	private final Deque<CdnTagPurgeRecord> recentPurgeRing = new ArrayDeque<>();
	private final AtomicLong totalPurges = new AtomicLong();

	public RecordingCdnTagPurgeAdapter(Clock clock, @Nullable MeterRegistry meterRegistry) {
		this.clock = clock;
		this.meterRegistry = meterRegistry;
	}

	@Override
	public void purgeTags(List<String> cacheTags, String reason) {
		List<String> sanitizedTags = sanitizeTags(cacheTags);
		if (sanitizedTags.isEmpty()) {
			return;
		}
		CdnTagPurgeRecord purgeRecord = new CdnTagPurgeRecord(
			sanitizedTags,
			normalizeReason(reason),
			"tier0-audit-recorder (Tier 1: Cloud CDN / Cloudflare Cache-Tag API)",
			0,
			clock.instant()
		);
		appendToRing(purgeRecord);
		totalPurges.incrementAndGet();
		recordPurgeMetric();
	}

	private static List<String> sanitizeTags(@Nullable List<String> cacheTags) {
		if (cacheTags == null || cacheTags.isEmpty()) {
			return List.of();
		}
		return cacheTags.stream()
			.filter(tag -> tag != null && !tag.isBlank())
			.map(String::trim)
			.toList();
	}

	private static String normalizeReason(@Nullable String reason) {
		return (reason == null || reason.isBlank()) ? "unspecified" : reason.trim();
	}

	private void appendToRing(CdnTagPurgeRecord purgeRecord) {
		synchronized (recentPurgeRing) {
			if (recentPurgeRing.size() >= MAX_RECENT_PURGES) {
				recentPurgeRing.removeLast();
			}
			recentPurgeRing.addFirst(purgeRecord);
		}
	}

	private void recordPurgeMetric() {
		if (meterRegistry != null) {
			meterRegistry.counter("settlebook.cache.invalidation.signals.total", "channel", "cdn_tag").increment();
		}
	}

	@Override
	public List<CdnTagPurgeRecord> recentPurges() {
		synchronized (recentPurgeRing) {
			return List.copyOf(recentPurgeRing);
		}
	}

	@Override
	public long totalPurgeCount() {
		return totalPurges.get();
	}
}
