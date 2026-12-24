// ---
// title: settlebook-api/settlement/domain/rule/RoundingStrategyRegistry
// description: '스프링 다형성 빈 주입으로 정수 반올림 전략 구현체들을 등록·조회하는 레지스트리'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 정산 엔진 본체에 반올림 분기문을 두지 않고, 새 반올림 전략 빈 추가 시 레지스트리 코드를 수정하지 않는 개방-폐쇄 원칙을 적용한다.
// [동작] List<RoundingStrategy> 생성자 주입으로 EnumMap 불변 복사본을 구성하고, 중복 모드 등록을 방지하며 resolve로 조회한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 동일 RoundingMode에 대해 복수 구현체가 등록되면 기동 시 IllegalStateException으로 즉시 실패한다.

package com.settlebook.api.settlement.domain.rule;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class RoundingStrategyRegistry {

	private final Map<SettlementRuleSpec.RoundingMode, RoundingStrategy> strategies;

	@Autowired
	public RoundingStrategyRegistry(List<RoundingStrategy> strategyBeans) {
		EnumMap<SettlementRuleSpec.RoundingMode, RoundingStrategy> map =
			new EnumMap<>(SettlementRuleSpec.RoundingMode.class);
		for (RoundingStrategy strategy : strategyBeans) {
			RoundingStrategy existing = map.put(strategy.mode(), strategy);
			if (existing != null) {
				throw new IllegalStateException("Duplicate RoundingStrategy registered for mode: " + strategy.mode());
			}
		}
		this.strategies = Map.copyOf(map);
	}

	public RoundingStrategyRegistry() {
		this(List.of(
			new HalfUpRoundingStrategy(),
			new FloorKrwRoundingStrategy(),
			new CeilKrwRoundingStrategy()
		));
	}

	public RoundingStrategy resolve(SettlementRuleSpec.RoundingMode mode) {
		RoundingStrategy strategy = strategies.get(mode);
		if (strategy == null) {
			throw new IllegalArgumentException("Unsupported rounding mode: " + mode);
		}
		return strategy;
	}
}
