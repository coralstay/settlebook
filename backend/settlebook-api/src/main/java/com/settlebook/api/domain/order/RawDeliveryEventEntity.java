// ---
// title: settlebook-api/domain/order/RawDeliveryEventEntity
// description: '배달 플랫폼 웹훅 원본 페이로드를 월별 파티션에 불변 적재하기 위한 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 외부 배달 플랫폼에서 수신한 원본 JSON 페이로드와 서명 헤더를 변조 없이 감사 이력으로 보존하고,
//   중복 웹훅 재전송을 영업일 파티션 단위의 멱등성 제약으로 차단해야 한다.
// [동작] 월별 범위 파티셔닝된 raw_delivery_events 테이블에 복합 기본 키 RawDeliveryEventId(id,
//   businessDate)로 매핑된다. 모든 컬럼이 updatable = false이며 payload는 Hibernate JSON 매핑
//   (@JdbcTypeCode(SqlTypes.JSON))으로 PostgreSQL jsonb 컬럼에 대응한다. 데이터베이스에는 강제 행 수준
//   보안과 (tenant_id, platform_code, external_event_id, business_date) 유일 제약이 걸려 있다.
// [확인] SettlebookApiApplicationTests 및 통합 테스트 기동 시 Hibernate 7 ddl-auto=validate로 스키마
//   매핑이 검증되며 ArchitectureBoundaryTest를 통과함. (실제 테이블 적재와 3중 중복 웹훅 멱등성은
//   jOOQ 경로로 M3EndToEndPipelineIntegrationTest 등에서 검증되며, 이 JPA 엔티티 자체는 런타임에
//   직접 인스턴스화되지 않음.)
// [한계] Spring Data JPA 저장소와 payload·eventType·signatureHeader·receivedAt getter가 없어 운영 수집은
//   jOOQ가 담당하며, 이 엔티티는 데이터베이스 스키마 계약 검증 용도로만 유지된다.

package com.settlebook.api.domain.order;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "raw_delivery_events")
public class RawDeliveryEventEntity {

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

	protected RawDeliveryEventEntity() {
	}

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

	public RawDeliveryEventId getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public String getPlatformCode() {
		return platformCode;
	}

	public String getExternalEventId() {
		return externalEventId;
	}
}
