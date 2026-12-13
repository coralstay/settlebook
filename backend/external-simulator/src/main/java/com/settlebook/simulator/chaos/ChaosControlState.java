// ---
// title: external-simulator/chaos/ChaosControlState
// description: '외부 ERP 장애 모드(503·429·타임아웃)·잔여 실패 횟수·인위 지연을 스레드 안전하게 관리하는 상태 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 서킷 브레이커와 재전송 복구를 검증하려면 재기동 없이 런타임에 ERP 503 장애·429 속도 제한·네트워크 지연을
//   횟수 제한 또는 무기한으로 주입하고 동시 요청에서도 안전하게 카운터를 차감해야 했다.
// [동작] 입력: FailureMode·failNextCount·latencyMillis 설정 또는 evaluateErpCall 호출 →
//   처리: AtomicReference·AtomicInteger로 상태를 갱신하고 호출마다 유한 카운터(>0)를 원자적으로 차감해 소진 시 NONE 복귀 →
//   출력: ChaosSnapshot 상태 스냅샷 또는 요청별 FailureDecision(장애 모드, 지연 ms).
// [확인] AccountingErpSimulatorTests(HTTP_503 및 HTTP_429 1회 주입·초기화, ./gradlew check, 2026-12-13).
// [한계] erpFailureMode와 remainingFailures가 개별 Atomic 변수로 갱신되어 configure/evaluate 동시 경합 시
//   복합 원자성(단일 스냅샷 CAS)은 보장하지 않으며, TIMEOUT과 양수 latencyMs의 자동화 테스트는 미검증이다.

package com.settlebook.simulator.chaos;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * Thread-safe runtime fault injection controller for simulating real-world external ERP outages,
 * HTTP 429 rate limits, and network latency spikes.
 */
@Component
public class ChaosControlState {

	public enum FailureMode {
		NONE,
		HTTP_503,
		HTTP_429,
		TIMEOUT
	}

	private static final int MAX_LATENCY_MS = 5_000;
	private static final int MAX_FAIL_COUNT = 50;

	private final AtomicReference<FailureMode> erpFailureMode = new AtomicReference<>(FailureMode.NONE);
	private final AtomicInteger remainingFailures = new AtomicInteger(-1); // -1 = indefinite while mode != NONE
	private final AtomicInteger latencyMs = new AtomicInteger(0);

	public ChaosSnapshot snapshot() {
		return new ChaosSnapshot(erpFailureMode.get(), remainingFailures.get(), latencyMs.get());
	}

	public ChaosSnapshot configure(FailureMode mode, Integer failNextCount, Integer latencyMillis) {
		erpFailureMode.set(mode != null ? mode : FailureMode.NONE);
		int boundedFailCount = failNextCount == null
			? -1
			: (failNextCount < 0 ? -1 : Math.min(failNextCount, MAX_FAIL_COUNT));
		remainingFailures.set(boundedFailCount);
		latencyMs.set(latencyMillis != null ? Math.max(0, Math.min(latencyMillis, MAX_LATENCY_MS)) : 0);
		return snapshot();
	}

	public void reset() {
		erpFailureMode.set(FailureMode.NONE);
		remainingFailures.set(-1);
		latencyMs.set(0);
	}

	/**
	 * Evaluates whether the current ERP request should fail or sleep, decrementing bounded counters atomically.
	 */
	public FailureDecision evaluateErpCall() {
		int sleep = latencyMs.get();
		FailureMode mode = erpFailureMode.get();
		if (mode == FailureMode.NONE) {
			return new FailureDecision(FailureMode.NONE, sleep);
		}
		int rem = remainingFailures.get();
		if (rem == 0) {
			erpFailureMode.set(FailureMode.NONE);
			return new FailureDecision(FailureMode.NONE, sleep);
		}
		if (rem > 0) {
			int left = remainingFailures.decrementAndGet();
			if (left < 0) {
				remainingFailures.set(0);
				erpFailureMode.set(FailureMode.NONE);
				return new FailureDecision(FailureMode.NONE, sleep);
			}
		}
		return new FailureDecision(mode, sleep);
	}

	public record ChaosSnapshot(FailureMode erpFailureMode, int remainingFailures, int latencyMs) {
	}

	public record FailureDecision(FailureMode mode, int latencyMs) {
	}
}
