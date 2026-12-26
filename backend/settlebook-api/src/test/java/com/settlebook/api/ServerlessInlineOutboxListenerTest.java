// ---
// title: settlebook-api/test/ServerlessInlineOutboxListenerTest
// description: '서버리스 인라인 아웃박스 이벤트 경계·동시 폭주 병합·예외 격리 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-26'
// ---
// [왜] 스케일-투-제로 서버리스 모드에서 웹훅 커밋 직후 아웃박스 인라인 중계가 유계 배치·시간 예산으로 위임되고,
//   동시 웹훅 폭주 시 테넌트당 단일 플러셔로 병합되어 HikariCP 풀 스탬피드와 500 전파를 막는지 빠르게 검증해야 한다.
// [동작] 모의 OutboxRelayWorker로 유계 위임, 중계 예외 격리, 동시 12스레드 폭주 병합, null 테넌트 거부를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests '*ServerlessInlineOutboxListenerTest*'로 검증한다.
// [한계] 실제 PostgreSQL 행 수준 보안과 외부 시뮬레이터 호출 통합 흐름은 M3EndToEndPipelineIntegrationTest가 담당한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.event.OutboxFlushRequestedEvent;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.outbox.application.ServerlessInlineOutboxListener;
import com.settlebook.api.outbox.domain.OutboxMessage;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ServerlessInlineOutboxListenerTest {

	@Test
	void delegatesCommittedTenantToBoundedOutboxRelayWorker() {
		OutboxRelayWorker worker = mock(OutboxRelayWorker.class);
		UUID tenantId = UUID.randomUUID();
		when(worker.relayPendingForTenantBounded(eq(tenantId), anyInt(), anyLong())).thenReturn(1);

		ServerlessInlineOutboxListener listener = new ServerlessInlineOutboxListener(worker);
		listener.onOutboxFlushRequested(new OutboxFlushRequestedEvent(tenantId));

		verify(worker).relayPendingForTenantBounded(eq(tenantId), anyInt(), anyLong());
	}

	@Test
	void isolatesRelayExceptionsSoCommittedWebhookSucceeds() {
		OutboxRelayWorker worker = mock(OutboxRelayWorker.class);
		UUID tenantId = UUID.randomUUID();
		when(worker.relayPendingForTenantBounded(eq(tenantId), anyInt(), anyLong()))
			.thenThrow(new IllegalStateException("ERP simulator cold start timeout"));

		ServerlessInlineOutboxListener listener = new ServerlessInlineOutboxListener(worker);
		assertThatCode(() -> listener.onOutboxFlushRequested(new OutboxFlushRequestedEvent(tenantId)))
			.doesNotThrowAnyException();

		verify(worker).relayPendingForTenantBounded(eq(tenantId), anyInt(), anyLong());
	}

	@Test
	void coalescesConcurrentInlineFlushStormToSingleActiveFlusherPerTenant() throws Exception {
		OutboxRelayWorker worker = mock(OutboxRelayWorker.class);
		UUID tenantId = UUID.randomUUID();
		AtomicInteger concurrentInsideWorker = new AtomicInteger(0);
		AtomicInteger maxConcurrentObserved = new AtomicInteger(0);
		AtomicInteger totalCalls = new AtomicInteger(0);
		CountDownLatch firstEntered = new CountDownLatch(1);
		CountDownLatch releaseFirst = new CountDownLatch(1);

		when(worker.relayPendingForTenantBounded(eq(tenantId), anyInt(), anyLong())).thenAnswer(invocation -> {
			int active = concurrentInsideWorker.incrementAndGet();
			maxConcurrentObserved.accumulateAndGet(active, Math::max);
			int callNumber = totalCalls.incrementAndGet();
			try {
				if (callNumber == 1) {
					firstEntered.countDown();
					releaseFirst.await(5, TimeUnit.SECONDS);
				}
				return 1;
			} finally {
				concurrentInsideWorker.decrementAndGet();
			}
		});

		ServerlessInlineOutboxListener listener = new ServerlessInlineOutboxListener(worker);
		int stormThreads = 12;
		CountDownLatch allDone = new CountDownLatch(stormThreads);
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			pool.submit(() -> {
				try {
					listener.onOutboxFlushRequested(new OutboxFlushRequestedEvent(tenantId));
				} finally {
					allDone.countDown();
				}
			});
			assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();
			for (int threadIndex = 1; threadIndex < stormThreads; threadIndex++) {
				pool.submit(() -> {
					try {
						listener.onOutboxFlushRequested(new OutboxFlushRequestedEvent(tenantId));
					} finally {
						allDone.countDown();
					}
				});
			}
			Thread.sleep(60L);
			releaseFirst.countDown();
			assertThat(allDone.await(5, TimeUnit.SECONDS)).isTrue();
		}

		assertThat(maxConcurrentObserved.get()).isEqualTo(1);
		assertThat(totalCalls.get()).isBetween(1, 3);
	}

	@Test
	void rejectsNullTenantIdInEvent() {
		assertThatThrownBy(() -> new OutboxFlushRequestedEvent(null))
			.isInstanceOf(NullPointerException.class)
			.hasMessageContaining("tenantId");
	}

	@Test
	void releaseLeaseForImmediateRetryResetsNextAttemptWithoutRetryBurn() {
		OffsetDateTime leaseUntil = OffsetDateTime.of(2026, 12, 26, 6, 1, 30, 0, ZoneOffset.UTC);
		OffsetDateTime now = OffsetDateTime.of(2026, 12, 26, 6, 0, 2, 0, ZoneOffset.UTC);
		OutboxMessage message = OutboxMessage.reconstitute(
			UUID.randomUUID(),
			UUID.randomUUID(),
			OutboxStatus.PENDING,
			0,
			leaseUntil,
			null,
			null
		);

		message.releaseLeaseForImmediateRetry(now);

		assertThat(message.status()).isEqualTo(OutboxStatus.PENDING);
		assertThat(message.retryCount()).isEqualTo(0);
		assertThat(message.nextAttemptAt()).isEqualTo(now);

		message.markPublished(now);
		assertThatThrownBy(() -> message.releaseLeaseForImmediateRetry(now))
			.isInstanceOf(IllegalStateException.class);
	}
}
