// ---
// title: settlebook-api/settlement/domain/rule/RoyaltyStrategyRegistry
// description: '스프링 다형성 빈 주입으로 프랜차이즈 로열티 전략 구현체들을 등록·조회하는 레지스트리'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 신규 로열티 계산 방식을 추가할 때 레지스트리나 정산 엔진을 수정하지 않고 독립 전략 빈만 추가하도록 개방-폐쇄 원칙을 강제한다.
// [동작] List<RoyaltyStrategy> 생성자 주입으로 EnumMap 불변 복사본을 구성하고, 중복 유형을 차단하며 resolve로 전략을 반환한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 동일 RoyaltyType에 대해 복수 전략 빈이 등록되면 기동 시 IllegalStateException으로 즉시 실패한다.

package com.settlebook.api.settlement.domain.rule;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Open-Closed registry resolving pluggable franchise royalty calculation strategies via Spring DI.
 */
@Component
public class RoyaltyStrategyRegistry {

	private final Map<SettlementRuleSpec.RoyaltyType, RoyaltyStrategy> strategies;

	@Autowired
	public RoyaltyStrategyRegistry(List<RoyaltyStrategy> strategyBeans) {
		EnumMap<SettlementRuleSpec.RoyaltyType, RoyaltyStrategy> map =
			new EnumMap<>(SettlementRuleSpec.RoyaltyType.class);
		for (RoyaltyStrategy strategy : strategyBeans) {
			RoyaltyStrategy existing = map.put(strategy.type(), strategy);
			if (existing != null) {
				throw new IllegalStateException("Duplicate RoyaltyStrategy registered for type: " + strategy.type());
			}
		}
		this.strategies = Map.copyOf(map);
	}

	public RoyaltyStrategyRegistry() {
		this(List.of(
			new FlatRateRoyaltyStrategy(),
			new FixedPerOrderRoyaltyStrategy(),
			new TieredProgressiveRoyaltyStrategy()
		));
	}

	public RoyaltyStrategy resolve(SettlementRuleSpec.RoyaltyType type) {
		RoyaltyStrategy strategy = strategies.get(type);
		if (strategy == null) {
			throw new IllegalArgumentException("Unsupported royalty type: " + type);
		}
		return strategy;
	}
}
