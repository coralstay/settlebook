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

	private final AtomicReference<FailureMode> erpFailureMode = new AtomicReference<>(FailureMode.NONE);
	private final AtomicInteger remainingFailures = new AtomicInteger(-1); // -1 = indefinite while mode != NONE
	private final AtomicInteger latencyMs = new AtomicInteger(0);

	public ChaosSnapshot snapshot() {
		return new ChaosSnapshot(erpFailureMode.get(), remainingFailures.get(), latencyMs.get());
	}

	public ChaosSnapshot configure(FailureMode mode, Integer failNextCount, Integer latencyMillis) {
		erpFailureMode.set(mode != null ? mode : FailureMode.NONE);
		remainingFailures.set(failNextCount != null ? failNextCount : -1);
		latencyMs.set(latencyMillis != null ? Math.max(0, latencyMillis) : 0);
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
