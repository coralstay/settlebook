// ---
// title: settlebook-api/outbox/OutboxRelayWorker
// description: '테넌트별 행 수준 보안 트랜잭션에서 아웃박스 행을 비차단 선점해 외부 브로커로 중계하는 워커'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] BYPASSRLS 권한 없이 다중 파드·스레드 환경에서 아웃박스 전표 이벤트를 교착·중복 없이 안전하게 발행해야 한다.
// [동작] 활성 고객사별로 짧은 행 수준 보안 트랜잭션에서 PENDING 행을 FOR UPDATE SKIP LOCKED로 선점하고
//   30초 가시성 임대를 설정한 뒤, 트랜잭션 밖에서 브로커 발행을 수행하고 성공·지수 백오프 재시도·DEAD_LETTER를 기록한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest(8스레드 동시 경합),
//   M3PubSubEmulatorIntegrationTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 30초 임대 시간 초과 후 워커가 뒤늦게 발행을 완료하면 최소 1회(at-least-once) 중복 전달이 가능해 소비자 멱등성이 필요하다.

package com.settlebook.api.outbox;

import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static com.settlebook.api.jooq.Tables.TENANTS;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Relays committed transactional outbox records using PostgreSQL FOR UPDATE SKIP LOCKED
 * strictly inside per-tenant RLS transactions (zero BYPASSRLS privilege required).
 */
@Component
public class OutboxRelayWorker {

	private static final Logger log = LoggerFactory.getLogger(OutboxRelayWorker.class);
	private static final int BATCH_SIZE = 50;
	private static final int MAX_RETRIES = 5;
	private static final long CLAIM_LEASE_SECONDS = 30L;

	private final DSLContext dsl;
	private final TenantTransactionExecutor tenantTx;
	private final VoucherEventPublisher publisher;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public OutboxRelayWorker(
		DSLContext dsl,
		TenantTransactionExecutor tenantTx,
		VoucherEventPublisher publisher,
		ObjectMapper objectMapper
	) {
		this.dsl = dsl;
		this.tenantTx = tenantTx;
		this.publisher = publisher;
		this.objectMapper = objectMapper;
		this.clock = Clock.systemUTC();
	}

	@Scheduled(fixedDelayString = "${settlebook.outbox.poll-delay-ms:2000}")
	public void relayAllActiveTenants() {
		List<UUID> activeTenants = dsl.select(TENANTS.ID)
			.from(TENANTS)
			.where(TENANTS.STATUS.eq("ACTIVE"))
			.fetch(TENANTS.ID);

		for (UUID tenantId : activeTenants) {
			relayPendingForTenant(tenantId);
		}
	}

	public int relayPendingForTenant(UUID tenantId) {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		// Phase 1: Atomically claim PENDING rows with FOR UPDATE SKIP LOCKED and set a 30s visibility lease
		// so concurrent pods/threads never double-claim the same rows during Phase 2 network publish.
		OffsetDateTime leaseUntil = now.plusSeconds(CLAIM_LEASE_SECONDS);
		List<VoucherCreatedEvent> claimed = tenantTx.executeAsTenant(tenantId, () -> {
			List<VoucherCreatedEvent> rows = dsl.selectFrom(OUTBOX_EVENTS)
				.where(OUTBOX_EVENTS.STATUS.eq("PENDING"))
				.and(OUTBOX_EVENTS.NEXT_ATTEMPT_AT.le(now))
				.orderBy(OUTBOX_EVENTS.CREATED_AT.asc())
				.limit(BATCH_SIZE)
				.forUpdate()
				.skipLocked() // ---- 1
				.fetch(rec -> {
					JsonNode node = objectMapper.readTree(rec.getPayload().data());
					return new VoucherCreatedEvent(
						rec.getId(),
						rec.getTenantId(),
						UUID.fromString(node.get("voucherId").asText()),
						UUID.fromString(node.get("ledgerEntryId").asText()),
						LocalDate.parse(node.get("businessDate").asText()),
						rec.getTopicName()
					);
				});

			if (!rows.isEmpty()) {
				List<UUID> claimedIds = rows.stream().map(VoucherCreatedEvent::outboxEventId).toList();
				dsl.update(OUTBOX_EVENTS)
					.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, leaseUntil) // ---- 2
					.where(OUTBOX_EVENTS.ID.in(claimedIds))
					.execute();
			}
			return rows;
		});

		int publishedCount = 0;
		// Phase 2: Publish OUTSIDE database transaction so network I/O never holds HikariCP connections
		for (VoucherCreatedEvent event : claimed) {
			try {
				publisher.publish(event); // ---- 3
				markPublished(tenantId, event.outboxEventId());
				publishedCount++;
			} catch (Exception ex) {
				log.warn("Outbox publish failed for outboxId={} voucherId={}: {}",
					event.outboxEventId(), event.voucherId(), ex.getMessage());
				markRetryOrDeadLetter(tenantId, event.outboxEventId(), ex.getMessage());
			}
		}
		return publishedCount;
	}

	private void markPublished(UUID tenantId, UUID outboxId) {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		tenantTx.runAsTenant(tenantId, () -> dsl.update(OUTBOX_EVENTS)
			.set(OUTBOX_EVENTS.STATUS, "PUBLISHED")
			.set(OUTBOX_EVENTS.PUBLISHED_AT, now)
			.setNull(OUTBOX_EVENTS.LAST_ERROR)
			.where(OUTBOX_EVENTS.ID.eq(outboxId))
			.execute());
	}

	private void markRetryOrDeadLetter(UUID tenantId, UUID outboxId, String error) {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		String truncated = error != null && error.length() > 1000 ? error.substring(0, 1000) : error;

		tenantTx.runAsTenant(tenantId, () -> {
			var rec = dsl.select(OUTBOX_EVENTS.RETRY_COUNT)
				.from(OUTBOX_EVENTS)
				.where(OUTBOX_EVENTS.ID.eq(outboxId))
				.fetchOptional();
			if (rec.isEmpty()) {
				return;
			}
			int nextRetry = rec.get().value1() + 1;
			if (nextRetry >= MAX_RETRIES) {
				dsl.update(OUTBOX_EVENTS)
					.set(OUTBOX_EVENTS.STATUS, "DEAD_LETTER")
					.set(OUTBOX_EVENTS.RETRY_COUNT, nextRetry)
					.set(OUTBOX_EVENTS.LAST_ERROR, truncated)
					.where(OUTBOX_EVENTS.ID.eq(outboxId))
					.execute();
			} else {
				long backoffSeconds = (long) Math.pow(2, nextRetry) * 5L;
				dsl.update(OUTBOX_EVENTS)
					.set(OUTBOX_EVENTS.RETRY_COUNT, nextRetry)
					.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, now.plusSeconds(backoffSeconds))
					.set(OUTBOX_EVENTS.LAST_ERROR, truncated)
					.where(OUTBOX_EVENTS.ID.eq(outboxId))
					.execute();
			}
		});
	}
}

// ======== 노트 ========
// 1 비차단 행 선점 잠금
//   설명: FOR UPDATE SKIP LOCKED로 이미 다른 워커가 잠근 아웃박스 행을 건너뛰어 다중 인스턴스 경합 시 교착 상태와 대기를 제거한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, M3HardeningAndEdgeCaseTest.java
//   개념: 비차단 큐 소비(PostgreSQL FOR UPDATE SKIP LOCKED)
// 2 30초 가시성 임대 선갱신
//   설명: 1단계 트랜잭션이 커밋되어 행 잠금이 풀린 뒤에도 2단계 네트워크 발행 동안 다른 워커가 같은 행을 재선점하지 못하게 NEXT_ATTEMPT_AT을 30초 뒤로 민다.
//   관련: M3HardeningAndEdgeCaseTest.java, OutboxRelayWorker.java
//   개념: 가시성 임대(Visibility Lease), 최소 1회 전달(At-Least-Once Delivery)
// 3 트랜잭션 외부 브로커 발행
//   설명: 외부 메시지 브로커 네트워크 입출력을 데이터베이스 트랜잭션 바깥에서 실행해 지연이나 장애 시 HikariCP 커넥션 풀 고갈을 방지한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, PubSubVoucherEventPublisher.java
//   개념: 트랜잭션과 외부 입출력 분리(DB-IO Decoupling)
