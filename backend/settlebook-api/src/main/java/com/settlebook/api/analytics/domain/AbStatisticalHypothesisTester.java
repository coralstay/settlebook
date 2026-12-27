// ---
// title: settlebook-api/analytics/domain/AbStatisticalHypothesisTester
// description: 'A/B 실험 양측 2표본 z-검정(p-value·95% 신뢰구간)과 Pearson 카이제곱 표본 비율 불일치(SRM) 판정 순수 도메인 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-27'
// ---
// [왜] A/B 실험의 2표본 비율 z-검정, Abramowitz-Stegun erfc 근사, Pearson 카이제곱 SRM 판정을
//   Swagger DTO와 응용 서비스에서 분리해 analytics.domain 순수 도메인 계층에 격리한다.
// [동작] 대조군·실험군 세션 수·전환 수와 기대 롤아웃 비율을 입력받아 전환율 차이, z-통계량, 양측 p-value,
//   95% 신뢰구간, SRM 통계량 및 판정(verdict)을 순수 도메인 레코드(StatisticalComparisonResult)로 반환한다.
// [확인] AbExperimentStatisticsTest, PIT 변이 테스트 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 고정 표본 빈도주의 양측 z-검정(alpha=0.05)을 따르며 순차 검정 보정은 포함하지 않는다.

package com.settlebook.api.analytics.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Pure zero-I/O domain engine for two-proportion z-test and Pearson chi-square SRM evaluation.
 */
public final class AbStatisticalHypothesisTester {

	public static final int MIN_SESSIONS_PER_VARIANT = 20;
	public static final int MIN_TOTAL_SESSIONS_FOR_SRM = 30;
	public static final double ALPHA_SIGNIFICANCE = 0.05;
	public static final double SAMPLE_RATIO_MISMATCH_ALPHA = 0.01;
	public static final int DEFAULT_EXPECTED_ROLLOUT_PERCENT = 50;

	private static final double Z_CRITICAL_95 = 1.959963984540054;

	private AbStatisticalHypothesisTester() {
	}

	public static StatisticalComparisonResult compareTwoProportions(
		VariantConversionInput controlInput,
		VariantConversionInput treatmentInput,
		int expectedTreatmentRolloutPercent
	) {
		int clampedExpectedRolloutPercent = Math.clamp(expectedTreatmentRolloutPercent, 0, 100);
		long controlSessions = controlInput.uniqueSessions();
		long controlConversions = Math.min(controlInput.convertedSessions(), controlSessions);
		long treatmentSessions = treatmentInput.uniqueSessions();
		long treatmentConversions = Math.min(treatmentInput.convertedSessions(), treatmentSessions);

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
		boolean hasSufficientSample = controlSessions >= MIN_SESSIONS_PER_VARIANT
			&& treatmentSessions >= MIN_SESSIONS_PER_VARIANT;
		boolean isStatisticallySignificant = hasSufficientSample && roundedPValue < ALPHA_SIGNIFICANCE;
		String verdict = classifyVerdict(hasSufficientSample, isStatisticallySignificant, controlRate, treatmentRate);

		return new StatisticalComparisonResult(
			controlInput.variant(),
			treatmentInput.variant(),
			round2(controlRate * 100.0),
			round2(treatmentRate * 100.0),
			round2(absoluteLiftPercent),
			round2(relativeLiftPercent),
			round4(zTest.zScore()),
			roundedPValue,
			round2(zTest.ciLowPercent()),
			round2(zTest.ciHighPercent()),
			isStatisticallySignificant,
			MIN_SESSIONS_PER_VARIANT,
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

	public static SampleRatioCheckResult evaluateSampleRatioMismatch(
		long controlSessions,
		long treatmentSessions,
		int expectedTreatmentRolloutPercent
	) {
		long totalSessions = controlSessions + treatmentSessions;
		if (totalSessions < MIN_TOTAL_SESSIONS_FOR_SRM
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
		double sampleRatioPValue = twoSidedNormalPValue(Math.sqrt(chiSquareStatistic));
		boolean mismatchDetected = sampleRatioPValue < SAMPLE_RATIO_MISMATCH_ALPHA;
		return new SampleRatioCheckResult(chiSquareStatistic, sampleRatioPValue, mismatchDetected);
	}

	/**
	 * Two-sided p-value for standard normal Z using Abramowitz & Stegun formula 7.1.26 (error < 1.5e-7).
	 */
	public static double twoSidedNormalPValue(double zScore) {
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
		return roundSymmetric(value, 2);
	}

	private static double round4(double value) {
		return roundSymmetric(value, 4);
	}

	private static double roundSymmetric(double value, int decimalPlaces) {
		if (!Double.isFinite(value) || value == 0.0) {
			return 0.0;
		}
		double rounded = BigDecimal.valueOf(value)
			.setScale(decimalPlaces, RoundingMode.HALF_UP)
			.doubleValue();
		return rounded == 0.0 ? 0.0 : rounded;
	}

	public record VariantConversionInput(String variant, long uniqueSessions, long convertedSessions) {
	}

	public record SampleRatioCheckResult(double chiSquareStatistic, double pValue, boolean mismatchDetected) {
	}

	public record StatisticalComparisonResult(
		String controlVariant,
		String treatmentVariant,
		double controlConversionRatePct,
		double treatmentConversionRatePct,
		double absoluteLiftPct,
		double relativeLiftPct,
		double zScore,
		double pValue,
		double confidenceInterval95LowPct,
		double confidenceInterval95HighPct,
		boolean statisticallySignificant,
		int minimumSamplePerVariant,
		int expectedTreatmentRolloutPct,
		double sampleRatioChiSquare,
		double sampleRatioPValue,
		boolean sampleRatioMismatchDetected,
		String verdict
	) {
	}

	private record ZTestStats(double zScore, double pValue, double ciLowPercent, double ciHighPercent) {
	}
}
