// ---
// title: frontend/src/features/analytics/model/sample-size.ts
// description: '빈도주의 2표본 비율 z-검정(유의수준 5%, 검정력 80%) 기반 A/B 실험 최소 표본 수 및 예상 소요 기간 순수 계산기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] A/B 실험 시작 전 최소 표본 크기와 예상 실험 기간을 계산하지 않으면 표본 부족 상태에서 성급하게
//   승자를 판정하는 조기 종료 오류(Peeking Bias)가 발생한다.
// [동작] 기준 전환율(%), 최소 탐지 상대 리프트(%), 일일 유입 세션 수를 입력받아 양측 5% 유의수준·80% 검정력
//   정규 근사 공식으로 변형당 필요 세션 수·총 필요 세션 수·예상 소요 일수를 산출한다.
// [확인] src/features/analytics/model/sample-size.test.ts 및 npm --prefix frontend run verify로 검증한다.
// [한계] 50:50 균등 배분·고정 표본 2표본 비율 검정 기준이며 다중 변형(A/B/C) 보정은 포함하지 않는다.

const Z_ALPHA_OVER_TWO_95 = 1.959963984540054;
const Z_POWER_80 = 0.8416212335729143;

export interface SampleSizeEstimateInput {
  readonly baselineConversionRatePercent: number;
  readonly minimumDetectableRelativeLiftPercent: number;
  readonly dailySessionsTotal: number;
}

export interface SampleSizeEstimateResult {
  readonly valid: boolean;
  readonly baselineRatePercent: number;
  readonly targetTreatmentRatePercent: number;
  readonly requiredSessionsPerVariant: number;
  readonly totalRequiredSessions: number;
  readonly estimatedDays: number | null;
}

function isValidRateOpenInterval(rate: number): boolean {
  return Number.isFinite(rate) && rate > 0 && rate < 1;
}

function isValidEstimateRates(baselineRate: number, relativeLiftRatio: number, treatmentRate: number): boolean {
  return (
    isValidRateOpenInterval(baselineRate) &&
    Number.isFinite(relativeLiftRatio) &&
    relativeLiftRatio > 0 &&
    isValidRateOpenInterval(treatmentRate)
  );
}

export function estimateAbSampleSize(input: SampleSizeEstimateInput): SampleSizeEstimateResult {
  const baselineRate = input.baselineConversionRatePercent / 100;
  const relativeLiftRatio = input.minimumDetectableRelativeLiftPercent / 100;
  const treatmentRate = baselineRate * (1 + relativeLiftRatio);

  if (!isValidEstimateRates(baselineRate, relativeLiftRatio, treatmentRate)) {
    return {
      valid: false,
      baselineRatePercent: Math.max(0, input.baselineConversionRatePercent),
      targetTreatmentRatePercent: Math.max(0, Math.min(100, treatmentRate * 100)),
      requiredSessionsPerVariant: 0,
      totalRequiredSessions: 0,
      estimatedDays: null,
    };
  }

  const pooledRate = (baselineRate + treatmentRate) / 2;
  const standardDeviationNull = Math.sqrt(2 * pooledRate * (1 - pooledRate));
  const standardDeviationAlt = Math.sqrt(
    baselineRate * (1 - baselineRate) + treatmentRate * (1 - treatmentRate)
  );
  const absoluteDifference = Math.abs(treatmentRate - baselineRate);
  const rawSessionsPerVariant = Math.pow(
    (Z_ALPHA_OVER_TWO_95 * standardDeviationNull + Z_POWER_80 * standardDeviationAlt) / absoluteDifference,
    2
  );
  const requiredSessionsPerVariant = Math.max(20, Math.ceil(rawSessionsPerVariant));
  const totalRequiredSessions = requiredSessionsPerVariant * 2;
  const estimatedDays =
    Number.isFinite(input.dailySessionsTotal) && input.dailySessionsTotal > 0
      ? Math.max(1, Math.ceil(totalRequiredSessions / input.dailySessionsTotal))
      : null;

  return {
    valid: true,
    baselineRatePercent: Math.round(baselineRate * 10_000) / 100,
    targetTreatmentRatePercent: Math.round(treatmentRate * 10_000) / 100,
    requiredSessionsPerVariant,
    totalRequiredSessions,
    estimatedDays,
  };
}
