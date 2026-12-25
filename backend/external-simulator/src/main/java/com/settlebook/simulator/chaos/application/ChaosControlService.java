// ---
// title: external-simulator/chaos/application/ChaosControlService
// description: '외부 ERP 장애 주입 상태 조회·변경·초기화·호출 판정을 조율하는 chaos 응용 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 파일 수가 적은 chaos 모듈도 delivery·erp와 동일하게 api → application → domain ← infra 4계층을
//   일관 적용해 표현 계층과 타 모듈이 도메인 상태 객체에 직접 결합하지 않도록 한다.
// [동작] ChaosControlState 도메인 모델의 snapshot·configure·reset·evaluateErpCall을 유스케이스 메서드로 위임한다.
// [확인] AccountingErpSimulatorTests, ChaosControlStateTest 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 단일 프로세스 인메모리 상태 위임이며 영속화는 수행하지 않는다.

package com.settlebook.simulator.chaos.application;

import com.settlebook.simulator.chaos.domain.ChaosControlState;
import com.settlebook.simulator.chaos.domain.ChaosControlState.ChaosSnapshot;
import com.settlebook.simulator.chaos.domain.ChaosControlState.FailureDecision;
import com.settlebook.simulator.chaos.domain.ChaosControlState.FailureMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Application service mediating chaos fault-injection configuration and ERP call evaluations.
 */
@Service
@RequiredArgsConstructor
public class ChaosControlService {

	private final ChaosControlState chaosState;

	public ChaosSnapshot getState() {
		return chaosState.snapshot();
	}

	public ChaosSnapshot updateState(FailureMode mode, Integer failNextCount, Integer latencyMillis) {
		return chaosState.configure(mode, failNextCount, latencyMillis);
	}

	public ChaosSnapshot resetState() {
		chaosState.reset();
		return chaosState.snapshot();
	}

	public FailureDecision evaluateErpCall() {
		return chaosState.evaluateErpCall();
	}
}
