// ---
// title: settlebook-api/settlement/domain/rule/RoundingStrategy
// description: '분자·분모 나눗셈과 만분율 적용을 정수 원 단위로 수행하는 반올림 전략 인터페이스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 부동소수점 오차 없이 고객사별 반올림·내림·올림 계약 조건을 동일 인터페이스로 교체 적용해야 한다.
// [동작] divideToKrw 구현을 강제하고, 원화 값 객체(MoneyKrw) 및 만분율(BasisPoints) 적용 기본 메서드와 분수 검증 유틸을 제공한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest,
//   ArchitectureBoundaryTest(순수 코어 무부동소수점 규칙)로 검증했다.
// [한계] 음수 분자나 0 이하 분모는 허용하지 않으며 10원·100원 단위 절사 같은 다자리 반올림은 지원하지 않는다.

package com.settlebook.api.settlement.domain.rule;

import com.settlebook.api.kernel.BasisPoints;
import com.settlebook.api.kernel.MoneyKrw;

/**
 * Integer-exact KRW rounding strategy operating on numerator / denominator fractions.
 */
public interface RoundingStrategy {

	SettlementRuleSpec.RoundingMode mode();

	long divideToKrw(long numerator, long denominator);

	default long applyBps(long baseAmountKrw, int bps) {
		if (baseAmountKrw <= 0L || bps <= 0) {
			return 0L;
		}
		return divideToKrw(Math.multiplyExact(baseAmountKrw, bps), BasisPoints.SCALE);
	}

	default MoneyKrw applyBps(MoneyKrw baseAmount, BasisPoints rate) {
		if (!baseAmount.isPositive() || rate.isZero()) {
			return MoneyKrw.ZERO;
		}
		return MoneyKrw.of(applyBps(baseAmount.amountKrw(), rate.value()));
	}

	static void validateFraction(long numerator, long denominator) {
		if (denominator <= 0L) {
			throw new IllegalArgumentException("denominator must be positive");
		}
		if (numerator < 0L) {
			throw new IllegalArgumentException("numerator must be non-negative");
		}
	}
}
