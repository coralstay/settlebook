// ---
// title: settlebook-api/experiment/infra/scenario/ReconciliationExperimentScenarios
// description: '3자 대사 결함 재현 시나리오 R1(웹훅 침묵 유실)·R2(외부 삭제/고아)·R3(합계 0원 상쇄)·R4(504 재시도 전 선조회) 실행기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ExperimentLabService의 R1~R4 대사 결함 주입 시나리오를 독립 실행기로 분리해 메서드 길이·복잡도를 낮추고
//   시뮬레이터 세션 원복을 LabSimulatorSessionGuard에 위임해야 한다.
// [동작] ARCHIVED 격리 테넌트와 시뮬레이터 세션을 열고 R1(침묵 유실), R2(외부 수동 삭제+PITR 고아 전표),
//   R3(합계 0원 상쇄 키 차집합), R4(COMMIT_THEN_TIMEOUT 504 선조회 회수)를 실행하고 판정 결과를 반환한다.
// [확인] ExperimentLabIntegrationTest 및 checkstyleMain으로 검증한다.
// [한계] external-simulator 기동이 필요하며 외부 원천 대사는 모의 ERP HTTP API를 대상으로 한다.

package com.settlebook.api.experiment.infra.scenario;

import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.KST;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.baeminOrderPayload;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.flatRateRule;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.middayKst;

import com.settlebook.api.experiment.application.ExperimentSimulatorAdapter.ErpTelemetrySnapshot;
import com.settlebook.api.experiment.application.ExperimentSimulatorAdapter;
import com.settlebook.api.experiment.application.ExperimentViews.ScenarioExecutionResultView;
import com.settlebook.api.experiment.application.LabSimulatorSessionGuard;
import com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.SeededLabStore;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalGroundTruthReport;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalPlatformOrderItem;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Executes live 3-way reconciliation fault-injection scenarios R1, R2, R3, and R4 against isolated ARCHIVED tenants.
 */
@Component
@RequiredArgsConstructor
public class ReconciliationExperimentScenarios {

	private static final String CREATED_BY = "experiment-lab@settlebook.dev";

	private final EphemeralLabTenantFixtureFactory fixtureFactory;
	private final LabSimulatorSessionGuard simulatorGuard;
	private final DeliveryEventIngestionService ingestionService;
	private final VoucherDispatchService voucherDispatchService;
	private final ReconciliationService reconciliationService;
	private final CircuitBreaker accountingErpCircuitBreaker;
	private final ExperimentSimulatorAdapter simulatorAdapter;
	private final Clock clock;

	public ScenarioExecutionResultView runR1() {
		long startNanos = System.nanoTime();
		LocalDate businessDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(businessDate);
		SeededLabStore store = seedStore("R1", orderedAt);

		try (var ignoredSession = simulatorGuard.openSession(store.tenantId(), false)) {
			prepareCleanSimulator();
			List<ExternalPlatformOrderItem> externalStatement = seedR1Orders(store, orderedAt);
			ExternalGroundTruthReport report = reconciliationService.verifyExternalGroundTruth(
				store.tenantId(), businessDate, externalStatement
			);
			return buildR1Result(startNanos, store.suffix(), report);
		}
	}

	public ScenarioExecutionResultView runR2() {
		long startNanos = System.nanoTime();
		LocalDate businessDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(businessDate);
		SeededLabStore store = seedStore("R2", orderedAt);

		try (var ignoredSession = simulatorGuard.openSession(store.tenantId(), false)) {
			prepareCleanSimulator();
			R2SeededData seededData = seedR2OrdersAndCorruptErp(store, orderedAt, businessDate);
			ExternalGroundTruthReport report = reconciliationService.verifyExternalGroundTruth(
				store.tenantId(), businessDate, seededData.statement()
			);
			return buildR2Result(startNanos, seededData, report);
		}
	}

	public ScenarioExecutionResultView runR3() {
		long startNanos = System.nanoTime();
		LocalDate businessDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(businessDate);
		SeededLabStore store = seedStore("R3", orderedAt);

		try (var ignoredSession = simulatorGuard.openSession(store.tenantId(), false)) {
			prepareCleanSimulator();
			String orderIdA = "ORD-R3-A-" + store.suffix();
			String orderIdB = "ORD-R3-B-" + store.suffix();
			String orderIdExtra = "ORD-R3-EXTRA-" + store.suffix();
			List<ExternalPlatformOrderItem> externalStatement = List.of(
				new ExternalPlatformOrderItem("BAEMIN_SIM", orderIdA, 22_000L),
				new ExternalPlatformOrderItem("BAEMIN_SIM", orderIdB, 22_000L)
			);
			ingestAndDispatch(store, "evt-" + orderIdB, orderIdB, "sig-" + orderIdB, orderedAt);
			ingestAndDispatch(store, "evt-" + orderIdExtra, orderIdExtra, "sig-" + orderIdExtra, orderedAt);

			ExternalGroundTruthReport report = reconciliationService.verifyExternalGroundTruth(
				store.tenantId(), businessDate, externalStatement
			);
			return buildR3Result(startNanos, orderIdA, orderIdExtra, report);
		}
	}

	public ScenarioExecutionResultView runR4() {
		long startNanos = System.nanoTime();
		LocalDate businessDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(businessDate);
		SeededLabStore store = seedStore("R4", orderedAt);

		try (var ignoredSession = simulatorGuard.openSession(store.tenantId(), true)) {
			accountingErpCircuitBreaker.reset();
			var order = ingestionService.ingest(
				store.tenantId(),
				"BAEMIN_SIM",
				"sig-r4",
				baeminOrderPayload("evt-r4-" + store.suffix(), store.storeCode(), "ORD-R4-" + store.suffix(), orderedAt)
			);
			simulatorAdapter.configureChaos("COMMIT_THEN_TIMEOUT", 1, 0);
			ErpTelemetrySnapshot beforeTelemetry = simulatorAdapter.getTelemetry();
			var firstAttempt = voucherDispatchService.dispatch(store.tenantId(), order.voucherId());
			var retryAttempt = voucherDispatchService.dispatch(store.tenantId(), order.voucherId());
			ErpTelemetrySnapshot afterTelemetry = simulatorAdapter.getTelemetry();
			return buildR4Result(
				startNanos,
				firstAttempt.status(),
				retryAttempt.status(),
				retryAttempt.externalVoucherNo(),
				afterTelemetry.postCalls() - beforeTelemetry.postCalls(),
				afterTelemetry.getProbes() - beforeTelemetry.getProbes()
			);
		}
	}

	private List<ExternalPlatformOrderItem> seedR1Orders(SeededLabStore store, Instant orderedAt) {
		List<ExternalPlatformOrderItem> statement = new ArrayList<>();
		for (int index = 1; index <= 5; index++) {
			String orderId = "ORD-R1-" + store.suffix() + "-" + index;
			statement.add(new ExternalPlatformOrderItem("BAEMIN_SIM", orderId, 22_000L));
			if (index <= 4) {
				ingestAndDispatch(store, "evt-r1-" + store.suffix() + "-" + index, orderId, "sig-r1-" + index, orderedAt);
			}
		}
		return statement;
	}

	private R2SeededData seedR2OrdersAndCorruptErp(SeededLabStore store, Instant orderedAt, LocalDate businessDate) {
		List<ExternalPlatformOrderItem> statement = new ArrayList<>();
		String firstOrderId = "ORD-R2-" + store.suffix() + "-1";
		String firstExternalVoucherNo = null;
		for (int index = 1; index <= 3; index++) {
			String orderId = "ORD-R2-" + store.suffix() + "-" + index;
			statement.add(new ExternalPlatformOrderItem("BAEMIN_SIM", orderId, 22_000L));
			var dispatched = ingestAndDispatch(store, "evt-r2-" + store.suffix() + "-" + index, orderId, "sig-r2-" + index, orderedAt);
			if (index == 1) {
				firstExternalVoucherNo = dispatched.externalVoucherNo();
			}
		}
		if (firstExternalVoucherNo == null || firstExternalVoucherNo.isBlank()) {
			throw new IllegalStateException("R2 사전 전표 전송이 externalVoucherNo를 반환하지 않았습니다.");
		}
		simulatorAdapter.deleteVoucherByNo(firstExternalVoucherNo);
		String orphanKey = "VCH:ORPHAN:" + store.suffix();
		simulatorAdapter.insertOrphanVoucher(store.tenantId(), orphanKey, businessDate, 22_600L);
		return new R2SeededData(statement, "VCH:ORIG:BAEMIN_SIM:" + firstOrderId, orphanKey);
	}

	private ScenarioExecutionResultView buildR1Result(
		long startNanos,
		String suffix,
		ExternalGroundTruthReport report
	) {
		String expectedMissingKey = "BAEMIN_SIM:ORD-R1-" + suffix + "-5";
		boolean tier1Detected = "MISMATCHED".equals(report.internalRun().status());
		boolean tier2Detected = "MISMATCHED".equals(report.status())
			&& report.missingInSettlebookOrders().contains(expectedMissingKey);

		Map<String, Object> metrics = baseTierMetrics(report, tier1Detected, tier2Detected);
		metrics.put("missingOrdersCount", report.missingInSettlebookOrders().size());
		boolean passed = !tier1Detected && tier2Detected && report.missingInSettlebookOrders().size() == 1;
		List<String> assertions = List.of(
			"1계층 내부 대사: " + report.internalRun().status() + " (차액 " + report.internalRun().discrepancyKrw() + " KRW — 웹훅 침묵 유실 미탐지 재현)",
			"2계층 외부 원천 대사: " + report.status() + ", 누락 주문 " + report.missingInSettlebookOrders().size() + "건 (" + expectedMissingKey + ")"
		);
		return new ScenarioExecutionResultView(
			"R1",
			"RECONCILIATION",
			"배달 플랫폼 웹훅 침묵 유실 (정산서 5건 중 1건 미도달)",
			passed,
			elapsedMillis(startNanos),
			passed
				? "1계층 내부 대사가 놓친 침묵 유실 주문 1건을 2계층 외부 원천 키 차집합으로 정확히 탐지했습니다."
				: "웹훅 침묵 유실 탐지 결과가 기대치와 다릅니다.",
			"make experiment SCENARIO=R1",
			metrics,
			assertions
		);
	}

	private ScenarioExecutionResultView buildR2Result(
		long startNanos,
		R2SeededData seededData,
		ExternalGroundTruthReport report
	) {
		boolean tier1Detected = "MISMATCHED".equals(report.internalRun().status());
		boolean tier2Detected = "MISMATCHED".equals(report.status())
			&& report.missingInExternalErpVouchers().contains(seededData.expectedMissingVoucherKey())
			&& report.orphanInExternalErpVouchers().size() == 1;

		Map<String, Object> metrics = baseTierMetrics(report, tier1Detected, tier2Detected);
		metrics.put("missingInErpCount", report.missingInExternalErpVouchers().size());
		metrics.put("orphanInErpCount", report.orphanInExternalErpVouchers().size());
		boolean passed = !tier1Detected && tier2Detected
			&& report.missingInExternalErpVouchers().size() == 1
			&& report.orphanInExternalErpVouchers().size() == 1;
		List<String> assertions = List.of(
			"1계층 내부 대사: " + report.internalRun().status() + " (차액 " + report.internalRun().discrepancyKrw() + " KRW — 외부 변조 미탐지 재현)",
			"외부 원장 수동 삭제 전표 탐지: " + report.missingInExternalErpVouchers().size() + "건 (" + seededData.expectedMissingVoucherKey() + ")",
			"외부 원장 시점 복구(PITR) 고아 전표 탐지: " + report.orphanInExternalErpVouchers().size() + "건 (" + seededData.orphanKey() + ")"
		);
		return new ScenarioExecutionResultView(
			"R2",
			"RECONCILIATION",
			"외부 회계 수동 삭제(1건) + 시점 복구 고아 전표(1건)",
			passed,
			elapsedMillis(startNanos),
			passed
				? "외부 회계 GET 원천 조회 대조로 수동 삭제 1건과 고아 전표 1건을 동시에 탐지했습니다."
				: "외부 원장 누락/고아 탐지 결과가 기대치와 다릅니다.",
			"make experiment SCENARIO=R2",
			metrics,
			assertions
		);
	}

	private ScenarioExecutionResultView buildR3Result(
		long startNanos,
		String orderIdA,
		String orderIdExtra,
		ExternalGroundTruthReport report
	) {
		boolean tier1Detected = "MISMATCHED".equals(report.internalRun().status());
		boolean tier2Detected = "MISMATCHED".equals(report.status())
			&& report.missingInSettlebookOrders().contains("BAEMIN_SIM:" + orderIdA)
			&& report.extraInSettlebookOrders().contains("BAEMIN_SIM:" + orderIdExtra);

		Map<String, Object> metrics = baseTierMetrics(report, tier1Detected, tier2Detected);
		metrics.put("missingOrdersCount", report.missingInSettlebookOrders().size());
		metrics.put("extraOrdersCount", report.extraInSettlebookOrders().size());
		boolean passed = !tier1Detected && tier2Detected
			&& report.missingInSettlebookOrders().size() == 1
			&& report.extraInSettlebookOrders().size() == 1;
		List<String> assertions = List.of(
			"1계층 합계 대사: " + report.internalRun().status() + " (합계 44,000 KRW 동일 · 차액 0 KRW 상쇄 착시 재현)",
			"2계층 키 차집합 누락 주문: " + report.missingInSettlebookOrders().size() + "건 (BAEMIN_SIM:" + orderIdA + ")",
			"2계층 키 차집합 초과 주문: " + report.extraInSettlebookOrders().size() + "건 (BAEMIN_SIM:" + orderIdExtra + ")"
		);
		return new ScenarioExecutionResultView(
			"R3",
			"RECONCILIATION",
			"합계 0원 상쇄 불일치 (+22,000 누락 / -22,000 초과)",
			passed,
			elapsedMillis(startNanos),
			passed
				? "합계 금액이 완전히 상쇄(0 KRW)되는 불일치에서 누락 1건과 초과 1건을 모두 분리 탐지했습니다."
				: "합계 0원 상쇄 불일치 탐지 결과가 기대치와 다릅니다.",
			"make experiment SCENARIO=R3",
			metrics,
			assertions
		);
	}

	private ScenarioExecutionResultView buildR4Result(
		long startNanos,
		String firstStatus,
		String retryStatus,
		String externalVoucherNo,
		long postCalls,
		long getProbes
	) {
		Map<String, Object> metrics = new LinkedHashMap<>();
		metrics.put("firstAttemptStatus", firstStatus);
		metrics.put("retryAttemptStatus", retryStatus);
		metrics.put("totalErpPostCalls", postCalls);
		metrics.put("totalErpGetProbes", getProbes);

		boolean passed = "FAILED".equals(firstStatus) && "SENT".equals(retryStatus) && getProbes == 1L && postCalls == 1L;
		List<String> assertions = List.of(
			"1차 시도(COMMIT_THEN_TIMEOUT 504): " + firstStatus + " (외부 커밋 완료 후 응답 시간 초과)",
			"2차 재시도: " + retryStatus + " (외부 전표번호 " + externalVoucherNo + " 회수)",
			"호출 횟수 실측: 외부 GET 선조회 " + getProbes + "회, 누적 외부 POST " + postCalls + "회 (중복 POST 0회)"
		);
		return new ScenarioExecutionResultView(
			"R4",
			"RECONCILIATION",
			"외부 커밋 후 504 시간 초과 재시도 (재시도 전 선조회)",
			passed,
			elapsedMillis(startNanos),
			passed
				? "재시도 전 선조회(GET ?idempotencyKey=...)가 기커밋 전표를 회수해 중복 POST 없이 SENT로 복구했습니다."
				: "재시도 전 선조회 호출 횟수 또는 최종 상태가 기대치와 다릅니다.",
			"make experiment SCENARIO=R4",
			metrics,
			assertions
		);
	}

	private SeededLabStore seedStore(String prefix, Instant orderedAt) {
		return fixtureFactory.seedStore("EXP_" + prefix, "EXP-" + prefix, "Experiment Lab " + prefix, flatRateRule(), orderedAt, CREATED_BY);
	}

	private void prepareCleanSimulator() {
		simulatorAdapter.configureChaos("NONE", -1, 0);
		accountingErpCircuitBreaker.reset();
	}

	private VoucherDispatchService.DispatchOutcome ingestAndDispatch(
		SeededLabStore store,
		String eventId,
		String orderId,
		String signature,
		Instant orderedAt
	) {
		var ingested = ingestionService.ingest(
			store.tenantId(), "BAEMIN_SIM", signature, baeminOrderPayload(eventId, store.storeCode(), orderId, orderedAt)
		);
		return voucherDispatchService.dispatch(store.tenantId(), ingested.voucherId());
	}

	private static Map<String, Object> baseTierMetrics(
		ExternalGroundTruthReport report,
		boolean tier1Detected,
		boolean tier2Detected
	) {
		Map<String, Object> metrics = new LinkedHashMap<>();
		metrics.put("internalStatus", report.internalRun().status());
		metrics.put("internalDiscrepancyKrw", report.internalRun().discrepancyKrw());
		metrics.put("detectedByInternalTier1", tier1Detected);
		metrics.put("tier2Status", report.status());
		metrics.put("detectedByTier2External", tier2Detected);
		return metrics;
	}

	private static long elapsedMillis(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000L;
	}

	private record R2SeededData(
		List<ExternalPlatformOrderItem> statement,
		String expectedMissingVoucherKey,
		String orphanKey
	) {
	}
}
