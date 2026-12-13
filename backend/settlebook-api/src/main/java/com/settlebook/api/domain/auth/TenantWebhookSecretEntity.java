package com.settlebook.api.domain.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenant_webhook_secrets")
public class TenantWebhookSecretEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "platform_code", nullable = false, length = 32, updatable = false)
	private String platformCode;

	@Column(name = "secret_key", nullable = false, length = 256, updatable = false)
	private String secretKey;

	@Column(name = "active", nullable = false)
	private boolean active;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "rotated_at")
	private Instant rotatedAt;

	protected TenantWebhookSecretEntity() {
	}

	public TenantWebhookSecretEntity(
		UUID id,
		UUID tenantId,
		String platformCode,
		String secretKey,
		boolean active,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.platformCode = platformCode;
		this.secretKey = secretKey;
		this.active = active;
		this.createdAt = createdAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public String getPlatformCode() {
		return platformCode;
	}

	public String getSecretKey() {
		return secretKey;
	}

	public boolean isActive() {
		return active;
	}
}
