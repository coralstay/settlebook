// ---
// title: external-simulator/chaos/infra/ChaosConfig
// description: '순수 도메인 ChaosControlState를 Spring 컨텍스트 싱글턴 빈으로 조립하는 설정 클래스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] chaos.domain 패키지가 Spring 프레임워크 애너테이션에 의존하지 않도록 빈 조립 책임을 infra 설정으로 분리한다.
// [동작] ChaosControlState 인스턴스를 @Bean으로 생성해 ChaosController와 AccountingErpApplicationService에 공급한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 단일 프로세스 내 단일 ChaosControlState 인스턴스만 구성한다.

package com.settlebook.simulator.chaos.infra;

import com.settlebook.simulator.chaos.domain.ChaosControlState;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ChaosConfig {

	@Bean
	ChaosControlState chaosControlState() {
		return new ChaosControlState();
	}
}
