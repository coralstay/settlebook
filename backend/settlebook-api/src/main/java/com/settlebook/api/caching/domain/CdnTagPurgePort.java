// ---
// title: settlebook-api/caching/domain/CdnTagPurgePort
// description: '공개 비민감 자원 변경 시 CDN에 페이로드가 아닌 Cache-Tag(Surrogate-Key) 키만 무효화 발행하는 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] Google Cloud CDN·Fastly·Cloudflare 표준대로 공개 유입 포털 브랜드 메타 수정 시 페이로드를 Push하지 않고
//   태그 키만 Purge 요청해 다음 방문자 요청에서 Origin Pull 1회로 엣지를 갱신할 육각형 포트가 필요하다.
// [동작] purgeTags(cacheTags, reason) 호출로 태그 키 목록만 발행하고 최근 무효화 이력 조회를 제공한다.
// [확인] CachingStrategyIntegrationTest 및 TenantUiProfileIntegrationTest로 검증한다.
// [한계] Tier 0($0)에서는 감사·관측 기록 어댑터를 사용하며 실제 HTTP Purge 호출은 Tier 1 Cloud CDN 연동 시 교체한다.

package com.settlebook.api.caching.domain;

import java.time.Instant;
import java.util.List;

/**
 * Hexagonal port for key-only CDN Cache-Tag / Surrogate-Key invalidation (0 payload bytes pushed).
 */
public interface CdnTagPurgePort {

	record CdnTagPurgeRecord(
		List<String> cacheTags,
		String reason,
		String adapterMode,
		int payloadBytes,
		Instant emittedAt
	) {
	}

	void purgeTags(List<String> cacheTags, String reason);

	List<CdnTagPurgeRecord> recentPurges();

	long totalPurgeCount();
}
