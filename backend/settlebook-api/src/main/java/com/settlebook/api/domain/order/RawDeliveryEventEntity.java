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
