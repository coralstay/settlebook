// ---
// title: external-simulator/chaos/api/ChaosController
// description: '시뮬레이터 런타임 장애 주입 상태를 조회·변경·초기화하는 /sim/chaos REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 외부 테스트 하네스나 운영 콘솔에서 HTTP 호출만으로 시뮬레이션 회계 ERP의 장애 모드와 지연 시간을
//   제어하고 테스트 종료 후 즉시 원복할 관리 API가 필요하다.
// [동작] GET/PUT/DELETE /sim/chaos 요청을 받아 ChaosControlService의 getState·updateState·resetState에 위임한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 인증·권한 제어가 없는 시뮬레이터 전용 엔드포인트이며 운영 경로에서는 앞단 프록시가 접근을 제한한다.

package com.settlebook.simulator.chaos.api;

import com.settlebook.simulator.chaos.application.ChaosControlService;
import com.settlebook.simulator.chaos.domain.ChaosControlState;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/sim/chaos")
@RequiredArgsConstructor
public class ChaosController {

	private final ChaosControlService chaosControlService;

	@GetMapping
	public ChaosControlState.ChaosSnapshot getState() {
		return chaosControlService.getState();
	}

	@PutMapping
	public ChaosControlState.ChaosSnapshot updateState(@RequestBody UpdateChaosRequest request) {
		return chaosControlService.updateState(request.erpFailureMode(), request.failNextCount(), request.latencyMs());
	}

	@DeleteMapping
	public ChaosControlState.ChaosSnapshot resetState() {
		return chaosControlService.resetState();
	}

	public record UpdateChaosRequest(
		ChaosControlState.FailureMode erpFailureMode,
		Integer failNextCount,
		Integer latencyMs
	) {
	}
}
