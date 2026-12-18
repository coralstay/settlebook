// ---
// title: settlebook-api/domain/outbox/OutboxEventEntity
// description: '도메인 상태와 같은 트랜잭션에 원자적으로 기록되는 트랜잭셔널 아웃박스 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] 정산 분개·전표 저장과 외부 메시지 발행(Google Cloud Pub/Sub 또는 회계 전표 디스패치) 사이의
//   이중 쓰기 유실을 방지하려면 발행 대상 이벤트를 같은 데이터베이스 트랜잭션에 아웃박스 행으로
//   기록해야 한다.
// [동작] outbox_events 테이블에 매핑되며 집합체 정보·토픽·JSONB 페이로드는 불변으로 두고, 중계 상태
//   (PENDING, PUBLISHED, DEAD_LETTER)·재시도 횟수·다음 시도 시각·발행 시각·최근 오류 컬럼은 중계 워커
//   갱신을 허용한다. 데이터베이스에는 강제 행 수준 보안과 PENDING 대상 부분 인덱스가 적용된다.
// [확인] SettlebookApiApplicationTests 및 통합 테스트 기동 시 Hibernate 7 ddl-auto=validate로 스키마
//   매핑이 검증되며 ArchitectureBoundaryTest를 통과함. (실제 outbox_events 적재·동시성 잠금·발행은
//   jOOQ 경로로 M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest·
//   M3PubSubEmulatorIntegrationTest에서 검증되며, 이 JPA 엔티티 자체는 런타임에 직접 사용되지 않음.)
// [한계] Spring Data JPA 저장소와 상태 전이 메서드가 없어 실제 중계·임대(FOR UPDATE SKIP LOCKED)
//   처리는 OutboxRelayWorker가 jOOQ로 수행하며, 이 엔티티는 스키마 계약 검증 용도로 유지된다.

package com.settlebook.api.domain.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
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
}
