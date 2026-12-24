// ---
// title: settlebook-api/experiment/infra/scenario/LabConcurrencyHarness
// description: '실험실 가상 스레드 배리어·Futures 대기·백분위 계산·실행 락 획득을 표준화하는 패키지 전용 동시성 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] C1~C3 및 EXP1~EXP3 동시성 실험이 동일한 CountDownLatch·Future 대기·인터럽트 복원·백분위 계산·ReentrantLock
//   보일러플레이트를 반복하면 각 시나리오의 핵심 검증 로직 가독성이 떨어지고 메서드 길이가 늘어난다.
// [동작] 배리어 대기(예외/조용한 모드), 스레드 슬립, Future 완료 수집, 정렬된 지연 목록 백분위 계산,
//   500ms 제한 실행 락 획득을 정적 메서드로 제공한다.
// [확인] ExperimentLabIntegrationTest, ConcurrencyLabIntegrationTest, checkstyleMain으로 검증한다.
// [한계] 실험 패키지 내부(package-private) 전용 유틸리티이며 운영 정산 경로나 외부 모듈에 노출하지 않는다.

package com.settlebook.api.experiment.infra.scenario;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Package-private concurrency harness utilities shared across live experiment runners.
 */
public final class LabConcurrencyHarness {

	private static final long RUN_LOCK_TIMEOUT_MILLIS = 500L;

	private LabConcurrencyHarness() {
	}

	public static void acquireRunLockOrThrow(ReentrantLock runLock, String busyMessage) {
		boolean lockAcquired;
		try {
			lockAcquired = runLock.tryLock(RUN_LOCK_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("실험 락 대기 중 인터럽트가 발생했습니다.", interruptedException);
		}
		if (!lockAcquired) {
			throw new IllegalStateException(busyMessage);
		}
	}

	public static void awaitLatchOrThrow(CountDownLatch latch, long timeoutSeconds) {
		try {
			if (!latch.await(timeoutSeconds, TimeUnit.SECONDS)) {
				throw new IllegalStateException("실험 스레드 준비 대기 시간이 초과되었습니다.");
			}
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("실험 스레드 준비 중 인터럽트가 발생했습니다.", interruptedException);
		}
	}

	public static void awaitLatchQuietly(CountDownLatch latch, long timeoutSeconds) {
		try {
			latch.await(timeoutSeconds, TimeUnit.SECONDS);
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
		}
	}

	public static void sleepQuietly(long durationMillis) {
		try {
			Thread.sleep(durationMillis);
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
		}
	}

	public static void awaitFutures(List<Future<?>> futures, long timeoutSeconds) {
		for (Future<?> future : futures) {
			try {
				future.get(timeoutSeconds, TimeUnit.SECONDS);
			} catch (InterruptedException interruptedException) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("실험 스레드 실행 중 인터럽트가 발생했습니다.", interruptedException);
			} catch (ExecutionException | TimeoutException executionError) {
				throw new IllegalStateException("실험 스레드 실행 중 오류가 발생했습니다: " + executionError.getMessage(), executionError);
			}
		}
	}

	public static long percentile(List<Long> sortedValues, int percentileRank) {
		if (sortedValues.isEmpty()) {
			return 0L;
		}
		int targetIndex = Math.min(
			sortedValues.size() - 1,
			Math.max(0, (int) Math.ceil((percentileRank / 100.0) * sortedValues.size()) - 1)
		);
		return sortedValues.get(targetIndex);
	}

	public static long elapsedMillis(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000L;
	}
}
