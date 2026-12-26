// ---
// title: settlebook-api/outbox/application/ServerlessInlineOutboxListener
// description: 'Cloud Run 스케일-투-제로 환경에서 커밋된 아웃박스 행을 요청 생명주기 안에서 즉시 중계하는 이벤트 리스너'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-26'
// ---
// [왜] 요청 기반 과금(cpu_idle=true, min_instance_count=0) 서버리스 런타임에서는 @Scheduled 백그라운드 폴링이 유휴 시
//   동결되므로, 웹훅 커밋 직후 활성 HTTP 요청 안에서 전표 아웃박스를 즉시 전달하되 동시 웹훅 폭주 시 풀 스탬피드를 막아야 한다.
// [동작] settlebook.outbox.inline-flush=true일 때만 등록되며, 테넌트별 Semaphore(1) + 대기 플래그로 동시 트리거를 단일 플러셔로 병합해
//   OutboxRelayWorker.relayPendingForTenantBounded(배치 10건·예산 1,500ms·최대 3패스)를 호출하고 일시 예외는 경고 로그로 격리한다.
// [확인] ServerlessInlineOutboxListenerTest(12스레드 폭주 병합 포함) 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 예산(1,500ms) 내 미전송 행은 임대 즉시 반납 후 PENDING 상태로 남아 다음 웹훅이나 주기 워커·수동 재시도에서 이어서 중계된다.

package com.settlebook.api.outbox.application;

import com.settlebook.api.kernel.event.OutboxFlushRequestedEvent;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Flushes pending tenant outbox rows inline within the active HTTP request when running in scale-to-zero serverless mode.
 * Coalesces concurrent flush triggers per tenant behind a single-flusher semaphore and bounded time budget so webhook
 * bursts never stampede the HikariCP connection pool or stall HTTP threads behind a 50-row backlog.
 */
@Component
@ConditionalOnProperty(prefix = "settlebook.outbox", name = "inline-flush", havingValue = "true")
public class ServerlessInlineOutboxListener {

	static final int INLINE_FLUSH_MAX_BATCH_SIZE = 10;
	static final long INLINE_FLUSH_TIME_BUDGET_MILLIS = 1_500L;
	private static final int MAX_INLINE_DRAIN_PASSES = 3;

	private static final Logger log = LoggerFactory.getLogger(ServerlessInlineOutboxListener.class);

	private final OutboxRelayWorker outboxRelayWorker;
	private final ConcurrentHashMap<UUID, TenantInlineFlushGate> tenantFlushGates = new ConcurrentHashMap<>();

	public ServerlessInlineOutboxListener(OutboxRelayWorker outboxRelayWorker) {
		this.outboxRelayWorker = outboxRelayWorker;
	}

	@EventListener
	public void onOutboxFlushRequested(OutboxFlushRequestedEvent event) {
		UUID tenantId = event.tenantId();
		TenantInlineFlushGate flushGate = tenantFlushGates.computeIfAbsent(tenantId, ignored -> new TenantInlineFlushGate());
		flushGate.pendingPassRequested().set(true);
		long budgetDeadlineNanos = System.nanoTime() + INLINE_FLUSH_TIME_BUDGET_MILLIS * 1_000_000L;
		int totalPasses = 0;
		while (totalPasses < MAX_INLINE_DRAIN_PASSES && flushGate.activeFlusherPermit().tryAcquire()) {
			try {
				totalPasses = drainWithinBudget(tenantId, flushGate, budgetDeadlineNanos, totalPasses);
			} finally {
				flushGate.activeFlusherPermit().release();
			}
			if (!flushGate.pendingPassRequested().get() || System.nanoTime() >= budgetDeadlineNanos) {
				break;
			}
		}
	}

	private int drainWithinBudget(
		UUID tenantId,
		TenantInlineFlushGate flushGate,
		long budgetDeadlineNanos,
		int completedPasses
	) {
		int passCount = completedPasses;
		while (passCount < MAX_INLINE_DRAIN_PASSES && flushGate.pendingPassRequested().getAndSet(false)) {
			long remainingMillis = (budgetDeadlineNanos - System.nanoTime()) / 1_000_000L;
			if (passCount > 0 && remainingMillis <= 150L) {
				break;
			}
			long passBudgetMillis = Math.max(250L, remainingMillis);
			int relayedCount = invokeBoundedRelaySafely(tenantId, passBudgetMillis);
			passCount++;
			if (relayedCount < INLINE_FLUSH_MAX_BATCH_SIZE && !flushGate.pendingPassRequested().get()) {
				break;
			}
		}
		return passCount;
	}

	private int invokeBoundedRelaySafely(UUID tenantId, long passBudgetMillis) {
		try {
			int relayed = outboxRelayWorker.relayPendingForTenantBounded(
				tenantId,
				INLINE_FLUSH_MAX_BATCH_SIZE,
				passBudgetMillis
			);
			log.debug("Inline outbox flush finished for tenantId={} relayed={}", tenantId, relayed);
			return relayed;
		} catch (Exception exception) {
			log.warn(
				"Inline outbox flush deferred for tenantId={}; durable outbox row remains pending: {}",
				tenantId,
				exception.getMessage()
			);
			return 0;
		}
	}

	private record TenantInlineFlushGate(
		Semaphore activeFlusherPermit,
		AtomicBoolean pendingPassRequested
	) {
		TenantInlineFlushGate() {
			this(new Semaphore(1), new AtomicBoolean(false));
		}
	}
}
