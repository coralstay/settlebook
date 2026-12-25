// ---
// title: external-simulator/test/ChaosControlStateTest
// description: 'Code Complete 경계값·ISO/IEC/IEEE 29119-4 상태 전이·Lombok @NonNull 가드절을 검증하는 ChaosControlState 순수 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] ChaosControlState의 장애 카운터 상한(50), 지연 상한(5000ms), 유한 실패 카운트다운 상태 전이(N→1→0→NONE),
//   그리고 ChaosSnapshot·FailureDecision의 Lombok @NonNull 및 음수 지연 가드절을 스프링 없이 빠르게 검증해야 한다.
// [동작] 준비: 신선한 ChaosControlState 인스턴스 → 실행: 경계값 configure·연속 evaluateErpCall·reset·레코드 가드 호출 →
//   단언: 경계 클램핑(0..5000, -1..50), 상태 전이 시퀀스 정확성, null·음수 지연 IllegalArgumentException 차단.
// [확인] ./gradlew :external-simulator:test --tests ChaosControlStateTest
// [한계] 다중 스레드 경합 선형성은 AccountingErpSimulatorTests에서 별도로 검증한다.

package com.settlebook.simulator.chaos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.simulator.chaos.domain.ChaosControlState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ChaosControlStateTest {

	@ParameterizedTest(name = "latency={0} -> clamped={1}, failCount={2} -> clamped={3}")
	@CsvSource({
		"-1, 0, -5, -1",
		"0, 0, -1, -1",
		"1, 1, 0, 0",
		"5000, 5000, 50, 50",
		"5001, 5000, 51, 50"
	})
	void clampsLatencyAndFailCountAtExactBoundaries(
		int inputLatency,
		int expectedLatency,
		int inputFailCount,
		int expectedFailCount
	) {
		// Arrange
		ChaosControlState state = new ChaosControlState();

		// Act
		ChaosControlState.ChaosSnapshot snap = state.configure(
			ChaosControlState.FailureMode.HTTP_503,
			inputFailCount,
			inputLatency
		);

		// Assert
		assertThat(snap.erpFailureMode()).isEqualTo(ChaosControlState.FailureMode.HTTP_503);
		assertThat(snap.latencyMs()).isEqualTo(expectedLatency);
		assertThat(snap.remainingFailures()).isEqualTo(expectedFailCount);
	}

	@Test
	void normalizesNullConfigureArgumentsToSafeDefaults() {
		// Arrange
		ChaosControlState state = new ChaosControlState();

		// Act
		ChaosControlState.ChaosSnapshot snap = state.configure(null, null, null);

		// Assert
		assertThat(snap).isEqualTo(new ChaosControlState.ChaosSnapshot(ChaosControlState.FailureMode.NONE, -1, 0));
	}

	@Test
	void transitionsFiniteFailureCountdownToNoneAndRestoresOnReset() {
		// Arrange
		ChaosControlState state = new ChaosControlState();
		state.configure(ChaosControlState.FailureMode.HTTP_429, 2, 100);

		// Act
		var first = state.evaluateErpCall();
		var second = state.evaluateErpCall();
		var third = state.evaluateErpCall();

		// Assert: 2 failures then automatic transition to NONE
		assertThat(first).isEqualTo(new ChaosControlState.FailureDecision(ChaosControlState.FailureMode.HTTP_429, 100));
		assertThat(second).isEqualTo(new ChaosControlState.FailureDecision(ChaosControlState.FailureMode.HTTP_429, 100));
		assertThat(third).isEqualTo(new ChaosControlState.FailureDecision(ChaosControlState.FailureMode.NONE, 100));
		assertThat(state.snapshot().erpFailureMode()).isEqualTo(ChaosControlState.FailureMode.NONE);

		// Act & Assert: reset restores default
		state.reset();
		assertThat(state.snapshot()).isEqualTo(new ChaosControlState.ChaosSnapshot(ChaosControlState.FailureMode.NONE, -1, 0));
	}

	@Test
	void rejectsNullFailureModeAndNegativeLatencyOnRecords() {
		assertThatThrownBy(() -> new ChaosControlState.ChaosSnapshot(null, 0, 0))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new ChaosControlState.ChaosSnapshot(ChaosControlState.FailureMode.NONE, 0, -1))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new ChaosControlState.FailureDecision(null, 0))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new ChaosControlState.FailureDecision(ChaosControlState.FailureMode.NONE, -1))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
