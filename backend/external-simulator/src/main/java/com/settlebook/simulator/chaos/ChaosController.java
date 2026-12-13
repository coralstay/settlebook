// ---
// title: external-simulator/chaos/ChaosController
// description: '시뮬레이터 런타임 장애 주입 상태를 조회·변경·초기화하는 /sim/chaos REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 외부 테스트 하네스나 운영 콘솔에서 HTTP 호출만으로 시뮬레이션 회계 ERP의 장애 모드와 지연 시간을
//   실시간 제어하고 테스트 종료 후 즉시 원복할 관리 API가 필요했다.
// [동작] 입력: GET/PUT/DELETE /sim/chaos 요청(UpdateChaosRequest JSON) → 처리: ChaosControlState의
//   snapshot·configure·reset 메서드를 호출 → 출력: 갱신되거나 초기화된 ChaosSnapshot JSON 응답.
// [확인] AccountingErpSimulatorTests(DELETE 초기화 및 PUT HTTP_503·HTTP_429 주입, ./gradlew check, 2026-12-13).
// [한계] 인증·권한 제어가 없는 로컬·테스트 전용 엔드포인트이며, GET /sim/chaos 응답 필드에 대한
//   전용 검증 테스트는 작성되지 않았다.

package com.settlebook.simulator.chaos;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/sim/chaos")
public class ChaosController {

	private final ChaosControlState chaosState;

	public ChaosController(ChaosControlState chaosState) {
		this.chaosState = chaosState;
	}

	@GetMapping
	public ChaosControlState.ChaosSnapshot getState() {
		return chaosState.snapshot();
	}

	@PutMapping
	public ChaosControlState.ChaosSnapshot updateState(@RequestBody UpdateChaosRequest request) {
		return chaosState.configure(request.erpFailureMode(), request.failNextCount(), request.latencyMs());
	}

	@DeleteMapping
	public ChaosControlState.ChaosSnapshot resetState() {
		chaosState.reset();
		return chaosState.snapshot();
	}

	public record UpdateChaosRequest(
		ChaosControlState.FailureMode erpFailureMode,
		Integer failNextCount,
		Integer latencyMs
	) {
	}
}
