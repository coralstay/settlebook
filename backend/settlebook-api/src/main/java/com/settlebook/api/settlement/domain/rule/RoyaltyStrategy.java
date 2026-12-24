// ---
// title: settlebook-api/settlement/domain/rule/RoyaltyStrategy
// description: '프랜차이즈 로열티 유형별 수수료 계산 계약을 정의하는 전략 인터페이스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 브랜드마다 다른 로열티 계약(정률, 건당 정액, 월 누적 구간 누진)을 정산 엔진과 분리해 확장할 수 있어야 한다.
// [동작] 로열티 기준 매출액, 월 누적 매출액, 로열티 정책, 반올림 전략을 받아 정수 원 단위 로열티 금액을 반환하는 계약을 정의한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest,
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 주문 단건 평가 모델이므로 월말 사후 정산 일괄 환급이나 최소 보장 로열티 정산은 표현하지 않는다.

package com.settlebook.api.settlement.domain.rule;

public interface RoyaltyStrategy {

	SettlementRuleSpec.RoyaltyType type();

	long calculateRoyaltyKrw(
		long royaltyBaseKrw,
		long monthToDateSalesKrw,
		SettlementRuleSpec.RoyaltyPolicy policy,
		RoundingStrategy rounding
	);
}
