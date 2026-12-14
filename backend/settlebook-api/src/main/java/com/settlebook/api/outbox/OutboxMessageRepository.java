// ---
// title: settlebook-api/outbox/OutboxMessageRepository
// description: 'OutboxMessage 도메인 집합 루트의 비차단 선점(FOR UPDATE SKIP LOCKED)·복원·저장을 담당하는 jOOQ 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] OutboxRelayWorker가 SQL 잠금·갱신 세부 사항을 직접 다루지 않고 OutboxMessage 도메인 행위와 외부 발행만 조율하도록 영속 경계를 분리한다.
// [동작] 활성 고객사 조회, FOR UPDATE SKIP LOCKED 30초 가시성 임대 선점, 단건 OutboxMessage 복원 및 상태 저장을 jOOQ로 수행한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest(8스레드 동시 경합), ArchitectureBoundaryTest로 검증했다.
// [한계] claimPendingBatch·findById·saveState는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.outbox;

import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static com.settlebook.api.jooq.Tables.TENANTS;

import com.settlebook.api.kernel.OutboxStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Hexagonal jOOQ persistence adapter for OutboxMessage locking, claiming, and state transitions.
 */
@Repository
class OutboxMessageRepository {

	private static final Logger log = LoggerFactory.getLogger(OutboxMessageRepository.class);

	private final DSLContext dsl;
	private final ObjectMapper objectMapper;

	OutboxMessageRepository(DSLContext dsl, ObjectMapper objectMapper) {
		this.dsl = dsl;
		this.objectMapper = objectMapper;
	}

	List<UUID> findActiveTenantIds() {
		return dsl.select(TENANTS.ID)
			.from(TENANTS)
			.where(TENANTS.STATUS.eq("ACTIVE"))
			.fetch(TENANTS.ID);
	}

	List<VoucherCreatedEvent> claimPendingBatch(int batchSize, OffsetDateTime now, OffsetDateTime leaseUntil) {
		var records = dsl.selectFrom(OUTBOX_EVENTS)
			.where(OUTBOX_EVENTS.STATUS.eq(OutboxStatus.PENDING.name()))
			.and(OUTBOX_EVENTS.NEXT_ATTEMPT_AT.le(now))
			.orderBy(OUTBOX_EVENTS.CREATED_AT.asc())
			.limit(batchSize)
			.forUpdate()
			.skipLocked() // ---- 1
			.fetch();

		List<VoucherCreatedEvent> rows = new ArrayList<>();
		List<UUID> claimedIds = new ArrayList<>();
		for (var rec : records) {
			try {
				JsonNode node = objectMapper.readTree(rec.getPayload().data());
				VoucherCreatedEvent event = new VoucherCreatedEvent(
					rec.getId(),
					rec.getTenantId(),
					UUID.fromString(node.get("voucherId").asString()),
					UUID.fromString(node.get("ledgerEntryId").asString()),
					LocalDate.parse(node.get("businessDate").asString()),
					rec.getTopicName()
				);
				rows.add(event);
				claimedIds.add(rec.getId());
			} catch (Exception ex) {
				// Quarantine single poison-pill row as DEAD_LETTER so it never blocks healthy rows in the same tenant batch
				String reason = "MALFORMED_OUTBOX_PAYLOAD: " + ex.getClass().getSimpleName();
				log.error("Quarantining malformed outbox row id={} tenantId={} reason={}",
					rec.getId(), rec.getTenantId(), reason);
				dsl.update(OUTBOX_EVENTS)
					.set(OUTBOX_EVENTS.STATUS, OutboxStatus.DEAD_LETTER.name())
					.set(OUTBOX_EVENTS.LAST_ERROR, reason)
					.where(OUTBOX_EVENTS.ID.eq(rec.getId()))
					.execute();
			}
		}

		if (!claimedIds.isEmpty()) {
			dsl.update(OUTBOX_EVENTS)
				.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, leaseUntil) // ---- 2
				.where(OUTBOX_EVENTS.ID.in(claimedIds))
				.execute();
		}
		return rows;
	}

	Optional<OutboxMessage> findById(UUID outboxId) {
		return dsl.selectFrom(OUTBOX_EVENTS)
			.where(OUTBOX_EVENTS.ID.eq(outboxId))
			.fetchOptional(rec -> OutboxMessage.reconstitute(
				rec.getId(),
				rec.getTenantId(),
				OutboxStatus.fromCode(rec.getStatus()),
				rec.getRetryCount(),
				rec.getNextAttemptAt(),
				rec.getPublishedAt(),
				rec.getLastError()
			));
	}

	void saveState(OutboxMessage message) {
		// Guard against an expired-lease slow worker overwriting an already-PUBLISHED row
		dsl.update(OUTBOX_EVENTS)
			.set(OUTBOX_EVENTS.STATUS, message.status().name())
			.set(OUTBOX_EVENTS.RETRY_COUNT, message.retryCount())
			.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, message.nextAttemptAt())
			.set(OUTBOX_EVENTS.PUBLISHED_AT, message.publishedAt())
			.set(OUTBOX_EVENTS.LAST_ERROR, message.lastError())
			.where(OUTBOX_EVENTS.ID.eq(message.id()))
			.and(OUTBOX_EVENTS.STATUS.eq(OutboxStatus.PENDING.name()))
			.execute();
	}
}

// ======== 노트 ========
// 1 비차단 행 선점 잠금
//   설명: FOR UPDATE SKIP LOCKED로 이미 다른 워커가 잠근 아웃박스 행을 건너뛰어 다중 인스턴스 경합 시 교착 상태와 대기를 제거한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, M3HardeningAndEdgeCaseTest.java
//   개념: 비차단 큐 소비(PostgreSQL FOR UPDATE SKIP LOCKED)
// 2 30초 가시성 임대 선갱신
//   설명: 1단계 트랜잭션이 커밋되어 행 잠금이 풀린 뒤에도 2단계 네트워크 발행 동안 다른 워커가 같은 행을 재선점하지 못하게 NEXT_ATTEMPT_AT을 임대 시각으로 민다.
//   관련: OutboxRelayWorker.java, M3HardeningAndEdgeCaseTest.java
//   개념: 가시성 임대(Visibility Lease), 최소 1회 전달(At-Least-Once Delivery)
