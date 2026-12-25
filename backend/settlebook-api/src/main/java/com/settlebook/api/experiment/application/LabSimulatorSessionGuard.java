// ---
// title: settlebook-api/experiment/application/LabSimulatorSessionGuard
// description: '실험 실행 전후 시뮬레이터 카오스 설정·회로 차단기 상태·임시 전표 정리를 try-with-resources로 자동 원복하는 가드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] C2~R4 및 EXP2~EXP3 시나리오가 매번 카오스 스냅샷 백업, 회로 차단기 초기화, 시뮬레이터 임시 전표 삭제를
//   수동 try/finally로 반복하면 누락 위험과 중복 코드가 누적된다.
// [동작] openSession 호출 시 현재 ChaosStateSnapshot을 백업하고 AutoCloseable 세션을 반환한다.
//   close 시점에 카오스 설정 복원, 선택적 회로 차단기 리셋, 임시 테넌트 전표 삭제를 순서대로 수행한다.
// [확인] ExperimentLabIntegrationTest(센티넬 전표 보존·카오스 NONE 복원) 및 ConcurrencyLabIntegrationTest로 검증한다.
// [한계] 원복 호출은 최선 노력(best-effort)으로 예외를 삼키므로 시뮬레이터 프로세스가 이미 종료된 경우 복원은 건너뛴다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.experiment.domain.ExperimentSimulatorPort;
import com.settlebook.api.experiment.domain.ExperimentSimulatorPort.ChaosStateSnapshot;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * AutoCloseable guard restoring external simulator chaos state, circuit breaker state, and ephemeral vouchers after a lab run.
 */
@Component
@RequiredArgsConstructor
public class LabSimulatorSessionGuard {

	private final ExperimentSimulatorPort simulatorAdapter;
	private final CircuitBreaker accountingErpCircuitBreaker;

	public SimulatorSession openSession(UUID ephemeralTenantId, boolean resetCircuitBreakerOnClose) {
		ChaosStateSnapshot previousChaos = simulatorAdapter.getChaosState();
		return new SimulatorSession(ephemeralTenantId, previousChaos, resetCircuitBreakerOnClose);
	}

	private void restoreChaosQuietly(ChaosStateSnapshot previousChaos) {
		try {
			simulatorAdapter.configureChaos(
				previousChaos.erpFailureMode(),
				previousChaos.remainingFailures(),
				previousChaos.latencyMs()
			);
		} catch (RuntimeException ignored) {
			// Best-effort restore
		}
	}

	public final class SimulatorSession implements AutoCloseable {

		private final UUID ephemeralTenantId;
		private final ChaosStateSnapshot previousChaos;
		private final boolean resetCircuitBreakerOnClose;

		private SimulatorSession(
			UUID ephemeralTenantId,
			ChaosStateSnapshot previousChaos,
			boolean resetCircuitBreakerOnClose
		) {
			this.ephemeralTenantId = ephemeralTenantId;
			this.previousChaos = previousChaos;
			this.resetCircuitBreakerOnClose = resetCircuitBreakerOnClose;
		}

		@Override
		public void close() {
			restoreChaosQuietly(previousChaos);
			if (resetCircuitBreakerOnClose) {
				accountingErpCircuitBreaker.reset();
			}
			simulatorAdapter.deleteTenantVouchersQuietly(ephemeralTenantId);
		}
	}
}
