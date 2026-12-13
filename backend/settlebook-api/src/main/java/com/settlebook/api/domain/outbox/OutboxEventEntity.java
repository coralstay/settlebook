package com.settlebook.api.domain.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "outbox_events")
public class OutboxEventEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "aggregate_type", nullable = false, length = 64, updatable = false)
	private String aggregateType;

	@Column(name = "aggregate_id", nullable = false, updatable = false)
	private UUID aggregateId;

	@Column(name = "event_type", nullable = false, length = 64, updatable = false)
	private String eventType;

	@Column(name = "topic_name", nullable = false, length = 128, updatable = false)
	private String topicName;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "payload", nullable = false, columnDefinition = "jsonb", updatable = false)
	private String payload;

	@Column(name = "status", nullable = false, length = 32)
	private String status;

	@Column(name = "retry_count", nullable = false)
	private int retryCount;

	@Column(name = "next_attempt_at", nullable = false)
	private Instant nextAttemptAt;

	@Column(name = "published_at")
	private Instant publishedAt;

	@Column(name = "last_error", columnDefinition = "text")
	private String lastError;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected OutboxEventEntity() {
	}

	public OutboxEventEntity(
		UUID id,
		UUID tenantId,
		String aggregateType,
		UUID aggregateId,
		String eventType,
		String topicName,
		String payload,
		String status,
		int retryCount,
		Instant nextAttemptAt,
		Instant publishedAt,
		String lastError,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.aggregateType = aggregateType;
		this.aggregateId = aggregateId;
		this.eventType = eventType;
		this.topicName = topicName;
		this.payload = payload;
		this.status = status;
		this.retryCount = retryCount;
		this.nextAttemptAt = nextAttemptAt;
		this.publishedAt = publishedAt;
		this.lastError = lastError;
		this.createdAt = createdAt;
	}

	public UUID getId() {
		return id;
	}

	public String getStatus() {
		return status;
	}
}
