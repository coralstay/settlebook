// ---
// title: settlebook-api/analytics/application/TelemetrySampleAccumulators
// description: '원시 UX 텔레메트리 표본 목록을 변형·요소·경로별 메트릭과 p95 Web Vitals로 누적하는 순수 함수형 헬퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 인메모리 UX 텔레메트리 누적기(변형·요소·경로별 카운터 및 p95 분위수 계산)를 AbExperimentStatistics에서
//   분리해 파일 길이와 순환 복잡도 상한을 지켜야 한다.
// [동작] 교차 변형 오염 세션을 배제한 뒤 변형·요소·경로별 누적기에 표본을 반영해 요약 뷰 목록을 생성한다.
// [확인] AbExperimentStatisticsTest 및 PIT 변이 테스트로 검증한다.
// [한계] 운영 DB 집계는 UxAnalyticsRepository(jOOQ SQL)가 수행하며 이 클래스는 단위·테스트 및 인메모리 집계 전용이다.

package com.settlebook.api.analytics.application;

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

final class TelemetrySampleAccumulators {

	private static final int TOP_ELEMENTS_LIMIT = 15;
	private static final int ROUTE_BREAKDOWN_LIMIT = 20;

	private TelemetrySampleAccumulators() {
	}

	static AccumulatedSamples accumulate(List<AbExperimentStatistics.TelemetrySample> samples) {
		Set<String> contaminatedSessions = findContaminatedSessions(samples);
		Set<String> allSessions = new HashSet<>();
		Map<String, VariantAccumulator> byVariant = new LinkedHashMap<>();
		byVariant.put("control", new VariantAccumulator("control"));
		byVariant.put("treatment", new VariantAccumulator("treatment"));

		Map<String, ElementAccumulator> byElement = new HashMap<>();
		Map<String, RouteAccumulator> byRoute = new HashMap<>();
		long validEventCount = 0;

		for (AbExperimentStatistics.TelemetrySample sample : samples) {
			if (contaminatedSessions.contains(sample.sessionId())) {
				continue;
			}
			validEventCount++;
			allSessions.add(sample.sessionId());
			String variantKey = normalizeVariant(sample.experimentVariant());
			byVariant.computeIfAbsent(variantKey, VariantAccumulator::new).accept(sample);
			byRoute.computeIfAbsent(sample.routePath(), RouteAccumulator::new).accept(sample);
			recordTrackedElement(byElement, sample);
		}

		List<UxAnalyticsViews.AbVariantMetricsView> variants = byVariant.values().stream()
			.map(VariantAccumulator::toView)
			.toList();
		List<UxAnalyticsViews.TrackedElementSummaryView> topElements = byElement.values().stream()
			.map(ElementAccumulator::toView)
			.sorted(Comparator.comparingLong(UxAnalyticsViews.TrackedElementSummaryView::clicks).reversed()
				.thenComparing(Comparator.comparingLong(UxAnalyticsViews.TrackedElementSummaryView::conversions).reversed())
				.thenComparing(UxAnalyticsViews.TrackedElementSummaryView::trackId))
			.limit(TOP_ELEMENTS_LIMIT)
			.toList();
		List<UxAnalyticsViews.RouteEngagementView> routeBreakdown = byRoute.values().stream()
			.map(RouteAccumulator::toView)
			.sorted(Comparator.comparingLong(UxAnalyticsViews.RouteEngagementView::pageViews).reversed()
				.thenComparing(UxAnalyticsViews.RouteEngagementView::routePath))
			.limit(ROUTE_BREAKDOWN_LIMIT)
			.toList();

		return new AccumulatedSamples(validEventCount, allSessions.size(), variants, topElements, routeBreakdown);
	}

	private static void recordTrackedElement(
		Map<String, ElementAccumulator> byElement,
		AbExperimentStatistics.TelemetrySample sample
	) {
		if (sample.trackId() == null || sample.trackId().isBlank()) {
			return;
		}
		String section = (sample.trackSection() == null || sample.trackSection().isBlank())
			? "general"
			: sample.trackSection();
		String elementKey = sample.trackId() + "\u0000" + section;
		byElement.computeIfAbsent(elementKey, ignored -> new ElementAccumulator(sample.trackId(), section))
			.accept(sample);
	}

	private static Set<String> findContaminatedSessions(List<AbExperimentStatistics.TelemetrySample> samples) {
		Map<String, String> seen = new HashMap<>();
		Set<String> contaminated = new HashSet<>();
		for (AbExperimentStatistics.TelemetrySample sample : samples) {
			String variant = normalizeVariant(sample.experimentVariant());
			String previous = seen.putIfAbsent(sample.sessionId(), variant);
			if (previous != null && !previous.equals(variant)) {
				contaminated.add(sample.sessionId());
			}
		}
		return contaminated;
	}

	private static String normalizeVariant(@Nullable String rawVariant) {
		return (rawVariant == null || rawVariant.isBlank()) ? "control" : rawVariant;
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

	private static double calculateRatePercent(long numerator, long denominator) {
		if (denominator <= 0) {
			return 0.0;
		}
		return Math.round((((double) numerator / denominator) * 100.0) * 100.0) / 100.0;
	}

	record AccumulatedSamples(
		long totalEvents,
		long totalSessions,
		List<UxAnalyticsViews.AbVariantMetricsView> variants,
		List<UxAnalyticsViews.TrackedElementSummaryView> topElements,
		List<UxAnalyticsViews.RouteEngagementView> routeBreakdown
	) {
	}

	private static final class VariantAccumulator {
		private final String variant;
		private final Set<String> sessions = new HashSet<>();
		private final Set<String> assignedExposureSessions = new HashSet<>();
		private final Set<String> viewedExposureSessions = new HashSet<>();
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

		private static final Map<String, java.util.function.BiConsumer<VariantAccumulator, AbExperimentStatistics.TelemetrySample>>
			EVENT_DISPATCHERS = Map.of(
				"PAGE_VIEW", (accumulator, sample) -> accumulator.pageViews++,
				"UI_CLICK", (accumulator, sample) -> accumulator.uiClicks++,
				"CTA_CONVERSION", (accumulator, sample) -> accumulator.recordConversion(sample.sessionId()),
				"RAGE_CLICK", (accumulator, sample) -> accumulator.rageClicks++,
				"SCROLL_DEPTH", (accumulator, sample) -> accumulator.recordScroll(sample.sessionId(), sample.scrollDepthPct()),
				"WEB_VITAL", (accumulator, sample) -> accumulator.recordVital(sample.vitalName(), sample.vitalValueMillis()),
				"EXPERIMENT_EXPOSURE", (accumulator, sample) -> accumulator.recordExposure(sample.sessionId(), sample.exposureStage())
			);

		private void accept(AbExperimentStatistics.TelemetrySample sample) {
			sessions.add(sample.sessionId());
			java.util.function.BiConsumer<VariantAccumulator, AbExperimentStatistics.TelemetrySample> handler =
				EVENT_DISPATCHERS.get(sample.eventType());
			if (handler != null) {
				handler.accept(this, sample);
			}
		}

		private void recordConversion(String sessionId) {
			ctaConversions++;
			convertedSessions.add(sessionId);
		}

		private void recordExposure(String sessionId, @Nullable String exposureStage) {
			if ("VIEWED".equals(exposureStage)) {
				viewedExposureSessions.add(sessionId);
			} else {
				assignedExposureSessions.add(sessionId);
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
			long sessionCount = sessions.size();
			long clickDenominator = Math.max(1L, uiClicks + ctaConversions + rageClicks);
			return new UxAnalyticsViews.AbVariantMetricsView(
				variant,
				sessionCount,
				assignedExposureSessions.size(),
				viewedExposureSessions.size(),
				pageViews,
				uiClicks,
				ctaConversions,
				convertedSessions.size(),
				calculateRatePercent(convertedSessions.size(), sessionCount),
				calculateRatePercent(scroll25Sessions.size(), sessionCount),
				calculateRatePercent(scroll50Sessions.size(), sessionCount),
				calculateRatePercent(scroll75Sessions.size(), sessionCount),
				calculateRatePercent(scroll100Sessions.size(), sessionCount),
				rageClicks,
				rageClicks == 0 ? 0.0 : calculateRatePercent(rageClicks, clickDenominator),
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

		private void accept(AbExperimentStatistics.TelemetrySample sample) {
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

		private void accept(AbExperimentStatistics.TelemetrySample sample) {
			sessions.add(sample.sessionId());
			switch (sample.eventType()) {
				case "PAGE_VIEW" -> pageViews++;
				case "UI_CLICK", "CTA_CONVERSION" -> clicks++;
				case "RAGE_CLICK" -> rageClicks++;
				case "SCROLL_DEPTH" -> recordScroll75(sample.sessionId(), sample.scrollDepthPct());
				default -> {
					// Web vitals only contribute session membership
				}
			}
		}

		private void recordScroll75(String sessionId, @Nullable Integer depth) {
			if (depth != null && depth >= 75) {
				scroll75Sessions.add(sessionId);
			}
		}

		private UxAnalyticsViews.RouteEngagementView toView() {
			return new UxAnalyticsViews.RouteEngagementView(
				routePath,
				pageViews,
				sessions.size(),
				calculateRatePercent(scroll75Sessions.size(), sessions.size()),
				clicks,
				rageClicks
			);
		}
	}
}
