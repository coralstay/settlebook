// ---
// title: settlebook-api/settlement/rule/RoundingStrategyRegistry
// description: 'HALF_UP·FLOOR_KRW·CEIL_KRW 정수 반올림 전략 구현체를 불변 맵으로 제공하는 레지스트리'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 정산 엔진 본체에 반올림 분기 조건문을 흩뿌리지 않고 고객사 규칙 열거값에 맞는 정수 나눗셈 전략을 단일 지점에서 조회해야 한다.
// [동작] 생성 시 HALF_UP, FLOOR_KRW, CEIL_KRW 세 가지 비음수 정수 분수 반올림 구현을 EnumMap 불변 복사본에 등록하고 resolve로 반환한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest(세 모드별 홀수 쿠폰 분담),
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 은행가 반올림(HALF_EVEN)이나 원 단위 외 소수 통화 반올림은 구현하지 않았으며 분자+분모 덧셈 오버플로 극단값은 가정하지 않는다.

package com.settlebook.api.settlement.rule;

import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class RoundingStrategyRegistry {

	private final Map<SettlementRuleSpec.RoundingMode, RoundingStrategy> strategies;

	public RoundingStrategyRegistry() {
		EnumMap<SettlementRuleSpec.RoundingMode, RoundingStrategy> map =
			new EnumMap<>(SettlementRuleSpec.RoundingMode.class);

		map.put(SettlementRuleSpec.RoundingMode.HALF_UP, new RoundingStrategy() {
			@Override
			public SettlementRuleSpec.RoundingMode mode() {
				return SettlementRuleSpec.RoundingMode.HALF_UP;
			}

			@Override
			public long divideToKrw(long numerator, long denominator) {
				validateFraction(numerator, denominator);
				return (numerator + (denominator / 2L)) / denominator;
			}
		});

		map.put(SettlementRuleSpec.RoundingMode.FLOOR_KRW, new RoundingStrategy() {
			@Override
			public SettlementRuleSpec.RoundingMode mode() {
				return SettlementRuleSpec.RoundingMode.FLOOR_KRW;
			}

			@Override
			public long divideToKrw(long numerator, long denominator) {
				validateFraction(numerator, denominator);
				return numerator / denominator;
			}
		});

		map.put(SettlementRuleSpec.RoundingMode.CEIL_KRW, new RoundingStrategy() {
			@Override
			public SettlementRuleSpec.RoundingMode mode() {
				return SettlementRuleSpec.RoundingMode.CEIL_KRW;
			}

			@Override
			public long divideToKrw(long numerator, long denominator) {
				validateFraction(numerator, denominator);
				return (numerator + denominator - 1L) / denominator;
			}
		});

		this.strategies = Map.copyOf(map);
	}

	public RoundingStrategy resolve(SettlementRuleSpec.RoundingMode mode) {
		RoundingStrategy strategy = strategies.get(mode);
		if (strategy == null) {
			throw new IllegalArgumentException("Unsupported rounding mode: " + mode);
		}
		return strategy;
	}

	private static void validateFraction(long numerator, long denominator) {
		if (denominator <= 0) {
			throw new IllegalArgumentException("denominator must be positive");
		}
		if (numerator < 0) {
			throw new IllegalArgumentException("numerator must be non-negative");
		}
	}
}
