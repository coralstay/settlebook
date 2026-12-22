// ---
// title: settlebook-api/analytics/AbExperimentStatistics
// description: 'UX 텔레메트리 원시 이벤트 목록으로부터 OpenFeature A/B 변형별 퍼널·p95 Web Vitals·양측 2표본 z-검정(p-value·95% 신뢰구간)을 계산하는 순수 함수형 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] A/B 테스트의 클릭 전환율 비교, 스크롤 도달 퍼널, 분노 클릭률, p95 Web Vitals 및 통계적 유의성 판정을
//   입출력 없는 순수 함수로 격리해야 외부 유료 분석 도구 없이도 결정적으로 검증하고 재현할 수 있다.
// [동작] 입력: TelemetrySample 목록, experimentKey, windowDays, generatedAt →
//   처리: 세션 단위 중복 제거 전환율과 스크롤 도달률, 정렬 분위수 p95, 합동 표준오차 2표본 z-검정 및 Abramowitz-Stegun erfc 근사 양측 p-value 계산 →
//   출력: UxAnalyticsViews.UxAbReportView.
// [확인] AbExperimentStatisticsTest(단위·경계값·통계 유의성 검증)로 확인한다.
// [한계] 빈도주의 고정 표본 양측 z-검정(alpha=0.05, 최소 변형당 20세션)을 사용하며 순차 검정(peeking) 보정은 포함하지 않는다.

package com.settlebook.api.analytics;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public final class AbExperimentStatistics {

	public static final int MIN_SESSIONS_PER_VARIANT = 20;
	public static final double ALPHA_SIGNIFICANCE = 0.05;
	private static final double Z_CRITICAL_95 = 1.959963984540054;
	private static final int TOP_ELEMENTS_LIMIT = 15;
	private static final int ROUTE_BREAKDOWN_LIMIT = 20;

	public record TelemetrySample(
		String sessionId,
		String routePath,
		String eventType,
		@Nullable String trackId,
		@Nullable String trackSection,
		@Nullable Integer scrollDepthPct,
		@Nullable String vitalName,
		@Nullable Long vitalValueMillis,
		String experimentVariant
	) {
	}

	private AbExperimentStatistics() {
	}

	public static UxAnalyticsViews.UxAbReportView buildReport(
		String experimentKey,
		int windowDays,
		List<TelemetrySample> samples,
		Instant generatedAt
	) {
		Set<String> contaminatedSessions = findContaminatedSessions(samples);
		Set<String> allSessions = new HashSet<>();
		Map<String, VariantAccumulator> byVariant = new LinkedHashMap<>();
		byVariant.put("control", new VariantAccumulator("control"));
		byVariant.put("treatment", new VariantAccumulator("treatment"));

		Map<String, ElementAccumulator> byElement = new HashMap<>();
		Map<String, RouteAccumulator> byRoute = new HashMap<>();
		long validEventCount = 0;

		for (TelemetrySample sample : samples) {
			if (contaminatedSessions.contains(sample.sessionId())) {
				continue;
			}
			validEventCount++;
			allSessions.add(sample.sessionId());
			String variantKey = (sample.experimentVariant() == null || sample.experimentVariant().isBlank())
				? "control"
				: sample.experimentVariant();
			VariantAccumulator variantAcc = byVariant.computeIfAbsent(variantKey, VariantAccumulator::new);
			variantAcc.accept(sample);

			RouteAccumulator routeAcc = byRoute.computeIfAbsent(sample.routePath(), RouteAccumulator::new);
			routeAcc.accept(sample);

			if (sample.trackId() != null && !sample.trackId().isBlank()) {
				String section = (sample.trackSection() == null || sample.trackSection().isBlank())
					? "general"
					: sample.trackSection();
				String elemKey = sample.trackId() + "\u0000" + section;
				ElementAccumulator elemAcc = byElement.computeIfAbsent(
					elemKey, k -> new ElementAccumulator(sample.trackId(), section)
				);
				elemAcc.accept(sample);
			}
		}

		List<UxAnalyticsViews.AbVariantMetricsView> variantViews = byVariant.values().stream()
			.map(VariantAccumulator::toView)
			.toList();

		return assembleReport(
			experimentKey,
			windowDays,
			validEventCount,
			allSessions.size(),
			variantViews,
			byElement.values().stream()
				.map(ElementAccumulator::toView)
				.sorted(Comparator.comparingLong(UxAnalyticsViews.TrackedElementSummaryView::clicks).reversed()
					.thenComparing(Comparator.comparingLong(UxAnalyticsViews.TrackedElementSummaryView::conversions).reversed())
					.thenComparing(UxAnalyticsViews.TrackedElementSummaryView::trackId))
				.limit(TOP_ELEMENTS_LIMIT)
				.toList(),
			byRoute.values().stream()
				.map(RouteAccumulator::toView)
				.sorted(Comparator.comparingLong(UxAnalyticsViews.RouteEngagementView::pageViews).reversed()
					.thenComparing(UxAnalyticsViews.RouteEngagementView::routePath))
				.limit(ROUTE_BREAKDOWN_LIMIT)
				.toList(),
			generatedAt
		);
	}

	/**
	 * Builds a full UxAbReportView from pre-aggregated SQL summaries without materializing raw event rows in JVM heap.
	 */
	public static UxAnalyticsViews.UxAbReportView assembleReport(
		String experimentKey,
		int windowDays,
		long totalEvents,
		long totalSessions,
		List<UxAnalyticsViews.AbVariantMetricsView> rawVariants,
		List<UxAnalyticsViews.TrackedElementSummaryView> topElements,
		List<UxAnalyticsViews.RouteEngagementView> routeBreakdown,
		Instant generatedAt
	) {
		return assembleReport(
			experimentKey,
			windowDays,
			totalEvents,
			totalSessions,
			rawVariants,
			topElements,
			routeBreakdown,
			generatedAt,
			"control",
			"treatment"
		);
	}

	public static UxAnalyticsViews.UxAbReportView assembleReport(
		String experimentKey,
		int windowDays,
		long totalEvents,
		long totalSessions,
		List<UxAnalyticsViews.AbVariantMetricsView> rawVariants,
		List<UxAnalyticsViews.TrackedElementSummaryView> topElements,
		List<UxAnalyticsViews.RouteEngagementView> routeBreakdown,
		Instant generatedAt,
		String controlVariantName,
		String treatmentVariantName
	) {
		String ctrlKey = (controlVariantName == null || controlVariantName.isBlank()) ? "control" : controlVariantName;
		String trtKey = (treatmentVariantName == null || treatmentVariantName.isBlank()) ? "treatment" : treatmentVariantName;
		Map<String, UxAnalyticsViews.AbVariantMetricsView> ordered = new LinkedHashMap<>();
		ordered.put(ctrlKey, emptyVariant(ctrlKey));
		ordered.put(trtKey, emptyVariant(trtKey));
		for (UxAnalyticsViews.AbVariantMetricsView v : rawVariants) {
			ordered.put(v.variant(), v);
		}
		List<UxAnalyticsViews.AbVariantMetricsView> variantViews = List.copyOf(ordered.values());
		UxAnalyticsViews.AbVariantMetricsView control = ordered.get(ctrlKey);
		UxAnalyticsViews.AbVariantMetricsView treatment = ordered.get(trtKey);
		UxAnalyticsViews.AbStatisticalComparisonView comparison = compareTwoProportions(control, treatment);

		return new UxAnalyticsViews.UxAbReportView(
			experimentKey,
			windowDays,
			totalEvents,
			totalSessions,
			generatedAt,
			variantViews,
			comparison,
			topElements,
			routeBreakdown
		);
	}

	public static UxAnalyticsViews.AbVariantMetricsView emptyVariant(String variant) {
		return new UxAnalyticsViews.AbVariantMetricsView(
			variant, 0L, 0L, 0L, 0L, 0L, 0.0, 0.0, 0.0, 0.0, 0.0, 0L, 0.0, null, null, null
		);
	}

	private static Set<String> findContaminatedSessions(List<TelemetrySample> samples) {
		Map<String, String> seen = new HashMap<>();
		Set<String> contaminated = new HashSet<>();
		for (TelemetrySample s : samples) {
			String variant = (s.experimentVariant() == null || s.experimentVariant().isBlank())
				? "control"
				: s.experimentVariant();
			String prev = seen.putIfAbsent(s.sessionId(), variant);
			if (prev != null && !prev.equals(variant)) {
				contaminated.add(s.sessionId());
			}
		}
		return contaminated;
	}

	/**
	 * Two-proportion z-test (pooled standard error for hypothesis test, unpooled Wald 95% CI for effect size).
	 */
	public static UxAnalyticsViews.AbStatisticalComparisonView compareTwoProportions(
		UxAnalyticsViews.AbVariantMetricsView control,
		UxAnalyticsViews.AbVariantMetricsView treatment
	) {
		long n1 = control.uniqueSessions();
		long x1 = Math.min(control.convertedSessions(), n1);
		long n2 = treatment.uniqueSessions();
		long x2 = Math.min(treatment.convertedSessions(), n2);

		double p1 = n1 > 0 ? (double) x1 / n1 : 0.0;
		double p2 = n2 > 0 ? (double) x2 / n2 : 0.0;
		double absLift = (p2 - p1) * 100.0;
		double relLift = p1 > 0.0 ? ((p2 - p1) / p1) * 100.0 : 0.0;

		double zScore = 0.0;
		double pValue = 1.0;
		double ciLowPct = 0.0;
		double ciHighPct = 0.0;

		if (n1 > 0 && n2 > 0) {
			double pooled = (double) (x1 + x2) / (n1 + n2);
			double sePooled = Math.sqrt(pooled * (1.0 - pooled) * (1.0 / n1 + 1.0 / n2));
			if (sePooled > 0.0) {
				zScore = (p2 - p1) / sePooled;
				pValue = twoSidedNormalPValue(zScore);
			}
			double seUnpooled = Math.sqrt((p1 * (1.0 - p1)) / n1 + (p2 * (1.0 - p2)) / n2);
			ciLowPct = Math.max(-100.0, Math.min(100.0, ((p2 - p1) - Z_CRITICAL_95 * seUnpooled) * 100.0));
			ciHighPct = Math.max(-100.0, Math.min(100.0, ((p2 - p1) + Z_CRITICAL_95 * seUnpooled) * 100.0));
		}

		double roundedPValue = round4(pValue);
		boolean sufficientSample = n1 >= MIN_SESSIONS_PER_VARIANT && n2 >= MIN_SESSIONS_PER_VARIANT;
		boolean significant = sufficientSample && roundedPValue < ALPHA_SIGNIFICANCE;
		String verdict;
		if (!sufficientSample) {
			verdict = "INSUFFICIENT_SAMPLE";
		} else if (!significant) {
			verdict = "NO_SIGNIFICANT_DIFFERENCE";
		} else if (p2 > p1) {
			verdict = "TREATMENT_WINS";
		} else {
			verdict = "CONTROL_WINS";
		}

		return new UxAnalyticsViews.AbStatisticalComparisonView(
			control.variant(),
			treatment.variant(),
			round2(p1 * 100.0),
			round2(p2 * 100.0),
			round2(absLift),
			round2(relLift),
			round4(zScore),
			roundedPValue,
			round2(ciLowPct),
			round2(ciHighPct),
			significant,
			MIN_SESSIONS_PER_VARIANT,
			verdict
		);
	}

	/**
	 * Two-sided p-value for standard normal Z using Abramowitz & Stegun formula 7.1.26 (error < 1.5e-7).
	 */
	static double twoSidedNormalPValue(double z) {
		if (!Double.isFinite(z)) {
			return 1.0;
		}
		double absZ = Math.abs(z);
		if (absZ == 0.0) {
			return 1.0;
		}
		double x = absZ / Math.sqrt(2.0);
		double t = 1.0 / (1.0 + 0.3275911 * x);
		double poly = (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t;
		double erfc = poly * Math.exp(-x * x);
		return Math.max(0.0, Math.min(1.0, erfc));
	}

	static @Nullable Long percentile95(List<Long> values) {
		if (values.isEmpty()) {
			return null;
		}
		List<Long> sorted = new ArrayList<>(values);
		Collections.sort(sorted);
		int index = (int) Math.ceil(0.95 * sorted.size()) - 1;
		int bounded = Math.max(0, Math.min(index, sorted.size() - 1));
		return sorted.get(bounded);
	}

	private static double pct(long numerator, long denominator) {
		if (denominator <= 0) {
			return 0.0;
		}
		return round2(((double) numerator / denominator) * 100.0);
	}

	private static double round2(double value) {
		return Math.round(value * 100.0) / 100.0;
	}

	private static double round4(double value) {
		return Math.round(value * 10_000.0) / 10_000.0;
	}

	private static final class VariantAccumulator {
		private final String variant;
		private final Set<String> sessions = new HashSet<>();
		private final Set<String> convertedSessions = new HashSet<>();
		private final Set<String> scroll25Sessions = new HashSet<>();
		private final Set<String> scroll50Sessions = new HashSet<>();
		private final Set<String> scroll75Sessions = new HashSet<>();
		private final Set<String> scroll100Sessions = new HashSet<>();
		private final List<Long> lcpSamples = new ArrayList<>();
		private final List<Long> inpSamples = new ArrayList<>();
		private final List<Long> clsMilliSamples = new ArrayList<>();
		private long pageViews;
		private long uiClicks;
		private long ctaConversions;
		private long rageClicks;

		private VariantAccumulator(String variant) {
			this.variant = variant;
		}

		private void accept(TelemetrySample sample) {
			sessions.add(sample.sessionId());
			switch (sample.eventType()) {
				case "PAGE_VIEW" -> pageViews++;
				case "UI_CLICK" -> uiClicks++;
				case "CTA_CONVERSION" -> {
					ctaConversions++;
					convertedSessions.add(sample.sessionId());
				}
				case "RAGE_CLICK" -> rageClicks++;
				case "SCROLL_DEPTH" -> recordScroll(sample.sessionId(), sample.scrollDepthPct());
				case "WEB_VITAL" -> recordVital(sample.vitalName(), sample.vitalValueMillis());
				default -> {
					// Ignore unrecognized event type defensively
				}
			}
		}

		private void recordScroll(String sessionId, @Nullable Integer depth) {
			if (depth == null) {
				return;
			}
			if (depth >= 25) {
				scroll25Sessions.add(sessionId);
			}
			if (depth >= 50) {
				scroll50Sessions.add(sessionId);
			}
			if (depth >= 75) {
				scroll75Sessions.add(sessionId);
			}
			if (depth >= 100) {
				scroll100Sessions.add(sessionId);
			}
		}

		private void recordVital(@Nullable String name, @Nullable Long valueMillis) {
			if (name == null || valueMillis == null) {
				return;
			}
			switch (name) {
				case "LCP" -> lcpSamples.add(valueMillis);
				case "INP" -> inpSamples.add(valueMillis);
				case "CLS" -> clsMilliSamples.add(valueMillis);
				default -> {
					// FCP/TTFB retained in raw table; core vitals summarized here
				}
			}
		}

		private UxAnalyticsViews.AbVariantMetricsView toView() {
			long n = sessions.size();
			long clickDenominator = Math.max(1L, uiClicks + ctaConversions + rageClicks);
			return new UxAnalyticsViews.AbVariantMetricsView(
				variant,
				n,
				pageViews,
				uiClicks,
				ctaConversions,
				convertedSessions.size(),
				pct(convertedSessions.size(), n),
				pct(scroll25Sessions.size(), n),
				pct(scroll50Sessions.size(), n),
				pct(scroll75Sessions.size(), n),
				pct(scroll100Sessions.size(), n),
				rageClicks,
				rageClicks == 0 ? 0.0 : pct(rageClicks, clickDenominator),
				percentile95(lcpSamples),
				percentile95(inpSamples),
				percentile95(clsMilliSamples)
			);
		}
	}

	private static final class ElementAccumulator {
		private final String trackId;
		private final String trackSection;
		private long clicks;
		private long rageClicks;
		private long conversions;

		private ElementAccumulator(String trackId, String trackSection) {
			this.trackId = trackId;
			this.trackSection = trackSection;
		}

		private void accept(TelemetrySample sample) {
			switch (sample.eventType()) {
				case "UI_CLICK" -> clicks++;
				case "RAGE_CLICK" -> rageClicks++;
				case "CTA_CONVERSION" -> {
					clicks++;
					conversions++;
				}
				default -> {
					// Non-click events do not increment element click counts
				}
			}
		}

		private UxAnalyticsViews.TrackedElementSummaryView toView() {
			return new UxAnalyticsViews.TrackedElementSummaryView(trackId, trackSection, clicks, rageClicks, conversions);
		}
	}

	private static final class RouteAccumulator {
		private final String routePath;
		private final Set<String> sessions = new HashSet<>();
		private final Set<String> scroll75Sessions = new HashSet<>();
		private long pageViews;
		private long clicks;
		private long rageClicks;

		private RouteAccumulator(String routePath) {
			this.routePath = routePath;
		}

		private void accept(TelemetrySample sample) {
			sessions.add(sample.sessionId());
			switch (sample.eventType()) {
				case "PAGE_VIEW" -> pageViews++;
				case "UI_CLICK", "CTA_CONVERSION" -> clicks++;
				case "RAGE_CLICK" -> rageClicks++;
				case "SCROLL_DEPTH" -> {
					if (sample.scrollDepthPct() != null && sample.scrollDepthPct() >= 75) {
						scroll75Sessions.add(sample.sessionId());
					}
				}
				default -> {
					// Web vitals only contribute session membership
				}
			}
		}

		private UxAnalyticsViews.RouteEngagementView toView() {
			return new UxAnalyticsViews.RouteEngagementView(
				routePath,
				pageViews,
				sessions.size(),
				pct(scroll75Sessions.size(), sessions.size()),
				clicks,
				rageClicks
			);
		}
	}
}
