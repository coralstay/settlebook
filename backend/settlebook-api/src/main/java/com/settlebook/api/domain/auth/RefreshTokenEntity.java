package com.settlebook.api.domain.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refresh_tokens")
public class RefreshTokenEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "tenant_id", updatable = false)
	private UUID tenantId;

	@Column(name = "family_id", nullable = false, updatable = false)
	private UUID familyId;

	@Column(name = "token_hash", nullable = false, unique = true, length = 64, updatable = false)
	private String tokenHash;

	@Column(name = "issued_at", nullable = false, updatable = false)
	private Instant issuedAt;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "rotated_at")
	private Instant rotatedAt;

	@Column(name = "revoked_at")
	private Instant revokedAt;

	protected RefreshTokenEntity() {
	}

	public RefreshTokenEntity(
		UUID id,
		UUID userId,
		UUID tenantId,
		UUID familyId,
		String tokenHash,
		Instant issuedAt,
		Instant expiresAt
	) {
		this.id = id;
		this.userId = userId;
		this.tenantId = tenantId;
		this.familyId = familyId;
		this.tokenHash = tokenHash;
		this.issuedAt = issuedAt;
		this.expiresAt = expiresAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getUserId() {
		return userId;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public UUID getFamilyId() {
		return familyId;
	}

	public String getTokenHash() {
		return tokenHash;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public Instant getRotatedAt() {
		return rotatedAt;
	}

	public Instant getRevokedAt() {
		return revokedAt;
	}

	public void markRotated(Instant now) {
		this.rotatedAt = now;
	}

	public void markRevoked(Instant now) {
		this.revokedAt = now;
	}
}
