// ---
// title: settlebook-api/settlement/infra/config/SettlementDomainConfig
// description: '순수 settlement.domain 정산 계산 엔진과 반올림·로열티 전략 레지스트리를 Spring 빈으로 조립하는 설정'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] settlement.domain.engine과 settlement.domain.rule의 모든 정산 계산·전략 클래스에서 @Component/@Autowired를 제거해
//   정산 핵심 도메인을 프레임워크 무의존 순수 Java로 유지하고 조립 책임만 infra 설정으로 격리한다.
// [동작] RoundingStrategy 3종, RoyaltyStrategy 3종, 각 레지스트리, SettlementCalculationEngine을 @Bean으로 등록한다.
// [확인] SettlementCalculationEngineTest, M2SecurityAndRulesIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 신규 반올림·로열티 전략 추가 시 이 설정 클래스의 @Bean 목록에 함께 등록해야 한다.

package com.settlebook.api.settlement.infra.config;

import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.rule.CeilKrwRoundingStrategy;
import com.settlebook.api.settlement.domain.rule.FixedPerOrderRoyaltyStrategy;
import com.settlebook.api.settlement.domain.rule.FlatRateRoyaltyStrategy;
import com.settlebook.api.settlement.domain.rule.FloorKrwRoundingStrategy;
import com.settlebook.api.settlement.domain.rule.HalfUpRoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategy;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.TieredProgressiveRoyaltyStrategy;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SettlementDomainConfig {

	@Bean
	RoundingStrategy halfUpRoundingStrategy() {
		return new HalfUpRoundingStrategy();
	}

	@Bean
	RoundingStrategy floorKrwRoundingStrategy() {
		return new FloorKrwRoundingStrategy();
	}

	@Bean
	RoundingStrategy ceilKrwRoundingStrategy() {
		return new CeilKrwRoundingStrategy();
	}

	@Bean
	RoundingStrategyRegistry roundingStrategyRegistry(List<RoundingStrategy> roundingStrategies) {
		return new RoundingStrategyRegistry(roundingStrategies);
	}

	@Bean
	RoyaltyStrategy flatRateRoyaltyStrategy() {
		return new FlatRateRoyaltyStrategy();
	}

	@Bean
	RoyaltyStrategy tieredProgressiveRoyaltyStrategy() {
		return new TieredProgressiveRoyaltyStrategy();
	}

	@Bean
	RoyaltyStrategy fixedPerOrderRoyaltyStrategy() {
		return new FixedPerOrderRoyaltyStrategy();
	}

	@Bean
	RoyaltyStrategyRegistry royaltyStrategyRegistry(List<RoyaltyStrategy> royaltyStrategies) {
		return new RoyaltyStrategyRegistry(royaltyStrategies);
	}

	@Bean
	SettlementCalculationEngine settlementCalculationEngine(
		RoundingStrategyRegistry roundingStrategyRegistry,
		RoyaltyStrategyRegistry royaltyStrategyRegistry
	) {
		return new SettlementCalculationEngine(roundingStrategyRegistry, royaltyStrategyRegistry);
	}
}
