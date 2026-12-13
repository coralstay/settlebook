package com.settlebook.api.domain.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ledger_entries")
public class LedgerEntryEntity {

	@EmbeddedId
	private LedgerEntryId id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "store_id", nullable = false, updatable = false)
	private UUID storeId;

	@Column(name = "order_id", updatable = false)
	private UUID orderId;

	@Column(name = "rule_version", nullable = false, updatable = false)
	private int ruleVersion;

	@Column(name = "entry_type", nullable = false, length = 32, updatable = false)
	private String entryType;

	@Column(name = "reversed_entry_id", updatable = false)
	private UUID reversedEntryId;

	@Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
	private String idempotencyKey;

	@Column(name = "total_debit_krw", nullable = false, updatable = false)
	private long totalDebitKrw;

	@Column(name = "total_credit_krw", nullable = false, updatable = false)
	private long totalCreditKrw;

	@Column(name = "description", nullable = false, length = 500, updatable = false)
	private String description;

	@Column(name = "posted_at", nullable = false, updatable = false)
	private Instant postedAt;

	protected LedgerEntryEntity() {
	}

	public LedgerEntryEntity(
		LedgerEntryId id,
		UUID tenantId,
		UUID storeId,
		UUID orderId,
		int ruleVersion,
		String entryType,
		UUID reversedEntryId,
		String idempotencyKey,
		long totalDebitKrw,
		long totalCreditKrw,
		String description,
		Instant postedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.storeId = storeId;
		this.orderId = orderId;
		this.ruleVersion = ruleVersion;
		this.entryType = entryType;
		this.reversedEntryId = reversedEntryId;
		this.idempotencyKey = idempotencyKey;
		this.totalDebitKrw = totalDebitKrw;
		this.totalCreditKrw = totalCreditKrw;
		this.description = description;
		this.postedAt = postedAt;
	}

	public LedgerEntryId getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public long getTotalDebitKrw() {
		return totalDebitKrw;
	}

	public long getTotalCreditKrw() {
		return totalCreditKrw;
	}
}
