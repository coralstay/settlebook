// ---
// title: settlebook-api/caching/domain/CacheNamespace
// description: 'L4 서버 내부 캐시 허용 네임스페이스 4종과 이벤트 무효화 연동 TTL·용량 상한·목표/경고 적중률(SLO)을 고정하는 열거형'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 열린 금액·미마감 원장·주문·실시간 대사는 L4 캐시에서 원천 배제하고, 저변동 설정과 불변 마감 스냅샷 4종만
//   명시적 화이트리스트 네임스페이스와 개별 적중률 SLO·TTL 기준으로 관리해야 한다.
// [동작] 각 허용 네임스페이스의 키 접두사, 기본 TTL(초), 바이트 무게 상한(총 32MiB)·단건 512KiB 우회 상한,
//   최대 엔트리 기준, 불변성, CDN 태그 연동 여부, 5분 슬라이딩 윈도 목표·경고 적중률(%)을 정의한다.
// [확인] CacheKeyPolicyTest, CacheHitRatioHealthEvaluatorTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 신규 캐시 영역을 추가할 때는 반드시 이 열거형과 docs/CACHING_STRATEGY.md 정책 매트릭스를 함께 갱신해야 한다.

package com.settlebook.api.caching.domain;

/**
 * Strict allow-list of namespaces permitted in Settlebook L4 application caches.
 * Open financial records (orders, active ledgers, live reconciliations) are permanently excluded.
 */
public enum CacheNamespace {

	TENANT_UI_PROFILE("tenant_ui_profile", 300L, 2_000L, 4L * 1024L * 1024L, false, true, 85.0d, 70.0d),
	AB_ROLLOUT_OVERRIDE("ab_rollout_override", 30L, 2_000L, 4L * 1024L * 1024L, false, false, 75.0d, 55.0d),
	CLOSED_MONTH_SUMMARY("closed_month_summary", 900L, 4_000L, 16L * 1024L * 1024L, true, false, 85.0d, 65.0d),
	RULE_VERSION_SNAPSHOT("rule_version_snapshot", 300L, 2_000L, 8L * 1024L * 1024L, true, false, 90.0d, 75.0d);

	public static final int MAX_SINGLE_ENTRY_BYTES = 512 * 1024;
	public static final long TOTAL_LOCAL_HEAP_WEIGHT_CAP_BYTES = 32L * 1024L * 1024L;

	private final String namespaceKey;
	private final long baseTtlSeconds;
	private final long maxEntries;
	private final long maxWeightBytes;
	private final boolean immutableSnapshot;
	private final boolean cdnTagLinked;
	private final double targetHitRatePercent;
	private final double warningHitRatePercent;

	CacheNamespace(
		String namespaceKey,
		long baseTtlSeconds,
		long maxEntries,
		long maxWeightBytes,
		boolean immutableSnapshot,
		boolean cdnTagLinked,
		double targetHitRatePercent,
		double warningHitRatePercent
	) {
		this.namespaceKey = namespaceKey;
		this.baseTtlSeconds = baseTtlSeconds;
		this.maxEntries = maxEntries;
		this.maxWeightBytes = maxWeightBytes;
		this.immutableSnapshot = immutableSnapshot;
		this.cdnTagLinked = cdnTagLinked;
		this.targetHitRatePercent = targetHitRatePercent;
		this.warningHitRatePercent = warningHitRatePercent;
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

	public long maxWeightBytes() {
		return maxWeightBytes;
	}

	public boolean isImmutableSnapshot() {
		return immutableSnapshot;
	}

	public boolean isCdnTagLinked() {
		return cdnTagLinked;
	}

	public double targetHitRatePercent() {
		return targetHitRatePercent;
	}

	public double warningHitRatePercent() {
		return warningHitRatePercent;
	}
}
