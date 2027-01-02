// ---
// title: settlebook-api/test/verification/ZeroOneKrwSetTheoreticProofTest
// description: '합계 비교의 상쇄 착시 반례와 키 단위 집합 차집합 대사의 필요충분조건(MATCHED ⇔ P = L)을 jqwik으로 증명하는 1원 오차 0 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-02'
// ---
// [왜] "1원의 오차도 허용하지 않는다"는 합계(SUM)가 같다는 사실만으로는 증명되지 않는다. +10,000원 누락과 -10,000원 오기장이
//   동시에 일어나면 합계 차액은 0원이지만 실제 장부는 두 건이 틀렸다(R3 상쇄 착시). 따라서 대사는 금액 합계가 아니라
//   주문 키 → 금액 함수 두 개가 같은지(키 집합 일치 + 키별 금액 일치)를 판정해야 하고, 각 건별 금액은 부동소수점 없이
//   정수 원 단위로 누적 안분해야 1원 잔차가 생기지 않는다.
// [동작] ① 구체 반례: 합계 차액 0원인데 ExternalReconciliationEvaluator가 누락 키·금액 차이 키를 모두 찾아내는지 확인한다.
//   ② jqwik 속성: 임의 장부 P와 삭제·추가·금액 변경·상쇄 이동 변이를 적용한 L에 대해 보고서의 누락 = P \ L, 초과 = L \ P,
//   금액 차이 = {k ∈ P ∩ L : P[k] ≠ L[k]}이며 MATCHED ⇔ P = L임을 플랫폼 축·외부 회계 축 모두에서 검증한다.
//   ③ jqwik 속성: 상쇄 이동 변이는 합계를 보존하지만 항상 MISMATCHED로 판정된다(합계 일치는 필요조건일 뿐 충분조건이 아님).
//   ④ 구체 반례: 7회 분할 환불을 회차별 독립 반올림하면 부가가치세 합계가 1원 어긋나지만 PartialRefundCalculator의
//   누적 정수 안분은 원 부가가치세와 정확히 같다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ZeroOneKrwSetTheoreticProofTest*'
//   (속성당 1,000회, 고정 시드 20261228). 증명 문서는 docs/specs/ZERO_ONE_KRW_PROOF.md에 있다.
// [한계] 순수 평가기·계산기 단위 증명이며 데이터베이스 저장·동시성·장애 경계의 보존은
//   DifferentialPostgreSqlReconciliationTest, DeterministicFaultAndConcurrencySimulationTest,
//   OutageResilienceAndPubSubRawBufferIntegrationTest와 scripts/verification/run_outage_resilience_drills.py가 담당한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.order.domain.PartialRefundCalculator;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalGroundTruthReport;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalPlatformOrderItem;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalReconciliationInput;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.InternalOrderRecord;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.InternalSentVoucherRecord;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.voucher.application.VoucherDispatchService.ExternalErpVoucherSnapshot;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class ZeroOneKrwSetTheoreticProofTest {

	private static final String FIXED_SEED = "20261228";
	private static final LocalDate BUSINESS_DATE = LocalDate.parse("2026-12-28");
	private static final OffsetDateTime EXECUTED_AT = OffsetDateTime.of(2026, 12, 28, 9, 0, 0, 0, ZoneOffset.UTC);
	private static final List<String> PLATFORM_CODES = List.of("BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM");

	private final RoundingStrategyRegistry roundingRegistry = new RoundingStrategyRegistry();

	/** Ledger mutation kinds that model every real-world way two books can diverge. */
	enum LedgerMutationKind {
		DELETE_KEY,
		INSERT_KEY,
		CHANGE_AMOUNT,
		OFFSET_BETWEEN_TWO_KEYS
	}

	record LedgerMutation(LedgerMutationKind kind, int keyPosition, long deltaKrw) {
	}

	record LedgerPair(Map<String, Long> platformLedger, Map<String, Long> settlebookLedger) {
	}

	// ---------------------------------------------------------------------------------------------
	// Proof 1-A. Concrete counterexample: equal sums, two wrong orders (R3 offsetting illusion).
	// ---------------------------------------------------------------------------------------------

	@Example
	void equalSumsHideOffsettingErrorsButKeyLevelSetDifferenceCatchesBoth() {
		Map<String, Long> platformLedger = new LinkedHashMap<>();
		platformLedger.put("BAEMIN_SIM:ORD-A", 10_000L);
		platformLedger.put("BAEMIN_SIM:ORD-B", 20_000L);
		platformLedger.put("YOGIYO_SIM:ORD-C", 15_000L);

		Map<String, Long> settlebookLedger = new LinkedHashMap<>();
		// ORD-A (+10,000) never arrived, ORD-B was booked 10,000 too high.
		settlebookLedger.put("BAEMIN_SIM:ORD-B", 30_000L);
		settlebookLedger.put("YOGIYO_SIM:ORD-C", 15_000L);

		long sumDifferenceKrw = sumOf(platformLedger) - sumOf(settlebookLedger);
		ExternalGroundTruthReport report = evaluatePlatformAxis(platformLedger, settlebookLedger);

		assertThat(sumDifferenceKrw)
			.as("합계 비교는 0원으로 일치한다고 착각한다")
			.isZero();
		assertThat(report.status()).isEqualTo("MISMATCHED");
		assertThat(report.missingInSettlebookOrders()).containsExactly("BAEMIN_SIM:ORD-A");
		assertThat(report.platformAmountDriftOrders()).containsExactly("BAEMIN_SIM:ORD-B (external=20000, internal=30000)");
		assertThat(report.extraInSettlebookOrders()).isEmpty();
	}

	// ---------------------------------------------------------------------------------------------
	// Proof 1-B. Platform axis: report = exact set differences, MATCHED iff the two functions are equal.
	// ---------------------------------------------------------------------------------------------

	@Property(tries = 1_000, seed = FIXED_SEED)
	void platformAxisReportsExactSetDifferencesAndMatchesIffLedgersAreEqual(
		@ForAll("ledgerPairs") LedgerPair ledgerPair
	) {
		Map<String, Long> platformLedger = ledgerPair.platformLedger();
		Map<String, Long> settlebookLedger = ledgerPair.settlebookLedger();

		ExternalGroundTruthReport report = evaluatePlatformAxis(platformLedger, settlebookLedger);

		assertThat(Set.copyOf(report.missingInSettlebookOrders()))
			.isEqualTo(keysOnlyIn(platformLedger, settlebookLedger));
		assertThat(Set.copyOf(report.extraInSettlebookOrders()))
			.isEqualTo(keysOnlyIn(settlebookLedger, platformLedger));
		assertThat(stripAmountSuffix(report.platformAmountDriftOrders()))
			.isEqualTo(keysWithDifferentAmounts(platformLedger, settlebookLedger));
		assertThat(report.status().equals("MATCHED"))
			.as("MATCHED ⇔ 키 집합 일치 ∧ 키별 금액 일치")
			.isEqualTo(platformLedger.equals(settlebookLedger));
	}

	// ---------------------------------------------------------------------------------------------
	// Proof 1-C. External accounting (ERP) axis: same set-theoretic contract on idempotency keys.
	// ---------------------------------------------------------------------------------------------

	@Property(tries = 1_000, seed = FIXED_SEED)
	void erpAxisReportsExactSetDifferencesAndMatchesIffVoucherBooksAreEqual(
		@ForAll("ledgerPairs") LedgerPair ledgerPair
	) {
		Map<String, Long> settlebookSentVouchers = ledgerPair.platformLedger();
		Map<String, Long> externalErpVouchers = ledgerPair.settlebookLedger();

		ExternalGroundTruthReport report = evaluateErpAxis(settlebookSentVouchers, externalErpVouchers);

		assertThat(Set.copyOf(report.missingInExternalErpVouchers()))
			.isEqualTo(keysOnlyIn(settlebookSentVouchers, externalErpVouchers));
		assertThat(Set.copyOf(report.orphanInExternalErpVouchers()))
			.isEqualTo(keysOnlyIn(externalErpVouchers, settlebookSentVouchers));
		assertThat(stripAmountSuffix(report.erpAmountDriftVouchers()))
			.isEqualTo(keysWithDifferentAmounts(settlebookSentVouchers, externalErpVouchers));
		assertThat(report.status().equals("MATCHED"))
			.isEqualTo(settlebookSentVouchers.equals(externalErpVouchers));
	}

	// ---------------------------------------------------------------------------------------------
	// Proof 1-D. Equal sums are necessary but never sufficient.
	// ---------------------------------------------------------------------------------------------

	@Property(tries = 1_000, seed = FIXED_SEED)
	void offsettingTransferPreservesSumButIsAlwaysDetected(
		@ForAll("baseLedgers") Map<String, Long> platformLedger,
		@ForAll("nonZeroDeltas") long transferredKrw
	) {
		List<String> orderKeys = new ArrayList<>(platformLedger.keySet());
		if (orderKeys.size() < 2) {
			return;
		}
		Map<String, Long> settlebookLedger = new LinkedHashMap<>(platformLedger);
		String overBookedKey = orderKeys.get(0);
		String underBookedKey = orderKeys.get(1);
		settlebookLedger.merge(overBookedKey, transferredKrw, Math::addExact);
		settlebookLedger.merge(underBookedKey, -transferredKrw, Math::addExact);

		ExternalGroundTruthReport report = evaluatePlatformAxis(platformLedger, settlebookLedger);

		assertThat(sumOf(settlebookLedger)).isEqualTo(sumOf(platformLedger));
		assertThat(report.status()).isEqualTo("MISMATCHED");
		assertThat(stripAmountSuffix(report.platformAmountDriftOrders()))
			.containsExactlyInAnyOrder(overBookedKey, underBookedKey);
	}

	// ---------------------------------------------------------------------------------------------
	// Proof 2. Independent per-installment rounding leaks 1 KRW; cumulative integer proration does not.
	// ---------------------------------------------------------------------------------------------

	@Example
	void independentInstallmentRoundingLeaksOneKrwButCumulativeProrationConservesVat() {
		RoundingStrategy floorRounding = roundingRegistry.resolve(SettlementRuleSpec.RoundingMode.FLOOR_KRW);
		long taxableGrossKrw = 10_000L;
		long originalVatKrw = PartialRefundCalculator.estimateOriginalVatKrw(taxableGrossKrw, 0L, floorRounding);
		long[] installmentAmountsKrw = {1_428L, 1_428L, 1_428L, 1_428L, 1_428L, 1_428L, 1_432L};

		long naiveVatSumKrw = 0L;
		for (long installmentKrw : installmentAmountsKrw) {
			naiveVatSumKrw += PartialRefundCalculator.estimateOriginalVatKrw(installmentKrw, 0L, floorRounding);
		}

		long alreadyRefundedKrw = 0L;
		long alreadyRefundedVatKrw = 0L;
		for (long installmentKrw : installmentAmountsKrw) {
			PartialRefundCalculator.PartialRefundBreakdown breakdown = PartialRefundCalculator.calculate(
				new PartialRefundCalculator.PartialRefundInput(
					MoneyKrw.of(taxableGrossKrw),
					MoneyKrw.ZERO,
					MoneyKrw.ZERO,
					MoneyKrw.of(taxableGrossKrw),
					MoneyKrw.of(alreadyRefundedKrw),
					MoneyKrw.of(originalVatKrw),
					MoneyKrw.of(taxableGrossKrw),
					MoneyKrw.of(alreadyRefundedVatKrw),
					MoneyKrw.of(installmentKrw),
					floorRounding
				)
			);
			alreadyRefundedKrw += installmentKrw;
			alreadyRefundedVatKrw += breakdown.refundVatKrw();
		}

		assertThat(originalVatKrw).isEqualTo(910L);
		assertThat(naiveVatSumKrw)
			.as("회차별 독립 반올림은 원 부가가치세와 어긋난다")
			.isEqualTo(911L);
		assertThat(alreadyRefundedKrw).isEqualTo(taxableGrossKrw);
		assertThat(alreadyRefundedVatKrw)
			.as("누적 정수 안분 + 마지막 회차 잔여 해소는 원 부가가치세와 정확히 같다")
			.isEqualTo(originalVatKrw);
	}

	// ---------------------------------------------------------------------------------------------
	// Generators
	// ---------------------------------------------------------------------------------------------

	@Provide
	Arbitrary<Map<String, Long>> baseLedgers() {
		Arbitrary<String> orderKeys = Combinators.combine(
			Arbitraries.of(PLATFORM_CODES),
			Arbitraries.integers().between(1, 40)
		).as((platformCode, orderNumber) -> platformCode + ":ORD-" + orderNumber);
		Arbitrary<Long> netPaymentsKrw = Arbitraries.longs().between(1L, 2_000_000L);
		return Arbitraries.maps(orderKeys, netPaymentsKrw).ofMaxSize(25).map(LinkedHashMap::new);
	}

	@Provide
	Arbitrary<Long> nonZeroDeltas() {
		return Arbitraries.longs().between(-50_000L, 50_000L).filter(deltaKrw -> deltaKrw != 0L);
	}

	@Provide
	Arbitrary<LedgerPair> ledgerPairs() {
		Arbitrary<LedgerMutation> mutations = Combinators.combine(
			Arbitraries.of(LedgerMutationKind.class),
			Arbitraries.integers().between(0, 1_000),
			nonZeroDeltas()
		).as(LedgerMutation::new);
		return Combinators.combine(baseLedgers(), mutations.list().ofMaxSize(4))
			.as((platformLedger, mutationList) -> new LedgerPair(platformLedger, applyMutations(platformLedger, mutationList)));
	}

	private static Map<String, Long> applyMutations(Map<String, Long> platformLedger, List<LedgerMutation> mutations) {
		Map<String, Long> settlebookLedger = new LinkedHashMap<>(platformLedger);
		for (LedgerMutation mutation : mutations) {
			List<String> currentKeys = new ArrayList<>(settlebookLedger.keySet());
			switch (mutation.kind()) {
				case DELETE_KEY -> {
					if (!currentKeys.isEmpty()) {
						settlebookLedger.remove(currentKeys.get(mutation.keyPosition() % currentKeys.size()));
					}
				}
				case INSERT_KEY -> settlebookLedger.putIfAbsent(
					"YOGIYO_SIM:EXTRA-" + mutation.keyPosition(), Math.abs(mutation.deltaKrw())
				);
				case CHANGE_AMOUNT -> {
					if (!currentKeys.isEmpty()) {
						String changedKey = currentKeys.get(mutation.keyPosition() % currentKeys.size());
						settlebookLedger.merge(changedKey, mutation.deltaKrw(), Math::addExact);
					}
				}
				case OFFSET_BETWEEN_TWO_KEYS -> {
					if (currentKeys.size() >= 2) {
						int firstPosition = mutation.keyPosition() % currentKeys.size();
						int secondPosition = (firstPosition + 1) % currentKeys.size();
						settlebookLedger.merge(currentKeys.get(firstPosition), mutation.deltaKrw(), Math::addExact);
						settlebookLedger.merge(currentKeys.get(secondPosition), -mutation.deltaKrw(), Math::addExact);
					}
				}
			}
		}
		return settlebookLedger;
	}

	// ---------------------------------------------------------------------------------------------
	// Evaluator adapters and reference set algebra
	// ---------------------------------------------------------------------------------------------

	private static ExternalGroundTruthReport evaluatePlatformAxis(
		Map<String, Long> platformLedger,
		Map<String, Long> settlebookLedger
	) {
		List<ExternalPlatformOrderItem> platformStatement = new ArrayList<>();
		platformLedger.forEach((orderKey, amountKrw) -> platformStatement.add(
			new ExternalPlatformOrderItem(platformCodeOf(orderKey), externalOrderIdOf(orderKey), amountKrw)
		));
		List<InternalOrderRecord> internalOrders = new ArrayList<>();
		settlebookLedger.forEach((orderKey, amountKrw) -> internalOrders.add(
			new InternalOrderRecord(platformCodeOf(orderKey), externalOrderIdOf(orderKey), amountKrw)
		));
		return ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			BUSINESS_DATE,
			matchedInternalRun(),
			platformStatement,
			true,
			internalOrders,
			List.of(),
			List.of(),
			Map.of()
		));
	}

	private static ExternalGroundTruthReport evaluateErpAxis(
		Map<String, Long> settlebookSentVouchers,
		Map<String, Long> externalErpVouchers
	) {
		List<InternalSentVoucherRecord> sentVoucherRecords = new ArrayList<>();
		settlebookSentVouchers.forEach((idempotencyKey, amountKrw) -> sentVoucherRecords.add(
			new InternalSentVoucherRecord(idempotencyKey, "", amountKrw)
		));
		List<ExternalErpVoucherSnapshot> erpSnapshots = new ArrayList<>();
		externalErpVouchers.forEach((idempotencyKey, amountKrw) -> erpSnapshots.add(
			new ExternalErpVoucherSnapshot("", idempotencyKey, BUSINESS_DATE, "ORIGINAL", amountKrw)
		));
		return ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			BUSINESS_DATE,
			matchedInternalRun(),
			List.of(),
			false,
			List.of(),
			sentVoucherRecords,
			erpSnapshots,
			Map.of()
		));
	}

	private static ReconciliationService.ReconciliationRunView matchedInternalRun() {
		return new ReconciliationService.ReconciliationRunView(
			UUID.fromString("00000000-0000-0000-0000-000000002812"),
			BUSINESS_DATE,
			"MATCHED",
			0L,
			0L,
			0L,
			0L,
			Map.of("reasonCode", "MATCHED", "alertable", false),
			EXECUTED_AT
		);
	}

	private static Set<String> keysOnlyIn(Map<String, Long> leftLedger, Map<String, Long> rightLedger) {
		Set<String> difference = new HashSet<>(leftLedger.keySet());
		difference.removeAll(rightLedger.keySet());
		return difference;
	}

	private static Set<String> keysWithDifferentAmounts(Map<String, Long> leftLedger, Map<String, Long> rightLedger) {
		Set<String> driftKeys = new HashSet<>();
		leftLedger.forEach((key, leftAmountKrw) -> {
			Long rightAmountKrw = rightLedger.get(key);
			if (rightAmountKrw != null && !Objects.equals(leftAmountKrw, rightAmountKrw)) {
				driftKeys.add(key);
			}
		});
		return driftKeys;
	}

	private static Set<String> stripAmountSuffix(List<String> driftLabels) {
		Set<String> driftKeys = new HashSet<>();
		for (String driftLabel : driftLabels) {
			int suffixStart = driftLabel.indexOf(" (");
			driftKeys.add(suffixStart < 0 ? driftLabel : driftLabel.substring(0, suffixStart));
		}
		return driftKeys;
	}

	private static long sumOf(Map<String, Long> ledger) {
		long totalKrw = 0L;
		for (long amountKrw : ledger.values()) {
			totalKrw = Math.addExact(totalKrw, amountKrw);
		}
		return totalKrw;
	}

	private static String platformCodeOf(String orderKey) {
		return orderKey.substring(0, orderKey.indexOf(':'));
	}

	private static String externalOrderIdOf(String orderKey) {
		return orderKey.substring(orderKey.indexOf(':') + 1);
	}
}
