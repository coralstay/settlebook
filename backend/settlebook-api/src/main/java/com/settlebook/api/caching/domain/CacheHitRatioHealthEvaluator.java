// ---
// title: settlebook-api/caching/domain/CacheHitRatioHealthEvaluator
// description: '네임스페이스별 5분 슬라이딩 윈도 적중률과 미스 대비 비례 제거 원인(EXPIRED/SIZE/EXPLICIT)을 6단계로 판정하는 순수 도메인 규칙'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 캐시 적중률 저하 시 저트래픽 오경보를 억제(최소 50건)하고, 미스 건수(missCount) 대비 비례 임계치로
//   용량 축출·과다 무효화·TTL 만료·키 카디널리티 원인을 오분류 없이 결정론적으로 판별해야 한다.
// [동작] WindowMetrics와 CacheNamespace SLO 기준을 받아 LOW_VOLUME, HEALTHY, DEGRADED_TTL_EXPIRY,
//   DEGRADED_CAPACITY_THRASH, DEGRADED_INVALIDATION_CHURN, DEGRADED_COLD_OR_HIGH_CARDINALITY를 판정한다.
// [확인] CacheHitRatioHealthEvaluatorTest 및 ArchitectureBoundaryTest(규칙 46)로 검증한다.
// [한계] 열린 금융 API(no-store)는 캐시 대상이 아니므로 이 평가기의 입력에서 원천 제외된다.

package com.settlebook.api.caching.domain;

/**
 * Pure domain evaluator classifying 5-minute sliding-window cache hit-ratio health and proportional root cause.
 */
public final class CacheHitRatioHealthEvaluator {

	public static final long MIN_WINDOW_REQUESTS_FOR_EVALUATION = 50L;

	public enum HealthStatus {
		LOW_VOLUME,
		HEALTHY,
		DEGRADED_TTL_EXPIRY,
		DEGRADED_CAPACITY_THRASH,
		DEGRADED_INVALIDATION_CHURN,
		DEGRADED_COLD_OR_HIGH_CARDINALITY;

		public boolean isDegraded() {
			return this != LOW_VOLUME && this != HEALTHY;
		}
	}

	public record WindowMetrics(
		long hitCount,
		long missCount,
		long expiredRemovals,
		long sizeEvictions,
		long explicitInvalidations
	) {
		public long totalRequests() {
			return hitCount + missCount;
		}

		public double hitRatePercent() {
			long total = totalRequests();
			return total == 0L
				? 0.0d
				: Math.round(((double) hitCount / (double) total) * 10_000.0d) / 100.0d;
		}
	}

	public record HealthAssessment(
		HealthStatus status,
		double windowHitRatePercent,
		long windowRequestCount,
		double targetHitRatePercent,
		double warningHitRatePercent,
		String recommendedAction
	) {
	}

	private CacheHitRatioHealthEvaluator() {
	}

	public static HealthAssessment evaluate(CacheNamespace namespace, WindowMetrics metrics) {
		long totalRequests = metrics.totalRequests();
		double windowHitRate = metrics.hitRatePercent();
		double targetHitRate = namespace.targetHitRatePercent();
		double warningHitRate = namespace.warningHitRatePercent();

		if (totalRequests < MIN_WINDOW_REQUESTS_FOR_EVALUATION) {
			return new HealthAssessment(
				HealthStatus.LOW_VOLUME,
				windowHitRate,
				totalRequests,
				targetHitRate,
				warningHitRate,
				"최근 5분 요청 " + totalRequests + "건(최소 50건 미만) — 오경보 억제"
			);
		}
		if (windowHitRate >= warningHitRate) {
			String summary = windowHitRate >= targetHitRate
				? "목표 적중률(" + targetHitRate + "%) 충족"
				: "경고 하한(" + warningHitRate + "%) 이상 유지 — 목표(" + targetHitRate + "%) 근접 관찰";
			return new HealthAssessment(
				HealthStatus.HEALTHY,
				windowHitRate,
				totalRequests,
				targetHitRate,
				warningHitRate,
				summary
			);
		}
		HealthStatus degradedStatus = classifyDegradationCause(metrics);
		return new HealthAssessment(
			degradedStatus,
			windowHitRate,
			totalRequests,
			targetHitRate,
			warningHitRate,
			describeAction(degradedStatus)
		);
	}

	private static HealthStatus classifyDegradationCause(WindowMetrics metrics) {
		long missCount = Math.max(1L, metrics.missCount());
		long quarterMisses = Math.max(1L, missCount / 4L);
		long halfMisses = Math.max(1L, missCount / 2L);

		boolean capacityDominates = metrics.sizeEvictions() >= quarterMisses
			&& metrics.sizeEvictions() >= metrics.expiredRemovals()
			&& metrics.sizeEvictions() >= metrics.explicitInvalidations();
		if (capacityDominates) {
			return HealthStatus.DEGRADED_CAPACITY_THRASH;
		}
		boolean invalidationDominates = metrics.explicitInvalidations() >= halfMisses
			&& metrics.explicitInvalidations() >= metrics.expiredRemovals();
		if (invalidationDominates) {
			return HealthStatus.DEGRADED_INVALIDATION_CHURN;
		}
		if (metrics.expiredRemovals() >= quarterMisses) {
			return HealthStatus.DEGRADED_TTL_EXPIRY;
		}
		return HealthStatus.DEGRADED_COLD_OR_HIGH_CARDINALITY;
	}

	private static String describeAction(HealthStatus status) {
		return switch (status) {
			case DEGRADED_CAPACITY_THRASH -> "용량 축출 급증 — maxEntries 증설 또는 캐시 키 정규화 필요";
			case DEGRADED_INVALIDATION_CHURN -> "무효화 빈도 과다 — 광역 무효화 세분화 또는 캐싱 제외 검토";
			case DEGRADED_TTL_EXPIRY -> "시간 만료 미스 우세 — afterCommit 무효화 전제하에 TTL 상향 검토";
			case DEGRADED_COLD_OR_HIGH_CARDINALITY -> "신규 키 유입·카디널리티 증가 — 키 정규화 및 사후 워밍 점검";
			case LOW_VOLUME, HEALTHY -> "정상";
		};
	}
}
