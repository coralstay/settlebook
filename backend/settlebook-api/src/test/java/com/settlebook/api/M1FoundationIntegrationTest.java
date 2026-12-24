// ---
// title: settlebook-api/test/M1FoundationIntegrationTest
// description: 'PostgreSQL 17 RLS 격리·월별 파티션 프루닝·지연 복식부기 균형 트리거 M1 기반 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 실제 PostgreSQL 17에서 Flyway 마이그레이션·Hibernate 스키마 검증·jOOQ 조회가 동작하며,
//   행 수준 보안(Row-Level Security)의 기본 차단·커넥션 풀 누수 방지·월별 범위 파티션 프루닝·지연 차대변 균형 트리거를 검증한다.
// [동작] 준비: Testcontainers PostgreSQL 17 위에 두 테넌트·매장·원장 테스트 픽스처 생성 →
//   실행: 테넌트 미설정/테넌트별 조회, 타 테넌트 INSERT, 11·12월 원장 저장 및 EXPLAIN 조회, 1,000원 불균형 전표 커밋 시도 →
//   단언: 미설정 0행·교차 INSERT 예외·풀 재사용 무누수·월별 자식 파티션 배치 및 프루닝·불균형 전표 전체 롤백 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 다중 스레드 동시 커넥션 풀 경합에서의 RLS 격리나 미래 연도 파티션 미생성 시 삽입 실패 시나리오는 덮지 않는다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerEntryId;
import com.settlebook.api.domain.ledger.LedgerEntryRepository;
import com.settlebook.api.domain.ledger.LedgerLineEntity;
import com.settlebook.api.domain.ledger.LedgerLineId;
import com.settlebook.api.domain.ledger.LedgerLineRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.reconciliation.infra.LedgerQueryRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M1 Foundation Integration Tests on real PostgreSQL 17 via Testcontainers:
 * 1. Flyway migrations + Hibernate ddl-auto=validate + jOOQ generated classes + Java 25 virtual threads
 * 2. PostgreSQL Row-Level Security (RLS) fail-closed isolation & zero HikariCP leakage
 * 3. Monthly RANGE partition routing & EXPLAIN partition pruning
 * 4. Deferred double-entry bookkeeping balance trigger (SUM(debit) == SUM(credit))
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class M1FoundationIntegrationTest {

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private LedgerEntryRepository ledgerEntryRepository;

	@Autowired
	private LedgerLineRepository ledgerLineRepository;

	@Autowired
	private LedgerQueryRepository ledgerQueryRepository;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void rowLevelSecurityEnforcesTenantIsolationAndFailClosedBehavior() {
		Instant now = Instant.now();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String suffix = tenantA.toString().substring(0, 8);

		tenantRepository.saveAndFlush(new TenantEntity(tenantA, "BRAND_A_" + suffix, "Brand A HQ", "ACTIVE", now, now));
		tenantRepository.saveAndFlush(new TenantEntity(tenantB, "BRAND_B_" + suffix, "Brand B HQ", "ACTIVE", now, now));

		UUID storeAId = UUID.randomUUID();
		UUID storeBId = UUID.randomUUID();

		tenantTx.runAsTenant(tenantA, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeAId, tenantA, "A-001", "Gangnam Store A", "111-11-11111", "ACTIVE", now, now)
		));
		tenantTx.runAsTenant(tenantB, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeBId, tenantB, "B-001", "Hongdae Store B", "222-22-22222", "ACTIVE", now, now)
		));

		// 1. Fail-closed: without app.current_tenant_id, non-superuser role settlebook_app sees 0 rows
		List<LedgerQueryRepository.StoreSummaryRow> withoutContext =
			tenantTx.executeWithoutTenantContext(ledgerQueryRepository::findVisibleStoresWithoutExplicitTenantFilter);
		assertThat(withoutContext).isEmpty();

		// 2. Tenant A query WITHOUT WHERE tenant_id = ? returns ONLY Tenant A stores
		List<LedgerQueryRepository.StoreSummaryRow> visibleToA =
			tenantTx.executeAsTenant(tenantA, ledgerQueryRepository::findVisibleStoresWithoutExplicitTenantFilter);
		assertThat(visibleToA)
			.extracting(LedgerQueryRepository.StoreSummaryRow::id)
			.containsExactly(storeAId);

		// 3. Tenant B query WITHOUT WHERE tenant_id = ? returns ONLY Tenant B stores
		List<LedgerQueryRepository.StoreSummaryRow> visibleToB =
			tenantTx.executeAsTenant(tenantB, ledgerQueryRepository::findVisibleStoresWithoutExplicitTenantFilter);
		assertThat(visibleToB)
			.extracting(LedgerQueryRepository.StoreSummaryRow::id)
			.containsExactly(storeBId);

		// 4. Cross-tenant INSERT under Tenant A context is rejected by PostgreSQL RLS WITH CHECK policy
		assertThatThrownBy(() -> tenantTx.runAsTenant(tenantA, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantB, "B-HACK", "Unauthorized", "333-33-33333", "ACTIVE", now, now)
		))).isInstanceOf(DataAccessException.class);

		// 5. After commit/rollback, pooled connection has no leaked app.current_tenant_id
		List<LedgerQueryRepository.StoreSummaryRow> afterPoolReuse =
			tenantTx.executeWithoutTenantContext(ledgerQueryRepository::findVisibleStoresWithoutExplicitTenantFilter);
		assertThat(afterPoolReuse).isEmpty();
	}

	@Test
	void monthlyRangePartitionRoutesDataAndPrunesPartitionsInExplain() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		UUID storeId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "PART_" + suffix, "Partition Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, "P-001", "Seocho Store", "444-44-44444", "ACTIVE", now, now)
		));

		LocalDate novDate = LocalDate.of(2026, 11, 15);
		LocalDate decDate = LocalDate.of(2026, 12, 13);

		UUID novEntryId = UUID.randomUUID();
		UUID decEntryId = UUID.randomUUID();

		postBalancedSampleEntry(tenantId, storeId, novEntryId, novDate, "idem-nov-" + suffix, 20_000L, now);
		postBalancedSampleEntry(tenantId, storeId, decEntryId, decDate, "idem-dec-" + suffix, 35_000L, now);

		// Verify physical placement in monthly child partitions
		Integer novPartitionCount = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM ledger_entries_2026_11 WHERE id = ?",
			Integer.class,
			novEntryId
		);
		Integer decPartitionCount = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM ledger_entries_2026_12 WHERE id = ?",
			Integer.class,
			decEntryId
		);
		assertThat(novPartitionCount).isEqualTo(1);
		assertThat(decPartitionCount).isEqualTo(1);

		// Verify jOOQ aggregation on December partition under RLS
		LedgerQueryRepository.DailyAccountBalanceRow decReceivable =
			tenantTx.executeAsTenant(tenantId, () -> ledgerQueryRepository.summarizeAccountBalance(decDate, "1080"));
		assertThat(decReceivable.totalDebitKrw()).isEqualTo(35_000L);
		assertThat(decReceivable.totalCreditKrw()).isEqualTo(0L);

		// Verify EXPLAIN prunes non-matching partitions when filtering by business_date
		List<String> planLines = tenantTx.executeAsTenant(tenantId, () -> jdbcTemplate.queryForList(
			"EXPLAIN (FORMAT TEXT) SELECT * FROM ledger_entries WHERE tenant_id = ?::uuid AND business_date = DATE '2026-12-13'",
			String.class,
			tenantId.toString()
		));
		String plan = String.join("\n", planLines);
		assertThat(plan).contains("ledger_entries_2026_12");
		assertThat(plan).doesNotContain("ledger_entries_2026_11");
	}

	@Test
	void doubleEntryDeferredTriggerRejectsImbalancedLedgerAtCommit() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		UUID storeId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "DBL_" + suffix, "Double Entry Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, "D-001", "Jamsil Store", "555-55-55555", "ACTIVE", now, now)
		));

		LocalDate bizDate = LocalDate.of(2026, 12, 13);
		UUID imbalancedEntryId = UUID.randomUUID();

		// Header declares 30,000 == 30,000, but lines sum to DEBIT 30,000 vs CREDIT 29,000 -> must fail on COMMIT
		assertThatThrownBy(() -> tenantTx.runAsTenant(tenantId, () -> {
			ledgerEntryRepository.saveAndFlush(new LedgerEntryEntity(
				new LedgerEntryId(imbalancedEntryId, bizDate),
				tenantId,
				storeId,
				null,
				1,
				"ORIGINAL",
				null,
				"idem-imbalanced-" + suffix,
				30_000L,
				30_000L,
				"Intentionally imbalanced test entry",
				now
			));
			ledgerLineRepository.saveAndFlush(new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), bizDate),
				tenantId,
				imbalancedEntryId,
				(short) 1,
				"DEBIT",
				"1080",
				"Delivery Platform Receivable",
				30_000L,
				"Debit 30,000",
				now
			));
			ledgerLineRepository.saveAndFlush(new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), bizDate),
				tenantId,
				imbalancedEntryId,
				(short) 2,
				"CREDIT",
				"4010",
				"Delivery Sales Revenue",
				29_000L,
				"Credit 29,000 (1,000 KRW imbalance)",
				now
			));
		})).isInstanceOf(Exception.class);

		// Confirm full transaction rollback left 0 orphaned rows
		Integer persisted = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM ledger_entries WHERE id = ?",
			Integer.class,
			imbalancedEntryId
		);
		assertThat(persisted).isEqualTo(0);
	}

	private void postBalancedSampleEntry(
		UUID tenantId,
		UUID storeId,
		UUID entryId,
		LocalDate businessDate,
		String idempotencyKey,
		long totalAmountKrw,
		Instant now
	) {
		long supplyAmount = Math.round(totalAmountKrw / 1.1);
		long vatAmount = totalAmountKrw - supplyAmount;

		tenantTx.runAsTenant(tenantId, () -> {
			ledgerEntryRepository.saveAndFlush(new LedgerEntryEntity(
				new LedgerEntryId(entryId, businessDate),
				tenantId,
				storeId,
				null,
				1,
				"ORIGINAL",
				null,
				idempotencyKey,
				totalAmountKrw,
				totalAmountKrw,
				"Balanced delivery order settlement entry",
				now
			));
			ledgerLineRepository.saveAndFlush(new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), businessDate),
				tenantId,
				entryId,
				(short) 1,
				"DEBIT",
				"1080",
				"Delivery Platform Receivable",
				totalAmountKrw,
				"Receivable from delivery app",
				now
			));
			ledgerLineRepository.saveAndFlush(new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), businessDate),
				tenantId,
				entryId,
				(short) 2,
				"CREDIT",
				"4010",
				"Delivery Sales Revenue",
				supplyAmount,
				"Taxable supply value",
				now
			));
			ledgerLineRepository.saveAndFlush(new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), businessDate),
				tenantId,
				entryId,
				(short) 3,
				"CREDIT",
				"2550",
				"VAT Payable",
				vatAmount,
				"Value-added tax payable",
				now
			));
		});
	}
}
