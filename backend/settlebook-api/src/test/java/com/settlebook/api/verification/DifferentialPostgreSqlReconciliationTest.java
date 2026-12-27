// ---
// title: settlebook-api/test/verification/DifferentialPostgreSqlReconciliationTest
// description: 'PostgreSQL 18 월별 파티션 경계(2026_11->2026_12) SQL 집계 차분 테스팅: ReconciliationAggregationRepository·SettlementReportRepository jOOQ 쿼리와 원시 테이블 전수 스캔 순수 자바 오라클 1:1 동치 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] jOOQ FILTER 패스·월별 파티션 경계 조인·버전별 JSONB 계정 매핑·키셋 페이지네이션·배치 IN 로딩 SQL은
//   조인 누락·파티션 경계 필터 실수·버전 간 계정 혼동이 있어도 단일 월·단일 계정 테스트에서는 숨을 수 있으므로,
//   동일 PostgreSQL 18 스냅샷의 원시 행 전수 합산 자바 오라클과 1:1 차분 비교로 정합성을 증명해야 한다.
// [동작] 2026-11-30(2026_11 파티션·Rule v1 커스텀 계정)과 2026-12-01(2026_12 파티션·Rule v2 별도 커스텀 계정)에 걸쳐
//   완료·당일취소·음수미수금(2590)·마감후지연취소·부분환불·수동보정·일별합산배치(SENT+DEAD_LETTER 아웃박스 제외)·미전표 원분개·
//   PENDING/FAILED/DEAD_LETTER 전표를 적재하고 모든 비영(non-zero) 버킷이 원시 행 오라클과 0원·0건 오차로 일치함을 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*DifferentialPostgreSqlReconciliationTest*'로 검증한다.
// [한계] 단일 공유 Testcontainers PostgreSQL 18 인스턴스 기준이며 읽기 복제본 지연 시뮬레이션은 범위 밖이다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.reconciliation.infra.ReconciliationAggregationRepository;
import com.settlebook.api.reconciliation.infra.SettlementReportRepository;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DifferentialPostgreSqlReconciliationTest {

	private static final Instant SEED_TIME = Instant.parse("2026-11-01T00:00:00Z");
	private static final LocalDate PARTITION_ONE_DATE = LocalDate.of(2026, 11, 30);
	private static final LocalDate PARTITION_TWO_DATE = LocalDate.of(2026, 12, 1);

	@Autowired private TenantRepository tenantRepository;
	@Autowired private StoreRepository storeRepository;
	@Autowired private UserRepository userRepository;
	@Autowired private PasswordEncoder passwordEncoder;
	@Autowired private TenantRuleService tenantRuleService;
	@Autowired private TenantTransactionExecutor tenantTransactionExecutor;
	@Autowired private DeliveryEventIngestionService ingestionService;
	@Autowired private OrderService orderService;
	@Autowired private AccountingPeriodService accountingPeriodService;
	@Autowired private VoucherDispatchService voucherDispatchService;
	@Autowired private ReconciliationAggregationRepository reconciliationAggregationRepository;
	@Autowired private SettlementReportRepository settlementReportRepository;
	@Autowired private JdbcTemplate jdbcTemplate;
	@Autowired private ObjectMapper objectMapper;
	@Autowired private Clock clock;

	@Test
	void jooqReconciliationAndReportQueriesMatchIndependentRawTableOracleAcrossPartitionBoundary() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		UUID tenantId = UUID.randomUUID();
		UUID storeAlphaId = UUID.randomUUID();
		UUID storeBetaId = UUID.randomUUID();
		UUID actorUserId = UUID.randomUUID();
		String actorEmail = "diff-recon-" + suffix + "@settlebook.test";
		String storeAlphaCode = "DIFF-A-" + suffix;
		String storeBetaCode = "DIFF-B-" + suffix;

		VerificationFixtureSupport.seedTenantWithStoresAndAdmin(
			new VerificationFixtureSupport.FixtureDependencies(
				tenantRepository, storeRepository, userRepository, passwordEncoder, tenantTransactionExecutor
			),
			tenantId,
			"diff-recon-" + suffix,
			"Differential Recon Tenant " + suffix,
			List.of(
				new VerificationFixtureSupport.StoreSeed(storeAlphaId, storeAlphaCode, "차분 검증 알파점", "123-45-67890"),
				new VerificationFixtureSupport.StoreSeed(storeBetaId, storeBetaCode, "차분 검증 베타점", "123-45-67891")
			),
			actorUserId,
			actorEmail,
			SEED_TIME
		);

		// Distinct custom account mappings for Rule v1 vs Rule v2 to verify per-version JSONB account resolution
		SettlementRuleSpec.AccountCodeMapping accountsV1 = new SettlementRuleSpec.AccountCodeMapping(
			"1081", "4101", "4111", "2551", "2511", "8311", "8321", "2521", "8151", "8161"
		);
		SettlementRuleSpec.AccountCodeMapping accountsV2 = new SettlementRuleSpec.AccountCodeMapping(
			"1082", "4102", "4112", "2552", "2512", "8312", "8322", "2522", "8152", "8162"
		);

		seedPartitionOneWorkload(tenantId, storeAlphaId, storeAlphaCode, storeBetaCode, actorUserId, actorEmail, suffix, accountsV1);
		seedPartitionTwoWorkload(tenantId, storeAlphaId, storeAlphaCode, storeBetaId, storeBetaCode, actorUserId, actorEmail, suffix, accountsV2);

		OffsetDateTime stalePendingCutoff = OffsetDateTime.ofInstant(clock.instant().minusSeconds(300), ZoneOffset.UTC);
		RawTableOracleSnapshot dayOneOracle = assertDifferentialParityForDate(tenantId, PARTITION_ONE_DATE, stalePendingCutoff);
		RawTableOracleSnapshot dayTwoOracle = assertDifferentialParityForDate(tenantId, PARTITION_TWO_DATE, stalePendingCutoff);

		// Non-zero witness checks prove no counter silently passes via 0 == 0
		assertThat(dayOneOracle.sentOriginalKrw()).isPositive();
		assertThat(dayOneOracle.sentPartialRefundKrw()).isPositive();
		assertThat(dayOneOracle.sentReversalKrw()).isPositive();
		assertThat(dayOneOracle.sentManualAdjustmentKrw()).isPositive();

		assertThat(dayTwoOracle.sentOriginalKrw()).isPositive();
		assertThat(dayTwoOracle.unvoucheredOriginalCount()).isEqualTo(1);
		assertThat(dayTwoOracle.pendingManualAdjustmentKrw()).isPositive();
		assertThat(dayTwoOracle.pendingPartialRefundKrw()).isPositive();
		assertThat(dayTwoOracle.pendingReversalKrw()).isPositive();
		assertThat(dayTwoOracle.stalePendingCount()).isPositive();
		assertThat(dayTwoOracle.failedCount()).isEqualTo(1);
		assertThat(dayTwoOracle.deadLetterCount()).isEqualTo(1);
		// Only the non-SENT voucher's DEAD_LETTER outbox counts (SENT batch voucher's DEAD_LETTER outbox is excluded)
		assertThat(dayTwoOracle.deadLetterOutboxCount()).isEqualTo(1);

		assertSettlementReportDifferentialParity(tenantId, PARTITION_ONE_DATE, PARTITION_TWO_DATE, storeAlphaId);
	}

	private void seedPartitionOneWorkload(
		UUID tenantId,
		UUID storeAlphaId,
		String storeAlphaCode,
		String storeBetaCode,
		UUID actorUserId,
		String actorEmail,
		String suffix,
		SettlementRuleSpec.AccountCodeMapping accountsV1
	) {
		SettlementRuleSpec ruleV1 = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			true,
			new SettlementRuleSpec.CouponPolicy(5000, 5000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 350, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			accountsV1
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-11-01T00:00:00Z"), ruleV1, actorEmail);

		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "EVT-P1-1-" + suffix, "ORD-P1-1-" + suffix, "ORDER_COMPLETED", storeAlphaCode,
			"2026-11-30T11:00:00+09:00", 42_000L, 3_000L, 1_000L, 2_000L, 1_500L, 0L, 3_000L
		));
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "EVT-P1-2-" + suffix, "ORD-P1-2-" + suffix, "ORDER_COMPLETED", storeAlphaCode,
			"2026-11-30T12:00:00+09:00", 28_000L, 2_500L, 0L, 1_000L, 0L, 0L, 0L
		));
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"COUPANG_EATS_SIM", "EVT-P1-3-" + suffix, "ORD-P1-3-" + suffix, "ORDER_COMPLETED", storeBetaCode,
			"2026-11-30T13:00:00+09:00", 55_000L, 4_000L, 0L, 0L, 3_000L, 0L, 5_000L
		));
		// 100% merchant coupon with 0 delivery -> negative platformReceivable posted to account 2590
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"YOGIYO_SIM", "EVT-P1-4-" + suffix, "ORD-P1-4-" + suffix, "ORDER_COMPLETED", storeBetaCode,
			"2026-11-30T14:00:00+09:00", 20_000L, 0L, 0L, 10_000L, 10_000L, 0L, 0L
		));
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "EVT-P1-2-CXL-" + suffix, "ORD-P1-2-" + suffix, "ORDER_CANCELLED", storeAlphaCode,
			"2026-11-30T15:00:00+09:00", 28_000L, 2_500L, 0L, 1_000L, 0L, 0L, 0L
		));

		UUID orderOneId = VerificationFixtureSupport.findOrderIdByExternalId(
			tenantTransactionExecutor, jdbcTemplate, tenantId, "ORD-P1-1-" + suffix
		);
		orderService.createPartialRefund(tenantId, actorEmail, orderOneId,
			new OrderService.CreatePartialRefundCommand(PARTITION_ONE_DATE, 12_000L, "부분 환불 1차", "diff-pr-1-" + suffix));
		orderService.createPartialRefund(tenantId, actorEmail, orderOneId,
			new OrderService.CreatePartialRefundCommand(PARTITION_ONE_DATE, 8_500L, "부분 환불 2차", "diff-pr-2-" + suffix));

		accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeAlphaId, PARTITION_ONE_DATE,
				accountsV1.platformCommissionExpense(), "지급수수료(v1)",
				accountsV1.platformReceivable(), "외상매출금(v1)",
				2_750L, "파티션 1 수동 보정", "diff-adj-1-" + suffix, null
			)
		);

		VerificationFixtureSupport.markAllVouchersSentForDate(
			tenantTransactionExecutor, jdbcTemplate, tenantId, PARTITION_ONE_DATE, "ERP-P1-"
		);
		accountingPeriodService.closePeriod(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN", PARTITION_ONE_DATE, "Close Nov 30 partition"
		);
	}

	private void seedPartitionTwoWorkload(
		UUID tenantId,
		UUID storeAlphaId,
		String storeAlphaCode,
		UUID storeBetaId,
		String storeBetaCode,
		UUID actorUserId,
		String actorEmail,
		String suffix,
		SettlementRuleSpec.AccountCodeMapping accountsV2
	) {
		SettlementRuleSpec ruleV2 = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			true,
			new SettlementRuleSpec.CouponPolicy(5000, 5000, 0, SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FIXED_PER_ORDER, 0, 500L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.FLOOR_KRW,
			SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH,
			accountsV2
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-11-30T19:00:00Z"), ruleV2, actorEmail);

		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "EVT-P2-1-" + suffix, "ORD-P2-1-" + suffix, "ORDER_COMPLETED", storeAlphaCode,
			"2026-12-01T10:00:00+09:00", 36_000L, 3_000L, 0L, 2_000L, 1_000L, 0L, 4_000L
		));
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"COUPANG_EATS_SIM", "EVT-P2-2-" + suffix, "ORD-P2-2-" + suffix, "ORDER_COMPLETED", storeAlphaCode,
			"2026-12-01T11:00:00+09:00", 24_000L, 2_000L, 0L, 0L, 0L, 0L, 0L
		));

		VoucherDispatchService.DailyBatchGenerationResult batchResult =
			voucherDispatchService.generateDailyStoreBatchVouchers(tenantId, PARTITION_TWO_DATE);
		assertThat(batchResult.batchesCreated()).isEqualTo(1);
		UUID batchVoucherId = batchResult.createdVoucherIds().getFirst();

		// Leave ORD-P2-3 unvouchered original under DAILY_STORE_BATCH
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"YOGIYO_SIM", "EVT-P2-3-" + suffix, "ORD-P2-3-" + suffix, "ORDER_COMPLETED", storeBetaCode,
			"2026-12-01T12:00:00+09:00", 19_500L, 2_500L, 0L, 0L, 0L, 0L, 0L
		));

		// Late cancellation of Rule v1 ORD-P1-3 routed onto Dec 1 (creates PENDING reversal voucher using accountsV1)
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"COUPANG_EATS_SIM", "EVT-P1-3-LATE-" + suffix, "ORD-P1-3-" + suffix, "ORDER_CANCELLED", storeBetaCode,
			"2026-12-01T13:00:00+09:00", 55_000L, 4_000L, 0L, 0L, 3_000L, 0L, 5_000L
		));

		// PENDING partial refund on Day 2 order ORD-P2-1
		UUID dayTwoOrderOneId = VerificationFixtureSupport.findOrderIdByExternalId(
			tenantTransactionExecutor, jdbcTemplate, tenantId, "ORD-P2-1-" + suffix
		);
		OrderService.PartialRefundResultView pendingPartialRefund = orderService.createPartialRefund(
			tenantId, actorEmail, dayTwoOrderOneId,
			new OrderService.CreatePartialRefundCommand(PARTITION_TWO_DATE, 7_500L, "Day 2 진행 중 부분 환불", "diff-p2-pr-" + suffix)
		);

		// Three Day 2 manual adjustments: one stays PENDING, one transitions to FAILED (+DEAD_LETTER outbox), one to DEAD_LETTER
		accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeAlphaId, PARTITION_TWO_DATE,
				accountsV2.platformReceivable(), "외상매출금(v2)",
				accountsV2.taxableSales(), "배달매출(v2)",
				3_300L, "Day 2 PENDING 보정", "diff-adj-p2-pend-" + suffix, null
			)
		);
		AccountingPeriodService.ManualAdjustmentResultView failedAdjustment = accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeBetaId, PARTITION_TWO_DATE,
				accountsV2.platformReceivable(), "외상매출금(v2)",
				accountsV2.taxableSales(), "배달매출(v2)",
				4_400L, "Day 2 FAILED 보정", "diff-adj-p2-fail-" + suffix, null
			)
		);
		AccountingPeriodService.ManualAdjustmentResultView deadLetterAdjustment = accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeBetaId, PARTITION_TWO_DATE,
				accountsV2.platformReceivable(), "외상매출금(v2)",
				accountsV2.taxableSales(), "배달매출(v2)",
				5_500L, "Day 2 DEAD_LETTER 보정", "diff-adj-p2-dlq-" + suffix, null
			)
		);

		mutatePartitionTwoVoucherStates(
			tenantId,
			batchVoucherId,
			pendingPartialRefund.voucherId(),
			failedAdjustment.voucherId(),
			deadLetterAdjustment.voucherId()
		);
	}

	private void mutatePartitionTwoVoucherStates(
		UUID tenantId,
		UUID batchVoucherId,
		UUID stalePendingVoucherId,
		UUID failedVoucherId,
		UUID deadLetterVoucherId
	) {
		OffsetDateTime staleCreatedAtUtc = OffsetDateTime.ofInstant(clock.instant().minusSeconds(1_200), ZoneOffset.UTC);
		tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			// Batch voucher marked SENT with a DEAD_LETTER outbox row -> exercises SENT batch total & STATUS != 'SENT' outbox exclusion
			jdbcTemplate.update(
				"UPDATE accounting_vouchers SET status = 'SENT', external_voucher_no = 'ERP-BATCH-1', sent_at = NOW() WHERE id = ?",
				batchVoucherId
			);
			jdbcTemplate.update(
				"UPDATE outbox_events SET status = 'DEAD_LETTER', retry_count = 5, last_error = 'STALE_DLQ_AFTER_SENT' WHERE aggregate_id = ?",
				batchVoucherId
			);
			// Shift partial refund voucher created_at backward using injected Clock -> deterministic stalePendingCount witness
			jdbcTemplate.update(
				"UPDATE accounting_vouchers SET created_at = ? WHERE id = ?",
				staleCreatedAtUtc,
				stalePendingVoucherId
			);
			// FAILED voucher + active DEAD_LETTER outbox row
			jdbcTemplate.update(
				"UPDATE accounting_vouchers SET status = 'FAILED', attempt_count = 3, last_error = 'ERP_503' WHERE id = ?",
				failedVoucherId
			);
			jdbcTemplate.update(
				"UPDATE outbox_events SET status = 'DEAD_LETTER', retry_count = 5, last_error = 'ERP_503' WHERE aggregate_id = ?",
				failedVoucherId
			);
			// DEAD_LETTER voucher (with PUBLISHED outbox so deadLetterCount and deadLetterOutboxCount test distinct paths)
			jdbcTemplate.update(
				"UPDATE accounting_vouchers SET status = 'DEAD_LETTER', attempt_count = 5, last_error = 'ERP_422' WHERE id = ?",
				deadLetterVoucherId
			);
			jdbcTemplate.update(
				"UPDATE outbox_events SET status = 'PUBLISHED', published_at = NOW() WHERE aggregate_id = ?",
				deadLetterVoucherId
			);
			return null;
		});
	}

	private RawTableOracleSnapshot assertDifferentialParityForDate(
		UUID tenantId,
		LocalDate businessDate,
		OffsetDateTime stalePendingCutoff
	) {
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			long productionActiveNet = reconciliationAggregationRepository.sumActiveOrderNetPayments(businessDate).amountKrw();
			long productionProjectionDiscrepancy = reconciliationAggregationRepository
				.sumDailySettlementProjectionDiscrepancy(businessDate).amountKrw();
			ReconciliationAggregationRepository.UnvoucheredOriginalSummary productionUnvouchered =
				reconciliationAggregationRepository.summarizeUnvoucheredOriginalEntries(businessDate);
			int productionDeadLetterOutbox = reconciliationAggregationRepository.countDeadLetterOutboxEvents(businessDate);
			long productionPlatformMovement = reconciliationAggregationRepository.sumLedgerPlatformMovement(businessDate).amountKrw();
			ReconciliationAggregationRepository.LedgerTotals productionLedgerTotals =
				reconciliationAggregationRepository.aggregateLedgerTotals(businessDate);
			ReconciliationAggregationRepository.VoucherTotals productionVoucherTotals =
				reconciliationAggregationRepository.aggregateVoucherTotals(businessDate, stalePendingCutoff);

			RawTableOracleSnapshot oracle = computeRawTableOracleForDate(businessDate, stalePendingCutoff);

			assertThat(productionActiveNet).isEqualTo(oracle.activeOrderNetPaymentsKrw());
			assertThat(productionProjectionDiscrepancy)
				.isEqualTo(oracle.dailySettlementProjectionDiscrepancyKrw())
				.isZero();
			assertThat(productionUnvouchered.count()).isEqualTo(oracle.unvoucheredOriginalCount());
			assertThat(productionUnvouchered.totalDebitKrw().amountKrw()).isEqualTo(oracle.unvoucheredOriginalDebitKrw());
			assertThat(productionDeadLetterOutbox).isEqualTo(oracle.deadLetterOutboxCount());
			assertThat(productionPlatformMovement).isEqualTo(oracle.ledgerPlatformMovementKrw());

			assertThat(productionLedgerTotals.original().amountKrw()).isEqualTo(oracle.ledgerOriginalKrw());
			assertThat(productionLedgerTotals.manualAdjustment().amountKrw()).isEqualTo(oracle.ledgerManualAdjustmentKrw());
			assertThat(productionLedgerTotals.partialRefund().amountKrw()).isEqualTo(oracle.ledgerPartialRefundKrw());
			assertThat(productionLedgerTotals.reversal().amountKrw()).isEqualTo(oracle.ledgerReversalKrw());

			assertThat(productionVoucherTotals.sentOriginal().amountKrw()).isEqualTo(oracle.sentOriginalKrw());
			assertThat(productionVoucherTotals.sentManualAdjustment().amountKrw()).isEqualTo(oracle.sentManualAdjustmentKrw());
			assertThat(productionVoucherTotals.sentPartialRefund().amountKrw()).isEqualTo(oracle.sentPartialRefundKrw());
			assertThat(productionVoucherTotals.sentReversal().amountKrw()).isEqualTo(oracle.sentReversalKrw());
			assertThat(productionVoucherTotals.pendingOriginal().amountKrw()).isEqualTo(oracle.pendingOriginalKrw());
			assertThat(productionVoucherTotals.pendingManualAdjustment().amountKrw()).isEqualTo(oracle.pendingManualAdjustmentKrw());
			assertThat(productionVoucherTotals.pendingPartialRefund().amountKrw()).isEqualTo(oracle.pendingPartialRefundKrw());
			assertThat(productionVoucherTotals.pendingReversal().amountKrw()).isEqualTo(oracle.pendingReversalKrw());
			assertThat(productionVoucherTotals.pendingCount()).isEqualTo(oracle.pendingCount());
			assertThat(productionVoucherTotals.stalePendingCount()).isEqualTo(oracle.stalePendingCount());
			assertThat(productionVoucherTotals.failedCount()).isEqualTo(oracle.failedCount());
			assertThat(productionVoucherTotals.deadLetterCount()).isEqualTo(oracle.deadLetterCount());
			return oracle;
		});
	}

	private void assertSettlementReportDifferentialParity(
		UUID tenantId,
		LocalDate fromDate,
		LocalDate toDate,
		UUID storeAlphaId
	) {
		tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			List<SettlementReportService.DailySettlementView> productionDaily =
				settlementReportRepository.findDailyStoreSettlementsWithLimit(fromDate, toDate, null, null, 500);
			List<RawDailySettlementRow> rawDailyRows = loadRawDailySettlements(fromDate, toDate);
			assertDailySettlementRowsMatch(productionDaily, rawDailyRows);

			// Filtered + case-normalized + limited query parity
			List<SettlementReportService.DailySettlementView> filteredDaily =
				settlementReportRepository.findDailyStoreSettlementsWithLimit(fromDate, toDate, storeAlphaId, " baemin_sim ", 1);
			List<RawDailySettlementRow> expectedFiltered = rawDailyRows.stream()
				.filter(row -> row.storeId().equals(storeAlphaId) && "BAEMIN_SIM".equals(row.platformCode()))
				.limit(1)
				.toList();
			assertDailySettlementRowsMatch(filteredDaily, expectedFiltered);

			// Keyset pagination walk across 2026_11 -> 2026_12 partition boundary vs export vs raw scan
			List<SettlementReportService.LedgerEntryView> walkedEntries = new ArrayList<>();
			LocalDate cursorDate = null;
			UUID cursorId = null;
			int pagesRead = 0;
			SettlementReportService.KeysetLedgerPage lastPage = null;
			while (pagesRead < 50) {
				pagesRead++;
				lastPage = settlementReportRepository.findLedgersKeyset(fromDate, toDate, cursorDate, cursorId, 3);
				walkedEntries.addAll(lastPage.items());
				if (!lastPage.hasNext()) {
					break;
				}
				cursorDate = lastPage.nextCursorDate();
				cursorId = lastPage.nextCursorId();
			}
			assertThat(pagesRead).isGreaterThanOrEqualTo(3);
			assertThat(lastPage).isNotNull();
			assertThat(lastPage.hasNext()).isFalse();

			List<SettlementReportService.LedgerEntryView> exportedEntries =
				settlementReportRepository.findLedgersForExport(fromDate, toDate, 500);
			assertThat(exportedEntries).isEqualTo(walkedEntries);

			List<RawLedgerEntryWithLines> rawLedgers = loadRawLedgersSortedDesc(fromDate, toDate);
			assertLedgersMatchRawOracle(walkedEntries, rawLedgers);
			return null;
		});
	}

	private static void assertDailySettlementRowsMatch(
		List<SettlementReportService.DailySettlementView> actualRows,
		List<RawDailySettlementRow> expectedRows
	) {
		assertThat(actualRows).hasSize(expectedRows.size());
		for (int index = 0; index < expectedRows.size(); index++) {
			SettlementReportService.DailySettlementView actual = actualRows.get(index);
			RawDailySettlementRow expected = expectedRows.get(index);
			assertThat(actual.storeId()).isEqualTo(expected.storeId());
			assertThat(actual.storeCode()).isEqualTo(expected.storeCode());
			assertThat(actual.storeName()).isEqualTo(expected.storeName());
			assertThat(actual.businessDate()).isEqualTo(expected.businessDate());
			assertThat(actual.platformCode()).isEqualTo(expected.platformCode());
			assertThat(actual.orderCount()).isEqualTo(expected.orderCount());
			assertThat(actual.cancelledCount()).isEqualTo(expected.cancelledCount());
			assertThat(actual.grossSalesKrw()).isEqualTo(expected.grossSalesKrw());
			assertThat(actual.platformFeeKrw()).isEqualTo(expected.platformFeeKrw());
			assertThat(actual.royaltyFeeKrw()).isEqualTo(expected.royaltyFeeKrw());
			assertThat(actual.deliveryFeeKrw()).isEqualTo(expected.deliveryFeeKrw());
			assertThat(actual.couponHqKrw()).isEqualTo(expected.couponHqKrw());
			assertThat(actual.couponStoreKrw()).isEqualTo(expected.couponStoreKrw());
			assertThat(actual.vatAmountKrw()).isEqualTo(expected.vatAmountKrw());
			assertThat(actual.netSettlementKrw()).isEqualTo(expected.netSettlementKrw());
		}
	}

	private static void assertLedgersMatchRawOracle(
		List<SettlementReportService.LedgerEntryView> actualEntries,
		List<RawLedgerEntryWithLines> expectedEntries
	) {
		assertThat(actualEntries).hasSize(expectedEntries.size());
		Set<UUID> seenEntryIds = new HashSet<>();
		for (int index = 0; index < expectedEntries.size(); index++) {
			RawLedgerEntryWithLines expected = expectedEntries.get(index);
			SettlementReportService.LedgerEntryView actual = actualEntries.get(index);
			assertThat(seenEntryIds.add(actual.id())).isTrue();
			assertThat(actual.id()).isEqualTo(expected.id());
			assertThat(actual.businessDate()).isEqualTo(expected.businessDate());
			assertThat(actual.entryType()).isEqualTo(expected.entryType());
			assertThat(actual.totalDebitKrw()).isEqualTo(expected.totalDebitKrw());
			assertThat(actual.totalCreditKrw()).isEqualTo(expected.totalCreditKrw());
			assertThat(actual.lines()).hasSize(expected.lines().size());
			for (int lineIndex = 0; lineIndex < expected.lines().size(); lineIndex++) {
				SettlementReportService.LedgerLineView actualLine = actual.lines().get(lineIndex);
				RawLedgerLine expectedLine = expected.lines().get(lineIndex);
				assertThat(actualLine.lineNo()).isEqualTo(expectedLine.lineNo());
				assertThat(actualLine.entrySide()).isEqualTo(expectedLine.entrySide());
				assertThat(actualLine.accountCode()).isEqualTo(expectedLine.accountCode());
				assertThat(actualLine.amountKrw()).isEqualTo(expectedLine.amountKrw());
			}
		}
	}

	// =========================================================================
	// Modular Raw-Table Brute-Force Oracle Helpers
	// =========================================================================

	private RawTableOracleSnapshot computeRawTableOracleForDate(
		LocalDate businessDate,
		OffsetDateTime stalePendingCutoff
	) {
		Map<Integer, Map<String, String>> ruleAccountsByVersion = loadRuleAccountMappingsByVersion();
		long activeOrderNetPaymentsKrw = computeRawActiveOrderNetPayments(businessDate);
		long projectedNetSettlementKrw = sumLongColumn(
			"SELECT net_settlement_krw FROM daily_store_settlements WHERE business_date = ?", businessDate
		);

		Map<UUID, RawLedgerMeta> entriesById = loadRawLedgerEntriesForDate(businessDate);
		List<RawLedgerLineForEntry> linesForDate = loadRawLedgerLinesForDate(businessDate);
		LineAggregationResult lineAggregates = aggregateLedgerLines(entriesById, linesForDate, ruleAccountsByVersion);
		LedgerTypeBuckets ledgerBuckets = aggregateLedgerEntriesByType(entriesById);
		VoucherOracleResult voucherResult = aggregateRawVouchersAndOutbox(businessDate, entriesById, stalePendingCutoff);

		return new RawTableOracleSnapshot(
			activeOrderNetPaymentsKrw,
			projectedNetSettlementKrw - lineAggregates.ledgerNetSettlementKrw(),
			voucherResult.unvoucheredOriginalCount(),
			voucherResult.unvoucheredOriginalDebitKrw(),
			voucherResult.deadLetterOutboxCount(),
			lineAggregates.ledgerPlatformMovementKrw(),
			ledgerBuckets.originalKrw(),
			ledgerBuckets.manualAdjustmentKrw(),
			ledgerBuckets.partialRefundKrw(),
			ledgerBuckets.reversalKrw(),
			voucherResult.sentOriginalKrw(),
			voucherResult.sentManualAdjustmentKrw(),
			voucherResult.sentPartialRefundKrw(),
			voucherResult.sentReversalKrw(),
			voucherResult.pendingOriginalKrw(),
			voucherResult.pendingManualAdjustmentKrw(),
			voucherResult.pendingPartialRefundKrw(),
			voucherResult.pendingReversalKrw(),
			voucherResult.pendingCount(),
			voucherResult.stalePendingCount(),
			voucherResult.failedCount(),
			voucherResult.deadLetterCount()
		);
	}

	private long computeRawActiveOrderNetPayments(LocalDate businessDate) {
		long completedNet = sumLongColumn("SELECT net_payment_krw FROM normalized_orders WHERE business_date = ?", businessDate);
		long cancelledNet = sumLongColumn("SELECT cancelled_net_payment_krw FROM order_cancellation_events WHERE business_date = ?", businessDate);
		long refundedNet = sumLongColumn("SELECT refund_amount_krw FROM order_refund_events WHERE business_date = ?", businessDate);
		return completedNet - cancelledNet - refundedNet;
	}

	private long sumLongColumn(String sql, LocalDate businessDate) {
		return jdbcTemplate.query(sql, (resultSet, rowNum) -> resultSet.getLong(1), businessDate)
			.stream()
			.mapToLong(Long::longValue)
			.sum();
	}

	private Map<UUID, RawLedgerMeta> loadRawLedgerEntriesForDate(LocalDate businessDate) {
		Map<UUID, RawLedgerMeta> entriesById = new LinkedHashMap<>();
		jdbcTemplate.query(
			"SELECT id, rule_version, entry_type, order_id, total_debit_krw FROM ledger_entries WHERE business_date = ?",
			resultSet -> {
				UUID entryId = resultSet.getObject("id", UUID.class);
				entriesById.put(entryId, new RawLedgerMeta(
					entryId,
					resultSet.getInt("rule_version"),
					resultSet.getString("entry_type"),
					resultSet.getObject("order_id", UUID.class),
					resultSet.getLong("total_debit_krw")
				));
			},
			businessDate
		);
		return entriesById;
	}

	private List<RawLedgerLineForEntry> loadRawLedgerLinesForDate(LocalDate businessDate) {
		return jdbcTemplate.query(
			"SELECT ledger_entry_id, entry_side, account_code, amount_krw FROM ledger_lines WHERE business_date = ?",
			(resultSet, rowNum) -> new RawLedgerLineForEntry(
				resultSet.getObject("ledger_entry_id", UUID.class),
				resultSet.getString("entry_side"),
				resultSet.getString("account_code"),
				resultSet.getLong("amount_krw")
			),
			businessDate
		);
	}

	private static LineAggregationResult aggregateLedgerLines(
		Map<UUID, RawLedgerMeta> entriesById,
		List<RawLedgerLineForEntry> linesForDate,
		Map<Integer, Map<String, String>> ruleAccountsByVersion
	) {
		long ledgerNetSettlementKrw = 0L;
		long ledgerPlatformMovementKrw = 0L;
		for (RawLedgerLineForEntry line : linesForDate) {
			RawLedgerMeta entry = entriesById.get(line.ledgerEntryId());
			if (entry == null) {
				continue;
			}
			Map<String, String> accounts = ruleAccountsByVersion.getOrDefault(entry.ruleVersion(), Map.of());
			String receivableCode = accounts.getOrDefault("platformReceivable", "1080");
			String deliveryPayableCode = accounts.getOrDefault("deliveryFeePayable", "2510");
			String royaltyPayableCode = accounts.getOrDefault("royaltyPayable", "2520");
			String commissionCode = accounts.getOrDefault("platformCommissionExpense", "8310");
			long signedAmountKrw = "DEBIT".equals(line.entrySide()) ? line.amountKrw() : -line.amountKrw();

			if (line.accountCode().equals(receivableCode)
				|| line.accountCode().equals(SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE)
				|| line.accountCode().equals(deliveryPayableCode)
				|| line.accountCode().equals(royaltyPayableCode)) {
				ledgerNetSettlementKrw += signedAmountKrw;
			}
			boolean isPlatformMovementEntry = "ORIGINAL".equals(entry.entryType())
				|| "REVERSAL".equals(entry.entryType())
				|| ("ADJUSTMENT".equals(entry.entryType()) && entry.orderId() != null);
			if (isPlatformMovementEntry
				&& (line.accountCode().equals(receivableCode)
					|| line.accountCode().equals(commissionCode)
					|| line.accountCode().equals(SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE))) {
				ledgerPlatformMovementKrw += signedAmountKrw;
			}
		}
		return new LineAggregationResult(ledgerNetSettlementKrw, ledgerPlatformMovementKrw);
	}

	private static LedgerTypeBuckets aggregateLedgerEntriesByType(Map<UUID, RawLedgerMeta> entriesById) {
		long originalKrw = 0L;
		long manualAdjustmentKrw = 0L;
		long partialRefundKrw = 0L;
		long reversalKrw = 0L;
		for (RawLedgerMeta entry : entriesById.values()) {
			if ("ORIGINAL".equals(entry.entryType())) {
				originalKrw += entry.totalDebitKrw();
			} else if ("REVERSAL".equals(entry.entryType())) {
				reversalKrw += entry.totalDebitKrw();
			} else if ("ADJUSTMENT".equals(entry.entryType())) {
				if (entry.orderId() == null) {
					manualAdjustmentKrw += entry.totalDebitKrw();
				} else {
					partialRefundKrw += entry.totalDebitKrw();
				}
			}
		}
		return new LedgerTypeBuckets(originalKrw, manualAdjustmentKrw, partialRefundKrw, reversalKrw);
	}

	private VoucherOracleResult aggregateRawVouchersAndOutbox(
		LocalDate businessDate,
		Map<UUID, RawLedgerMeta> entriesById,
		OffsetDateTime stalePendingCutoff
	) {
		Set<UUID> directVoucheredEntryIds = new HashSet<>();
		Map<UUID, RawVoucherRow> vouchersById = new LinkedHashMap<>();
		jdbcTemplate.query(
			"SELECT id, ledger_entry_id, status, batch_total_debit_krw, created_at FROM accounting_vouchers WHERE business_date = ?",
			resultSet -> {
				UUID voucherId = resultSet.getObject("id", UUID.class);
				UUID ledgerEntryId = resultSet.getObject("ledger_entry_id", UUID.class);
				Long batchTotal = resultSet.getObject("batch_total_debit_krw") != null
					? resultSet.getLong("batch_total_debit_krw")
					: null;
				OffsetDateTime createdAt = resultSet.getObject("created_at", OffsetDateTime.class);
				directVoucheredEntryIds.add(ledgerEntryId);
				vouchersById.put(voucherId, new RawVoucherRow(voucherId, ledgerEntryId, resultSet.getString("status"), batchTotal, createdAt));
			},
			businessDate
		);

		Set<UUID> batchLinkedEntryIds = new HashSet<>(jdbcTemplate.query(
			"SELECT ledger_entry_id FROM voucher_ledger_links WHERE business_date = ?",
			(resultSet, rowNum) -> resultSet.getObject("ledger_entry_id", UUID.class),
			businessDate
		));

		int unvoucheredCount = 0;
		long unvoucheredDebitKrw = 0L;
		for (RawLedgerMeta entry : entriesById.values()) {
			if ("ORIGINAL".equals(entry.entryType())
				&& !directVoucheredEntryIds.contains(entry.id())
				&& !batchLinkedEntryIds.contains(entry.id())) {
				unvoucheredCount++;
				unvoucheredDebitKrw += entry.totalDebitKrw();
			}
		}

		int deadLetterOutboxCount = countNonSentDeadLetterOutbox(vouchersById);
		return tallyVoucherStatusBuckets(
			vouchersById, entriesById, stalePendingCutoff, unvoucheredCount, unvoucheredDebitKrw, deadLetterOutboxCount
		);
	}

	private int countNonSentDeadLetterOutbox(Map<UUID, RawVoucherRow> vouchersById) {
		int count = 0;
		List<UUID> deadLetterAggregates = jdbcTemplate.query(
			"SELECT aggregate_id FROM outbox_events WHERE status = 'DEAD_LETTER'",
			(resultSet, rowNum) -> resultSet.getObject("aggregate_id", UUID.class)
		);
		for (UUID aggregateId : deadLetterAggregates) {
			RawVoucherRow voucher = vouchersById.get(aggregateId);
			if (voucher != null && !"SENT".equals(voucher.status())) {
				count++;
			}
		}
		return count;
	}

	private static VoucherOracleResult tallyVoucherStatusBuckets(
		Map<UUID, RawVoucherRow> vouchersById,
		Map<UUID, RawLedgerMeta> entriesById,
		OffsetDateTime stalePendingCutoff,
		int unvoucheredCount,
		long unvoucheredDebitKrw,
		int deadLetterOutboxCount
	) {
		long[] sentBuckets = new long[4];
		long[] pendingBuckets = new long[4];
		int pendingCount = 0;
		int stalePendingCount = 0;
		int failedCount = 0;
		int deadLetterCount = 0;

		for (RawVoucherRow voucher : vouchersById.values()) {
			RawLedgerMeta entry = entriesById.get(voucher.ledgerEntryId());
			if (entry == null) {
				continue;
			}
			long effectiveTotalKrw = voucher.batchTotalDebitKrw() != null
				? voucher.batchTotalDebitKrw()
				: entry.totalDebitKrw();
			int bucketIndex = classifyEntryBucketIndex(entry);
			switch (voucher.status()) {
				case "SENT" -> sentBuckets[bucketIndex] += effectiveTotalKrw;
				case "PENDING" -> {
					pendingCount++;
					if (!voucher.createdAt().isAfter(stalePendingCutoff)) {
						stalePendingCount++;
					}
					pendingBuckets[bucketIndex] += effectiveTotalKrw;
				}
				case "FAILED" -> failedCount++;
				case "DEAD_LETTER" -> deadLetterCount++;
				default -> {
					// No other voucher statuses exist in production
				}
			}
		}
		return new VoucherOracleResult(
			unvoucheredCount, unvoucheredDebitKrw, deadLetterOutboxCount,
			sentBuckets[0], sentBuckets[1], sentBuckets[2], sentBuckets[3],
			pendingBuckets[0], pendingBuckets[1], pendingBuckets[2], pendingBuckets[3],
			pendingCount, stalePendingCount, failedCount, deadLetterCount
		);
	}

	private static int classifyEntryBucketIndex(RawLedgerMeta entry) {
		if ("ORIGINAL".equals(entry.entryType())) {
			return 0;
		}
		if ("REVERSAL".equals(entry.entryType())) {
			return 3;
		}
		return entry.orderId() == null ? 1 : 2;
	}

	private Map<Integer, Map<String, String>> loadRuleAccountMappingsByVersion() {
		Map<Integer, Map<String, String>> result = new HashMap<>();
		jdbcTemplate.query(
			"SELECT version, rule_spec::text AS rule_json FROM tenant_settlement_rules",
			resultSet -> {
				int version = resultSet.getInt("version");
				JsonNode root = objectMapper.readTree(resultSet.getString("rule_json"));
				Map<String, String> accountMap = new HashMap<>();
				root.path("accounts").properties()
					.forEach(entry -> accountMap.put(entry.getKey(), entry.getValue().asString()));
				result.put(version, accountMap);
			}
		);
		return result;
	}

	private List<RawDailySettlementRow> loadRawDailySettlements(LocalDate fromDate, LocalDate toDate) {
		List<RawDailySettlementRow> rows = jdbcTemplate.query(
			"SELECT d.store_id, s.store_code, s.name AS store_name, d.business_date, d.platform_code, "
				+ "d.order_count, d.cancelled_count, d.gross_sales_krw, d.platform_fee_krw, "
				+ "d.royalty_fee_krw, d.delivery_fee_krw, d.coupon_hq_krw, d.coupon_store_krw, "
				+ "d.vat_amount_krw, d.net_settlement_krw "
				+ "FROM daily_store_settlements d JOIN stores s ON d.store_id = s.id "
				+ "WHERE d.business_date >= ? AND d.business_date <= ?",
			(resultSet, rowNum) -> new RawDailySettlementRow(
				resultSet.getObject("store_id", UUID.class),
				resultSet.getString("store_code"),
				resultSet.getString("store_name"),
				resultSet.getObject("business_date", LocalDate.class),
				resultSet.getString("platform_code"),
				resultSet.getInt("order_count"),
				resultSet.getInt("cancelled_count"),
				resultSet.getLong("gross_sales_krw"),
				resultSet.getLong("platform_fee_krw"),
				resultSet.getLong("royalty_fee_krw"),
				resultSet.getLong("delivery_fee_krw"),
				resultSet.getLong("coupon_hq_krw"),
				resultSet.getLong("coupon_store_krw"),
				resultSet.getLong("vat_amount_krw"),
				resultSet.getLong("net_settlement_krw")
			),
			Date.valueOf(fromDate),
			Date.valueOf(toDate)
		);
		List<RawDailySettlementRow> sorted = new ArrayList<>(rows);
		sorted.sort(Comparator.comparing(RawDailySettlementRow::businessDate).reversed()
			.thenComparing(RawDailySettlementRow::storeCode)
			.thenComparing(RawDailySettlementRow::platformCode));
		return sorted;
	}

	private List<RawLedgerEntryWithLines> loadRawLedgersSortedDesc(LocalDate fromDate, LocalDate toDate) {
		Map<UUID, List<RawLedgerLine>> linesByEntryId = new HashMap<>();
		jdbcTemplate.query(
			"SELECT ledger_entry_id, line_no, entry_side, account_code, amount_krw "
				+ "FROM ledger_lines WHERE business_date >= ? AND business_date <= ?",
			resultSet -> {
				UUID entryId = resultSet.getObject("ledger_entry_id", UUID.class);
				linesByEntryId.computeIfAbsent(entryId, ignored -> new ArrayList<>()).add(
					new RawLedgerLine(
						resultSet.getShort("line_no"),
						resultSet.getString("entry_side"),
						resultSet.getString("account_code"),
						resultSet.getLong("amount_krw")
					)
				);
			},
			Date.valueOf(fromDate),
			Date.valueOf(toDate)
		);
		linesByEntryId.values().forEach(list -> list.sort(Comparator.comparingInt(RawLedgerLine::lineNo)));

		List<RawLedgerEntryWithLines> entries = jdbcTemplate.query(
			"SELECT id, business_date, entry_type, total_debit_krw, total_credit_krw "
				+ "FROM ledger_entries WHERE business_date >= ? AND business_date <= ?",
			(resultSet, rowNum) -> {
				UUID entryId = resultSet.getObject("id", UUID.class);
				return new RawLedgerEntryWithLines(
					entryId,
					resultSet.getObject("business_date", LocalDate.class),
					resultSet.getString("entry_type"),
					resultSet.getLong("total_debit_krw"),
					resultSet.getLong("total_credit_krw"),
					List.copyOf(linesByEntryId.getOrDefault(entryId, List.of()))
				);
			},
			Date.valueOf(fromDate),
			Date.valueOf(toDate)
		);
		List<RawLedgerEntryWithLines> sorted = new ArrayList<>(entries);
		sorted.sort(Comparator.comparing(RawLedgerEntryWithLines::businessDate).reversed()
			.thenComparing(entry -> entry.id().toString(), Comparator.reverseOrder()));
		return sorted;
	}

	private record RawLedgerMeta(UUID id, int ruleVersion, String entryType, UUID orderId, long totalDebitKrw) {
	}

	private record RawLedgerLineForEntry(UUID ledgerEntryId, String entrySide, String accountCode, long amountKrw) {
	}

	private record LineAggregationResult(long ledgerNetSettlementKrw, long ledgerPlatformMovementKrw) {
	}

	private record LedgerTypeBuckets(long originalKrw, long manualAdjustmentKrw, long partialRefundKrw, long reversalKrw) {
	}

	private record RawVoucherRow(
		UUID id,
		UUID ledgerEntryId,
		String status,
		Long batchTotalDebitKrw,
		OffsetDateTime createdAt
	) {
	}

	private record VoucherOracleResult(
		int unvoucheredOriginalCount,
		long unvoucheredOriginalDebitKrw,
		int deadLetterOutboxCount,
		long sentOriginalKrw,
		long sentManualAdjustmentKrw,
		long sentPartialRefundKrw,
		long sentReversalKrw,
		long pendingOriginalKrw,
		long pendingManualAdjustmentKrw,
		long pendingPartialRefundKrw,
		long pendingReversalKrw,
		int pendingCount,
		int stalePendingCount,
		int failedCount,
		int deadLetterCount
	) {
	}

	private record RawTableOracleSnapshot(
		long activeOrderNetPaymentsKrw,
		long dailySettlementProjectionDiscrepancyKrw,
		int unvoucheredOriginalCount,
		long unvoucheredOriginalDebitKrw,
		int deadLetterOutboxCount,
		long ledgerPlatformMovementKrw,
		long ledgerOriginalKrw,
		long ledgerManualAdjustmentKrw,
		long ledgerPartialRefundKrw,
		long ledgerReversalKrw,
		long sentOriginalKrw,
		long sentManualAdjustmentKrw,
		long sentPartialRefundKrw,
		long sentReversalKrw,
		long pendingOriginalKrw,
		long pendingManualAdjustmentKrw,
		long pendingPartialRefundKrw,
		long pendingReversalKrw,
		int pendingCount,
		int stalePendingCount,
		int failedCount,
		int deadLetterCount
	) {
	}

	private record RawDailySettlementRow(
		UUID storeId,
		String storeCode,
		String storeName,
		LocalDate businessDate,
		String platformCode,
		int orderCount,
		int cancelledCount,
		long grossSalesKrw,
		long platformFeeKrw,
		long royaltyFeeKrw,
		long deliveryFeeKrw,
		long couponHqKrw,
		long couponStoreKrw,
		long vatAmountKrw,
		long netSettlementKrw
	) {
	}

	private record RawLedgerLine(short lineNo, String entrySide, String accountCode, long amountKrw) {
	}

	private record RawLedgerEntryWithLines(
		UUID id,
		LocalDate businessDate,
		String entryType,
		long totalDebitKrw,
		long totalCreditKrw,
		List<RawLedgerLine> lines
	) {
	}
}
