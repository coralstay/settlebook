// ---
// title: external-simulator/chaos/ChaosControlState
// description: '외부 ERP 장애 모드(503·429·타임아웃)·잔여 실패 횟수·인위 지연을 단일 불변 스냅샷 CAS로 원자 관리하는 상태 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-23'
// ---
// [왜] 동시 다중 요청 환경에서 장애 모드와 잔여 실패 카운터를 개별 Atomic으로 갱신하면 찢어진 읽기(Torn Read)나 음수 카운터 경합이 발생할 수 있다.
// [동작] 단일 AtomicReference<ChaosSnapshot>과 lock-free compareAndSet 루프로 configure·reset·evaluateErpCall의 복합 상태 전이를 선형화(Linearizable)한다.
// [확인] AccountingErpSimulatorTests(20스레드 동시 카오스 카운터 정확도 및 503·429 주입, ./gradlew check, 2026-12-14).
// [한계] 단일 프로세스 인메모리 상태이므로 다중 시뮬레이터 레플리카 간 장애 설정 공유는 지원하지 않는다.

package com.settlebook.simulator.chaos;

import java.util.concurrent.atomic.AtomicReference;
import lombok.NonNull;
import org.springframework.stereotype.Component;

/**
 * Lock-free linearizable runtime fault injection controller using a single immutable CAS snapshot.
 */
@Component
public class ChaosControlState {

	public enum FailureMode {
		NONE,
		HTTP_503,
		HTTP_429,
		TIMEOUT,
		COMMIT_THEN_TIMEOUT
	}

	private static final int MAX_LATENCY_MS = 5_000;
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
		int boundedLatency = latencyMillis != null ? Math.max(0, Math.min(latencyMillis, MAX_LATENCY_MS)) : 0;
		ChaosSnapshot next = new ChaosSnapshot(resolvedMode, boundedFailCount, boundedLatency);
		state.set(next);
		return next;
	}

	public void reset() {
		state.set(DEFAULT_STATE);
	}

	/**
	 * Atomically evaluates and decrements the bounded failure counter via lock-free CAS.
	 */
	public FailureDecision evaluateErpCall() {
		while (true) {
			ChaosSnapshot current = state.get();
			ChaosTransition transition = transitionForCall(current);
			if (transition.nextState() == null || state.compareAndSet(current, transition.nextState())) {
				return transition.decision();
			}
		}
	}

	private static ChaosTransition transitionForCall(ChaosSnapshot current) {
		if (current.erpFailureMode() == FailureMode.NONE) {
			return new ChaosTransition(null, new FailureDecision(FailureMode.NONE, current.latencyMs()));
		}
		int remaining = current.remainingFailures();
		if (remaining < 0) {
			return new ChaosTransition(null, new FailureDecision(current.erpFailureMode(), current.latencyMs()));
		}
		if (remaining == 0) {
			ChaosSnapshot cleared = new ChaosSnapshot(FailureMode.NONE, 0, current.latencyMs());
			return new ChaosTransition(cleared, new FailureDecision(FailureMode.NONE, current.latencyMs()));
		}
		int nextRemaining = remaining - 1;
		FailureMode nextMode = nextRemaining == 0 ? FailureMode.NONE : current.erpFailureMode();
		ChaosSnapshot updated = new ChaosSnapshot(nextMode, nextRemaining, current.latencyMs());
		return new ChaosTransition(updated, new FailureDecision(current.erpFailureMode(), current.latencyMs()));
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
