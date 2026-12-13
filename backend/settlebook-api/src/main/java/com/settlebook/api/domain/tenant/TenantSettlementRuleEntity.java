package com.settlebook.api.domain.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "tenant_settlement_rules")
public class TenantSettlementRuleEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "version", nullable = false, updatable = false)
	private int version;

	@Column(name = "effective_from", nullable = false, updatable = false)
	private Instant effectiveFrom;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "rule_spec", nullable = false, columnDefinition = "jsonb", updatable = false)
	private String ruleSpec;

	@Column(name = "created_by", nullable = false, length = 255, updatable = false)
	private String createdBy;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected TenantSettlementRuleEntity() {
	}

	public TenantSettlementRuleEntity(
		UUID id,
		UUID tenantId,
		int version,
		Instant effectiveFrom,
		String ruleSpec,
		String createdBy,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.version = version;
		this.effectiveFrom = effectiveFrom;
		this.ruleSpec = ruleSpec;
		this.createdBy = createdBy;
		this.createdAt = createdAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public int getVersion() {
		return version;
	}

	public Instant getEffectiveFrom() {
		return effectiveFrom;
	}

	public String getRuleSpec() {
		return ruleSpec;
	}
}
