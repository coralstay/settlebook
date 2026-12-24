// ---
// title: settlebook-api/test/OutboxAndSubscriberSafeguardTest
// description: 'OutboxRelayWorker 발행·커밋 예외 분리, VoucherCreatedEvent 불변식, PubSubVoucherSubscriber 공백·독약 메시지 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 브로커 발행 성공 직후 데이터베이스 저장이 일시 실패할 때 이미 발행된 아웃박스 행이 실패 누적·사서함 이동되는 오판과,
//   공백·누락 필드 Pub/Sub 독약 메시지가 dispatchService에 null 인자로 유입되는 결함을 단위 수준에서 차단해야 한다.
// [동작] 준비: 모의 저장소·발행기·트랜잭션 실행기로 장애 주입 → 실행: relayPendingForTenant, processMessagePayload,
//   VoucherCreatedEvent 생성 → 단언: 발행 성공 후 DB 오류 시 recordFailure 미호출·후속 배치 지속, 독약 메시지 NACK 및 dispatch 미호출.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.outbox.application.OutboxAndSubscriberSafeguardTest 실행으로 검증한다.
// [한계] 실제 PostgreSQL SKIP LOCKED 경합과 Pub/Sub 에뮬레이터 전송은 M3HardeningAndEdgeCaseTest·M3PubSubEmulatorIntegrationTest가 검증한다.

package com.settlebook.api.outbox.application;

import com.settlebook.api.outbox.infra.PubSubVoucherSubscriber;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.outbox.domain.OutboxMessage;
import com.settlebook.api.outbox.domain.VoucherCreatedEvent;
import com.settlebook.api.outbox.domain.VoucherEventPublisher;
import com.settlebook.api.outbox.infra.DirectVoucherEventPublisher;
import com.settlebook.api.outbox.infra.OutboxMessageRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class OutboxAndSubscriberSafeguardTest {

	private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-17T06:00:00Z"), ZoneOffset.UTC);
	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	@Test
	void publishSuccessFollowedByDbCompletionErrorNeverRecordsPublishFailureAndContinuesBatch() {
		OutboxMessageRepository repo = mock(OutboxMessageRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		VoucherEventPublisher publisher = mock(VoucherEventPublisher.class);
		OutboxRelayWorker worker = new OutboxRelayWorker(repo, tenantTx, publisher, FIXED_CLOCK);

		UUID tenantId = UUID.randomUUID();
		UUID firstOutboxId = UUID.randomUUID();
		UUID secondOutboxId = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);

		VoucherCreatedEvent firstEvent = new VoucherCreatedEvent(
			firstOutboxId, tenantId, UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), "topic"
		);
		VoucherCreatedEvent secondEvent = new VoucherCreatedEvent(
			secondOutboxId, tenantId, UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), "topic"
		);
		OutboxMessage firstMsg = OutboxMessage.reconstitute(firstOutboxId, tenantId, OutboxStatus.PENDING, 0, now, null, null);
		OutboxMessage secondMsg = OutboxMessage.reconstitute(secondOutboxId, tenantId, OutboxStatus.PENDING, 0, now, null, null);

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<List<VoucherCreatedEvent>> action = inv.getArgument(1);
			return action.get();
		});
		doAnswer(inv -> {
			Runnable action = inv.getArgument(1);
			action.run();
			return null;
		}).when(tenantTx).runAsTenant(eq(tenantId), any());

		when(repo.claimPendingBatch(anyInt(), any(), any())).thenReturn(List.of(firstEvent, secondEvent));
		when(repo.findByIdForUpdate(firstOutboxId)).thenReturn(Optional.of(firstMsg));
		when(repo.findByIdForUpdate(secondOutboxId)).thenReturn(Optional.of(secondMsg));
		when(repo.saveState(any()))
			.thenThrow(new RuntimeException("transient DB timeout"))
			.thenReturn(true);

		int published = worker.relayPendingForTenant(tenantId);

		// First succeeded on broker but failed on DB -> retryCount stays 0, NOT moved toward DEAD_LETTER
		assertThat(published).isEqualTo(1);
		assertThat(firstMsg.retryCount()).isZero();
		assertThat(firstMsg.status()).isEqualTo(OutboxStatus.PUBLISHED);
		// Second event still processed cleanly despite first event's DB failure
		assertThat(secondMsg.status()).isEqualTo(OutboxStatus.PUBLISHED);
		verify(publisher).publish(firstEvent);
		verify(publisher).publish(secondEvent);
	}

	@Test
	void publishFailureFollowedByRecordFailureDbErrorStillContinuesRemainingBatch() {
		OutboxMessageRepository repo = mock(OutboxMessageRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		VoucherEventPublisher publisher = mock(VoucherEventPublisher.class);
		OutboxRelayWorker worker = new OutboxRelayWorker(repo, tenantTx, publisher, FIXED_CLOCK);

		UUID tenantId = UUID.randomUUID();
		UUID firstOutboxId = UUID.randomUUID();
		UUID secondOutboxId = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);

		VoucherCreatedEvent firstEvent = new VoucherCreatedEvent(
			firstOutboxId, tenantId, UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), "topic"
		);
		VoucherCreatedEvent secondEvent = new VoucherCreatedEvent(
			secondOutboxId, tenantId, UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), "topic"
		);
		OutboxMessage secondMsg = OutboxMessage.reconstitute(secondOutboxId, tenantId, OutboxStatus.PENDING, 0, now, null, null);

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<List<VoucherCreatedEvent>> action = inv.getArgument(1);
			return action.get();
		});
		doAnswer(inv -> {
			Runnable action = inv.getArgument(1);
			action.run();
			return null;
		}).when(tenantTx).runAsTenant(eq(tenantId), any());

		when(repo.claimPendingBatch(anyInt(), any(), any())).thenReturn(List.of(firstEvent, secondEvent));
		doThrow(new RuntimeException("broker down")).when(publisher).publish(firstEvent);
		doNothing().when(publisher).publish(secondEvent);
		when(repo.findByIdForUpdate(firstOutboxId)).thenThrow(new RuntimeException("db connection lost"));
		when(repo.findByIdForUpdate(secondOutboxId)).thenReturn(Optional.of(secondMsg));
		when(repo.saveState(any())).thenReturn(true);

		int published = worker.relayPendingForTenant(tenantId);

		assertThat(published).isEqualTo(1);
		assertThat(secondMsg.status()).isEqualTo(OutboxStatus.PUBLISHED);
	}

	@Test
	void latePublishFailureOnAlreadyPublishedOutboxRowIsSafelyIgnoredUnderRowLock() {
		OutboxMessageRepository repo = mock(OutboxMessageRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		VoucherEventPublisher publisher = mock(VoucherEventPublisher.class);
		OutboxRelayWorker worker = new OutboxRelayWorker(repo, tenantTx, publisher, FIXED_CLOCK);

		UUID tenantId = UUID.randomUUID();
		UUID outboxId = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);
		VoucherCreatedEvent event = new VoucherCreatedEvent(
			outboxId, tenantId, UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), "topic"
		);
		OutboxMessage alreadyPublished = OutboxMessage.reconstitute(outboxId, tenantId, OutboxStatus.PUBLISHED, 0, now, now, null);

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<List<VoucherCreatedEvent>> action = inv.getArgument(1);
			return action.get();
		});
		doAnswer(inv -> {
			Runnable action = inv.getArgument(1);
			action.run();
			return null;
		}).when(tenantTx).runAsTenant(eq(tenantId), any());

		when(repo.claimPendingBatch(anyInt(), any(), any())).thenReturn(List.of(event));
		doThrow(new RuntimeException("stale slow worker failure")).when(publisher).publish(event);
		when(repo.findByIdForUpdate(outboxId)).thenReturn(Optional.of(alreadyPublished));

		int published = worker.relayPendingForTenant(tenantId);

		assertThat(published).isZero();
		assertThat(alreadyPublished.status()).isEqualTo(OutboxStatus.PUBLISHED);
		assertThat(alreadyPublished.retryCount()).isZero();
		verify(repo, never()).saveState(any());
	}

	@Test
	void voucherCreatedEventAndSubscriberGuardAgainstBlankAndMissingRequiredFields() {
		assertThatThrownBy(() -> new VoucherCreatedEvent(
			null, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), "topic"
		)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new VoucherCreatedEvent(
			UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 17), "  "
		)).isInstanceOf(IllegalArgumentException.class);

		VoucherDispatchService dispatchService = mock(VoucherDispatchService.class);
		PubSubVoucherSubscriber subscriber = new PubSubVoucherSubscriber(
			mock(PubSubTemplate.class), dispatchService, OBJECT_MAPPER, "settlebook.vouchers.created.sub"
		);

		assertThat(subscriber.processMessagePayload(null, "msg-null")).isFalse();
		assertThat(subscriber.processMessagePayload("   ", "msg-blank")).isFalse();
		assertThat(subscriber.processMessagePayload("{}", "msg-empty-obj")).isFalse();
		verifyNoInteractions(dispatchService);

		UUID tenantId = UUID.randomUUID();
		UUID voucherId = UUID.randomUUID();
		String validJson = OBJECT_MAPPER.writeValueAsString(new VoucherCreatedEvent(
			UUID.randomUUID(), tenantId, voucherId, UUID.randomUUID(), LocalDate.of(2026, 12, 17), "topic"
		));
		when(dispatchService.dispatch(tenantId, voucherId)).thenThrow(new NoSuchElementException("missing voucher"));
		assertThat(subscriber.processMessagePayload(validJson, "msg-missing")).isFalse();
		verify(dispatchService, never()).replayFailedAndDeadLetter(any());
	}

	@Test
	void directVoucherEventPublisherPropagatesFailedAndPendingOutcomesForOutboxRetry() {
		VoucherDispatchService dispatchService = mock(VoucherDispatchService.class);
		DirectVoucherEventPublisher publisher = new DirectVoucherEventPublisher(dispatchService);
		UUID tenantId = UUID.randomUUID();
		UUID voucherId = UUID.randomUUID();
		VoucherCreatedEvent event = new VoucherCreatedEvent(
			UUID.randomUUID(), tenantId, voucherId, UUID.randomUUID(), LocalDate.of(2026, 12, 19), "topic"
		);

		when(dispatchService.dispatch(tenantId, voucherId))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "FAILED", null, "ERP 503"))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "PENDING", null, "deferred"))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "SENT", "ERP-100", null))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "DEAD_LETTER", null, "max attempts"));

		assertThatThrownBy(() -> publisher.publish(event))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("FAILED");
		assertThatThrownBy(() -> publisher.publish(event))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("PENDING");

		// Terminal states (SENT / DEAD_LETTER) succeed cleanly so outbox marks PUBLISHED
		publisher.publish(event);
		publisher.publish(event);
	}

	@Test
	void relayDoesNotIncrementPublishedCountWhenSaveStateRejectsStaleUpdate() {
		OutboxMessageRepository repo = mock(OutboxMessageRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		VoucherEventPublisher publisher = mock(VoucherEventPublisher.class);
		OutboxRelayWorker worker = new OutboxRelayWorker(repo, tenantTx, publisher, FIXED_CLOCK);

		UUID tenantId = UUID.randomUUID();
		UUID outboxId = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);
		VoucherCreatedEvent event = new VoucherCreatedEvent(
			outboxId, tenantId, UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 19), "topic"
		);
		OutboxMessage msg = OutboxMessage.reconstitute(outboxId, tenantId, OutboxStatus.DEAD_LETTER, 5, now, null, "old err");

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<Object> action = inv.getArgument(1);
			return action.get();
		});
		when(repo.claimPendingBatch(anyInt(), any(), any())).thenReturn(List.of(event));
		when(repo.findByIdForUpdate(outboxId)).thenReturn(Optional.of(msg));
		when(repo.saveState(any())).thenReturn(false);

		int published = worker.relayPendingForTenant(tenantId);

		assertThat(published).isZero();
	}

	@Test
	void circuitBreakerAndBulkheadDeferralsRescheduleOutboxWithoutBurningRetryBudget() {
		OutboxMessageRepository repo = mock(OutboxMessageRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		VoucherDispatchService dispatchService = mock(VoucherDispatchService.class);
		DirectVoucherEventPublisher publisher = new DirectVoucherEventPublisher(dispatchService);
		OutboxRelayWorker worker = new OutboxRelayWorker(repo, tenantTx, publisher, FIXED_CLOCK);

		UUID tenantId = UUID.randomUUID();
		UUID outboxId = UUID.randomUUID();
		UUID voucherId = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);
		VoucherCreatedEvent event = new VoucherCreatedEvent(
			outboxId, tenantId, voucherId, UUID.randomUUID(), LocalDate.of(2026, 12, 21), "topic"
		);
		OutboxMessage msg = OutboxMessage.reconstitute(outboxId, tenantId, OutboxStatus.PENDING, 0, now, null, null);

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<Object> action = inv.getArgument(1);
			return action.get();
		});
		doAnswer(inv -> {
			Runnable action = inv.getArgument(1);
			action.run();
			return null;
		}).when(tenantTx).runAsTenant(eq(tenantId), any());

		when(repo.claimPendingBatch(anyInt(), any(), any())).thenReturn(List.of(event));
		when(repo.findByIdForUpdate(outboxId)).thenReturn(Optional.of(msg));
		when(repo.saveState(any())).thenReturn(true);
		when(dispatchService.dispatch(tenantId, voucherId))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "FAILED", null, "CIRCUIT_BREAKER_OPEN: open"))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "FAILED", null, "ERP_BULKHEAD_SATURATED: full"))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "FAILED", null, "DISPATCH_INTERRUPTED"));

		// Even after repeated deferrals exceeding MAX_RETRIES, retryCount stays 0 and status stays PENDING
		for (int i = 0; i < 6; i++) {
			assertThat(worker.relayPendingForTenant(tenantId)).isZero();
		}
		assertThat(msg.retryCount()).isZero();
		assertThat(msg.status()).isEqualTo(OutboxStatus.PENDING);
		assertThat(msg.isDeadLetter()).isFalse();
		assertThat(msg.nextAttemptAt()).isEqualTo(now.plusSeconds(30L));
		assertThat(msg.lastError()).contains("DISPATCH_INTERRUPTED");

		// Direct domain guards on deferWithoutBudgetBurn
		assertThatThrownBy(() -> msg.deferWithoutBudgetBurn("reason", Duration.ZERO, now))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> msg.deferWithoutBudgetBurn("reason", Duration.ofSeconds(-5), now))
			.isInstanceOf(IllegalArgumentException.class);
		String longReason = "x".repeat(1200);
		msg.deferWithoutBudgetBurn(longReason, Duration.ofSeconds(15), now);
		assertThat(msg.lastError()).hasSize(1000);
		msg.deferWithoutBudgetBurn(null, Duration.ofSeconds(15), now);
		assertThat(msg.lastError()).isNull();

		OutboxMessage publishedMsg = OutboxMessage.reconstitute(outboxId, tenantId, OutboxStatus.PUBLISHED, 0, now, now, null);
		assertThatThrownBy(() -> publishedMsg.deferWithoutBudgetBurn("cb open", Duration.ofSeconds(30), now))
			.isInstanceOf(IllegalStateException.class);
	}
}
