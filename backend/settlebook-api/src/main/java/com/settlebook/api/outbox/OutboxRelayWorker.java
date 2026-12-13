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
				.skipLocked()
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
					.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, leaseUntil)
					.where(OUTBOX_EVENTS.ID.in(claimedIds))
					.execute();
			}
			return rows;
		});

		int publishedCount = 0;
		// Phase 2: Publish OUTSIDE database transaction so network I/O never holds HikariCP connections
		for (VoucherCreatedEvent event : claimed) {
			try {
				publisher.publish(event);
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
