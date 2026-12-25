// ---
// title: settlebook-api/analytics/application/AbStatisticalHypothesisTester
// description: 'A/B 실험 양측 2표본 z-검정(p-value·95% 신뢰구간)과 Pearson 카이제곱 표본 비율 불일치(SRM) 판정을 수행하는 순수 함수형 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 통계 가설 검정(2표본 비율 z-검정, Abramowitz-Stegun erfc 근사, Pearson 카이제곱 SRM 검정)을
//   이벤트 누적기와 리포트 조립에서 분리해 순환 복잡도 상한과 변이 테스트 가독성을 확보해야 한다.
// [동작] 대조군·실험군 메트릭과 기대 롤아웃 비율을 받아 전환율 차이, z-통계량, 양측 p-value,
//   95% 신뢰구간, SRM 카이제곱·p-value 및 최종 판정(verdict)을 불변 레코드로 반환한다.
// [확인] AbExperimentStatisticsTest 및 PIT 변이 테스트로 검증한다.
// [한계] 고정 표본 빈도주의 양측 z-검정(alpha=0.05)을 따르며 순차 검정 보정은 포함하지 않는다.

package com.settlebook.api.analytics.application;

final class AbStatisticalHypothesisTester {

	private static final double Z_CRITICAL_95 = 1.959963984540054;

	private AbStatisticalHypothesisTester() {
	}

	static UxAnalyticsViews.AbStatisticalComparisonView compareTwoProportions(
		UxAnalyticsViews.AbVariantMetricsView control,
		UxAnalyticsViews.AbVariantMetricsView treatment,
		int expectedTreatmentRolloutPercent
	) {
		int clampedExpectedRolloutPercent = Math.clamp(expectedTreatmentRolloutPercent, 0, 100);
		long controlSessions = control.uniqueSessions();
		long controlConversions = Math.min(control.convertedSessions(), controlSessions);
		long treatmentSessions = treatment.uniqueSessions();
		long treatmentConversions = Math.min(treatment.convertedSessions(), treatmentSessions);

		double controlRate = controlSessions > 0 ? (double) controlConversions / controlSessions : 0.0;
		double treatmentRate = treatmentSessions > 0 ? (double) treatmentConversions / treatmentSessions : 0.0;
		double absoluteLiftPercent = (treatmentRate - controlRate) * 100.0;
		double relativeLiftPercent = controlRate > 0.0 ? ((treatmentRate - controlRate) / controlRate) * 100.0 : 0.0;

		ZTestStats zTest = computeZTestStats(
			controlSessions, controlConversions, controlRate,
			treatmentSessions, treatmentConversions, treatmentRate
		);
		SampleRatioCheckResult sampleRatioCheck = evaluateSampleRatioMismatch(
			controlSessions, treatmentSessions, clampedExpectedRolloutPercent
		);

		double roundedPValue = round4(zTest.pValue());
		boolean hasSufficientSample = controlSessions >= AbExperimentStatistics.MIN_SESSIONS_PER_VARIANT
			&& treatmentSessions >= AbExperimentStatistics.MIN_SESSIONS_PER_VARIANT;
		boolean isStatisticallySignificant = hasSufficientSample
			&& roundedPValue < AbExperimentStatistics.ALPHA_SIGNIFICANCE;
		String verdict = classifyVerdict(hasSufficientSample, isStatisticallySignificant, controlRate, treatmentRate);

		return new UxAnalyticsViews.AbStatisticalComparisonView(
			control.variant(),
			treatment.variant(),
			round2(controlRate * 100.0),
			round2(treatmentRate * 100.0),
			round2(absoluteLiftPercent),
			round2(relativeLiftPercent),
			round4(zTest.zScore()),
			roundedPValue,
			round2(zTest.ciLowPercent()),
			round2(zTest.ciHighPercent()),
			isStatisticallySignificant,
			AbExperimentStatistics.MIN_SESSIONS_PER_VARIANT,
			clampedExpectedRolloutPercent,
			round4(sampleRatioCheck.chiSquareStatistic()),
			round4(sampleRatioCheck.pValue()),
			sampleRatioCheck.mismatchDetected(),
			verdict
		);
	}

	private static ZTestStats computeZTestStats(
		long controlSessions,
		long controlConversions,
		double controlRate,
		long treatmentSessions,
		long treatmentConversions,
		double treatmentRate
	) {
		if (controlSessions <= 0 || treatmentSessions <= 0) {
			return new ZTestStats(0.0, 1.0, 0.0, 0.0);
		}
		double pooledConversionRate = (double) (controlConversions + treatmentConversions)
			/ (controlSessions + treatmentSessions);
		double pooledStandardError = Math.sqrt(
			pooledConversionRate * (1.0 - pooledConversionRate)
				* (1.0 / controlSessions + 1.0 / treatmentSessions)
		);
		double zScore = pooledStandardError > 0.0 ? (treatmentRate - controlRate) / pooledStandardError : 0.0;
		double pValue = pooledStandardError > 0.0 ? twoSidedNormalPValue(zScore) : 1.0;

		double unpooledStandardError = Math.sqrt(
			(controlRate * (1.0 - controlRate)) / controlSessions
				+ (treatmentRate * (1.0 - treatmentRate)) / treatmentSessions
		);
		double ciLowPercent = clampPercent(((treatmentRate - controlRate) - Z_CRITICAL_95 * unpooledStandardError) * 100.0);
		double ciHighPercent = clampPercent(((treatmentRate - controlRate) + Z_CRITICAL_95 * unpooledStandardError) * 100.0);
		return new ZTestStats(zScore, pValue, ciLowPercent, ciHighPercent);
	}

	private static String classifyVerdict(
		boolean hasSufficientSample,
		boolean isStatisticallySignificant,
		double controlRate,
		double treatmentRate
	) {
		if (!hasSufficientSample) {
			return "INSUFFICIENT_SAMPLE";
		}
		if (!isStatisticallySignificant) {
			return "NO_SIGNIFICANT_DIFFERENCE";
		}
		return treatmentRate > controlRate ? "TREATMENT_WINS" : "CONTROL_WINS";
	}

	static SampleRatioCheckResult evaluateSampleRatioMismatch(
		long controlSessions,
		long treatmentSessions,
		int expectedTreatmentRolloutPercent
	) {
		long totalSessions = controlSessions + treatmentSessions;
		if (totalSessions < AbExperimentStatistics.MIN_TOTAL_SESSIONS_FOR_SRM
			|| expectedTreatmentRolloutPercent <= 0
			|| expectedTreatmentRolloutPercent >= 100) {
			return new SampleRatioCheckResult(0.0, 1.0, false);
		}
		double expectedTreatmentRatio = expectedTreatmentRolloutPercent / 100.0;
		double expectedTreatmentSessions = totalSessions * expectedTreatmentRatio;
		double expectedControlSessions = totalSessions - expectedTreatmentSessions;
		double controlDelta = controlSessions - expectedControlSessions;
		double treatmentDelta = treatmentSessions - expectedTreatmentSessions;
		double chiSquareStatistic = (controlDelta * controlDelta) / expectedControlSessions
			+ (treatmentDelta * treatmentDelta) / expectedTreatmentSessions;
		// For 1 degree of freedom, P(ChiSquare_1 >= x) == 2 * (1 - Phi(sqrt(x))) == erfc(sqrt(x / 2))
		double sampleRatioPValue = twoSidedNormalPValue(Math.sqrt(chiSquareStatistic));
		boolean mismatchDetected = sampleRatioPValue < AbExperimentStatistics.SAMPLE_RATIO_MISMATCH_ALPHA;
		return new SampleRatioCheckResult(chiSquareStatistic, sampleRatioPValue, mismatchDetected);
	}

	/**
	 * Two-sided p-value for standard normal Z using Abramowitz & Stegun formula 7.1.26 (error < 1.5e-7).
	 */
	static double twoSidedNormalPValue(double zScore) {
		if (!Double.isFinite(zScore)) {
			return 1.0;
		}
		double absZScore = Math.abs(zScore);
		if (absZScore == 0.0) {
			return 1.0;
		}
		double scaledArgument = absZScore / Math.sqrt(2.0);
		double approximationFactor = 1.0 / (1.0 + 0.3275911 * scaledArgument);
		double polynomial = (((((1.061405429 * approximationFactor - 1.453152027) * approximationFactor)
			+ 1.421413741) * approximationFactor - 0.284496736) * approximationFactor + 0.254829592) * approximationFactor;
		double erfcApproximation = polynomial * Math.exp(-scaledArgument * scaledArgument);
		return Math.max(0.0, Math.min(1.0, erfcApproximation));
	}

	private static double clampPercent(double value) {
		return Math.max(-100.0, Math.min(100.0, value));
	}

	private static double round2(double value) {
		return Math.round(value * 100.0) / 100.0;
	}

	private static double round4(double value) {
		return Math.round(value * 10_000.0) / 10_000.0;
	}

	record SampleRatioCheckResult(double chiSquareStatistic, double pValue, boolean mismatchDetected) {
	}

	private record ZTestStats(double zScore, double pValue, double ciLowPercent, double ciHighPercent) {
	}
}
