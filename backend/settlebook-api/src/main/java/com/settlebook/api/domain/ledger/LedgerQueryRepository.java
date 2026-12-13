// ---
// title: settlebook-api/domain/ledger/LedgerQueryRepository
// description: '행 수준 보안 격리와 파티션 프루닝을 활용하는 jOOQ 읽기 전용 원장·매장 조회 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 다중 테넌트 격리가 애플리케이션 WHERE 절 누락 없이 PostgreSQL 행 수준 보안으로 강제되는지
//   검증하고, 월별 파티션 키(business_date)를 조건에 포함해 계정과목별 일일 차대변 합계를 타입 안전하게
//   집계할 읽기 전용 저장소가 필요하다.
// [동작] jOOQ DSLContext로 생성된 STORES·LEDGER_ENTRIES·LEDGER_LINES 테이블을 조회한다.
//   findVisibleStoresWithoutExplicitTenantFilter()는 의도적으로 tenant_id 조건 없이 STORES를 조회해
//   세션 변수 기반 행 수준 보안 결과를 StoreSummaryRow 목록으로 반환한다. summarizeAccountBalance()는
//   (ledger_entry_id, business_date)로 조인하고 business_date·account_code로 필터링해 차변·대변 합계를
//   BigDecimal에서 longValueExact()로 변환한 DailyAccountBalanceRow를 반환한다.
// [확인] M1FoundationIntegrationTest에서 테넌트 문맥 미설정 시 0건 반환(실패 시 차단), 테넌트 A·B 상호
//   격리, 커넥션 풀 재사용 시 누수 없음, 12월 파티션 계정 합계(1080 계정 35,000원)가 검증되었으며
//   ArchitectureBoundaryTest를 통과함.
// [한계] 호출자가 TenantTransactionExecutor로 트랜잭션 로컬 테넌트 변수를 설정하지 않으면 실패 시 차단
//   정책으로 빈 결과나 0원을 반환한다. 또한 단일 영업일·계정 합계가 long 최대치를 초과하면
//   longValueExact()가 ArithmeticException을 발생시키며, 현재 프로덕션 컨트롤러보다 기반 검증 경로에
//   초점이 맞춰져 있다.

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
