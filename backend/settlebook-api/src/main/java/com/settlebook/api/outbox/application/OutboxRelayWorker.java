// ---
// title: settlebook-api/outbox/application/OutboxRelayWorker
// description: 'OutboxMessage 도메인 집합 루트와 영속 어댑터를 조율해 아웃박스 행을 외부 브로커로 중계하는 워커'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] BYPASSRLS 권한 없이 다중 파드·스레드 환경에서 아웃박스 전표 이벤트를 교착·중복 없이 발행하고, 재시도·사서함 규칙은 OutboxMessage 도메인에 위임한다.
// [동작] 활성 고객사별로 짧은 행 수준 보안 트랜잭션에서 OutboxMessageRepository로 배치(90초 임대) 선점 후 트랜잭션 밖에서 발행하며,
//   인라인 시간 예산 초과 시 미처리 행은 releaseLeaseForImmediateRetry로 즉시 반납하고 브로커 실패와 DB 완료 실패를 분리 격리한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, ServerlessInlineOutboxListenerTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 90초 임대 시간 초과 후 워커가 뒤늦게 발행을 완료하면 최소 1회(at-least-once) 중복 전달이 가능해 소비자 멱등성이 필요하다.

package com.settlebook.api.outbox.application;

import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.outbox.domain.OutboxMessage;
import com.settlebook.api.outbox.domain.VoucherCreatedEvent;
import com.settlebook.api.outbox.domain.VoucherDispatchDeferredException;
import com.settlebook.api.outbox.domain.VoucherEventPublisher;
import com.settlebook.api.outbox.infra.OutboxMessageRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Orchestrates out-of-transaction broker publishing over OutboxMessage domain state transitions.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelayWorker {

	private static final int BATCH_SIZE = 50;
	private static final int MAX_RETRIES = 5;
	private static final long CLAIM_LEASE_SECONDS = 90L;
	private static final Duration DEFER_BACKOFF = Duration.ofSeconds(30L);

	private final OutboxMessageRepository outboxRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final VoucherEventPublisher publisher;
	private final Clock clock;

	@Scheduled(fixedDelayString = "${settlebook.outbox.poll-delay-ms:2000}")
	public void relayAllActiveTenants() {
		for (UUID tenantId : outboxRepository.findActiveTenantIds()) {
			try {
				relayPendingForTenant(tenantId);
			} catch (Exception exception) {
				log.error("Isolated outbox relay failure for tenantId={}: {}", tenantId, exception.getMessage(), exception);
			}
		}
	}

	public int relayPendingForTenant(@NonNull UUID tenantId) {
		return relayPendingForTenantBounded(tenantId, BATCH_SIZE, Long.MAX_VALUE);
	}

	public int relayPendingForTenantBounded(
		@NonNull UUID tenantId,
		int requestedBatchSize,
		long timeBudgetMillis
	) {
		int effectiveBatchSize = Math.clamp(requestedBatchSize, 1, BATCH_SIZE);
		long deadlineNanos = timeBudgetMillis == Long.MAX_VALUE
			? Long.MAX_VALUE
			: System.nanoTime() + Math.max(100L, timeBudgetMillis) * 1_000_000L;
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		OffsetDateTime leaseUntil = now.plusSeconds(CLAIM_LEASE_SECONDS);

		// Phase 1: Atomically claim PENDING rows inside a short RLS transaction
		List<VoucherCreatedEvent> claimed = tenantTransactionExecutor.executeAsTenant(
			tenantId,
			() -> outboxRepository.claimPendingBatch(effectiveBatchSize, now, leaseUntil)
		);

		int publishedCount = 0;
		// Phase 2: Publish OUTSIDE database transaction so network I/O never holds HikariCP connections
		for (int itemIndex = 0; itemIndex < claimed.size(); itemIndex++) {
			VoucherCreatedEvent event = claimed.get(itemIndex);
			if (itemIndex > 0 && System.nanoTime() >= deadlineNanos) {
				releaseUnprocessedLease(tenantId, claimed.subList(itemIndex, claimed.size()));
				break;
			}
			if (relayClaimedEvent(tenantId, event)) {
				publishedCount++;
			}
		}
		return publishedCount;
	}

	private void releaseUnprocessedLease(UUID tenantId, List<VoucherCreatedEvent> unattemptedEvents) {
		if (unattemptedEvents.isEmpty()) {
			return;
		}
		OffsetDateTime immediateRetryAt = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		try {
			List<VoucherCreatedEvent> deterministicallyOrdered = unattemptedEvents.stream()
				.sorted(java.util.Comparator.comparing(VoucherCreatedEvent::outboxEventId))
				.toList();
			tenantTransactionExecutor.runAsTenant(tenantId, () -> {
				for (VoucherCreatedEvent event : deterministicallyOrdered) {
					outboxRepository.findByIdForUpdate(event.outboxEventId()).ifPresent(message -> {
						if (message.status() == OutboxStatus.PENDING) {
							message.releaseLeaseForImmediateRetry(immediateRetryAt);
							outboxRepository.saveState(message);
						}
					});
				}
			});
		} catch (Exception dbEx) {
			log.error(
				"Failed to release inline outbox lease batch for tenantId={} count={}: {}",
				tenantId,
				unattemptedEvents.size(),
				dbEx.getMessage()
			);
		}
	}

	private boolean relayClaimedEvent(UUID tenantId, VoucherCreatedEvent event) {
		try {
			publisher.publish(event); // ---- 1
		} catch (VoucherDispatchDeferredException deferredEx) {
			log.warn("Outbox publish deferred without retry burn for outboxId={} voucherId={}: {}",
				event.outboxEventId(), event.voucherId(), deferredEx.getMessage());
			runStateUpdateSafely("deferral", event,
				() -> recordDeferral(tenantId, event.outboxEventId(), deferredEx.getMessage()));
			return false;
		} catch (Exception exception) {
			log.warn("Outbox publish failed for outboxId={} voucherId={}: {}",
				event.outboxEventId(), event.voucherId(), exception.getMessage());
			runStateUpdateSafely("publish failure", event,
				() -> recordFailure(tenantId, event.outboxEventId(), exception.getMessage()));
			return false;
		}

		// Phase 3: Mark PUBLISHED outside publish catch so a transient DB commit error never
		// calls recordFailure() or pushes an already-published event toward DEAD_LETTER.
		try {
			return completePublished(tenantId, event.outboxEventId());
		} catch (Exception dbEx) {
			log.error("Outbox broker publish succeeded but DB completion failed for outboxId={} voucherId={}: {}",
				event.outboxEventId(), event.voucherId(), dbEx.getMessage());
			return false;
		}
	}

	private void runStateUpdateSafely(String actionLabel, VoucherCreatedEvent event, Runnable action) {
		try {
			action.run();
		} catch (Exception dbEx) {
			log.error("Failed to record outbox {} for outboxId={} voucherId={}: {}",
				actionLabel, event.outboxEventId(), event.voucherId(), dbEx.getMessage());
		}
	}

	private boolean completePublished(UUID tenantId, UUID outboxId) {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		return Boolean.TRUE.equals(tenantTransactionExecutor.executeAsTenant(tenantId, () -> outboxRepository.findByIdForUpdate(outboxId)
			.map(message -> {
				if (message.status() == OutboxStatus.PUBLISHED) {
					return false;
				}
				message.markPublished(now);
				return outboxRepository.saveState(message);
			})
			.orElse(false)));
	}

	private void recordDeferral(UUID tenantId, UUID outboxId, String reason) {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		tenantTransactionExecutor.runAsTenant(tenantId, () -> outboxRepository.findByIdForUpdate(outboxId).ifPresent(message -> {
			if (message.status() != OutboxStatus.PENDING) {
				return;
			}
			message.deferWithoutBudgetBurn(reason, DEFER_BACKOFF, now);
			outboxRepository.saveState(message);
		}));
	}

	private void recordFailure(UUID tenantId, UUID outboxId, String error) {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		tenantTransactionExecutor.runAsTenant(tenantId, () -> outboxRepository.findByIdForUpdate(outboxId).ifPresent(message -> {
			if (message.status() == OutboxStatus.PUBLISHED) {
				return;
			}
			message.recordPublishFailure(error, MAX_RETRIES, now);
			outboxRepository.saveState(message);
		}));
	}
}

// ======== 노트 ========
// 1 트랜잭션 외부 브로커 발행
//   설명: 외부 메시지 브로커 네트워크 입출력을 데이터베이스 트랜잭션 바깥에서 실행해 지연이나 장애 시 HikariCP 커넥션 풀 고갈을 방지한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, PubSubVoucherEventPublisher.java, OutboxMessageRepository.java
//   개념: 트랜잭션과 외부 입출력 분리(DB-IO Decoupling)
