// ---
// title: settlebook-api/domain/outbox/OutboxEventEntity
// description: '도메인 상태와 같은 트랜잭션에 원자 적재되고 단건 발행 상태가 전이되는 트랜잭셔널 아웃박스 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 복식부기 원장·전표 저장과 같은 데이터베이스 트랜잭션에 아웃박스 행을 JPA로 원자 적재하고,
//   단건 발행 완료(PUBLISHED)·재시도 지연·실패 격리(DEAD_LETTER) 상태 전이를 JPA 더티 체킹으로 일관 관리한다.
// [동작] Persistable<UUID>로 신규 삽입 시 SELECT 없는 직접 INSERT를 수행하며,
//   applyDomainState()로 순수 DDD OutboxMessage가 검증한 상태 전이를 반영한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M3PubSubEmulatorIntegrationTest,
//   ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 워커 배치 선점(FOR UPDATE SKIP LOCKED + 임대 시각 일괄 갱신)은 PostgreSQL 집합 쿼리인 jOOQ가 담당한다.

package com.settlebook.api.domain.outbox;

import com.settlebook.api.domain.AssignedIdEntity;
import com.settlebook.api.kernel.OutboxStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "outbox_events")
public class OutboxEventEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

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
		this.status = OutboxStatus.fromCode(status).name();
		this.retryCount = retryCount;
		this.nextAttemptAt = nextAttemptAt;
		this.publishedAt = publishedAt;
		this.lastError = lastError;
		this.createdAt = createdAt;
	}

	public void applyDomainState(
		String status,
		int retryCount,
		Instant nextAttemptAt,
		Instant publishedAt,
		String lastError
	) {
		this.status = OutboxStatus.fromCode(status).name();
		if (retryCount < 0) {
			throw new IllegalArgumentException("retryCount must be >= 0");
		}
		this.retryCount = retryCount;
		this.nextAttemptAt = Objects.requireNonNull(nextAttemptAt, "nextAttemptAt must not be null");
		this.publishedAt = publishedAt;
		this.lastError = lastError;
	}
}
