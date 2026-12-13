package com.settlebook.api.domain.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ledger_lines")
public class LedgerLineEntity {

	@EmbeddedId
	private LedgerLineId id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "ledger_entry_id", nullable = false, updatable = false)
	private UUID ledgerEntryId;

	@Column(name = "line_no", nullable = false, updatable = false)
	private short lineNo;

	@Column(name = "entry_side", nullable = false, length = 10, updatable = false)
	private String entrySide;

	@Column(name = "account_code", nullable = false, length = 32, updatable = false)
	private String accountCode;

	@Column(name = "account_name", nullable = false, length = 120, updatable = false)
	private String accountName;

	@Column(name = "amount_krw", nullable = false, updatable = false)
	private long amountKrw;

	@Column(name = "memo", length = 300, updatable = false)
	private String memo;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected LedgerLineEntity() {
	}

	public LedgerLineEntity(
		LedgerLineId id,
		UUID tenantId,
		UUID ledgerEntryId,
		short lineNo,
		String entrySide,
		String accountCode,
		String accountName,
		long amountKrw,
		String memo,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.ledgerEntryId = ledgerEntryId;
		this.lineNo = lineNo;
		this.entrySide = entrySide;
		this.accountCode = accountCode;
		this.accountName = accountName;
		this.amountKrw = amountKrw;
		this.memo = memo;
		this.createdAt = createdAt;
	}

	public LedgerLineId getId() {
		return id;
	}

	public UUID getLedgerEntryId() {
		return ledgerEntryId;
	}

	public String getEntrySide() {
		return entrySide;
	}

	public long getAmountKrw() {
		return amountKrw;
	}
}
