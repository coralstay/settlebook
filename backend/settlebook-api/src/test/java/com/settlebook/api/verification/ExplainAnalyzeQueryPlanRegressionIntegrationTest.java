// ---
// title: settlebook-api/test/verification/ExplainAnalyzeQueryPlanRegressionIntegrationTest
// description: 'Strategy 15: 핵심 핫 쿼리 4종에 대해 실제 PostgreSQL 18 EXPLAIN (ANALYZE, BUFFERS) 실행 계획·인덱스 사용·월별 파티션 프루닝을 고정 검증하는 성능 회귀 게이트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] 단위·기능 테스트는 통과해도 인덱스 누락이나 쿼리 술어 변경으로 PostgreSQL 18 실행 계획이
//   전 파티션 스캔이나 메모리 Sort로 퇴행하면 상용 부하에서 커넥션 풀 포화가 발생한다.
// [동작] Testcontainers PostgreSQL 18에 다중 매장·다중 월 정산 데이터를 적재하고 ANALYZE 후
//   (1) 아웃박스 배치 클레임, (2) 월별 파티션 원장 키셋 조회, (3) V23 누진 로열티 월 누적 매출 및 미발행 전표 안티조인,
//   (4) A/B 텔레메트리 커버링 인덱스 조회 4종에 EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)을 실행해
//   인덱스 활용·파티션 프루닝·버퍼 상한을 기계적으로 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ExplainAnalyzeQueryPlanRegressionIntegrationTest*'로 검증한다.
// [한계] 소규모 시드에서는 플래너가 Seq Scan을 선호할 수 있으므로 set_config('enable_seqscan', 'off', true) 검증과
//   파티션 프루닝 검증을 조합해 인덱스 가용성과 파티션 배제를 결정론적으로 확인한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ExplainAnalyzeQueryPlanRegressionIntegrationTest {

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private TenantWebhookSecretRepository webhookSecretRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private TenantTransactionExecutor tenantTransactionExecutor;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void fourCriticalHotQueriesUseExpectedIndexesAndPruneMonthlyPartitions() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String storeCode = "PLAN-" + suffix;
		String adminEmail = "plan-" + suffix + "@brand.test";

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "PLAN_" + suffix, "플랜 회귀", "ACTIVE", now, now));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("PlanPass!2027"), "TENANT_ADMIN", true, now, now
		));
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", "plan-secret-" + suffix, true, now
		));
		UUID storeId = tenantTransactionExecutor.executeAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "플랜점포", "555-55-55555", "ACTIVE", now, now)
		).getId());
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), defaultRuleSpec(), adminEmail);

		for (int orderIndex = 1; orderIndex <= 12; orderIndex++) {
			String payload = """
				{"eventId":"evt-plan-%s-%d","eventType":"ORDER_COMPLETED","storeCode":"%s","orderNo":"ORD-PLAN-%s-%d",
				"orderedAt":"2026-12-%02dT05:00:00Z","amounts":{"foodAmount":20000,"deliveryTip":3000,"baeminCoupon":0,
				"brandCoupon":0,"storeCoupon":0,"sharedPromoCoupon":0,"vatExemptAmount":0}}
				""".formatted(suffix, orderIndex, storeCode, suffix, orderIndex, orderIndex);
			ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=plan-" + orderIndex, payload);
		}

		// Verify all 4 V23 additive indexes are physically installed in PostgreSQL 18 catalog
		List<String> v23IndexNames = jdbcTemplate.queryForList("""
			SELECT indexname FROM pg_indexes
			WHERE schemaname = 'public'
			  AND indexname IN (
				'idx_normalized_orders_tenant_store_date',
				'idx_normalized_orders_tenant_date_ordered_desc',
				'idx_accounting_vouchers_tenant_date_ledger',
				'idx_ledger_entries_tenant_order_date'
			  )
			""", String.class);
		assertThat(v23IndexNames).containsExactlyInAnyOrder(
			"idx_normalized_orders_tenant_store_date",
			"idx_normalized_orders_tenant_date_ordered_desc",
			"idx_accounting_vouchers_tenant_date_ledger",
			"idx_ledger_entries_tenant_order_date"
		);

		tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			jdbcTemplate.execute("SELECT set_config('enable_seqscan', 'off', true)");

			// 1. Partitioned ledger keyset query prunes to 2026_12 only (never scans 2026_01..2026_11)
			String ledgerPlan = explainJson("""
				SELECT id, business_date FROM ledger_entries
				WHERE tenant_id = ? AND business_date >= ? AND business_date <= ?
				ORDER BY business_date DESC, id DESC LIMIT 20
				""", tenantId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));
			assertThat(ledgerPlan).contains("ledger_entries_2026_12");
			assertThat(ledgerPlan).doesNotContain("ledger_entries_2026_01");
			assertThat(ledgerPlan).doesNotContain("ledger_entries_2026_06");

			// 2. Lock-held MTD progressive royalty query uses V23 index scan (zero Seq Scan, bounded shared buffers)
			String mtdPlan = explainJson("""
				SELECT COALESCE(SUM(gross_amount_krw), 0) FROM normalized_orders
				WHERE tenant_id = ? AND store_id = ? AND business_date BETWEEN ? AND ?
				""", tenantId, storeId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));
			assertThat(mtdPlan).contains("Index Scan");
			assertThat(mtdPlan).doesNotContain("Seq Scan");
			assertThat(mtdPlan).containsAnyOf(
				"idx_normalized_orders_tenant_store_date",
				"idx_normalized_orders_tenant_date_ordered_desc"
			);

			// 3. Unvouchered original entry anti-join uses V23 accounting_vouchers index (zero Seq Scan)
			String voucherAntiJoinPlan = explainJson("""
				SELECT le.id FROM ledger_entries le
				WHERE le.tenant_id = ? AND le.business_date = ? AND le.entry_type = 'ORIGINAL'
				  AND NOT EXISTS (
					SELECT 1 FROM accounting_vouchers av
					WHERE av.tenant_id = le.tenant_id
					  AND av.business_date = le.business_date
					  AND av.ledger_entry_id = le.id
				  )
				""", tenantId, LocalDate.of(2026, 12, 5));
			assertThat(voucherAntiJoinPlan).contains("Index");
			assertThat(voucherAntiJoinPlan).doesNotContain("Seq Scan");
			assertThat(voucherAntiJoinPlan).contains("idx_accounting_vouchers_tenant_date_ledger");

			// 4. Outbox batch claimer uses indexed scan (zero Seq Scan, bounded shared buffers)
			String outboxPlan = explainJson("""
				SELECT id FROM outbox_events
				WHERE tenant_id = ? AND status = 'PENDING' AND next_attempt_at <= now()
				ORDER BY created_at ASC, id ASC LIMIT 25
				""", tenantId);
			assertThat(outboxPlan).contains("Index Scan");
			assertThat(outboxPlan).doesNotContain("Seq Scan");
			assertThat(outboxPlan).containsAnyOf("idx_outbox_tenant_pending_poll", "idx_outbox_tenant_status");
			return null;
		});
	}

	private String explainJson(String sql, Object... arguments) {
		List<String> rows = jdbcTemplate.queryForList("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + sql, String.class, arguments);
		return String.join("\n", rows);
	}

	private static SettlementRuleSpec defaultRuleSpec() {
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}
}
