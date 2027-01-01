// ---
// title: settlebook-api/test/InfrastructureAndScaleCycle3IntegrationTest
// description: 'Cycle 3 PostgreSQL 스케일 복합 인덱스, settlebook_app 최소 권한, DEFAULT 파티션 오염 격리 및 UX 텔레메트리 서브쿼리 집계 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2027-01-01'
// ---
// [왜] V22 마이그레이션으로 추가된 스케일 복합 인덱스 4종, settlebook_app 최소 권한 속성,
//   DEFAULT 파티션 오염 시 후속 월 파티션 생성 비차단 및 경고 계수, 그리고 UxAnalyticsRepository
//   순수 SQL 서브쿼리 오염 세션 차단이 실제 PostgreSQL 18에서 의도대로 동작하는지 검증한다.
// [동작] Testcontainers PostgreSQL 18에서 pg_roles·pg_indexes 메타데이터를 확인하고,
//   2031-03-15 주문을 DEFAULT 파티션에 적재한 뒤 ensure_upcoming_monthly_partitions(2031-03-01, 2)가
//   오염 월(2031_03)만 건너뛰고 2031_04·2031_05 파티션을 정상 생성함과 countDefaultPartitionRows()>0을 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests com.settlebook.api.InfrastructureAndScaleCycle3IntegrationTest로 검증한다.
// [한계] Cloud SQL 전용 cloudsqlsuperuser 회수 분기는 로컬 PostgreSQL 18 도커에 해당 역할이 없어 경고 분기만 회피 확인한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.analytics.application.UxAnalyticsService;
import com.settlebook.api.analytics.infra.UxAnalyticsRepository;
import com.settlebook.api.analytics.infra.persistence.UxTelemetryEventEntity;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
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

/**
 * Cycle 3 PostgreSQL scale, role least-privilege, DEFAULT partition poisoning guard, and UX SQL anti-join tests.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class InfrastructureAndScaleCycle3IntegrationTest {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private MaintenanceRetentionWorker maintenanceRetentionWorker;

	@Autowired
	private UxAnalyticsService uxAnalyticsService;

	@Autowired
	private UxAnalyticsRepository uxAnalyticsRepository;

	@Autowired
	private TenantTransactionExecutor tenantTransactionExecutor;

	@Test
	void enforcesAppRoleLeastPrivilegeScaleIndexesAndDefaultPartitionPoisonResilience() {
		// 1. settlebook_app MUST remain non-superuser, non-bypassrls, nocreatedb, nocreaterole
		Map<String, Object> roleAttrs = jdbcTemplate.queryForMap(
			"SELECT rolsuper, rolbypassrls, rolcreatedb, rolcreaterole FROM pg_roles WHERE rolname = 'settlebook_app'"
		);
		assertThat(roleAttrs.get("rolsuper")).isEqualTo(false);
		assertThat(roleAttrs.get("rolbypassrls")).isEqualTo(false);
		assertThat(roleAttrs.get("rolcreatedb")).isEqualTo(false);
		assertThat(roleAttrs.get("rolcreaterole")).isEqualTo(false);

		// 1b. V24 decoupled role-level baseline timeouts MUST be persisted in pg_db_role_setting (BREAK-06)
		List<String> roleSettings = jdbcTemplate.queryForList(
			"""
			SELECT unnest(s.setconfig)
			  FROM pg_db_role_setting s
			  JOIN pg_roles r ON r.oid = s.setrole
			 WHERE r.rolname = 'settlebook_app'
			""",
			String.class
		);
		assertThat(roleSettings).contains(
			"statement_timeout=15000",
			"lock_timeout=5000",
			"idle_in_transaction_session_timeout=30000"
		);

		// 1c. Simulate Cloud SQL non-superuser CREATEROLE admin: NOSUPERUSER throws 42501, yet decoupled SET timeouts succeed
		String probeAdmin = "sb_probe_admin_" + UUID.randomUUID().toString().substring(0, 8);
		String probeApp = "sb_probe_app_" + UUID.randomUUID().toString().substring(0, 8);
		jdbcTemplate.execute("CREATE ROLE " + probeAdmin + " NOSUPERUSER CREATEROLE LOGIN");
		try {
			jdbcTemplate.execute(
				"""
				DO $probe$
				BEGIN
				    SET LOCAL ROLE %s;
				    CREATE ROLE %s LOGIN;
				    BEGIN
				        ALTER ROLE %s NOSUPERUSER;
				    EXCEPTION
				        WHEN insufficient_privilege THEN
				            NULL;
				    END;
				    ALTER ROLE %s SET statement_timeout = '15000';
				    ALTER ROLE %s SET lock_timeout = '5000';
				    ALTER ROLE %s SET idle_in_transaction_session_timeout = '30000';
				    RESET ROLE;
				END
				$probe$;
				""".formatted(probeAdmin, probeApp, probeApp, probeApp, probeApp, probeApp)
			);
			List<String> probeSettings = jdbcTemplate.queryForList(
				"""
				SELECT unnest(s.setconfig)
				  FROM pg_db_role_setting s
				  JOIN pg_roles r ON r.oid = s.setrole
				 WHERE r.rolname = ?
				""",
				String.class,
				probeApp
			);
			assertThat(probeSettings).contains(
				"statement_timeout=15000",
				"lock_timeout=5000",
				"idle_in_transaction_session_timeout=30000"
			);
		} finally {
			jdbcTemplate.execute("DROP ROLE IF EXISTS " + probeApp);
			jdbcTemplate.execute("DROP ROLE IF EXISTS " + probeAdmin);
		}

		// 2. All 4 Cycle 3 composite scale indexes MUST exist
		List<String> scaleIndexes = jdbcTemplate.queryForList(
			"""
			SELECT indexname FROM pg_indexes
			 WHERE schemaname = 'public'
			   AND indexname IN (
			     'idx_accounting_vouchers_tenant_date_status',
			     'idx_normalized_orders_tenant_date_status',
			     'idx_outbox_tenant_agg_status',
			     'idx_ux_telemetry_tenant_exp_created_session'
			   )
			""",
			String.class
		);
		assertThat(scaleIndexes).containsExactlyInAnyOrder(
			"idx_accounting_vouchers_tenant_date_status",
			"idx_normalized_orders_tenant_date_status",
			"idx_outbox_tenant_agg_status",
			"idx_ux_telemetry_tenant_exp_created_session"
		);

		// 3. Poison 2031-03 in *_default, then run ensureUpcomingMonthlyPartitions(2031-03-01):
		//    2031_03 must be skipped cleanly WITHOUT crashing, while 2031_04 and 2031_05 MUST still be created.
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String tenantCode = "C3_" + tenantId.toString().substring(0, 8).toUpperCase();
		String storeCode = "ST-C3-" + tenantId.toString().substring(0, 4).toUpperCase();
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "Cycle3 Co", "ACTIVE", now, now));
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Store C3", "111-22-33333", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(
			tenantId,
			Instant.parse("2026-01-01T00:00:00Z"),
			new SettlementRuleSpec(
				4,
				Map.of("BAEMIN_SIM", 680),
				false,
				new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
				new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
				SettlementRuleSpec.RoundingMode.HALF_UP,
				SettlementRuleSpec.VoucherGrouping.PER_ORDER,
				SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
			),
			"cycle3@settlebook.test"
		);

		String poisonedPayload = """
			{
			  "eventId":"evt-c3-2031-03",
			  "eventType":"ORDER_COMPLETED",
			  "storeCode":"%s",
			  "orderNo":"ORD-C3-2031-03",
			  "orderedAt":"2031-03-15T05:00:00Z",
			  "amounts":{
			    "foodAmount":22000,
			    "deliveryTip":0,
			    "baeminCoupon":0,
			    "brandCoupon":0,
			    "storeCoupon":0,
			    "sharedPromoCoupon":0,
			    "vatExemptAmount":0
			  }
			}
			""".formatted(storeCode);
		var ingested = ingestionService.ingest(tenantId, "BAEMIN_SIM", "sig-c3", poisonedPayload);
		assertThat(ingested.businessDate()).isEqualTo(LocalDate.of(2031, 3, 15));
		assertThat(maintenanceRetentionWorker.isAppRoleOverprivileged()).isFalse();
		assertThat(maintenanceRetentionWorker.countDefaultPartitionRows()).isGreaterThan(0L);
		// Verify count_default_partition_rows() also sees rows when called under non-superuser settlebook_app
		// with an unrelated tenant context (simulating Cloud SQL FORCE RLS boundary).
		Long rowsUnderUnrelatedTenant = tenantTransactionExecutor.executeAsTenantReadOnly(
			UUID.randomUUID(),
			() -> jdbcTemplate.queryForObject("SELECT count_default_partition_rows()", Long.class)
		);
		assertThat(rowsUnderUnrelatedTenant).isGreaterThan(0L);

		// Verify transaction-local lock_timeout & statement_timeout apply cleanly without PgJDBC StartupMessage options
		String effectiveWriteLockTimeout = tenantTransactionExecutor.executeAsTenant(
			tenantId,
			() -> jdbcTemplate.queryForObject("SHOW lock_timeout", String.class)
		);
		assertThat(effectiveWriteLockTimeout).isEqualTo("5s");

		List<String> created = maintenanceRetentionWorker.ensureUpcomingMonthlyPartitions(LocalDate.of(2031, 3, 1));
		assertThat(created).doesNotContain("ledger_entries_2031_03");
		assertThat(created).contains("ledger_entries_2031_04", "ledger_entries_2031_05");

		// 4. UxAnalyticsRepository SQL subquery excludes contaminated cross-variant sessions cleanly
		String experimentKey = UxAnalyticsService.DEFAULT_EXPERIMENT_KEY;
		tenantTransactionExecutor.runAsTenant(tenantId, () -> uxAnalyticsRepository.saveAll(List.of(
			new UxTelemetryEventEntity(
				UUID.randomUUID(), tenantId, null, "sess-clean-1", "cohort-1", "/",
				"PAGE_VIEW", null, null, null, null, null, null,
				experimentKey, "control", "DESKTOP", null, now
			),
			new UxTelemetryEventEntity(
				UUID.randomUUID(), tenantId, null, "sess-clean-1", "cohort-1", "/",
				"EXPERIMENT_EXPOSURE", null, null, null, null, null, null,
				experimentKey, "control", "DESKTOP", "ASSIGNED", now
			),
			new UxTelemetryEventEntity(
				UUID.randomUUID(), tenantId, null, "sess-dirty-1", "cohort-2", "/",
				"EXPERIMENT_EXPOSURE", null, null, null, null, null, null,
				experimentKey, "control", "DESKTOP", "ASSIGNED", now
			),
			new UxTelemetryEventEntity(
				UUID.randomUUID(), tenantId, null, "sess-dirty-1", "cohort-2", "/",
				"EXPERIMENT_EXPOSURE", null, null, null, null, null, null,
				experimentKey, "treatment", "DESKTOP", "ASSIGNED", now
			)
		)));
		var report = uxAnalyticsService.generateAbReport(tenantId, experimentKey, 7);
		assertThat(report.totalSessions()).isEqualTo(1L);
		assertThat(report.variants())
			.filteredOn(variantMetrics -> variantMetrics.uniqueSessions() > 0L)
			.extracting(variantMetrics -> variantMetrics.variant())
			.containsExactly("control");
	}
}
