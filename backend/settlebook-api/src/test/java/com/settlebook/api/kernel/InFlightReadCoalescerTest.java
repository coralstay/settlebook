// ---
// title: settlebook-api/test/kernel/InFlightReadCoalescerTest
// description: 'InFlightReadCoalescer의 20스레드 동시 병합·응답 후 0건 무저장·테넌트 격리·예외 언래핑 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 열린 금융 조회의 동시 새로고침 방어 장치가 결과를 캐시에 남기지 않고(0ms 저장)
//   같은 테넌트·같은 조건의 동시 요청만 1회로 병합하며 타 테넌트와는 절대 섞이지 않음을 증명해야 한다.
// [동작] 20스레드 동시 병합(로더 1회·잔여 플라이트 0건), 직후 재호출 시 즉시 DB 재조회(무저장),
//   서로 다른 테넌트 키 비병합, 예외 전파 후 즉시 정리·재시도 복구를 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests "*InFlightReadCoalescerTest*"
// [한계] 다중 JVM 인스턴스 간 분산 병합은 의도적으로 범위 밖이다.

package com.settlebook.api.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class InFlightReadCoalescerTest {

	@Test
	void coalescesTwentyConcurrentCallsIntoOneLoaderAndRetainsZeroStorageAfterwards() throws Exception {
		InFlightReadCoalescer coalescer = new InFlightReadCoalescer();
		AtomicInteger loaderCalls = new AtomicInteger();
		CountDownLatch leaderEntered = new CountDownLatch(1);
		CountDownLatch allowLeaderFinish = new CountDownLatch(1);
		CountDownLatch allFollowersQueued = new CountDownLatch(19);
		String flightKey = "daily:" + UUID.randomUUID() + ":2026-12-01:2026-12-25:null:null";

		try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
			Future<String> leader = pool.submit(() -> coalescer.executeCoalesced(flightKey, () -> {
				int callNumber = loaderCalls.incrementAndGet();
				leaderEntered.countDown();
				awaitQuietly(allowLeaderFinish);
				return "snapshot-" + callNumber;
			}));
			assertThat(leaderEntered.await(5, TimeUnit.SECONDS)).isTrue();

			List<Future<String>> followers = new ArrayList<>();
			for (int index = 0; index < 19; index++) {
				followers.add(pool.submit(() -> {
					allFollowersQueued.countDown();
					return coalescer.executeCoalesced(flightKey, () -> "unexpected-" + loaderCalls.incrementAndGet());
				}));
			}
			assertThat(allFollowersQueued.await(5, TimeUnit.SECONDS)).isTrue();
			Thread.sleep(30L);
			allowLeaderFinish.countDown();

			assertThat(leader.get(5, TimeUnit.SECONDS)).isEqualTo("snapshot-1");
			for (Future<String> follower : followers) {
				assertThat(follower.get(5, TimeUnit.SECONDS)).isEqualTo("snapshot-1");
			}
		}

		assertThat(loaderCalls.get()).isEqualTo(1);
		assertThat(coalescer.coalescedCount()).isEqualTo(19L);
		assertThat(coalescer.activeFlightCount()).isZero();

		// Strict zero-storage proof: immediate next call invokes loader again
		String nextSnapshot = coalescer.executeCoalesced(flightKey, () -> "snapshot-" + loaderCalls.incrementAndGet());
		assertThat(nextSnapshot).isEqualTo("snapshot-2");
		assertThat(loaderCalls.get()).isEqualTo(2);
		assertThat(coalescer.activeFlightCount()).isZero();
	}

	@Test
	void neverCoalescesAcrossDifferentTenantsAndCleansUpAfterFailure() {
		InFlightReadCoalescer coalescer = new InFlightReadCoalescer();
		AtomicInteger loaderCalls = new AtomicInteger();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();

		String resultA = coalescer.executeCoalesced(tenantA, "daily:range", () -> "A-" + loaderCalls.incrementAndGet());
		String resultB = coalescer.executeCoalesced(tenantB, "daily:range", () -> "B-" + loaderCalls.incrementAndGet());
		assertThat(resultA).isEqualTo("A-1");
		assertThat(resultB).isEqualTo("B-2");

		assertThatThrownBy(() -> coalescer.executeCoalesced((UUID) null, "daily:range", () -> "x"))
			.isInstanceOf(NullPointerException.class);
		assertThatThrownBy(() -> coalescer.executeCoalesced(tenantA, "   ", () -> "x"))
			.isInstanceOf(IllegalArgumentException.class);

		String failingKey = "daily:" + tenantA + ":timeout";
		assertThatThrownBy(() -> coalescer.executeCoalesced(failingKey, () -> {
			throw new IllegalStateException("simulated 1000ms timeout");
		}))
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("simulated 1000ms timeout");
		assertThat(coalescer.activeFlightCount()).isZero();

		// Retry after failure succeeds cleanly
		assertThat(coalescer.executeCoalesced(failingKey, () -> "recovered")).isEqualTo("recovered");
	}

	@Test
	void followerTimesOutPromptlyWithCoalescedReadTimeoutExceptionWhenLeaderHangs() throws Exception {
		InFlightReadCoalescer coalescer = new InFlightReadCoalescer(120L);
		CountDownLatch leaderEntered = new CountDownLatch(1);
		CountDownLatch releaseLeader = new CountDownLatch(1);
		UUID tenantId = UUID.randomUUID();

		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			Future<String> leader = pool.submit(() -> coalescer.executeCoalesced(tenantId, "slow-query", () -> {
				leaderEntered.countDown();
				awaitQuietly(releaseLeader);
				return "eventual-result";
			}));
			assertThat(leaderEntered.await(5, TimeUnit.SECONDS)).isTrue();

			long startNanos = System.nanoTime();
			assertThatThrownBy(() -> coalescer.executeCoalesced(tenantId, "slow-query", () -> "never-called"))
				.isInstanceOf(CoalescedReadTimeoutException.class)
				.hasMessageContaining("120ms");
			long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
			assertThat(waitedMillis).isBetween(80L, 1_000L);
			assertThat(coalescer.followerTimeoutCount()).isEqualTo(1L);

			releaseLeader.countDown();
			assertThat(leader.get(5, TimeUnit.SECONDS)).isEqualTo("eventual-result");
		}
		assertThat(coalescer.activeFlightCount()).isZero();
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await(5, TimeUnit.SECONDS);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}
}
