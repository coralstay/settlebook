// ---
// title: settlebook-api/reconciliation/infra/LedgerQueryRepository
// description: '행 수준 보안 격리와 파티션 프루닝을 활용하는 jOOQ 읽기 전용 원장·매장 조회 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] domain 패키지가 jOOQ 인프라에 의존하지 않도록 읽기 전용 집계 어댑터를 reconciliation 경계로 분리해
//   도메인 계층 순수성과 파티션 프루닝 기반 원장 조회를 동시에 보장한다.
// [동작] jOOQ DSLContext로 생성된 STORES·LEDGER_ENTRIES·LEDGER_LINES 테이블을 조회하며,
//   EntrySide 열거형 기반 차대변 합계를 BigDecimal -> longValueExact()로 집계한다.
// [확인] M1FoundationIntegrationTest 및 ArchitectureBoundaryTest(domain 패키지 jOOQ 금지)로 검증한다.
// [한계] 호출자가 TenantTransactionExecutor로 트랜잭션 로컬 테넌트 변수를 설정하지 않으면 fail-closed로 0행을 반환한다.

package com.settlebook.api.reconciliation.infra;

import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.STORES;

import com.settlebook.api.kernel.EntrySide;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Type-safe jOOQ read-side query repository for ledger summaries and RLS isolation verification.
 */
@Repository
@RequiredArgsConstructor
public class LedgerQueryRepository {

	private final DSLContext dsl;

	public List<StoreSummaryRow> findVisibleStoresWithoutExplicitTenantFilter() {
		return dsl.select(STORES.ID, STORES.TENANT_ID, STORES.STORE_CODE, STORES.NAME)
			.from(STORES)
			.orderBy(STORES.STORE_CODE.asc())
			.fetch(storeRecord -> new StoreSummaryRow(
				storeRecord.get(STORES.ID),
				storeRecord.get(STORES.TENANT_ID),
				storeRecord.get(STORES.STORE_CODE),
				storeRecord.get(STORES.NAME)
			));
	}

	public DailyAccountBalanceRow summarizeAccountBalance(LocalDate businessDate, String accountCode) {
		var debitSum = DSL.coalesce(
			DSL.sum(DSL.when(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()), LEDGER_LINES.AMOUNT_KRW).otherwise(0L)),
			BigDecimal.ZERO
		);
		var creditSum = DSL.coalesce(
			DSL.sum(DSL.when(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.CREDIT.name()), LEDGER_LINES.AMOUNT_KRW).otherwise(0L)),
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
