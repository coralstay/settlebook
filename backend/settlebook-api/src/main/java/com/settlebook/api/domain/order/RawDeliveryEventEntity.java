// ---
// title: settlebook-api/domain/order/RawDeliveryEventEntity
// description: '배달 플랫폼 웹훅 원본 페이로드를 월별 파티션에 불변 적재하기 위한 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 외부 배달 플랫폼에서 수신한 원본 JSON 페이로드와 서명 헤더를 월별 파티션 감사 이력으로 보존하고,
//   Hibernate ddl-auto=validate 스키마 계약과 PostgreSQL ON CONFLICT DO NOTHING 멱등 삽입의 컬럼 정합성을 보장해야 한다.
// [동작] 월별 범위 파티셔닝된 raw_delivery_events 테이블에 복합 기본 키 RawDeliveryEventId(id, businessDate)로 매핑되며
//   모든 컬럼이 updatable = false다.
// [확인] Hibernate 7 ddl-auto=validate, M3EndToEndPipelineIntegrationTest(3중 중복 웹훅 멱등성) 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 중복 웹훅 수신 시 PostgreSQL 트랜잭션 중단 없이 ON CONFLICT DO NOTHING으로 흡수하기 위해
//   실제 삽입은 DeliveryEventIngestionRepository의 jOOQ 경로를 의도적으로 사용한다.

package com.settlebook.api.domain.order;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Immutable
@Entity
@Table(name = "raw_delivery_events")
public class RawDeliveryEventEntity extends AssignedIdEntity<RawDeliveryEventId> {

	@EmbeddedId
	private RawDeliveryEventId id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "platform_code", nullable = false, length = 32, updatable = false)
	private String platformCode;

	@Column(name = "external_event_id", nullable = false, length = 128, updatable = false)
	private String externalEventId;

	@Column(name = "event_type", nullable = false, length = 64, updatable = false)
	private String eventType;

	@Column(name = "signature_header", length = 256, updatable = false)
	private String signatureHeader;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "payload", nullable = false, columnDefinition = "jsonb", updatable = false)
	private String payload;

	@Column(name = "received_at", nullable = false, updatable = false)
	private Instant receivedAt;

	public RawDeliveryEventEntity(
		RawDeliveryEventId id,
		UUID tenantId,
		String platformCode,
		String externalEventId,
		String eventType,
		String signatureHeader,
		String payload,
		Instant receivedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.platformCode = platformCode;
		this.externalEventId = externalEventId;
		this.eventType = eventType;
		this.signatureHeader = signatureHeader;
		this.payload = payload;
		this.receivedAt = receivedAt;
	}
}
