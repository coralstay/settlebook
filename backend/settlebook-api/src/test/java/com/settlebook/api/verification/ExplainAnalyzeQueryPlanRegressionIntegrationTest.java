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
// [동작] Testcontainers PostgreSQL 18에 다중 테넌트·다중 매장·다중 월 정산 데이터(주문·취소·부분 환불·원장·전표·아웃박스)
//   약 400+행을 적재하고 ANALYZE로 통계를 갱신한 뒤, enable_seqscan 변경 없이 기본 플래너 설정으로
//   (1) 월별 파티션 원장 키셋 프루닝, (2) DeliveryEventIngestionRepository 실제 월 누적 매출·취소 안티조인·부분 환불 차감 쿼리,
//   (3) V23 미발행 원장 안티조인, (4) 아웃박스 배치 클레임 4종에 EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)을 실행해
//   인덱스 활용·파티션 프루닝을 기계적으로 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ExplainAnalyzeQueryPlanRegressionIntegrationTest*'로 검증한다.
// [한계] 상용 수백만 행 규모와 절대 실행 시간(ms)은 다르므로 실행 시간 임계치 대신 기본 플래너의 인덱스 선택·파티션 배제를 검증한다.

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
import com.settlebook.api.ingestion.infra.DeliveryEventIngestionRepository;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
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
	private DeliveryEventIngestionRepository ingestionRepository;

	@Autowired
	private OrderService orderService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void fourCriticalHotQueriesUseExpectedIndexesUnderDefaultPlannerAndPruneMonthlyPartitions() {
		Instant now = Instant.now();
		UUID targetTenantId = UUID.randomUUID();
		String suffix = targetTenantId.toString().substring(0, 8);
		String storeCode = "PLAN-" + suffix;
		String adminEmail = "plan-" + suffix + "@brand.test";

		tenantRepository.saveAndFlush(new TenantEntity(targetTenantId, "PLAN_" + suffix, "플랜 회귀", "ACTIVE", now, now));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), targetTenantId, adminEmail, passwordEncoder.encode("PlanPass!2027"), "TENANT_ADMIN", true, now, now
		));
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), targetTenantId, "BAEMIN_SIM", "plan-secret-" + suffix, true, now
		));
		UUID targetStoreId = tenantTransactionExecutor.executeAsTenant(targetTenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), targetTenantId, storeCode, "플랜점포", "555-55-55555", "ACTIVE", now, now)
		).getId());
		tenantRuleService.createNewVersion(targetTenantId, Instant.parse("2026-01-01T00:00:00Z"), defaultRuleSpec(), adminEmail);

		// Seed 12 real orders for target store in 2026-12, including 2 full cancellations and 2 partial refunds
		for (int orderIndex = 1; orderIndex <= 12; orderIndex++) {
			String orderPayload = """
				{"eventId":"evt-plan-%s-%d","eventType":"ORDER_COMPLETED","storeCode":"%s","orderNo":"ORD-PLAN-%s-%d",
				"orderedAt":"2026-12-%02dT05:00:00Z","amounts":{"foodAmount":20000,"deliveryTip":3000,"baeminCoupon":0,
				"brandCoupon":0,"storeCoupon":0,"sharedPromoCoupon":0,"vatExemptAmount":0}}
				""".formatted(suffix, orderIndex, storeCode, suffix, orderIndex, orderIndex);
			ingestionService.ingest(targetTenantId, "BAEMIN_SIM", "v1=plan-" + orderIndex, orderPayload);
		}
		for (int cancelIndex = 1; cancelIndex <= 2; cancelIndex++) {
			String cancelPayload = """
				{"eventId":"evt-plan-cancel-%s-%d","eventType":"ORDER_CANCELLED","storeCode":"%s","orderNo":"ORD-PLAN-%s-%d",
				"orderedAt":"2026-12-%02dT06:00:00Z","amounts":{"foodAmount":20000,"deliveryTip":3000,"baeminCoupon":0,
				"brandCoupon":0,"storeCoupon":0,"sharedPromoCoupon":0,"vatExemptAmount":0}}
				""".formatted(suffix, cancelIndex, storeCode, suffix, cancelIndex, cancelIndex);
			ingestionService.ingest(targetTenantId, "BAEMIN_SIM", "v1=plan-c-" + cancelIndex, cancelPayload);
		}
		for (int refundIndex = 3; refundIndex <= 4; refundIndex++) {
			String refundOrderNo = "ORD-PLAN-" + suffix + "-" + refundIndex;
			UUID refundOrderId = tenantTransactionExecutor.executeAsTenantReadOnly(
				targetTenantId,
				() -> jdbcTemplate.queryForObject(
					"SELECT id FROM normalized_orders WHERE tenant_id = ? AND external_order_id = ?",
					UUID.class, targetTenantId, refundOrderNo
				)
			);
			orderService.createPartialRefund(
				targetTenantId,
				adminEmail,
				refundOrderId,
				new OrderService.CreatePartialRefundCommand(
					LocalDate.of(2026, 12, refundIndex), 4_000L, "Plan gate partial refund", "plan-ref-" + suffix + "-" + refundIndex
				)
			);
		}

		// Seed realistic background volume (500 orders + cancellations + refunds + vouchers + outbox) across other stores/months
		// so PostgreSQL 18 default cost-based planner uses real table statistics without overriding enable_seqscan.
		seedBackgroundPlannerVolume(suffix, now);

		// Refresh PostgreSQL 18 planner statistics
		jdbcTemplate.execute("ANALYZE normalized_orders");
		jdbcTemplate.execute("ANALYZE order_cancellation_events");
		jdbcTemplate.execute("ANALYZE order_refund_events");
		jdbcTemplate.execute("ANALYZE ledger_entries");
		jdbcTemplate.execute("ANALYZE accounting_vouchers");
		jdbcTemplate.execute("ANALYZE outbox_events");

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

		tenantTransactionExecutor.executeAsTenantReadOnly(targetTenantId, () -> {
			// Verify default planner settings are intact (enable_seqscan = on)
			String seqScanSetting = jdbcTemplate.queryForObject("SHOW enable_seqscan", String.class);
			assertThat(seqScanSetting).isEqualTo("on");

			// Verify actual repository MTD calculation accurately excludes 2 cancellations and 2 partial refunds:
			// (12 - 2) * 20,000 - 2 * 4,000 = 192,000 KRW (excludeDeliveryFee = true)
			long computedMtdKrw = ingestionRepository.findMonthToDateRoyaltySalesKrw(
				targetStoreId, LocalDate.of(2026, 12, 15), true
			);
			assertThat(computedMtdKrw).isEqualTo(192_000L);

			// 1. Partitioned ledger keyset query prunes strictly to 2026_12 (never touches 2026_09..2026_11)
			String ledgerPlan = explainJson("""
				SELECT id, business_date FROM ledger_entries
				WHERE tenant_id = ? AND business_date >= ? AND business_date <= ?
				ORDER BY business_date DESC, id DESC LIMIT 20
				""", targetTenantId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));
			assertThat(ledgerPlan).contains("ledger_entries_2026_12");
			assertThat(ledgerPlan).doesNotContain("ledger_entries_2026_09");
			assertThat(ledgerPlan).doesNotContain("ledger_entries_2026_10");
			assertThat(ledgerPlan).doesNotContain("ledger_entries_2026_11");
			assertThat(ledgerPlan).doesNotContain("ledger_entries_2026_01");

			// 2a. Actual DeliveryEventIngestionRepository MTD active-order query (with NOT EXISTS order_cancellation_events)
			//     uses V23 index under default planner (no enable_seqscan=off override)
			String mtdActiveOrdersPlan = explainJson("""
				SELECT COALESCE(SUM(GREATEST(o.gross_amount_krw - o.hq_coupon_krw - o.store_coupon_krw, 0)), 0)
				FROM normalized_orders o
				WHERE o.store_id = ?
				  AND o.business_date BETWEEN ? AND ?
				  AND NOT EXISTS (
					SELECT 1 FROM order_cancellation_events oce
					WHERE oce.order_id = o.id
					  AND oce.business_date <= ?
				  )
				""", targetStoreId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 31));
			assertThat(mtdActiveOrdersPlan).contains("idx_normalized_orders_tenant_store_date");
			assertThat(mtdActiveOrdersPlan).doesNotContain("Seq Scan");

			// 2b. Actual DeliveryEventIngestionRepository MTD partial-refund reduction query (with join + NOT EXISTS cancel)
			//     uses indexed access under default planner
			String mtdPartialRefundPlan = explainJson("""
				SELECT COALESCE(SUM(r.goods_refund_krw), 0)
				FROM order_refund_events r
				JOIN normalized_orders o ON r.order_id = o.id
				WHERE r.store_id = ?
				  AND r.order_business_date BETWEEN ? AND ?
				  AND r.business_date <= ?
				  AND NOT EXISTS (
					SELECT 1 FROM order_cancellation_events oce
					WHERE oce.order_id = o.id
					  AND oce.business_date <= ?
				  )
				""", targetStoreId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
				LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 31));
			assertThat(mtdPartialRefundPlan).containsAnyOf(
				"idx_order_refund_events_store_order_date",
				"idx_order_refund_events_order",
				"idx_order_refund_events_tenant_date"
			);
			assertThat(mtdPartialRefundPlan).contains("normalized_orders_pkey");
			assertThat(mtdPartialRefundPlan).contains("uq_order_cancellation_events_order");
			assertThat(mtdPartialRefundPlan).doesNotContain("Seq Scan");

			// 3. Unvouchered original entry anti-join uses V23 accounting_vouchers index under default planner
			String voucherAntiJoinPlan = explainJson("""
				SELECT le.id FROM ledger_entries le
				WHERE le.tenant_id = ? AND le.business_date = ? AND le.entry_type = 'ORIGINAL'
				  AND NOT EXISTS (
					SELECT 1 FROM accounting_vouchers av
					WHERE av.tenant_id = le.tenant_id
					  AND av.business_date = le.business_date
					  AND av.ledger_entry_id = le.id
				  )
				""", targetTenantId, LocalDate.of(2026, 12, 5));
			assertThat(voucherAntiJoinPlan).contains("idx_accounting_vouchers_tenant_date_ledger");
			assertThat(voucherAntiJoinPlan).doesNotContain("Seq Scan");

			// 4. Outbox batch claimer uses indexed scan under default planner
			String outboxPlan = explainJson("""
				SELECT id FROM outbox_events
				WHERE tenant_id = ? AND status = 'PENDING' AND next_attempt_at <= now()
				ORDER BY created_at ASC, id ASC LIMIT 25
				""", targetTenantId);
			assertThat(outboxPlan).containsAnyOf(
				"idx_outbox_tenant_pending_poll",
				"idx_outbox_tenant_status",
				"idx_outbox_pending_poll"
			);
			assertThat(outboxPlan).doesNotContain("Seq Scan");
			return null;
		});
	}

	private void seedBackgroundPlannerVolume(String suffix, Instant now) {
		UUID backgroundTenantId = UUID.randomUUID();
		tenantRepository.saveAndFlush(
			new TenantEntity(backgroundTenantId, "PLANBG_" + suffix, "배경 볼륨", "ACTIVE", now, now)
		);
		List<UUID> backgroundStoreIds = new ArrayList<>();
		tenantTransactionExecutor.runAsTenant(backgroundTenantId, () -> {
			for (int storeIndex = 0; storeIndex < 10; storeIndex++) {
				UUID storeId = storeRepository.saveAndFlush(new StoreEntity(
					UUID.randomUUID(),
					backgroundTenantId,
					"BGST-" + suffix + "-" + storeIndex,
					"배경점포" + storeIndex,
					"666-66-6666" + storeIndex,
					"ACTIVE",
					now,
					now
				)).getId();
				backgroundStoreIds.add(storeId);
			}
		});

		tenantTransactionExecutor.runAsTenant(backgroundTenantId, () -> {
			String storeUuidCsv = backgroundStoreIds.stream()
				.map(UUID::toString)
				.collect(java.util.stream.Collectors.joining(","));
			jdbcTemplate.update("""
				WITH series AS (
					SELECT
						gs AS seq,
						gen_random_uuid() AS raw_id,
						gen_random_uuid() AS order_id,
						gen_random_uuid() AS ledger_id,
						gen_random_uuid() AS voucher_id,
						gen_random_uuid() AS outbox_id,
						(string_to_array(?, ',')::uuid[])[1 + (gs % 10)] AS store_id,
						(DATE '2026-09-01' + ((gs * 7) % 120))::date AS biz_date
					FROM generate_series(1, 1500) AS gs
				),
				ins_raw AS (
					INSERT INTO raw_delivery_events (
						id, tenant_id, business_date, platform_code, external_event_id, event_type, signature_header, payload
					)
					SELECT raw_id, ?, biz_date, 'BAEMIN_SIM', 'bg-evt-' || ? || '-' || seq, 'ORDER_COMPLETED', 'v1=bg', '{}'::jsonb
					FROM series
				),
				ins_orders AS (
					INSERT INTO normalized_orders (
						id, tenant_id, store_id, raw_event_id, business_date, platform_code, external_order_id,
						order_status, ordered_at, gross_amount_krw, delivery_fee_krw, platform_coupon_krw,
						hq_coupon_krw, store_coupon_krw, vat_exempt_krw, net_payment_krw
					)
					SELECT
						order_id, ?, store_id, raw_id, biz_date, 'BAEMIN_SIM', 'BG-ORD-' || ? || '-' || seq,
						'COMPLETED', biz_date::timestamptz + INTERVAL '5 hours', 20000, 3000, 0, 0, 0, 0, 23000
					FROM series
				),
				ins_cancels AS (
					INSERT INTO order_cancellation_events (
						id, tenant_id, order_id, store_id, business_date, order_business_date,
						cancelled_net_payment_krw, idempotency_key
					)
					SELECT
						gen_random_uuid(), ?, order_id, store_id, biz_date, biz_date,
						23000, 'bg-cancel-' || ? || '-' || seq
					FROM series
					WHERE seq <= 120
				),
				ins_refunds AS (
					INSERT INTO order_refund_events (
						id, tenant_id, order_id, store_id, business_date, order_business_date,
						refund_amount_krw, goods_refund_krw, delivery_fee_refund_krw, idempotency_key
					)
					SELECT
						gen_random_uuid(), ?, order_id, store_id, biz_date, biz_date,
						3000, 3000, 0, 'bg-refund-' || ? || '-' || seq
					FROM series
					WHERE seq > 120 AND seq <= 240
				),
				ins_ledgers AS (
					INSERT INTO ledger_entries (
						id, tenant_id, store_id, business_date, order_id, rule_version, entry_type,
						idempotency_key, total_debit_krw, total_credit_krw, description
					)
					SELECT
						ledger_id, ?, store_id, biz_date, order_id, 1, 'ORIGINAL',
						'BG-LED-' || ? || '-' || seq, 23000, 23000, 'planner volume seed'
					FROM series
				),
				ins_lines_debit AS (
					INSERT INTO ledger_lines (
						id, tenant_id, ledger_entry_id, business_date, line_no, entry_side,
						account_code, account_name, amount_krw
					)
					SELECT
						gen_random_uuid(), ?, ledger_id, biz_date, 1, 'DEBIT', '1080', '배달플랫폼 미수금', 23000
					FROM series
				),
				ins_lines_credit AS (
					INSERT INTO ledger_lines (
						id, tenant_id, ledger_entry_id, business_date, line_no, entry_side,
						account_code, account_name, amount_krw
					)
					SELECT
						gen_random_uuid(), ?, ledger_id, biz_date, 2, 'CREDIT', '4010', '과세 매출', 23000
					FROM series
				),
				ins_vouchers AS (
					INSERT INTO accounting_vouchers (
						id, tenant_id, business_date, ledger_entry_id, idempotency_key, erp_provider, status
					)
					SELECT
						voucher_id, ?, biz_date, ledger_id, 'BG-VCH-' || ? || '-' || seq, 'ERP_SIM', 'SENT'
					FROM series
				)
				INSERT INTO outbox_events (
					id, tenant_id, aggregate_type, aggregate_id, event_type, topic_name, payload, status, published_at
				)
				SELECT
					outbox_id, ?, 'ACCOUNTING_VOUCHER', voucher_id, 'VOUCHER_CREATED',
					'settlebook.vouchers.created', '{}'::jsonb, 'PUBLISHED', now()
				FROM series
				""",
				storeUuidCsv,
				backgroundTenantId, suffix,
				backgroundTenantId, suffix,
				backgroundTenantId, suffix,
				backgroundTenantId, suffix,
				backgroundTenantId, suffix,
				backgroundTenantId,
				backgroundTenantId,
				backgroundTenantId, suffix,
				backgroundTenantId
			);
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
