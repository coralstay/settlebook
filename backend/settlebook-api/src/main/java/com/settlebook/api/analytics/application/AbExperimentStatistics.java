// ---
// title: settlebook-api/analytics/application/AbExperimentStatistics
// description: 'UX 텔레메트리 원시 이벤트 및 SQL 집계로부터 OpenFeature A/B 리포트·2표본 z-검정·SRM 검정을 조립하는 순수 함수형 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] A/B 테스트의 클릭 전환율 비교, 스크롤 도달 퍼널, 분노 클릭률, p95 Web Vitals 및 통계적 유의성 판정을
//   입출력 없는 순수 함수로 격리하고, 표본 누적(TelemetrySampleAccumulators)과 가설 검정(AbStatisticalHypothesisTester)으로 분해한다.
// [동작] buildReport()는 원시 표본 목록을 누적해 리포트를 조립하고, assembleReport()는 SQL 사전 집계 결과로
//   UxAnalyticsViews.UxAbReportView를 생성한다.
// [확인] AbExperimentStatisticsTest(단위·경계값·통계 유의성·PIT 변이 테스트)로 확인한다.
// [한계] 빈도주의 고정 표본 양측 z-검정(alpha=0.05, 최소 변형당 20세션)을 사용하며 순차 검정 보정은 포함하지 않는다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester.SampleRatioCheckResult;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester.StatisticalComparisonResult;
import com.settlebook.api.analytics.domain.AbStatisticalHypothesisTester.VariantConversionInput;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public final class AbExperimentStatistics {

	public static final int MIN_SESSIONS_PER_VARIANT = AbStatisticalHypothesisTester.MIN_SESSIONS_PER_VARIANT;
	public static final int MIN_TOTAL_SESSIONS_FOR_SRM = AbStatisticalHypothesisTester.MIN_TOTAL_SESSIONS_FOR_SRM;
	public static final double ALPHA_SIGNIFICANCE = AbStatisticalHypothesisTester.ALPHA_SIGNIFICANCE;
	public static final double SAMPLE_RATIO_MISMATCH_ALPHA = AbStatisticalHypothesisTester.SAMPLE_RATIO_MISMATCH_ALPHA;
	public static final int DEFAULT_EXPECTED_ROLLOUT_PERCENT = AbStatisticalHypothesisTester.DEFAULT_EXPECTED_ROLLOUT_PERCENT;

	public record TelemetrySample(
		String sessionId,
		String routePath,
		String eventType,
		@Nullable String trackId,
		@Nullable String trackSection,
		@Nullable Integer scrollDepthPct,
		@Nullable String vitalName,
		@Nullable Long vitalValueMillis,
		String experimentVariant,
		@Nullable String exposureStage
	) {
		public TelemetrySample(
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
			this(
				sessionId, routePath, eventType, trackId, trackSection,
				scrollDepthPct, vitalName, vitalValueMillis, experimentVariant, null
			);
		}
	}

	public record ReportAssemblyRequest(
		String experimentKey,
		int windowDays,
		long totalEvents,
		long totalSessions,
		List<UxAnalyticsViews.AbVariantMetricsView> rawVariants,
		List<UxAnalyticsViews.TrackedElementSummaryView> topElements,
		List<UxAnalyticsViews.RouteEngagementView> routeBreakdown,
		Instant generatedAt,
		String controlVariantName,
		String treatmentVariantName,
		int expectedTreatmentRolloutPercent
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
		TelemetrySampleAccumulators.AccumulatedSamples accumulated = TelemetrySampleAccumulators.accumulate(samples);
		return assembleReport(new ReportAssemblyRequest(
			experimentKey,
			windowDays,
			accumulated.totalEvents(),
			accumulated.totalSessions(),
			accumulated.variants(),
			accumulated.topElements(),
			accumulated.routeBreakdown(),
			generatedAt,
			"control",
			"treatment",
			DEFAULT_EXPECTED_ROLLOUT_PERCENT
		));
	}

	/**
	 * Builds a full UxAbReportView from pre-aggregated SQL summaries without materializing raw event rows in JVM heap.
	 */
	public static UxAnalyticsViews.UxAbReportView assembleReport(ReportAssemblyRequest request) {
		String resolvedControlName = defaultIfBlank(request.controlVariantName(), "control");
		String resolvedTreatmentName = defaultIfBlank(request.treatmentVariantName(), "treatment");

		Map<String, UxAnalyticsViews.AbVariantMetricsView> orderedVariants = new LinkedHashMap<>();
		orderedVariants.put(resolvedControlName, emptyVariant(resolvedControlName));
		orderedVariants.put(resolvedTreatmentName, emptyVariant(resolvedTreatmentName));
		for (UxAnalyticsViews.AbVariantMetricsView variantMetrics : request.rawVariants()) {
			orderedVariants.put(variantMetrics.variant(), variantMetrics);
		}

		List<UxAnalyticsViews.AbVariantMetricsView> variantViews = List.copyOf(orderedVariants.values());
		UxAnalyticsViews.AbStatisticalComparisonView statisticalComparison = compareTwoProportions(
			orderedVariants.get(resolvedControlName),
			orderedVariants.get(resolvedTreatmentName),
			request.expectedTreatmentRolloutPercent()
		);

		return new UxAnalyticsViews.UxAbReportView(
			request.experimentKey(),
			request.windowDays(),
			request.totalEvents(),
			request.totalSessions(),
			request.generatedAt(),
			variantViews,
			statisticalComparison,
			request.topElements(),
			request.routeBreakdown()
		);
	}

	public static UxAnalyticsViews.AbVariantMetricsView emptyVariant(String variant) {
		return new UxAnalyticsViews.AbVariantMetricsView(
			variant, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0.0, 0.0, 0.0, 0.0, 0.0, 0L, 0.0, null, null, null
		);
	}

	public static UxAnalyticsViews.AbStatisticalComparisonView compareTwoProportions(
		UxAnalyticsViews.AbVariantMetricsView control,
		UxAnalyticsViews.AbVariantMetricsView treatment
	) {
		return compareTwoProportions(control, treatment, DEFAULT_EXPECTED_ROLLOUT_PERCENT);
	}

	public static UxAnalyticsViews.AbStatisticalComparisonView compareTwoProportions(
		UxAnalyticsViews.AbVariantMetricsView control,
		UxAnalyticsViews.AbVariantMetricsView treatment,
		int expectedTreatmentRolloutPercent
	) {
		StatisticalComparisonResult result = AbStatisticalHypothesisTester.compareTwoProportions(
			new VariantConversionInput(control.variant(), control.uniqueSessions(), control.convertedSessions()),
			new VariantConversionInput(treatment.variant(), treatment.uniqueSessions(), treatment.convertedSessions()),
			expectedTreatmentRolloutPercent
		);
		return new UxAnalyticsViews.AbStatisticalComparisonView(
			result.controlVariant(),
			result.treatmentVariant(),
			result.controlConversionRatePct(),
			result.treatmentConversionRatePct(),
			result.absoluteLiftPct(),
			result.relativeLiftPct(),
			result.zScore(),
			result.pValue(),
			result.confidenceInterval95LowPct(),
			result.confidenceInterval95HighPct(),
			result.statisticallySignificant(),
			result.minimumSamplePerVariant(),
			result.expectedTreatmentRolloutPct(),
			result.sampleRatioChiSquare(),
			result.sampleRatioPValue(),
			result.sampleRatioMismatchDetected(),
			result.verdict()
		);
	}

	static SampleRatioCheckResult evaluateSampleRatioMismatch(
		long controlSessions,
		long treatmentSessions,
		int expectedTreatmentRolloutPercent
	) {
		return AbStatisticalHypothesisTester.evaluateSampleRatioMismatch(
			controlSessions, treatmentSessions, expectedTreatmentRolloutPercent
		);
	}

	static double twoSidedNormalPValue(double zScore) {
		return AbStatisticalHypothesisTester.twoSidedNormalPValue(zScore);
	}

	static @Nullable Long percentile95(List<Long> values) {
		return TelemetrySampleAccumulators.percentile95(values);
	}

	private static String defaultIfBlank(@Nullable String candidate, String fallback) {
		return (candidate == null || candidate.isBlank()) ? fallback : candidate;
	}
}
