// ---
// title: settlebook-api/test/verification/IncrementalProjectionAndDeltaParityIntegrationTest
// description: 'PostgreSQL 18 증분·델타 테스트: 15단계 혼합 정산 이벤트 매 증분 직후 f(S_t)-f(S_{t-1}) 정확 델타 및 daily_store_settlements 10개 컬럼 전수 스크래치 재계산 0원 동치, 4090 대칭 역보정, 누진 로열티 환불 후 재계산, 다중 반올림·마감 익일 k-분할 vs 단건 일괄 환불 쌍둥이 0원 동치 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] daily_store_settlements는 ON CONFLICT DO UPDATE 증분 업서트로 누적되므로, 완료·당일취소·다회부분환불·
//   수동보정(4090 대칭 취소·비정산계정 무영향 포함)·마감후지연취소·누진로열티 구간 상승/하강이 겹칠 때
//   매 증분 단계 t에서 f(S_t) - f(S_{t-1}) == Δ_t 및 f(S_t) == scratchRecompute(S_t)를 실제 PostgreSQL 18에서 증명해야 한다.
// [동작] (1) 15단계 혼합 스트림 매 단계마다 대상 버킷의 10개 컬럼 증분 델타, 비대상 버킷 0원 불변, 원시 테이블 스크래치 10컬럼 동치,
//   부분환불 후 누진 로열티 재산정(1,865원), 4090 차변/대변 대칭 상쇄, 마감 영업일 불변성을 단언한다.
//   (2) 쌍둥이 매장(분할 vs 일괄)에서 HALF_UP·FLOOR_KRW·CEIL_KRW, REDUCE_SUPPLY·PROMOTION_EXPENSE, 마감 후 익일 부분환불까지
//   10개 프로젝션 컬럼·계정별 원장 잔액·환불 이벤트 합계·주문 상태가 0원 오차로 일치함을 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*IncrementalProjectionAndDeltaParityIntegrationTest*'로 검증한다.
// [한계] 단일 테넌트 순차 이벤트 스트림 기준이며 다중 스레드 동시 경합은 DeterministicFaultAndConcurrencySimulationTest가 검증한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.reconciliation.infra.ReconciliationAggregationRepository;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.security.crypto.password.PasswordEncoder;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class IncrementalProjectionAndDeltaParityIntegrationTest {

	private static final Instant SEED_TIME = Instant.parse("2026-12-01T00:00:00Z");
	private static final LocalDate DAY_ONE = LocalDate.of(2026, 12, 12);
	private static final LocalDate DAY_TWO = LocalDate.of(2026, 12, 13);

	@Autowired private TenantRepository tenantRepository;
	@Autowired private StoreRepository storeRepository;
	@Autowired private UserRepository userRepository;
	@Autowired private PasswordEncoder passwordEncoder;
	@Autowired private TenantRuleService tenantRuleService;
	@Autowired private TenantTransactionExecutor tenantTransactionExecutor;
	@Autowired private DeliveryEventIngestionService ingestionService;
	@Autowired private OrderService orderService;
	@Autowired private AccountingPeriodService accountingPeriodService;
	@Autowired private ReconciliationAggregationRepository reconciliationAggregationRepository;
	@Autowired private ReconciliationService reconciliationService;
	@Autowired private JdbcTemplate jdbcTemplate;

	// =========================================================================
	// Test 1: 15-Step Mixed Stream Incremental Delta & Scratch 10-Column Parity
	// =========================================================================

	@Test
	void everyIncrementalMutationStepMatchesExactStepDeltaAndFullScratchRecomputationAcrossAllTenColumns() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		UUID tenantId = UUID.randomUUID();
		UUID storeId = UUID.randomUUID();
		UUID actorUserId = UUID.randomUUID();
		String storeCode = "INC-ST-" + suffix;
		String actorEmail = "inc-admin-" + suffix + "@settlebook.test";

		VerificationFixtureSupport.seedTenantWithStoresAndAdmin(
			fixtureDependencies(),
			tenantId,
			"inc-delta-" + suffix,
			"Incremental Delta Tenant " + suffix,
			List.of(new VerificationFixtureSupport.StoreSeed(storeId, storeCode, "증분 검증 매장", "223-45-67890")),
			actorUserId,
			actorEmail,
			SEED_TIME
		);

		SettlementRuleSpec.AccountCodeMapping accounts = new SettlementRuleSpec.AccountCodeMapping(
			"1085", "4105", "4115", "2555", "2515", "8315", "8325", "2525", "8155", "8165"
		);
		SettlementRuleSpec progressiveRule = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			true,
			new SettlementRuleSpec.CouponPolicy(4000, 4000, 2000, SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				true,
				List.of(
					new SettlementRuleSpec.RoyaltyTier(50_000L, 200),
					new SettlementRuleSpec.RoyaltyTier(120_000L, 350)
				),
				500
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			accounts
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-12-01T00:00:00Z"), progressiveRule, actorEmail);

		Map<ProjectionBucketKey, ProjectionTenColumns> previousSnapshot = Map.of();

		// Steps 1..5: Progressive royalty crossings up, same-day cancel down, and re-crossing up
		previousSnapshot = runProgressiveOrderAndCancelSteps(
			tenantId, storeId, storeCode, suffix, accounts, previousSnapshot
		);

		// Steps 6..8: 3-chunk partial refund exhausting Order #1 (reduces MTD royalty sales from 143,000 -> 111,000)
		previousSnapshot = runThreeChunkPartialRefundSteps(
			tenantId, storeId, actorEmail, suffix, accounts, previousSnapshot
		);

		// Steps 9..13: Manual adjustments including 4090 DEBIT + reversing 4090 CREDIT symmetry and zero-impact non-settlement accounts
		Map<ProjectionBucketKey, ProjectionTenColumns> frozenDayOneSnapshot = runManualAdjustmentSymmetrySteps(
			tenantId, storeId, actorUserId, actorEmail, suffix, accounts, previousSnapshot
		);

		// Step 14: Close Day 1 and post Day 2 Order #5 -> MTD post-refund = 111,000 -> 9,000@350bps(315) + 31,000@500bps(1,550) = 1,865 KRW
		VerificationFixtureSupport.markAllVouchersSentForDate(
			tenantTransactionExecutor, jdbcTemplate, tenantId, DAY_ONE, "ERP-INC-"
		);
		accountingPeriodService.closePeriod(tenantId, actorUserId, actorEmail, "TENANT_ADMIN", DAY_ONE, "Close Day 1");

		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "INC-E14-" + suffix, "INC-O5-" + suffix, "ORDER_COMPLETED", storeCode,
			"2026-12-13T10:00:00+09:00", 40_000L, 3_000L, 0L, 0L, 0L, 0L, 0L
		));
		Map<ProjectionBucketKey, ProjectionTenColumns> step14Snapshot = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 14: Day 2 Order #5 post-refund progressive royalty", List.of(DAY_ONE, DAY_TWO)
		);
		ProjectionBucketKey dayTwoBaeminBucket = new ProjectionBucketKey(storeId, DAY_TWO, "BAEMIN_SIM");
		assertOnlyTargetBucketChanged(frozenDayOneSnapshot, step14Snapshot, dayTwoBaeminBucket);
		assertThat(step14Snapshot.get(dayTwoBaeminBucket).royaltyFeeKrw())
			.as("Post-partial-refund MTD=111,000 must compute exact 9,000*350bps + 31,000*500bps = 1,865 KRW")
			.isEqualTo(1_865L);

		// Step 15: Late cancellation of Day 1 Order #3 -> routes to Day 2 while closed Day 1 stays bit-for-bit frozen
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"COUPANG_EATS_SIM", "INC-E15-" + suffix, "INC-O3-" + suffix, "ORDER_CANCELLED", storeCode,
			"2026-12-13T11:30:00+09:00", 70_000L, 4_000L, 0L, 0L, 0L, 5_000L, 10_000L
		));
		Map<ProjectionBucketKey, ProjectionTenColumns> finalSnapshot = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 15: Late cancel of Day 1 Order #3 routed to Day 2", List.of(DAY_ONE, DAY_TWO)
		);
		assertOnlyTargetBucketChanged(step14Snapshot, finalSnapshot, new ProjectionBucketKey(storeId, DAY_TWO, "COUPANG_EATS_SIM"));

		for (Map.Entry<ProjectionBucketKey, ProjectionTenColumns> dayOneEntry : frozenDayOneSnapshot.entrySet()) {
			assertThat(finalSnapshot.get(dayOneEntry.getKey()))
				.as("Closed Day 1 projection bucket %s must stay immutable after late cancellation", dayOneEntry.getKey())
				.isEqualTo(dayOneEntry.getValue());
		}

		assertTwoStageReconciliationConvergence(tenantId);
	}

	// =========================================================================
	// Test 2: k-Chunk Incremental Partial Refund == Twin Lump-Sum Refund (0 KRW)
	//         across HALF_UP / FLOOR_KRW / CEIL_KRW, REDUCE_SUPPLY / PROMOTION_EXPENSE,
	//         and Next-Day Post-Close Partial Refund on Real PostgreSQL 18
	// =========================================================================

	@Test
	void kChunkIncrementalPartialRefundsMatchTwinLumpSumRefundsAcrossRoundingModesAndPostCloseDay() {
		verifyTwinPartialRefundParity(
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY,
			false
		);
		verifyTwinPartialRefundParity(
			SettlementRuleSpec.RoundingMode.FLOOR_KRW,
			SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE,
			false
		);
		verifyTwinPartialRefundParity(
			SettlementRuleSpec.RoundingMode.CEIL_KRW,
			SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY,
			true
		);
	}

	private void verifyTwinPartialRefundParity(
		SettlementRuleSpec.RoundingMode roundingMode,
		SettlementRuleSpec.VatCouponTreatment vatTreatment,
		boolean refundOnClosedNextDay
	) {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		UUID tenantId = UUID.randomUUID();
		UUID incrementalStoreId = UUID.randomUUID();
		UUID lumpSumStoreId = UUID.randomUUID();
		UUID actorUserId = UUID.randomUUID();
		String incrementalStoreCode = "TWIN-INC-" + suffix;
		String lumpSumStoreCode = "TWIN-LMP-" + suffix;
		String actorEmail = "twin-admin-" + suffix + "@settlebook.test";

		VerificationFixtureSupport.seedTenantWithStoresAndAdmin(
			fixtureDependencies(),
			tenantId,
			"twin-refund-" + suffix,
			"Twin Refund Tenant " + suffix,
			List.of(
				new VerificationFixtureSupport.StoreSeed(incrementalStoreId, incrementalStoreCode, "분할 환불 쌍둥이점", "323-45-67890"),
				new VerificationFixtureSupport.StoreSeed(lumpSumStoreId, lumpSumStoreCode, "일괄 환불 쌍둥이점", "323-45-67891")
			),
			actorUserId,
			actorEmail,
			SEED_TIME
		);

		SettlementRuleSpec ruleSpec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			true,
			new SettlementRuleSpec.CouponPolicy(5000, 5000, 0, vatTreatment),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 350, 0L, true, List.of(), 0),
			roundingMode,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-12-01T00:00:00Z"), ruleSpec, actorEmail);

		// Pair A: 100% full refund across 5 uneven chunks vs 1 lump sum (netPayment = 37,777)
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "TW-A-INC-" + suffix, "TW-ORD-A-INC-" + suffix, "ORDER_COMPLETED", incrementalStoreCode,
			"2026-12-12T10:00:00+09:00", 37_777L, 3_333L, 0L, 1_111L, 2_222L, 0L, 4_444L
		));
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "TW-A-LMP-" + suffix, "TW-ORD-A-LMP-" + suffix, "ORDER_COMPLETED", lumpSumStoreCode,
			"2026-12-12T10:00:00+09:00", 37_777L, 3_333L, 0L, 1_111L, 2_222L, 0L, 4_444L
		));
		// Pair B: Partial refund < 100% (25,000 via 3 chunks vs 1 lump sum; netPayment = 46,000)
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"COUPANG_EATS_SIM", "TW-B-INC-" + suffix, "TW-ORD-B-INC-" + suffix, "ORDER_COMPLETED", incrementalStoreCode,
			"2026-12-12T11:00:00+09:00", 45_555L, 3_000L, 0L, 1_000L, 1_555L, 0L, 5_000L
		));
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"COUPANG_EATS_SIM", "TW-B-LMP-" + suffix, "TW-ORD-B-LMP-" + suffix, "ORDER_COMPLETED", lumpSumStoreCode,
			"2026-12-12T11:00:00+09:00", 45_555L, 3_000L, 0L, 1_000L, 1_555L, 0L, 5_000L
		));

		LocalDate refundDate = DAY_ONE;
		if (refundOnClosedNextDay) {
			VerificationFixtureSupport.markAllVouchersSentForDate(
				tenantTransactionExecutor, jdbcTemplate, tenantId, DAY_ONE, "ERP-TW-"
			);
			accountingPeriodService.closePeriod(tenantId, actorUserId, actorEmail, "TENANT_ADMIN", DAY_ONE, "Close before next-day refund");
			refundDate = DAY_TWO;
		}

		UUID orderAIncId = VerificationFixtureSupport.findOrderIdByExternalId(tenantTransactionExecutor, jdbcTemplate, tenantId, "TW-ORD-A-INC-" + suffix);
		UUID orderALumpId = VerificationFixtureSupport.findOrderIdByExternalId(tenantTransactionExecutor, jdbcTemplate, tenantId, "TW-ORD-A-LMP-" + suffix);
		UUID orderBIncId = VerificationFixtureSupport.findOrderIdByExternalId(tenantTransactionExecutor, jdbcTemplate, tenantId, "TW-ORD-B-INC-" + suffix);
		UUID orderBLumpId = VerificationFixtureSupport.findOrderIdByExternalId(tenantTransactionExecutor, jdbcTemplate, tenantId, "TW-ORD-B-LMP-" + suffix);

		long[] fullChunks = {3_333L, 7_777L, 11_111L, 12_222L, 3_334L};
		for (int index = 0; index < fullChunks.length; index++) {
			orderService.createPartialRefund(tenantId, actorEmail, orderAIncId,
				new OrderService.CreatePartialRefundCommand(refundDate, fullChunks[index], "전액 분할 " + (index + 1), "tw-a-inc-" + index + "-" + suffix));
		}
		orderService.createPartialRefund(tenantId, actorEmail, orderALumpId,
			new OrderService.CreatePartialRefundCommand(refundDate, 37_777L, "전액 일괄", "tw-a-lmp-" + suffix));

		long[] partialChunks = {4_111L, 8_222L, 12_667L};
		for (int index = 0; index < partialChunks.length; index++) {
			orderService.createPartialRefund(tenantId, actorEmail, orderBIncId,
				new OrderService.CreatePartialRefundCommand(refundDate, partialChunks[index], "부분 분할 " + (index + 1), "tw-b-inc-" + index + "-" + suffix));
		}
		orderService.createPartialRefund(tenantId, actorEmail, orderBLumpId,
			new OrderService.CreatePartialRefundCommand(refundDate, 25_000L, "부분 일괄", "tw-b-lmp-" + suffix));

		LocalDate checkDate = refundDate;
		tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			for (String platformCode : List.of("BAEMIN_SIM", "COUPANG_EATS_SIM")) {
				assertThat(loadSingleProjection(incrementalStoreId, checkDate, platformCode))
					.as("10-column parity (%s/%s, refundDate=%s, platform=%s)", roundingMode, vatTreatment, checkDate, platformCode)
					.isEqualTo(loadSingleProjection(lumpSumStoreId, checkDate, platformCode));
			}
			assertThat(loadSignedLedgerBalancesByAccount(incrementalStoreId, checkDate))
				.isEqualTo(loadSignedLedgerBalancesByAccount(lumpSumStoreId, checkDate));
			assertThat(loadRefundEventTotals(incrementalStoreId, checkDate))
				.isEqualTo(loadRefundEventTotals(lumpSumStoreId, checkDate));
			assertThat(loadOrderStatus(orderAIncId)).isEqualTo(loadOrderStatus(orderALumpId)).isEqualTo("CANCELLED");
			assertThat(loadOrderStatus(orderBIncId)).isEqualTo(loadOrderStatus(orderBLumpId)).isEqualTo("PARTIALLY_CANCELLED");
			assertThat(reconciliationAggregationRepository.sumDailySettlementProjectionDiscrepancy(checkDate).amountKrw())
				.isZero();
			return null;
		});
	}

	// =========================================================================
	// Modular Step Drivers for Test 1
	// =========================================================================

	private Map<ProjectionBucketKey, ProjectionTenColumns> runProgressiveOrderAndCancelSteps(
		UUID tenantId,
		UUID storeId,
		String storeCode,
		String suffix,
		SettlementRuleSpec.AccountCodeMapping accounts,
		Map<ProjectionBucketKey, ProjectionTenColumns> initialSnapshot
	) {
		ProjectionBucketKey baeminBucket = new ProjectionBucketKey(storeId, DAY_ONE, "BAEMIN_SIM");
		ProjectionBucketKey coupangBucket = new ProjectionBucketKey(storeId, DAY_ONE, "COUPANG_EATS_SIM");
		ProjectionBucketKey yogiyoBucket = new ProjectionBucketKey(storeId, DAY_ONE, "YOGIYO_SIM");

		// Step 1: Order #1 inside Tier 1 (royalty base = 32,000 -> 640 KRW)
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "INC-E1-" + suffix, "INC-O1-" + suffix, "ORDER_COMPLETED", storeCode,
			"2026-12-12T10:00:00+09:00", 35_000L, 3_000L, 0L, 2_000L, 1_000L, 0L, 5_000L
		));
		Map<ProjectionBucketKey, ProjectionTenColumns> step1 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 1: Order #1 Tier 1", List.of(DAY_ONE)
		);
		assertOnlyTargetBucketChanged(initialSnapshot, step1, baeminBucket);
		assertThat(step1.get(baeminBucket).royaltyFeeKrw()).isEqualTo(640L);

		// Step 2: Order #2 crosses Tier 1 -> Tier 2 (780 KRW)
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "INC-E2-" + suffix, "INC-O2-" + suffix, "ORDER_COMPLETED", storeCode,
			"2026-12-12T11:00:00+09:00", 30_000L, 2_500L, 0L, 0L, 0L, 0L, 0L
		));
		Map<ProjectionBucketKey, ProjectionTenColumns> step2 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 2: Order #2 Tier 1->2", List.of(DAY_ONE)
		);
		assertOnlyTargetBucketChanged(step1, step2, baeminBucket);
		assertThat(step2.get(baeminBucket).royaltyFeeKrw() - step1.get(baeminBucket).royaltyFeeKrw()).isEqualTo(780L);

		// Step 3: Order #3 crosses Tier 2 -> Tier 3 (2,430 KRW)
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"COUPANG_EATS_SIM", "INC-E3-" + suffix, "INC-O3-" + suffix, "ORDER_COMPLETED", storeCode,
			"2026-12-12T12:00:00+09:00", 70_000L, 4_000L, 0L, 0L, 0L, 5_000L, 10_000L
		));
		Map<ProjectionBucketKey, ProjectionTenColumns> step3 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 3: Order #3 Tier 2->3", List.of(DAY_ONE)
		);
		assertOnlyTargetBucketChanged(step2, step3, coupangBucket);
		assertThat(step3.get(coupangBucket).royaltyFeeKrw()).isEqualTo(2_430L);

		// Step 4: Same-day full cancellation of Order #2 -> exact negative delta on BAEMIN bucket
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"BAEMIN_SIM", "INC-E4-" + suffix, "INC-O2-" + suffix, "ORDER_CANCELLED", storeCode,
			"2026-12-12T13:00:00+09:00", 30_000L, 2_500L, 0L, 0L, 0L, 0L, 0L
		));
		Map<ProjectionBucketKey, ProjectionTenColumns> step4 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 4: Order #2 same-day cancel", List.of(DAY_ONE)
		);
		assertExactStepDelta(
			step3,
			step4,
			baeminBucket,
			new ProjectionTenColumns(
				0,
				1,
				-(step2.get(baeminBucket).grossSalesKrw() - step1.get(baeminBucket).grossSalesKrw()),
				-(step2.get(baeminBucket).platformFeeKrw() - step1.get(baeminBucket).platformFeeKrw()),
				-(step2.get(baeminBucket).royaltyFeeKrw() - step1.get(baeminBucket).royaltyFeeKrw()),
				-(step2.get(baeminBucket).deliveryFeeKrw() - step1.get(baeminBucket).deliveryFeeKrw()),
				-(step2.get(baeminBucket).couponHqKrw() - step1.get(baeminBucket).couponHqKrw()),
				-(step2.get(baeminBucket).couponStoreKrw() - step1.get(baeminBucket).couponStoreKrw()),
				-(step2.get(baeminBucket).vatAmountKrw() - step1.get(baeminBucket).vatAmountKrw()),
				-(step2.get(baeminBucket).netSettlementKrw() - step1.get(baeminBucket).netSettlementKrw())
			)
		);

		// Step 5: Order #4 from post-cancel MTD=98,000 -> 22,000@350bps + 23,000@500bps = 1,920 KRW
		VerificationFixtureSupport.ingestOrderWebhook(ingestionService, tenantId, new VerificationFixtureSupport.WebhookOrderFixture(
			"YOGIYO_SIM", "INC-E5-" + suffix, "INC-O4-" + suffix, "ORDER_COMPLETED", storeCode,
			"2026-12-12T14:00:00+09:00", 45_000L, 3_000L, 0L, 0L, 0L, 0L, 0L
		));
		Map<ProjectionBucketKey, ProjectionTenColumns> step5 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 5: Order #4 post-cancel Tier 2->3", List.of(DAY_ONE)
		);
		assertOnlyTargetBucketChanged(step4, step5, yogiyoBucket);
		assertThat(step5.get(yogiyoBucket).royaltyFeeKrw()).isEqualTo(1_920L);
		return step5;
	}

	private Map<ProjectionBucketKey, ProjectionTenColumns> runThreeChunkPartialRefundSteps(
		UUID tenantId,
		UUID storeId,
		String actorEmail,
		String suffix,
		SettlementRuleSpec.AccountCodeMapping accounts,
		Map<ProjectionBucketKey, ProjectionTenColumns> previousSnapshot
	) {
		ProjectionBucketKey baeminBucket = new ProjectionBucketKey(storeId, DAY_ONE, "BAEMIN_SIM");
		UUID orderOneId = VerificationFixtureSupport.findOrderIdByExternalId(
			tenantTransactionExecutor, jdbcTemplate, tenantId, "INC-O1-" + suffix
		);

		orderService.createPartialRefund(tenantId, actorEmail, orderOneId,
			new OrderService.CreatePartialRefundCommand(DAY_ONE, 10_000L, "부분환불 1단계", "inc-pr-1-" + suffix));
		Map<ProjectionBucketKey, ProjectionTenColumns> step6 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 6: Partial refund chunk 1", List.of(DAY_ONE)
		);
		assertOnlyTargetBucketChanged(previousSnapshot, step6, baeminBucket);
		assertThat(step6.get(baeminBucket).grossSalesKrw() - previousSnapshot.get(baeminBucket).grossSalesKrw())
			.isEqualTo(-10_000L);
		assertThat(step6.get(baeminBucket).deliveryFeeKrw() - previousSnapshot.get(baeminBucket).deliveryFeeKrw())
			.isZero();

		orderService.createPartialRefund(tenantId, actorEmail, orderOneId,
			new OrderService.CreatePartialRefundCommand(DAY_ONE, 23_000L, "부분환불 2단계(상품소진+배달비진입)", "inc-pr-2-" + suffix));
		Map<ProjectionBucketKey, ProjectionTenColumns> step7 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 7: Partial refund chunk 2", List.of(DAY_ONE)
		);
		assertOnlyTargetBucketChanged(step6, step7, baeminBucket);
		assertThat(step7.get(baeminBucket).grossSalesKrw() - step6.get(baeminBucket).grossSalesKrw()).isEqualTo(-22_000L);
		assertThat(step7.get(baeminBucket).deliveryFeeKrw() - step6.get(baeminBucket).deliveryFeeKrw()).isEqualTo(-1_000L);

		OrderService.PartialRefundResultView finalRefund = orderService.createPartialRefund(tenantId, actorEmail, orderOneId,
			new OrderService.CreatePartialRefundCommand(DAY_ONE, 2_000L, "부분환불 3단계(전액마감)", "inc-pr-3-" + suffix));
		assertThat(finalRefund.orderStatus()).isEqualTo("CANCELLED");
		assertThat(finalRefund.remainingRefundableKrw()).isZero();
		Map<ProjectionBucketKey, ProjectionTenColumns> step8 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 8: Partial refund chunk 3 (100% cancelled)", List.of(DAY_ONE)
		);
		assertExactStepDelta(
			step7, step8, baeminBucket,
			new ProjectionTenColumns(0, 1, 0L, 0L, 0L, -2_000L, 0L, 0L, 0L, 0L)
		);
		return step8;
	}

	private Map<ProjectionBucketKey, ProjectionTenColumns> runManualAdjustmentSymmetrySteps(
		UUID tenantId,
		UUID storeId,
		UUID actorUserId,
		String actorEmail,
		String suffix,
		SettlementRuleSpec.AccountCodeMapping accounts,
		Map<ProjectionBucketKey, ProjectionTenColumns> previousSnapshot
	) {
		ProjectionBucketKey manualBucket = new ProjectionBucketKey(storeId, DAY_ONE, "MANUAL_ADJUSTMENT");

		// Step 9: DEBIT commission / CREDIT receivable
		accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeId, DAY_ONE,
				accounts.platformCommissionExpense(), "지급수수료(배달플랫폼)",
				accounts.platformReceivable(), "배달플랫폼 미수금",
				4_500L, "증분 수동 보정 1차", "inc-adj-1-" + suffix, null
			)
		);
		Map<ProjectionBucketKey, ProjectionTenColumns> step9 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 9: Manual adjustment 1", List.of(DAY_ONE)
		);
		assertExactStepDelta(
			previousSnapshot,
			step9,
			manualBucket,
			new ProjectionTenColumns(0, 0, 0L, 4_500L, 0L, 0L, 0L, 0L, 0L, -4_500L)
		);

		// Step 10: DEBIT receivable / CREDIT taxableSales
		accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeId, DAY_ONE,
				accounts.platformReceivable(), "배달플랫폼 미수금",
				accounts.taxableSales(), "배달매출(과세)",
				7_200L, "증분 수동 보정 2차(UPSERT 누적)", "inc-adj-2-" + suffix, null
			)
		);
		Map<ProjectionBucketKey, ProjectionTenColumns> step10 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 10: Manual adjustment 2 UPSERT", List.of(DAY_ONE)
		);
		assertExactStepDelta(step9, step10, manualBucket, new ProjectionTenColumns(0, 0, 7_200L, 0L, 0L, 0L, 0L, 0L, 0L, 7_200L));

		// Step 11 & 12: DEBIT 4090 / CREDIT receivable followed by exact reversing DEBIT receivable / CREDIT 4090 -> exact 0 KRW net delta!
		accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeId, DAY_ONE,
				SettlementCalculationEngine.SALES_ALLOWANCE_ACCOUNT_CODE, "매출에누리",
				accounts.platformReceivable(), "배달플랫폼 미수금",
				3_100L, "4090 매출에누리 보정", "inc-adj-4090-dr-" + suffix, null
			)
		);
		Map<ProjectionBucketKey, ProjectionTenColumns> step11 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 11: Manual adjustment DEBIT 4090", List.of(DAY_ONE)
		);
		assertExactStepDelta(step10, step11, manualBucket, new ProjectionTenColumns(0, 0, -3_100L, 0L, 0L, 0L, 0L, 0L, 0L, -3_100L));

		accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeId, DAY_ONE,
				accounts.platformReceivable(), "배달플랫폼 미수금",
				SettlementCalculationEngine.SALES_ALLOWANCE_ACCOUNT_CODE, "매출에누리",
				3_100L, "4090 매출에누리 대칭 역보정", "inc-adj-4090-cr-" + suffix, null
			)
		);
		Map<ProjectionBucketKey, ProjectionTenColumns> step12 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 12: Manual adjustment CREDIT 4090 symmetry", List.of(DAY_ONE)
		);
		assertExactStepDelta(step11, step12, manualBucket, new ProjectionTenColumns(0, 0, 3_100L, 0L, 0L, 0L, 0L, 0L, 0L, 3_100L));
		assertThat(step12).isEqualTo(step10);

		// Step 13: Non-settlement accounts (9901 / 9902) -> zero impact on daily_store_settlements
		accountingPeriodService.createManualAdjustment(
			tenantId, actorUserId, actorEmail, "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeId, DAY_ONE,
				"9901", "기타비정산차변",
				"9902", "기타비정산대변",
				9_900L, "비정산 계정 재분류", "inc-adj-noop-" + suffix, null
			)
		);
		Map<ProjectionBucketKey, ProjectionTenColumns> step13 = assertIncrementalMatchesScratch(
			tenantId, accounts, "Step 13: Non-settlement manual adjustment zero projection impact", List.of(DAY_ONE)
		);
		assertThat(step13).isEqualTo(step12);
		return step13;
	}

	private void assertTwoStageReconciliationConvergence(UUID tenantId) {
		ReconciliationService.ReconciliationRunView reconciliationDay1 = reconciliationService.runReconciliation(tenantId, DAY_ONE);
		assertThat(reconciliationDay1.status()).isEqualTo("MATCHED");
		assertThat(reconciliationDay1.discrepancyKrw()).isZero();
		assertThat(reconciliationDay1.details().get("alertable")).isEqualTo(false);

		ReconciliationService.ReconciliationRunView reconciliationDay2Pending = reconciliationService.runReconciliation(tenantId, DAY_TWO);
		assertThat(reconciliationDay2Pending.details().get("platformVsLedgerDiscrepancyKrw")).isEqualTo(0L);
		assertThat(reconciliationDay2Pending.details().get("dailySettlementProjectionDiscrepancyKrw")).isEqualTo(0L);
		assertThat(reconciliationDay2Pending.details().get("unexplainedLedgerVsErpDriftKrw")).isEqualTo(0L);
		assertThat(reconciliationDay2Pending.details().get("alertable")).isEqualTo(false);

		VerificationFixtureSupport.markAllVouchersSentForDate(
			tenantTransactionExecutor, jdbcTemplate, tenantId, DAY_TWO, "ERP-INC-"
		);
		ReconciliationService.ReconciliationRunView reconciliationDay2Sent = reconciliationService.runReconciliation(tenantId, DAY_TWO);
		assertThat(reconciliationDay2Sent.status()).isEqualTo("MATCHED");
		assertThat(reconciliationDay2Sent.discrepancyKrw()).isZero();
		assertThat(reconciliationDay2Sent.details().get("alertable")).isEqualTo(false);
	}

	private static void assertOnlyTargetBucketChanged(
		Map<ProjectionBucketKey, ProjectionTenColumns> previousSnapshot,
		Map<ProjectionBucketKey, ProjectionTenColumns> currentSnapshot,
		ProjectionBucketKey targetBucket
	) {
		assertThat(currentSnapshot).containsKey(targetBucket);
		for (ProjectionBucketKey key : previousSnapshot.keySet()) {
			if (!key.equals(targetBucket)) {
				assertThat(currentSnapshot.get(key))
					.as("Untouched bucket %s must not change when mutating %s", key, targetBucket)
					.isEqualTo(previousSnapshot.get(key));
			}
		}
		for (ProjectionBucketKey key : currentSnapshot.keySet()) {
			if (!key.equals(targetBucket)) {
				assertThat(previousSnapshot).containsKey(key);
			}
		}
	}

	private static void assertExactStepDelta(
		Map<ProjectionBucketKey, ProjectionTenColumns> beforeSnapshot,
		Map<ProjectionBucketKey, ProjectionTenColumns> afterSnapshot,
		ProjectionBucketKey targetBucket,
		ProjectionTenColumns expectedDelta
	) {
		assertOnlyTargetBucketChanged(beforeSnapshot, afterSnapshot, targetBucket);
		ProjectionTenColumns before = beforeSnapshot.getOrDefault(targetBucket, ProjectionTenColumns.ZERO);
		ProjectionTenColumns after = afterSnapshot.getOrDefault(targetBucket, ProjectionTenColumns.ZERO);
		ProjectionTenColumns actualDelta = after.minus(before);
		assertThat(actualDelta)
			.as("Exact 10-column incremental delta f(S_t) - f(S_{t-1}) for bucket %s", targetBucket)
			.isEqualTo(expectedDelta);
	}

	// =========================================================================
	// Modular Scratch Recomputer (Reads ONLY Raw Tables, NEVER daily_store_settlements)
	// =========================================================================

	private Map<ProjectionBucketKey, ProjectionTenColumns> assertIncrementalMatchesScratch(
		UUID tenantId,
		SettlementRuleSpec.AccountCodeMapping accounts,
		String stepLabel,
		List<LocalDate> activeDates
	) {
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			Map<ProjectionBucketKey, ProjectionTenColumns> persisted = loadAllPersistedProjections();
			Map<ProjectionBucketKey, ProjectionTenColumns> recomputed = recomputeProjectionsFromScratch(accounts);
			assertThat(persisted)
				.as("[%s] daily_store_settlements must match full scratch recomputation across ALL 10 columns", stepLabel)
				.isEqualTo(recomputed);
			for (LocalDate businessDate : activeDates) {
				assertThat(reconciliationAggregationRepository.sumDailySettlementProjectionDiscrepancy(businessDate).amountKrw())
					.as("[%s] Tier-1 projection discrepancy on %s must be 0 KRW", stepLabel, businessDate)
					.isZero();
			}
			return persisted;
		});
	}

	private Map<ProjectionBucketKey, ProjectionTenColumns> recomputeProjectionsFromScratch(
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		Map<UUID, RawOrderInfo> ordersById = loadRawOrdersById();
		Map<LedgerEntryKey, List<RawLine>> linesByEntry = loadRawLedgerLinesByEntry();
		Map<String, RawRefundEventInfo> refundEventsByIdempotencyKey = loadRawRefundEventsByIdempotencyKey();
		Map<UUID, Long> cumulativeRefundByOrder = new HashMap<>();
		Map<ProjectionBucketKey, MutableProjectionAccumulator> buckets = new TreeMap<>();

		jdbcTemplate.query(
			"SELECT id, store_id, order_id, business_date, entry_type, idempotency_key "
				+ "FROM ledger_entries ORDER BY posted_at ASC, id ASC",
			resultSet -> {
				UUID entryId = resultSet.getObject("id", UUID.class);
				UUID storeId = resultSet.getObject("store_id", UUID.class);
				UUID orderId = resultSet.getObject("order_id", UUID.class);
				LocalDate businessDate = resultSet.getObject("business_date", LocalDate.class);
				String entryType = resultSet.getString("entry_type");
				String idempotencyKey = resultSet.getString("idempotency_key");
				List<RawLine> lines = linesByEntry.getOrDefault(new LedgerEntryKey(entryId, businessDate), List.of());

				applyRawLedgerEntryToBuckets(
					buckets,
					accounts,
					ordersById,
					refundEventsByIdempotencyKey,
					cumulativeRefundByOrder,
					new RawEntryHeader(storeId, orderId, businessDate, entryType, idempotencyKey),
					lines
				);
			}
		);

		Map<ProjectionBucketKey, ProjectionTenColumns> immutableResult = new TreeMap<>();
		buckets.forEach((key, accumulator) -> immutableResult.put(key, accumulator.toImmutable()));
		return immutableResult;
	}

	private static void applyRawLedgerEntryToBuckets(
		Map<ProjectionBucketKey, MutableProjectionAccumulator> buckets,
		SettlementRuleSpec.AccountCodeMapping accounts,
		Map<UUID, RawOrderInfo> ordersById,
		Map<String, RawRefundEventInfo> refundEventsByIdempotencyKey,
		Map<UUID, Long> cumulativeRefundByOrder,
		RawEntryHeader entryHeader,
		List<RawLine> lines
	) {
		if ("ORIGINAL".equals(entryHeader.entryType())) {
			applyOriginalEntry(buckets, accounts, ordersById.get(entryHeader.orderId()), entryHeader, lines);
		} else if ("REVERSAL".equals(entryHeader.entryType())) {
			applyReversalEntry(buckets, accounts, ordersById.get(entryHeader.orderId()), entryHeader, lines);
		} else if ("ADJUSTMENT".equals(entryHeader.entryType()) && entryHeader.orderId() != null) {
			applyPartialRefundEntry(
				buckets,
				accounts,
				ordersById.get(entryHeader.orderId()),
				refundEventsByIdempotencyKey.get(entryHeader.idempotencyKey()),
				cumulativeRefundByOrder,
				entryHeader,
				lines
			);
		} else if ("ADJUSTMENT".equals(entryHeader.entryType())) {
			applyManualAdjustmentEntry(buckets, accounts, entryHeader, lines);
		}
	}

	private static void applyOriginalEntry(
		Map<ProjectionBucketKey, MutableProjectionAccumulator> buckets,
		SettlementRuleSpec.AccountCodeMapping accounts,
		RawOrderInfo order,
		RawEntryHeader entryHeader,
		List<RawLine> lines
	) {
		MutableProjectionAccumulator accumulator = buckets.computeIfAbsent(
			new ProjectionBucketKey(entryHeader.storeId(), entryHeader.businessDate(), order.platformCode()),
			ignored -> new MutableProjectionAccumulator()
		);
		accumulator.orderCount += 1;
		accumulator.grossSalesKrw += order.grossAmountKrw();
		accumulator.platformFeeKrw += sumAccountSigned(lines, accounts.platformCommissionExpense());
		accumulator.royaltyFeeKrw += sumAccountSigned(lines, accounts.royaltyExpense());
		accumulator.deliveryFeeKrw += order.deliveryFeeKrw();
		accumulator.couponHqKrw += order.hqCouponKrw();
		accumulator.couponStoreKrw += order.storeCouponKrw();
		accumulator.vatAmountKrw += -sumAccountSigned(lines, accounts.vatPayable());
		accumulator.netSettlementKrw += sumNetSettlementFromLines(lines, accounts);
	}

	private static void applyReversalEntry(
		Map<ProjectionBucketKey, MutableProjectionAccumulator> buckets,
		SettlementRuleSpec.AccountCodeMapping accounts,
		RawOrderInfo order,
		RawEntryHeader entryHeader,
		List<RawLine> lines
	) {
		MutableProjectionAccumulator accumulator = buckets.computeIfAbsent(
			new ProjectionBucketKey(entryHeader.storeId(), entryHeader.businessDate(), order.platformCode()),
			ignored -> new MutableProjectionAccumulator()
		);
		accumulator.cancelledCount += 1;
		accumulator.grossSalesKrw -= order.grossAmountKrw();
		accumulator.platformFeeKrw += sumAccountSigned(lines, accounts.platformCommissionExpense());
		accumulator.royaltyFeeKrw += sumAccountSigned(lines, accounts.royaltyExpense());
		accumulator.deliveryFeeKrw -= order.deliveryFeeKrw();
		accumulator.couponHqKrw -= order.hqCouponKrw();
		accumulator.couponStoreKrw -= order.storeCouponKrw();
		accumulator.vatAmountKrw += -sumAccountSigned(lines, accounts.vatPayable());
		accumulator.netSettlementKrw += sumNetSettlementFromLines(lines, accounts);
	}

	private static void applyPartialRefundEntry(
		Map<ProjectionBucketKey, MutableProjectionAccumulator> buckets,
		SettlementRuleSpec.AccountCodeMapping accounts,
		RawOrderInfo order,
		RawRefundEventInfo refundEvent,
		Map<UUID, Long> cumulativeRefundByOrder,
		RawEntryHeader entryHeader,
		List<RawLine> lines
	) {
		long cumulativeRefundedKrw = cumulativeRefundByOrder.merge(
			order.id(),
			refundEvent.goodsRefundKrw() + refundEvent.deliveryRefundKrw(),
			Math::addExact
		);
		int cancelledDelta = (cumulativeRefundedKrw == order.netPaymentKrw()) ? 1 : 0;
		MutableProjectionAccumulator accumulator = buckets.computeIfAbsent(
			new ProjectionBucketKey(entryHeader.storeId(), entryHeader.businessDate(), order.platformCode()),
			ignored -> new MutableProjectionAccumulator()
		);
		accumulator.cancelledCount += cancelledDelta;
		accumulator.grossSalesKrw -= refundEvent.goodsRefundKrw();
		accumulator.deliveryFeeKrw -= refundEvent.deliveryRefundKrw();
		accumulator.vatAmountKrw += -sumAccountSigned(lines, accounts.vatPayable());
		accumulator.netSettlementKrw += sumNetSettlementFromLines(lines, accounts);
	}

	private static void applyManualAdjustmentEntry(
		Map<ProjectionBucketKey, MutableProjectionAccumulator> buckets,
		SettlementRuleSpec.AccountCodeMapping accounts,
		RawEntryHeader entryHeader,
		List<RawLine> lines
	) {
		long grossDelta = computeManualGrossDeltaFromLines(lines, accounts);
		long platformFeeDelta = sumAccountSigned(lines, accounts.platformCommissionExpense());
		long royaltyFeeDelta = sumAccountSigned(lines, accounts.royaltyExpense());
		long deliveryFeeDelta = -sumAccountSigned(lines, accounts.deliveryFeePayable());
		long hqCouponDelta = sumAccountSigned(lines, accounts.hqCouponExpense());
		long storeCouponDelta = sumAccountSigned(lines, accounts.storeCouponExpense());
		long vatDelta = -sumAccountSigned(lines, accounts.vatPayable());
		long netSettlementDelta = sumNetSettlementFromLines(lines, accounts);
		boolean hasSettlementImpact = grossDelta != 0L || platformFeeDelta != 0L || royaltyFeeDelta != 0L
			|| deliveryFeeDelta != 0L || hqCouponDelta != 0L || storeCouponDelta != 0L
			|| vatDelta != 0L || netSettlementDelta != 0L;
		if (!hasSettlementImpact) {
			return;
		}
		MutableProjectionAccumulator accumulator = buckets.computeIfAbsent(
			new ProjectionBucketKey(entryHeader.storeId(), entryHeader.businessDate(), "MANUAL_ADJUSTMENT"),
			ignored -> new MutableProjectionAccumulator()
		);
		accumulator.grossSalesKrw += grossDelta;
		accumulator.platformFeeKrw += platformFeeDelta;
		accumulator.royaltyFeeKrw += royaltyFeeDelta;
		accumulator.deliveryFeeKrw += deliveryFeeDelta;
		accumulator.couponHqKrw += hqCouponDelta;
		accumulator.couponStoreKrw += storeCouponDelta;
		accumulator.vatAmountKrw += vatDelta;
		accumulator.netSettlementKrw += netSettlementDelta;
	}

	private Map<UUID, RawOrderInfo> loadRawOrdersById() {
		Map<UUID, RawOrderInfo> ordersById = new HashMap<>();
		jdbcTemplate.query(
			"SELECT id, store_id, business_date, platform_code, gross_amount_krw, delivery_fee_krw, "
				+ "hq_coupon_krw, store_coupon_krw, net_payment_krw FROM normalized_orders",
			(RowCallbackHandler) resultSet -> {
				UUID orderId = resultSet.getObject("id", UUID.class);
				ordersById.put(orderId, new RawOrderInfo(
					orderId,
					resultSet.getObject("store_id", UUID.class),
					resultSet.getObject("business_date", LocalDate.class),
					resultSet.getString("platform_code"),
					resultSet.getLong("gross_amount_krw"),
					resultSet.getLong("delivery_fee_krw"),
					resultSet.getLong("hq_coupon_krw"),
					resultSet.getLong("store_coupon_krw"),
					resultSet.getLong("net_payment_krw")
				));
			}
		);
		return ordersById;
	}

	private Map<LedgerEntryKey, List<RawLine>> loadRawLedgerLinesByEntry() {
		Map<LedgerEntryKey, List<RawLine>> linesByEntry = new HashMap<>();
		jdbcTemplate.query(
			"SELECT ledger_entry_id, business_date, entry_side, account_code, amount_krw FROM ledger_lines",
			resultSet -> {
				LedgerEntryKey key = new LedgerEntryKey(
					resultSet.getObject("ledger_entry_id", UUID.class),
					resultSet.getObject("business_date", LocalDate.class)
				);
				linesByEntry.computeIfAbsent(key, ignored -> new ArrayList<>()).add(
					new RawLine(resultSet.getString("entry_side"), resultSet.getString("account_code"), resultSet.getLong("amount_krw"))
				);
			}
		);
		return linesByEntry;
	}

	private Map<String, RawRefundEventInfo> loadRawRefundEventsByIdempotencyKey() {
		Map<String, RawRefundEventInfo> refundEventsByIdempotencyKey = new HashMap<>();
		jdbcTemplate.query(
			"SELECT idempotency_key, goods_refund_krw, delivery_fee_refund_krw FROM order_refund_events",
			(RowCallbackHandler) resultSet -> refundEventsByIdempotencyKey.put(
				resultSet.getString("idempotency_key"),
				new RawRefundEventInfo(
					resultSet.getLong("goods_refund_krw"),
					resultSet.getLong("delivery_fee_refund_krw")
				)
			)
		);
		return refundEventsByIdempotencyKey;
	}

	private static long sumAccountSigned(List<RawLine> lines, String accountCode) {
		long sum = 0L;
		for (RawLine line : lines) {
			if (accountCode.equals(line.accountCode())) {
				sum += "DEBIT".equals(line.entrySide()) ? line.amountKrw() : -line.amountKrw();
			}
		}
		return sum;
	}

	private static long sumNetSettlementFromLines(
		List<RawLine> lines,
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		long sum = 0L;
		for (RawLine line : lines) {
			if (accounts.platformReceivable().equals(line.accountCode())
				|| SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE.equals(line.accountCode())
				|| accounts.deliveryFeePayable().equals(line.accountCode())
				|| accounts.royaltyPayable().equals(line.accountCode())) {
				sum += "DEBIT".equals(line.entrySide()) ? line.amountKrw() : -line.amountKrw();
			}
		}
		return sum;
	}

	private static long computeManualGrossDeltaFromLines(
		List<RawLine> lines,
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		long delta = 0L;
		for (RawLine line : lines) {
			boolean isSalesOrAllowance = accounts.taxableSales().equals(line.accountCode())
				|| accounts.exemptSales().equals(line.accountCode())
				|| SettlementCalculationEngine.SALES_ALLOWANCE_ACCOUNT_CODE.equals(line.accountCode());
			if (!isSalesOrAllowance) {
				continue;
			}
			delta += "CREDIT".equals(line.entrySide()) ? line.amountKrw() : -line.amountKrw();
		}
		return delta;
	}

	private Map<ProjectionBucketKey, ProjectionTenColumns> loadAllPersistedProjections() {
		Map<ProjectionBucketKey, ProjectionTenColumns> persisted = new TreeMap<>();
		jdbcTemplate.query(
			"SELECT store_id, business_date, platform_code, order_count, cancelled_count, gross_sales_krw, "
				+ "platform_fee_krw, royalty_fee_krw, delivery_fee_krw, coupon_hq_krw, coupon_store_krw, "
				+ "vat_amount_krw, net_settlement_krw FROM daily_store_settlements",
			(RowCallbackHandler) resultSet -> persisted.put(
				new ProjectionBucketKey(
					resultSet.getObject("store_id", UUID.class),
					resultSet.getObject("business_date", LocalDate.class),
					resultSet.getString("platform_code")
				),
				new ProjectionTenColumns(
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
				)
			)
		);
		return persisted;
	}

	private ProjectionTenColumns loadSingleProjection(UUID storeId, LocalDate businessDate, String platformCode) {
		return jdbcTemplate.queryForObject(
			"SELECT order_count, cancelled_count, gross_sales_krw, platform_fee_krw, royalty_fee_krw, "
				+ "delivery_fee_krw, coupon_hq_krw, coupon_store_krw, vat_amount_krw, net_settlement_krw "
				+ "FROM daily_store_settlements WHERE store_id = ? AND business_date = ? AND platform_code = ?",
			(resultSet, rowNum) -> new ProjectionTenColumns(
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
			storeId,
			Date.valueOf(businessDate),
			platformCode
		);
	}

	private Map<String, Long> loadSignedLedgerBalancesByAccount(UUID storeId, LocalDate businessDate) {
		Map<String, Long> balances = new TreeMap<>();
		jdbcTemplate.query(
			"SELECT l.account_code, SUM(CASE WHEN l.entry_side = 'DEBIT' THEN l.amount_krw ELSE -l.amount_krw END) AS signed_sum "
				+ "FROM ledger_lines l JOIN ledger_entries e "
				+ "ON l.ledger_entry_id = e.id AND l.business_date = e.business_date "
				+ "WHERE e.store_id = ? AND e.business_date = ? "
				+ "GROUP BY l.account_code",
			(RowCallbackHandler) resultSet -> balances.put(resultSet.getString("account_code"), resultSet.getLong("signed_sum")),
			storeId,
			Date.valueOf(businessDate)
		);
		return balances;
	}

	private RefundEventTotals loadRefundEventTotals(UUID storeId, LocalDate businessDate) {
		return jdbcTemplate.queryForObject(
			"SELECT COALESCE(SUM(refund_amount_krw), 0) AS total_refund, "
				+ "COALESCE(SUM(goods_refund_krw), 0) AS goods_refund, "
				+ "COALESCE(SUM(delivery_fee_refund_krw), 0) AS delivery_refund "
				+ "FROM order_refund_events WHERE store_id = ? AND business_date = ?",
			(resultSet, rowNum) -> new RefundEventTotals(
				resultSet.getLong("total_refund"),
				resultSet.getLong("goods_refund"),
				resultSet.getLong("delivery_refund")
			),
			storeId,
			Date.valueOf(businessDate)
		);
	}

	private String loadOrderStatus(UUID orderId) {
		return jdbcTemplate.queryForObject(
			"SELECT order_status FROM normalized_orders WHERE id = ?",
			String.class,
			orderId
		);
	}

	private VerificationFixtureSupport.FixtureDependencies fixtureDependencies() {
		return new VerificationFixtureSupport.FixtureDependencies(
			tenantRepository, storeRepository, userRepository, passwordEncoder, tenantTransactionExecutor
		);
	}

	private record ProjectionBucketKey(
		UUID storeId,
		LocalDate businessDate,
		String platformCode
	) implements Comparable<ProjectionBucketKey> {
		@Override
		public int compareTo(ProjectionBucketKey other) {
			int dateComparison = this.businessDate.compareTo(other.businessDate);
			if (dateComparison != 0) {
				return dateComparison;
			}
			int storeComparison = this.storeId.toString().compareTo(other.storeId.toString());
			if (storeComparison != 0) {
				return storeComparison;
			}
			return this.platformCode.compareTo(other.platformCode);
		}
	}

	private record ProjectionTenColumns(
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
		static final ProjectionTenColumns ZERO = new ProjectionTenColumns(0, 0, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);

		ProjectionTenColumns minus(ProjectionTenColumns other) {
			return new ProjectionTenColumns(
				orderCount - other.orderCount,
				cancelledCount - other.cancelledCount,
				grossSalesKrw - other.grossSalesKrw,
				platformFeeKrw - other.platformFeeKrw,
				royaltyFeeKrw - other.royaltyFeeKrw,
				deliveryFeeKrw - other.deliveryFeeKrw,
				couponHqKrw - other.couponHqKrw,
				couponStoreKrw - other.couponStoreKrw,
				vatAmountKrw - other.vatAmountKrw,
				netSettlementKrw - other.netSettlementKrw
			);
		}
	}

	private static final class MutableProjectionAccumulator {
		int orderCount;
		int cancelledCount;
		long grossSalesKrw;
		long platformFeeKrw;
		long royaltyFeeKrw;
		long deliveryFeeKrw;
		long couponHqKrw;
		long couponStoreKrw;
		long vatAmountKrw;
		long netSettlementKrw;

		ProjectionTenColumns toImmutable() {
			return new ProjectionTenColumns(
				orderCount,
				cancelledCount,
				grossSalesKrw,
				platformFeeKrw,
				royaltyFeeKrw,
				deliveryFeeKrw,
				couponHqKrw,
				couponStoreKrw,
				vatAmountKrw,
				netSettlementKrw
			);
		}
	}

	private record RawEntryHeader(
		UUID storeId,
		UUID orderId,
		LocalDate businessDate,
		String entryType,
		String idempotencyKey
	) {
	}

	private record RawOrderInfo(
		UUID id,
		UUID storeId,
		LocalDate businessDate,
		String platformCode,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long hqCouponKrw,
		long storeCouponKrw,
		long netPaymentKrw
	) {
	}

	private record LedgerEntryKey(UUID entryId, LocalDate businessDate) {
	}

	private record RawLine(String entrySide, String accountCode, long amountKrw) {
	}

	private record RawRefundEventInfo(long goodsRefundKrw, long deliveryRefundKrw) {
	}

	private record RefundEventTotals(long totalRefundKrw, long goodsRefundKrw, long deliveryRefundKrw) {
	}
}
