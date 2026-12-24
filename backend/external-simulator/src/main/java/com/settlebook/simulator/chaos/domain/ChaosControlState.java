// ---
// title: external-simulator/chaos/domain/ChaosControlState
// description: '외부 ERP 장애 모드(503·429·타임아웃)·잔여 실패 횟수·인위 지연을 단일 불변 스냅샷 CAS로 원자 관리하는 순수 도메인 상태 모델'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 동시 다중 요청 환경에서 장애 모드와 잔여 실패 카운터를 개별 Atomic으로 갱신하면 찢어진 읽기나 음수 카운터 경합이 발생할 수 있으며,
//   도메인 상태 모델은 Spring 프레임워크 애너테이션 없이 순수 Java로 유지해야 한다.
// [동작] 단일 AtomicReference<ChaosSnapshot>과 lock-free compareAndSet 루프로 configure·reset·evaluateErpCall의 복합 상태 전이를 선형화한다.
// [확인] ChaosControlStateTest, AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 단일 프로세스 인메모리 상태이므로 다중 시뮬레이터 레플리카 간 장애 설정 공유는 지원하지 않는다.

package com.settlebook.simulator.chaos.domain;

import java.util.concurrent.atomic.AtomicReference;
import lombok.NonNull;

/**
 * Lock-free linearizable runtime fault injection state using a single immutable CAS snapshot.
 */
public class ChaosControlState {

	public enum FailureMode {
		NONE,
		HTTP_503,
		HTTP_429,
		TIMEOUT,
		COMMIT_THEN_TIMEOUT
	}

	private static final int MAX_LATENCY_MILLIS = 5_000;
	private static final int MAX_FAIL_COUNT = 50;
	private static final ChaosSnapshot DEFAULT_STATE = new ChaosSnapshot(FailureMode.NONE, -1, 0);

	private final AtomicReference<ChaosSnapshot> state = new AtomicReference<>(DEFAULT_STATE);

	public ChaosSnapshot snapshot() {
		return state.get();
	}

	public ChaosSnapshot configure(FailureMode mode, Integer failNextCount, Integer latencyMillis) {
		FailureMode resolvedMode = mode != null ? mode : FailureMode.NONE;
		int boundedFailCount = failNextCount == null
			? -1
			: (failNextCount < 0 ? -1 : Math.min(failNextCount, MAX_FAIL_COUNT));
		int boundedLatencyMillis = latencyMillis != null ? Math.max(0, Math.min(latencyMillis, MAX_LATENCY_MILLIS)) : 0;
		ChaosSnapshot nextState = new ChaosSnapshot(resolvedMode, boundedFailCount, boundedLatencyMillis);
		state.set(nextState);
		return nextState;
	}

	public void reset() {
		state.set(DEFAULT_STATE);
	}

	/**
	 * Atomically evaluates and decrements the bounded failure counter via lock-free CAS.
	 */
	public FailureDecision evaluateErpCall() {
		while (true) {
			ChaosSnapshot currentState = state.get();
			ChaosTransition transition = transitionForCall(currentState);
			if (transition.nextState() == null || state.compareAndSet(currentState, transition.nextState())) {
				return transition.decision();
			}
		}
	}

	private static ChaosTransition transitionForCall(ChaosSnapshot currentState) {
		if (currentState.erpFailureMode() == FailureMode.NONE) {
			return new ChaosTransition(null, new FailureDecision(FailureMode.NONE, currentState.latencyMs()));
		}
		int remaining = currentState.remainingFailures();
		if (remaining < 0) {
			return new ChaosTransition(null, new FailureDecision(currentState.erpFailureMode(), currentState.latencyMs()));
		}
		if (remaining == 0) {
			ChaosSnapshot cleared = new ChaosSnapshot(FailureMode.NONE, 0, currentState.latencyMs());
			return new ChaosTransition(cleared, new FailureDecision(FailureMode.NONE, currentState.latencyMs()));
		}
		int nextRemaining = remaining - 1;
		FailureMode nextMode = nextRemaining == 0 ? FailureMode.NONE : currentState.erpFailureMode();
		ChaosSnapshot updated = new ChaosSnapshot(nextMode, nextRemaining, currentState.latencyMs());
		return new ChaosTransition(updated, new FailureDecision(currentState.erpFailureMode(), currentState.latencyMs()));
	}

	private record ChaosTransition(ChaosSnapshot nextState, FailureDecision decision) {
	}

	public record ChaosSnapshot(@NonNull FailureMode erpFailureMode, int remainingFailures, int latencyMs) {
		public ChaosSnapshot {
			if (latencyMs < 0) {
				throw new IllegalArgumentException("latencyMs must be >= 0");
			}
		}
	}

	public record FailureDecision(@NonNull FailureMode mode, int latencyMs) {
		public FailureDecision {
			if (latencyMs < 0) {
				throw new IllegalArgumentException("latencyMs must be >= 0");
			}
		}
	}
}
