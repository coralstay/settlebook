// ---
// title: settlebook-api/outbox/infra/OutboxMessageRepository
// description: 'OutboxMessage 단건 조회·상태 전이는 Spring Data JPA로, 배치 비차단 선점(FOR UPDATE SKIP LOCKED)은 jOOQ로 분리한 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2027-01-01'
// ---
// [왜] DDD(OutboxMessage 도메인 규칙) + JPA(단건 상태/잠금/트랜잭션) + jOOQ(배치 집합 선점 쿼리)
//   책임 분리를 일관 적용해 단건 상태 전이와 고동시성 배치 선점의 장점을 동시에 확보한다.
// [동작] findActiveTenantIds·findById·saveState(PESSIMISTIC_WRITE + PENDING 가드)는 JPA 저장소로 처리하고,
//   claimPendingBatch(FOR UPDATE SKIP LOCKED + 30초 가시성 임대 일괄 갱신)는 jOOQ로 수행한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest(8스레드 동시 경합),
//   M3PubSubEmulatorIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] claimPendingBatch·findById·saveState는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.outbox.infra;

import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;

import com.settlebook.api.domain.outbox.OutboxEventJpaRepository;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.outbox.domain.OutboxMessage;
import com.settlebook.api.outbox.domain.VoucherCreatedEvent;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Hexagonal persistence adapter splitting single-entity OutboxMessage state transitions (JPA)
 * from PostgreSQL FOR UPDATE SKIP LOCKED batch queue claiming (jOOQ).
 */
@Slf4j
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class OutboxMessageRepository {

	private final OutboxEventJpaRepository outboxEventJpaRepository;
	private final TenantRepository tenantRepository;
	private final DSLContext dsl;
	private final ObjectMapper objectMapper;
	public List<UUID> findActiveTenantIds() {
		return tenantRepository.findIdsByStatus("ACTIVE");
	}

	public List<VoucherCreatedEvent> claimPendingBatch(int batchSize, OffsetDateTime now, OffsetDateTime leaseUntil) {
		var records = dsl.select(
				OUTBOX_EVENTS.ID,
				OUTBOX_EVENTS.TENANT_ID,
				OUTBOX_EVENTS.TOPIC_NAME,
				OUTBOX_EVENTS.PAYLOAD
			)
			.from(OUTBOX_EVENTS)
			.where(OUTBOX_EVENTS.STATUS.eq(OutboxStatus.PENDING.name()))
			.and(OUTBOX_EVENTS.NEXT_ATTEMPT_AT.le(now))
			.orderBy(OUTBOX_EVENTS.CREATED_AT.asc(), OUTBOX_EVENTS.ID.asc())
			.limit(batchSize)
			.forUpdate()
			.skipLocked() // ---- 1
			.fetch();

		List<VoucherCreatedEvent> rows = new ArrayList<>();
		List<UUID> claimedIds = new ArrayList<>();
		for (var rec : records) {
			UUID outboxId = rec.get(OUTBOX_EVENTS.ID);
			UUID rowTenantId = rec.get(OUTBOX_EVENTS.TENANT_ID);
			try {
				JsonNode node = objectMapper.readTree(rec.get(OUTBOX_EVENTS.PAYLOAD).data());
				VoucherCreatedEvent event = new VoucherCreatedEvent(
					outboxId,
					rowTenantId,
					UUID.fromString(node.get("voucherId").asString()),
					UUID.fromString(node.get("ledgerEntryId").asString()),
					LocalDate.parse(node.get("businessDate").asString()),
					rec.get(OUTBOX_EVENTS.TOPIC_NAME)
				);
				rows.add(event);
				claimedIds.add(outboxId);
			} catch (Exception exception) {
				// Quarantine single poison-pill row via JPA aggregate state transition so it never blocks healthy rows
				String reason = "MALFORMED_OUTBOX_PAYLOAD: " + exception.getClass().getSimpleName();
				log.error("Quarantining malformed outbox row id={} tenantId={} reason={}",
					outboxId, rowTenantId, reason);
				outboxEventJpaRepository.findById(outboxId).ifPresent(entity -> {
					entity.applyDomainState(
						OutboxStatus.DEAD_LETTER.name(),
						entity.getRetryCount(),
						entity.getNextAttemptAt(),
						entity.getPublishedAt(),
						reason
					);
					outboxEventJpaRepository.save(entity);
				});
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

	public Optional<OutboxMessage> findByIdForUpdate(UUID outboxId) {
		return outboxEventJpaRepository.findForUpdateById(outboxId)
			.map(entity -> OutboxMessage.reconstitute(
				entity.getId(),
				entity.getTenantId(),
				OutboxStatus.fromCode(entity.getStatus()),
				entity.getRetryCount(),
				OffsetDateTime.ofInstant(entity.getNextAttemptAt(), ZoneOffset.UTC),
				entity.getPublishedAt() == null ? null : OffsetDateTime.ofInstant(entity.getPublishedAt(), ZoneOffset.UTC),
				entity.getLastError()
			));
	}

	public boolean saveState(OutboxMessage message) {
		// Reuses the already PESSIMISTIC_WRITE-locked managed entity from Hibernate L1 cache via em.find() (zero second SELECT)
		// while @Version optimistic locking + status guards prevent stale failures overwriting PUBLISHED or DEAD_LETTER rows.
		return outboxEventJpaRepository.findById(message.id()).map(entity -> {
			boolean currentlyPending = OutboxStatus.PENDING.name().equals(entity.getStatus());
			boolean reconcilingToPublished = message.status() == OutboxStatus.PUBLISHED
				&& !OutboxStatus.PUBLISHED.name().equals(entity.getStatus());
			if (!currentlyPending && !reconcilingToPublished) {
				return false;
			}
			entity.applyDomainState(
				message.status().name(),
				message.retryCount(),
				message.nextAttemptAt().toInstant(),
				message.publishedAt() == null ? null : message.publishedAt().toInstant(),
				message.lastError()
			);
			outboxEventJpaRepository.save(entity);
			return true;
		}).orElse(false);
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
