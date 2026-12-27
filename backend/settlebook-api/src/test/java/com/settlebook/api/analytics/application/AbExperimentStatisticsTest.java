// ---
// title: settlebook-api/analytics/application/AbExperimentStatisticsTest
// description: '순수 함수형 A/B 2표본 z-검정·양측 p-value·95% 신뢰구간·p95 Web Vitals·스크롤 퍼널·분노 클릭 집계 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] A/B 실험 승자 판정(TREATMENT_WINS·CONTROL_WINS·INSUFFICIENT_SAMPLE)과 스크롤·Web Vitals 집계의
//   수식 정확도를 스프링 컨텍스트 없이 밀리초 단위로 고정 검증해야 한다.
// [동작] 표본 부족, 통계적 유의 승리(p < 0.05), 동률 무차이, p95 백분위수, 경로 정규화 쿼리스트링 제거를 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests com.settlebook.api.analytics.application.AbExperimentStatisticsTest
// [한계] 실제 PostgreSQL RLS 격리와 HTTP 계약은 UxAnalyticsIntegrationTest가 검증한다.

package com.settlebook.api.analytics.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AbExperimentStatisticsTest {

	private static final Instant NOW = Instant.parse("2026-12-22T03:00:00Z");

	@Test
	void returnsInsufficientSampleWhenSessionsBelowMinimumThreshold() {
		List<AbExperimentStatistics.TelemetrySample> samples = List.of(
			new AbExperimentStatistics.TelemetrySample("s1", "/", "PAGE_VIEW", null, null, null, null, null, "control"),
			new AbExperimentStatistics.TelemetrySample("s1", "/", "SCROLL_DEPTH", null, null, 75, null, null, "control"),
			new AbExperimentStatistics.TelemetrySample("s2", "/", "PAGE_VIEW", null, null, null, null, null, "treatment"),
			new AbExperimentStatistics.TelemetrySample("s2", "/", "CTA_CONVERSION", "ab-cta", "ab-insight-banner", null, null, null, "treatment")
		);

		UxAnalyticsViews.UxAbReportView report = AbExperimentStatistics.buildReport(
			"dashboard_insight_layout", 14, samples, NOW
		);

		assertThat(report.totalEvents()).isEqualTo(4);
		assertThat(report.totalSessions()).isEqualTo(2);
		assertThat(report.comparison().verdict()).isEqualTo("INSUFFICIENT_SAMPLE");
		assertThat(report.comparison().statisticallySignificant()).isFalse();
		assertThat(report.variants()).extracting(UxAnalyticsViews.AbVariantMetricsView::variant)
			.containsExactly("control", "treatment");
	}

	@Test
	void detectsStatisticallySignificantTreatmentWinAndSummarizesVitalsAndElements() {
		List<AbExperimentStatistics.TelemetrySample> samples = new ArrayList<>();
		// Control: 40 sessions, 8 convert (20%)
		for (int i = 0; i < 40; i++) {
			String sid = "ctrl-" + i;
			samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "PAGE_VIEW", null, null, null, null, null, "control"));
			samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "WEB_VITAL", null, null, null, "LCP", 1000L + i * 20L, "control"));
			if (i < 8) {
				samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "CTA_CONVERSION", "ctrl-cta", "dashboard", null, null, null, "control"));
			}
		}
		// Treatment: 40 sessions, 24 convert (60%), strong lift
		for (int i = 0; i < 40; i++) {
			String sid = "trt-" + i;
			samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "PAGE_VIEW", null, null, null, null, null, "treatment"));
			samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "SCROLL_DEPTH", null, null, 100, null, null, "treatment"));
			samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "UI_CLICK", "nav-reconciliation", "sidebar-core", null, null, null, "treatment"));
			samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "WEB_VITAL", null, null, null, "INP", 40L + i * 2L, "treatment"));
			if (i < 24) {
				samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "CTA_CONVERSION", "ab-recon-cta", "ab-insight-banner", null, null, null, "treatment"));
			}
			if (i == 0) {
				samples.add(new AbExperimentStatistics.TelemetrySample(sid, "/", "RAGE_CLICK", "nav-reconciliation", "sidebar-core", null, null, null, "treatment"));
			}
		}

		UxAnalyticsViews.UxAbReportView report = AbExperimentStatistics.buildReport(
			"dashboard_insight_layout", 14, samples, NOW
		);

		assertThat(report.comparison().controlRatePct()).isCloseTo(20.0, offset(0.01));
		assertThat(report.comparison().treatmentRatePct()).isCloseTo(60.0, offset(0.01));
		assertThat(report.comparison().absoluteLiftPct()).isCloseTo(40.0, offset(0.01));
		assertThat(report.comparison().pValue()).isLessThan(0.001);
		assertThat(report.comparison().statisticallySignificant()).isTrue();
		assertThat(report.comparison().verdict()).isEqualTo("TREATMENT_WINS");
		assertThat(report.comparison().confidenceInterval95LowPct()).isGreaterThan(0.0);

		UxAnalyticsViews.AbVariantMetricsView treatment = report.variants().get(1);
		assertThat(treatment.scrollDepth25RatePct()).isEqualTo(100.0);
		assertThat(treatment.scrollDepth100RatePct()).isEqualTo(100.0);
		assertThat(treatment.rageClicks()).isEqualTo(1);
		assertThat(treatment.p95InpMs()).isEqualTo(114L);
		assertThat(report.topElements()).isNotEmpty();
		assertThat(report.topElements().getFirst().trackId()).isEqualTo("nav-reconciliation");
	}

	@Test
	void detectsSampleRatioMismatchWithChiSquareAndTracksTwoStageExposures() {
		List<AbExperimentStatistics.TelemetrySample> skewedSamples = new ArrayList<>();
		for (int index = 0; index < 80; index++) {
			String sessionId = "srm-ctrl-" + index;
			skewedSamples.add(new AbExperimentStatistics.TelemetrySample(
				sessionId, "/orders", "EXPERIMENT_EXPOSURE", null, null, null, null, null, "control", "ASSIGNED"
			));
			if (index < 60) {
				skewedSamples.add(new AbExperimentStatistics.TelemetrySample(
					sessionId, "/orders", "EXPERIMENT_EXPOSURE", null, null, null, null, null, "control", "VIEWED"
				));
			}
		}
		for (int index = 0; index < 20; index++) {
			String sessionId = "srm-trt-" + index;
			skewedSamples.add(new AbExperimentStatistics.TelemetrySample(
				sessionId, "/orders", "EXPERIMENT_EXPOSURE", null, null, null, null, null, "treatment", "ASSIGNED"
			));
		}

		UxAnalyticsViews.UxAbReportView reportAt50Percent = AbExperimentStatistics.buildReport(
			"refund_cta_test", 14, skewedSamples, NOW
		);
		assertThat(reportAt50Percent.comparison().sampleRatioMismatchDetected()).isTrue();
		assertThat(reportAt50Percent.comparison().sampleRatioChiSquare()).isCloseTo(36.0, offset(0.01));
		assertThat(reportAt50Percent.comparison().sampleRatioPValue()).isLessThan(0.0001);
		assertThat(reportAt50Percent.variants().get(0).assignedExposures()).isEqualTo(80L);
		assertThat(reportAt50Percent.variants().get(0).viewedExposures()).isEqualTo(60L);
		assertThat(reportAt50Percent.variants().get(1).assignedExposures()).isEqualTo(20L);
		assertThat(reportAt50Percent.variants().get(1).viewedExposures()).isEqualTo(0L);

		// Same 80/20 observed split under an intended 20% treatment rollout has chi-square == 0 (no SRM)
		UxAnalyticsViews.AbStatisticalComparisonView comparisonAt20Percent = AbExperimentStatistics.compareTwoProportions(
			reportAt50Percent.variants().get(0),
			reportAt50Percent.variants().get(1),
			20
		);
		assertThat(comparisonAt20Percent.sampleRatioMismatchDetected()).isFalse();
		assertThat(comparisonAt20Percent.sampleRatioChiSquare()).isCloseTo(0.0, offset(0.0001));
		assertThat(comparisonAt20Percent.sampleRatioPValue()).isCloseTo(1.0, offset(0.0001));
	}

	@Test
	void sanitizesRoutePathByStrippingQueryAndControlCharacters() {
		assertThat(UxAnalyticsService.sanitizeRoutePath("/orders?email=secret@a.com&token=xyz#top"))
			.isEqualTo("/orders");
		assertThat(UxAnalyticsService.sanitizeRoutePath("labs/ux-analytics\r\n"))
			.isEqualTo("/labs/ux-analytics");
	}

	@Test
	void killsRemainingTelemetryAccumulatorAndAbStatisticsBoundaryMutants() {
		// Contaminated session across control + treatment must be excluded completely
		List<AbExperimentStatistics.TelemetrySample> samples = List.of(
			new AbExperimentStatistics.TelemetrySample("dirty-1", "/orders", "PAGE_VIEW", null, null, null, null, null, "control"),
			new AbExperimentStatistics.TelemetrySample("dirty-1", "/orders", "CTA_CONVERSION", "btn", "sec", null, null, null, "treatment"),
			new AbExperimentStatistics.TelemetrySample("clean-1", "/orders", "PAGE_VIEW", null, null, null, null, null, "control"),
			new AbExperimentStatistics.TelemetrySample("clean-1", "/orders", "UI_CLICK", "cta-blank-sec", "   ", null, null, null, "control"),
			new AbExperimentStatistics.TelemetrySample("clean-1", "/orders", "SCROLL_DEPTH", null, null, 75, null, null, "control"),
			new AbExperimentStatistics.TelemetrySample("clean-2", "/orders", "RAGE_CLICK", "cta-null-sec", null, null, null, null, "treatment")
		);

		UxAnalyticsViews.UxAbReportView report = AbExperimentStatistics.buildReport("exp-mut", 7, samples, NOW);
		assertThat(report.totalSessions()).isEqualTo(2L);
		assertThat(report.totalEvents()).isEqualTo(4L);
		assertThat(report.routeBreakdown()).hasSize(1);
		assertThat(report.routeBreakdown().getFirst().pageViews()).isEqualTo(1L);
		assertThat(report.routeBreakdown().getFirst().clicks()).isEqualTo(1L);
		assertThat(report.routeBreakdown().getFirst().rageClicks()).isEqualTo(1L);
		assertThat(report.routeBreakdown().getFirst().scroll75RatePct()).isCloseTo(50.0, offset(0.01));
		assertThat(report.topElements())
			.extracting(UxAnalyticsViews.TrackedElementSummaryView::trackSection)
			.containsOnly("general");

		// Truly unsorted percentile95 (index 18 before sorting is 100L, after sorting is 1900L) & empty percentile95
		assertThat(AbExperimentStatistics.percentile95(List.of())).isNull();
		assertThat(AbExperimentStatistics.percentile95(List.of(
			2000L, 1900L, 1800L, 1700L, 1600L, 1500L, 1400L, 1300L, 1200L, 1100L,
			1000L, 900L, 800L, 700L, 600L, 500L, 400L, 300L, 100L, 200L
		))).isEqualTo(1900L);

		// Package-private delegation methods & assembleReport blank vs custom variant names
		assertThat(AbExperimentStatistics.evaluateSampleRatioMismatch(80L, 20L, 50).mismatchDetected()).isTrue();
		assertThat(AbExperimentStatistics.twoSidedNormalPValue(1.959963984540054)).isCloseTo(0.05, offset(1e-5));
		assertThat(AbExperimentStatistics.compareTwoProportions(
			AbExperimentStatistics.emptyVariant("control"),
			AbExperimentStatistics.emptyVariant("treatment")
		).verdict()).isEqualTo("INSUFFICIENT_SAMPLE");

		UxAnalyticsViews.UxAbReportView assembledWithBlanks = AbExperimentStatistics.assembleReport(
			new AbExperimentStatistics.ReportAssemblyRequest(
				"exp-blank", 7, 0L, 0L, List.of(), List.of(), List.of(), NOW, "  ", null, 50
			)
		);
		assertThat(assembledWithBlanks.variants())
			.extracting(UxAnalyticsViews.AbVariantMetricsView::variant)
			.containsExactly("control", "treatment");

		UxAnalyticsViews.UxAbReportView assembledWithCustomNames = AbExperimentStatistics.assembleReport(
			new AbExperimentStatistics.ReportAssemblyRequest(
				"exp-custom", 7, 0L, 0L, List.of(), List.of(), List.of(), NOW, "baseline", "challenger", 50
			)
		);
		assertThat(assembledWithCustomNames.variants())
			.extracting(UxAnalyticsViews.AbVariantMetricsView::variant)
			.containsExactly("baseline", "challenger");
	}
}
