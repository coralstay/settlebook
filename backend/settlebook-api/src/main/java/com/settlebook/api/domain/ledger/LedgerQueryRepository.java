package com.settlebook.api.domain.ledger;

import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.STORES;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Type-safe jOOQ read-side query repository for ledger summaries, cross-store aggregations,
 * and partition-aware keyset lookups.
 */
@Repository
public class LedgerQueryRepository {

	private final DSLContext dsl;

	public LedgerQueryRepository(DSLContext dsl) {
		this.dsl = dsl;
	}

	public List<StoreSummaryRow> findVisibleStoresWithoutExplicitTenantFilter() {
		return dsl.select(STORES.ID, STORES.TENANT_ID, STORES.STORE_CODE, STORES.NAME)
			.from(STORES)
			.orderBy(STORES.STORE_CODE.asc())
			.fetch(r -> new StoreSummaryRow(
				r.get(STORES.ID),
				r.get(STORES.TENANT_ID),
				r.get(STORES.STORE_CODE),
				r.get(STORES.NAME)
			));
	}

	public DailyAccountBalanceRow summarizeAccountBalance(LocalDate businessDate, String accountCode) {
		var debitSum = DSL.coalesce(
			DSL.sum(DSL.when(LEDGER_LINES.ENTRY_SIDE.eq("DEBIT"), LEDGER_LINES.AMOUNT_KRW).otherwise(0L)),
			BigDecimal.ZERO
		);
		var creditSum = DSL.coalesce(
			DSL.sum(DSL.when(LEDGER_LINES.ENTRY_SIDE.eq("CREDIT"), LEDGER_LINES.AMOUNT_KRW).otherwise(0L)),
			BigDecimal.ZERO
		);

		var record = dsl.select(debitSum, creditSum)
			.from(LEDGER_LINES)
			.join(LEDGER_ENTRIES)
			.on(LEDGER_LINES.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(LEDGER_LINES.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(LEDGER_LINES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(accountCode))
			.fetchSingle();

		return new DailyAccountBalanceRow(
			businessDate,
			accountCode,
			record.value1().longValueExact(),
			record.value2().longValueExact()
		);
	}

	public record StoreSummaryRow(UUID id, UUID tenantId, String storeCode, String name) {
	}

	public record DailyAccountBalanceRow(
		LocalDate businessDate,
		String accountCode,
		long totalDebitKrw,
		long totalCreditKrw
	) {
	}
}
