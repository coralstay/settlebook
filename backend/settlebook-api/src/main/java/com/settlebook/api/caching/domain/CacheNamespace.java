// ---
// title: settlebook-api/caching/domain/CacheNamespace
// description: 'L4 서버 내부 캐시 허용 네임스페이스 4종과 TTL·최대 엔트리·불변성 정책을 고정하는 열거형'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 열린 금액·미마감 원장·주문·실시간 대사는 L4 캐시에서 원천 배제하고, 저변동 설정과 불변 마감 스냅샷 4종만
//   명시적 화이트리스트 네임스페이스로 제한해 캐시 오용을 구조적으로 차단해야 한다.
// [동작] 각 허용 네임스페이스의 키 접두사, 기본 TTL(초), 최대 엔트리 상한, 불변성 및 CDN 태그 연동 여부를 정의한다.
// [확인] CacheKeyPolicyTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 신규 캐시 영역을 추가할 때는 반드시 이 열거형과 docs/CACHING_STRATEGY.md 정책 매트릭스를 함께 갱신해야 한다.

package com.settlebook.api.caching.domain;

/**
 * Strict allow-list of namespaces permitted in Settlebook L4 application caches.
 * Open financial records (orders, active ledgers, live reconciliations) are permanently excluded.
 */
public enum CacheNamespace {

	TENANT_UI_PROFILE("tenant_ui_profile", 30L, 2_000L, false, true),
	AB_ROLLOUT_OVERRIDE("ab_rollout_override", 15L, 2_000L, false, false),
	CLOSED_MONTH_SUMMARY("closed_month_summary", 300L, 4_000L, true, false),
	RULE_VERSION_SNAPSHOT("rule_version_snapshot", 60L, 2_000L, true, false);

	private final String namespaceKey;
	private final long baseTtlSeconds;
	private final long maxEntries;
	private final boolean immutableSnapshot;
	private final boolean cdnTagLinked;

	CacheNamespace(
		String namespaceKey,
		long baseTtlSeconds,
		long maxEntries,
		boolean immutableSnapshot,
		boolean cdnTagLinked
	) {
		this.namespaceKey = namespaceKey;
		this.baseTtlSeconds = baseTtlSeconds;
		this.maxEntries = maxEntries;
		this.immutableSnapshot = immutableSnapshot;
		this.cdnTagLinked = cdnTagLinked;
	}

	public String namespaceKey() {
		return namespaceKey;
	}

	public long baseTtlSeconds() {
		return baseTtlSeconds;
	}

	public long maxEntries() {
		return maxEntries;
	}

	public boolean isImmutableSnapshot() {
		return immutableSnapshot;
	}

	public boolean isCdnTagLinked() {
		return cdnTagLinked;
	}
}
