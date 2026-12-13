package com.settlebook.api.domain.settlement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "reconciliation_runs")
public class ReconciliationRunEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "status", nullable = false, length = 32, updatable = false)
	private String status;

	@Column(name = "platform_total_krw", nullable = false, updatable = false)
	private long platformTotalKrw;

	@Column(name = "ledger_total_krw", nullable = false, updatable = false)
	private long ledgerTotalKrw;

	@Column(name = "erp_voucher_total_krw", nullable = false, updatable = false)
	private long erpVoucherTotalKrw;

	@Column(name = "discrepancy_krw", nullable = false, updatable = false)
	private long discrepancyKrw;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "details", nullable = false, columnDefinition = "jsonb", updatable = false)
	private String details;

	@Column(name = "executed_at", nullable = false, updatable = false)
	private Instant executedAt;

	protected ReconciliationRunEntity() {
	}

	public UUID getId() {
		return id;
	}
}
