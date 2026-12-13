package com.settlebook.api.reconciliation;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.RECONCILIATION_RUNS;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Performs 3-way financial reconciliation per tenant and business date:
 * 1) Delivery platform normalized order net totals
 * 2) Double-entry ledger net totals (ORIGINAL - REVERSAL)
 * 3) Accounting ERP SENT voucher totals
 */
@Service
public class ReconciliationService {

	private final DSLContext dsl;
	private final TenantTransactionExecutor tenantTx;
	private final ObjectMapper objectMapper;
	private final MeterRegistry meterRegistry;
	private final Clock clock;

	public ReconciliationService(
		DSLContext dsl,
		TenantTransactionExecutor tenantTx,
		ObjectMapper objectMapper,
		MeterRegistry meterRegistry
	) {
		this.dsl = dsl;
		this.tenantTx = tenantTx;
		this.objectMapper = objectMapper;
		this.meterRegistry = meterRegistry;
		this.clock = Clock.systemUTC();
	}

	public ReconciliationRunView runReconciliation(UUID tenantId, LocalDate businessDate) {
		if (businessDate == null) {
			throw new IllegalArgumentException("businessDate must not be null");
		}
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		ReconciliationRunView result = tenantTx.executeAsTenant(tenantId, () -> {
			long platformNetTotal = dsl.select(DSL.coalesce(DSL.sum(NORMALIZED_ORDERS.NET_PAYMENT_KRW), BigDecimal.ZERO))
				.from(NORMALIZED_ORDERS)
				.where(NORMALIZED_ORDERS.BUSINESS_DATE.eq(businessDate))
				.and(NORMALIZED_ORDERS.ORDER_STATUS.ne("CANCELLED"))
				.fetchSingle()
				.value1()
				.longValueExact();

			long ledgerOriginal = sumLedgerEntries(businessDate, "ORIGINAL");
			long ledgerReversal = sumLedgerEntries(businessDate, "REVERSAL");
			long ledgerAdjustment = sumLedgerEntries(businessDate, "ADJUSTMENT");
			long ledgerNetTotal = ledgerOriginal + ledgerAdjustment - ledgerReversal;

			long erpSentOriginal = sumErpVouchersByStatusAndType(businessDate, "SENT", "ORIGINAL");
			long erpSentAdjustment = sumErpVouchersByStatusAndType(businessDate, "SENT", "ADJUSTMENT");
			long erpSentReversal = sumErpVouchersByStatusAndType(businessDate, "SENT", "REVERSAL");
			long erpVoucherNetTotal = erpSentOriginal + erpSentAdjustment - erpSentReversal;

			int pendingVouchers = countVouchersByStatus(businessDate, "PENDING");
			int failedVouchers = countVouchersByStatus(businessDate, "FAILED");
			int deadLetterVouchers = countVouchersByStatus(businessDate, "DEAD_LETTER");

			long discrepancy = ledgerNetTotal - erpVoucherNetTotal;
			boolean matched = discrepancy == 0L && pendingVouchers == 0 && failedVouchers == 0 && deadLetterVouchers == 0;
			String status = matched ? "MATCHED" : "MISMATCHED";

			Map<String, Object> details = new LinkedHashMap<>();
			details.put("ledgerOriginalKrw", ledgerOriginal);
			details.put("ledgerReversalKrw", ledgerReversal);
			details.put("erpSentOriginalKrw", erpSentOriginal);
			details.put("erpSentReversalKrw", erpSentReversal);
			details.put("pendingVoucherCount", pendingVouchers);
			details.put("failedVoucherCount", failedVouchers);
			details.put("deadLetterVoucherCount", deadLetterVouchers);
			String detailsJson = objectMapper.writeValueAsString(details);

			UUID runId = UUID.randomUUID();
			dsl.insertInto(RECONCILIATION_RUNS)
				.set(RECONCILIATION_RUNS.ID, runId)
				.set(RECONCILIATION_RUNS.TENANT_ID, tenantId)
				.set(RECONCILIATION_RUNS.BUSINESS_DATE, businessDate)
				.set(RECONCILIATION_RUNS.STATUS, status)
				.set(RECONCILIATION_RUNS.PLATFORM_TOTAL_KRW, platformNetTotal)
				.set(RECONCILIATION_RUNS.LEDGER_TOTAL_KRW, ledgerNetTotal)
				.set(RECONCILIATION_RUNS.ERP_VOUCHER_TOTAL_KRW, erpVoucherNetTotal)
				.set(RECONCILIATION_RUNS.DISCREPANCY_KRW, discrepancy)
				.set(RECONCILIATION_RUNS.DETAILS, JSONB.jsonb(detailsJson))
				.set(RECONCILIATION_RUNS.EXECUTED_AT, now)
				.execute();

			return new ReconciliationRunView(
				runId,
				businessDate,
				status,
				platformNetTotal,
				ledgerNetTotal,
				erpVoucherNetTotal,
				discrepancy,
				details,
				now
			);
		});

		meterRegistry.counter("settlebook.reconciliations.total", "status", result.status()).increment();
		return result;
	}

	public List<ReconciliationRunView> listRuns(UUID tenantId, LocalDate from, LocalDate to) {
		return tenantTx.executeAsTenant(tenantId, () -> {
			var query = dsl.selectFrom(RECONCILIATION_RUNS).where(DSL.trueCondition());
			if (from != null) {
				query = query.and(RECONCILIATION_RUNS.BUSINESS_DATE.ge(from));
			}
			if (to != null) {
				query = query.and(RECONCILIATION_RUNS.BUSINESS_DATE.le(to));
			}
			return query.orderBy(RECONCILIATION_RUNS.BUSINESS_DATE.desc(), RECONCILIATION_RUNS.EXECUTED_AT.desc())
				.limit(100)
				.fetch(rec -> {
					@SuppressWarnings("unchecked")
					Map<String, Object> parsedDetails = objectMapper.readValue(rec.getDetails().data(), Map.class);
					return new ReconciliationRunView(
						rec.getId(),
						rec.getBusinessDate(),
						rec.getStatus(),
						rec.getPlatformTotalKrw(),
						rec.getLedgerTotalKrw(),
						rec.getErpVoucherTotalKrw(),
						rec.getDiscrepancyKrw(),
						parsedDetails,
						rec.getExecutedAt()
					);
				});
		});
	}

	private long sumLedgerEntries(LocalDate businessDate, String entryType) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(entryType))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	private long sumErpVouchersByStatusAndType(LocalDate businessDate, String status, String entryType) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(status))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(entryType))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	private int countVouchersByStatus(LocalDate businessDate, String status) {
		return dsl.selectCount()
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate))
			.and(ACCOUNTING_VOUCHERS.STATUS.eq(status))
			.fetchSingle(0, Integer.class);
	}

	public record ReconciliationRunView(
		UUID id,
		LocalDate businessDate,
		String status,
		long platformTotalKrw,
		long ledgerTotalKrw,
		long erpVoucherTotalKrw,
		long discrepancyKrw,
		Map<String, Object> details,
		OffsetDateTime executedAt
	) {
	}
}
