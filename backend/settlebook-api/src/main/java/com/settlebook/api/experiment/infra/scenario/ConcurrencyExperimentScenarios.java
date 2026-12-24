// ---
// title: settlebook-api/experiment/infra/scenario/ConcurrencyExperimentScenarios
// description: '동시성 실험 시나리오 C1(웹훅 중복 폭주)·C2(전표 단일 비행 병합)·C3(활성 트래픽 실시간 대사) 실행기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ExperimentLabService(890줄)에 동시성(C1~C3)과 3자 대사(R1~R4) 시나리오가 모두 몰려 있어
//   파일 길이(480줄)와 메서드 길이(65줄)·순환 복잡도(7) 기준을 초과했다.
// [동작] ARCHIVED 격리 테넌트를 생성한 뒤 C1(중복 12+신규 4 동시 경합), C2(단일 전표 8스레드 전송·503 차단기),
//   C3(활성 쓰기 6스레드 + 실시간 스냅샷 대사 8회)를 실행하고 결정론적 불변식과 지연 지표를 반환한다.
// [확인] ExperimentLabIntegrationTest 및 checkstyleMain으로 검증한다.
// [한계] C2·C3는 external-simulator 기동이 필요하며 실행 전후 카오스·회로 차단기는 LabSimulatorSessionGuard가 원복한다.

package com.settlebook.api.experiment.infra.scenario;

import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.KST;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.baeminOrderPayload;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.flatRateRule;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.middayKst;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.tieredProgressiveRule;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.awaitFutures;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.awaitLatchOrThrow;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.percentile;

import com.settlebook.api.experiment.application.ExperimentSimulatorAdapter.ErpTelemetrySnapshot;
import com.settlebook.api.experiment.application.ExperimentSimulatorAdapter;
import com.settlebook.api.experiment.application.ExperimentViews.ScenarioExecutionResultView;
import com.settlebook.api.experiment.application.LabSimulatorSessionGuard;
import com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.SeededLabStore;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.reconciliation.application.ReconciliationService.ReconciliationRunView;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Executes live concurrency verification scenarios C1, C2, and C3 against isolated ARCHIVED tenants.
 */
@Component
@RequiredArgsConstructor
public class ConcurrencyExperimentScenarios {

	private static final String CREATED_BY = "experiment-lab@settlebook.dev";

	private final EphemeralLabTenantFixtureFactory fixtureFactory;
	private final LabSimulatorSessionGuard simulatorGuard;
	private final DeliveryEventIngestionService ingestionService;
	private final VoucherDispatchService voucherDispatchService;
	private final ReconciliationService reconciliationService;
	private final SettlementReportService reportService;
	private final CircuitBreaker accountingErpCircuitBreaker;
	private final ExperimentSimulatorAdapter simulatorAdapter;
	private final Clock clock;

	public ScenarioExecutionResultView runC1() {
		long startNanos = System.nanoTime();
		LocalDate businessDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(businessDate);
		StormResult flatResult = runStoreStorm("C1F", flatRateRule(), orderedAt, businessDate);
		StormResult tieredResult = runStoreStorm("C1T", tieredProgressiveRule(), orderedAt, businessDate);

		Map<String, Object> metrics = buildC1Metrics(flatResult, tieredResult);
		boolean passed = isStormValid(flatResult, 3_000L) && isStormValid(tieredResult, 4_400L);
		List<String> assertions = List.of(
			"정액제(FLAT_RATE): 오류 " + flatResult.errors() + "건, 주문 " + flatResult.orderCount() + "건, 로열티 " + flatResult.royaltyFeeKrw() + " KRW (기대: 3000 KRW)",
			"누진제(TIERED_PROGRESSIVE): 오류 " + tieredResult.errors() + "건, 주문 " + tieredResult.orderCount() + "건, 로열티 " + tieredResult.royaltyFeeKrw() + " KRW (기대: 4400 KRW)",
			"누진제 신규 주문 지연: p50=" + tieredResult.freshP50Ms() + "ms, p95=" + tieredResult.freshP95Ms() + "ms (전체 " + tieredResult.wallMs() + "ms)"
		);
		return new ScenarioExecutionResultView(
			"C1",
			"CONCURRENCY",
			"웹훅 중복 폭주(12스레드) + 신규 주문(4스레드) 동시 경합",
			passed,
			elapsedMillis(startNanos),
			passed
				? "중복 선차단 및 누진 요율 선택적 잠금으로 오류 0건·정확한 로열티 합계(3,000 / 4,400 KRW)를 확인했습니다."
				: "웹훅 동시 경합 검증 조건 중 일부가 기대치와 다릅니다.",
			"make experiment SCENARIO=C1",
			metrics,
			assertions
		);
	}

	public ScenarioExecutionResultView runC2() {
		long startNanos = System.nanoTime();
		LocalDate businessDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(businessDate);
		SeededLabStore store = seedExperimentStore("C2", flatRateRule(), orderedAt);

		try (var ignoredSession = simulatorGuard.openSession(store.tenantId(), true)) {
			var order1 = ingestOrder(store, "evt-c2-1-" + store.suffix(), "ORD-C2-1-" + store.suffix(), "sig-c2-1", orderedAt);
			var order2 = ingestOrder(store, "evt-c2-2-" + store.suffix(), "ORD-C2-2-" + store.suffix(), "sig-c2-2", orderedAt);
			long postCallsOnSuccess = measureConcurrentDispatchPosts(store.tenantId(), order1.voucherId(), "NONE", 60);
			long postCallsOn503 = measureConcurrentDispatchPosts(store.tenantId(), order2.voucherId(), "HTTP_503", 0);
			int circuitBreakerFailedCalls = accountingErpCircuitBreaker.getMetrics().getNumberOfFailedCalls();
			String circuitBreakerState = accountingErpCircuitBreaker.getState().name();
			return buildC2Result(startNanos, postCallsOnSuccess, postCallsOn503, circuitBreakerFailedCalls, circuitBreakerState);
		}
	}

	public ScenarioExecutionResultView runC3() {
		long startNanos = System.nanoTime();
		LocalDate businessDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(businessDate);
		SeededLabStore store = seedExperimentStore("C3", flatRateRule(), orderedAt);

		try (var ignoredSession = simulatorGuard.openSession(store.tenantId(), false)) {
			simulatorAdapter.configureChaos("NONE", -1, 120);
			accountingErpCircuitBreaker.reset();
			LiveReconciliationStats stats = executeLiveReconciliationTraffic(store, orderedAt, businessDate);
			return buildC3Result(startNanos, stats);
		}
	}

	private long measureConcurrentDispatchPosts(UUID tenantId, UUID voucherId, String chaosFailureMode, int latencyMillis) {
		simulatorAdapter.configureChaos(chaosFailureMode, -1, latencyMillis);
		accountingErpCircuitBreaker.reset();
		ErpTelemetrySnapshot before = simulatorAdapter.getTelemetry();
		runConcurrentDispatch(tenantId, voucherId, 8);
		return simulatorAdapter.getTelemetry().postCalls() - before.postCalls();
	}

	private ScenarioExecutionResultView buildC2Result(
		long startNanos, long postCallsOnSuccess, long postCallsOn503, int circuitBreakerFailedCalls, String circuitBreakerState
	) {
		Map<String, Object> metrics = new LinkedHashMap<>();
		metrics.put("concurrentCallers", 8);
		metrics.put("erpPostCallsOnSuccess", postCallsOnSuccess);
		metrics.put("erpPostCallsOn503", postCallsOn503);
		metrics.put("circuitBreakerFailedCallsFromSingleVoucher", circuitBreakerFailedCalls);
		metrics.put("circuitBreakerStateAfterSingleVoucher", circuitBreakerState);

		boolean passed = postCallsOnSuccess == 1L && postCallsOn503 == 1L
			&& circuitBreakerFailedCalls == 1 && "CLOSED".equals(circuitBreakerState);
		List<String> assertions = List.of(
			"정상 응답 8스레드 동시 전송 → 외부 POST 호출 " + postCallsOnSuccess + "회 (기대: 1회)",
			"HTTP 503 장애 8스레드 동시 전송 → 외부 POST 호출 " + postCallsOn503 + "회 (기대: 1회)",
			"회로 차단기 실패 누적 " + circuitBreakerFailedCalls + "회, 최종 상태 " + circuitBreakerState + " (기대: 1회 · CLOSED)"
		);
		return new ScenarioExecutionResultView(
			"C2", "CONCURRENCY", "단일 전표 8스레드 동시 전송 증폭 및 회로 차단기 오개방",
			passed, elapsedMillis(startNanos),
			passed
				? "단일 비행 병합(Single-Flight)이 8스레드 동시 호출을 1회로 병합해 회로 차단기 오개방(OPEN)을 차단했습니다."
				: "단일 전표 동시 전송 병합 기대치와 다릅니다.",
			"make experiment SCENARIO=C2", metrics, assertions
		);
	}

	private LiveReconciliationStats executeLiveReconciliationTraffic(SeededLabStore store, Instant orderedAt, LocalDate businessDate) {
		int writerCount = 6;
		CountDownLatch readyLatch = new CountDownLatch(writerCount + 1);
		CountDownLatch startLatch = new CountDownLatch(1);
		LiveReconciliationStats stats = new LiveReconciliationStats();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int writerIndex = 0; writerIndex < writerCount; writerIndex++) {
				int index = writerIndex;
				futures.add(pool.submit(() -> runC3Writer(store, orderedAt, index, readyLatch, startLatch)));
			}
			futures.add(pool.submit(() -> runC3Reader(store.tenantId(), businessDate, readyLatch, startLatch, stats)));
			awaitLatchOrThrow(readyLatch, 10);
			startLatch.countDown();
			awaitFutures(futures, 30);
		}
		return stats;
	}

	private void runC3Writer(
		SeededLabStore store, Instant orderedAt, int writerIndex, CountDownLatch readyLatch, CountDownLatch startLatch
	) {
		readyLatch.countDown();
		try {
			startLatch.await(10, TimeUnit.SECONDS);
			var ingested = ingestOrder(
				store,
				"evt-c3-" + store.suffix() + "-" + writerIndex,
				"ORD-C3-" + store.suffix() + "-" + writerIndex,
				"sig-c3-" + writerIndex,
				orderedAt.plusSeconds(writerIndex * 10L)
			);
			Thread.sleep(60);
			voucherDispatchService.dispatch(store.tenantId(), ingested.voucherId());
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
		}
	}

	private void runC3Reader(
		UUID tenantId,
		LocalDate businessDate,
		CountDownLatch readyLatch,
		CountDownLatch startLatch,
		LiveReconciliationStats stats
	) {
		readyLatch.countDown();
		try {
			startLatch.await(10, TimeUnit.SECONDS);
			for (int iteration = 0; iteration < 8; iteration++) {
				sampleReconciliationOnce(tenantId, businessDate, stats);
				Thread.sleep(30);
			}
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
		}
	}

	private void sampleReconciliationOnce(UUID tenantId, LocalDate businessDate, LiveReconciliationStats stats) {
		long startedNanos = System.nanoTime();
		try {
			ReconciliationRunView snapshot = reconciliationService.runReconciliation(tenantId, businessDate);
			stats.latenciesMs.add(elapsedMillis(startedNanos));
			stats.totalSnapshots.incrementAndGet();
			classifySnapshotOutcome(snapshot, stats);
		} catch (IllegalStateException lockConflict) {
			stats.lockConflicts.incrementAndGet();
		}
	}

	private static void classifySnapshotOutcome(ReconciliationRunView snapshot, LiveReconciliationStats stats) {
		Map<String, Object> details = snapshot.details();
		long platformVsLedgerDiff = ((Number) details.get("platformVsLedgerDiscrepancyKrw")).longValue();
		String reasonCode = String.valueOf(details.getOrDefault("reasonCode", snapshot.status()));
		boolean isAlertable = !Boolean.FALSE.equals(details.get("alertable"));

		if (platformVsLedgerDiff != 0L) {
			stats.tornReads.incrementAndGet();
		}
		if (isFalsePositiveFreshPending(snapshot.status(), isAlertable, platformVsLedgerDiff, details)) {
			stats.falsePositives.incrementAndGet();
		}
		if ("PIPELINE_IN_FLIGHT".equals(reasonCode) && !isAlertable) {
			stats.inFlightClassified.incrementAndGet();
		}
	}

	private static boolean isFalsePositiveFreshPending(
		String status,
		boolean isAlertable,
		long platformVsLedgerDiff,
		Map<String, Object> details
	) {
		if (!"MISMATCHED".equals(status) || !isAlertable || platformVsLedgerDiff != 0L) {
			return false;
		}
		int pendingCount = ((Number) details.get("pendingVoucherCount")).intValue();
		int failedCount = ((Number) details.get("failedVoucherCount")).intValue();
		int deadLetterCount = ((Number) details.get("deadLetterVoucherCount")).intValue();
		return pendingCount > 0 && failedCount == 0 && deadLetterCount == 0;
	}

	private ScenarioExecutionResultView buildC3Result(long startNanos, LiveReconciliationStats stats) {
		Collections.sort(stats.latenciesMs);
		long p50Millis = percentile(stats.latenciesMs, 50);
		long p95Millis = percentile(stats.latenciesMs, 95);

		Map<String, Object> metrics = new LinkedHashMap<>();
		metrics.put("totalSnapshots", stats.totalSnapshots.get());
		metrics.put("tornReads", stats.tornReads.get());
		metrics.put("falsePositiveMismatchedOnFreshPending", stats.falsePositives.get());
		metrics.put("inFlightClassified", stats.inFlightClassified.get());
		metrics.put("lockConflicts409", stats.lockConflicts.get());
		metrics.put("p50LatencyMs", p50Millis);
		metrics.put("p95LatencyMs", p95Millis);

		boolean passed = stats.tornReads.get() == 0 && stats.falsePositives.get() == 0 && stats.totalSnapshots.get() == 8;
		List<String> assertions = List.of(
			"실시간 대사 스냅샷 " + stats.totalSnapshots.get() + "회 중 찢어진 읽기(Torn Read) " + stats.tornReads.get() + "건 (기대: 0건)",
			"진행 중(PENDING) 전표 거짓 불일치 경보 " + stats.falsePositives.get() + "건 (기대: 0건)",
			"5분 유예 구간 PIPELINE_IN_FLIGHT(alertable=false) 분류 " + stats.inFlightClassified.get() + "회, p50=" + p50Millis + "ms / p95=" + p95Millis + "ms"
		);
		return new ScenarioExecutionResultView(
			"C3",
			"CONCURRENCY",
			"활성 트래픽 중 실시간 3자 대사 및 진행 중 오탐 경보",
			passed,
			elapsedMillis(startNanos),
			passed
				? "REPEATABLE READ 스냅샷과 5분 유예 구간으로 찢어진 읽기 0건·거짓 불일치 경보 0건을 달성했습니다."
				: "실시간 3자 대사 일관성 검증에 실패했습니다.",
			"make experiment SCENARIO=C3",
			metrics,
			assertions
		);
	}

	private StormResult runStoreStorm(String prefix, SettlementRuleSpec ruleSpec, Instant orderedAt, LocalDate businessDate) {
		SeededLabStore store = seedExperimentStore(prefix, ruleSpec, orderedAt);
		String duplicatePayload = baeminOrderPayload("evt-dup-" + store.suffix(), store.storeCode(), "ORD-DUP-" + store.suffix(), orderedAt);
		ingestionService.ingest(store.tenantId(), "BAEMIN_SIM", "sig-seed", duplicatePayload);

		StormCounters counters = executeStormThreads(store, duplicatePayload, orderedAt);
		Collections.sort(counters.freshLatenciesMs);
		Collections.sort(counters.duplicateLatenciesMs);

		List<SettlementReportService.DailySettlementView> dailyRows = reportService.listDailyStoreSettlements(
			store.tenantId(), businessDate, businessDate, null, null
		);
		int orderCount = dailyRows.stream().mapToInt(SettlementReportService.DailySettlementView::orderCount).sum();
		long royaltyFeeKrw = dailyRows.stream().mapToLong(SettlementReportService.DailySettlementView::royaltyFeeKrw).sum();
		return new StormResult(
			counters.wallMillis,
			counters.errors.get(),
			percentile(counters.freshLatenciesMs, 50),
			percentile(counters.freshLatenciesMs, 95),
			percentile(counters.duplicateLatenciesMs, 95),
			orderCount,
			royaltyFeeKrw
		);
	}

	private StormCounters executeStormThreads(SeededLabStore store, String duplicatePayload, Instant orderedAt) {
		CountDownLatch readyLatch = new CountDownLatch(16);
		CountDownLatch startLatch = new CountDownLatch(1);
		StormCounters counters = new StormCounters();
		long wallStartNanos = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int index = 0; index < 12; index++) {
				futures.add(pool.submit(() -> runStormIngestTask(
					store.tenantId(), "sig-dup", duplicatePayload, readyLatch, startLatch, counters.duplicateLatenciesMs, counters.errors
				)));
			}
			for (int freshIndex = 1; freshIndex <= 4; freshIndex++) {
				int index = freshIndex;
				String payload = baeminOrderPayload(
					"evt-f-" + store.suffix() + "-" + index, store.storeCode(), "ORD-F-" + store.suffix() + "-" + index, orderedAt.plusSeconds(index)
				);
				futures.add(pool.submit(() -> runStormIngestTask(
					store.tenantId(), "sig-f-" + index, payload, readyLatch, startLatch, counters.freshLatenciesMs, counters.errors
				)));
			}
			awaitLatchOrThrow(readyLatch, 10);
			startLatch.countDown();
			awaitFutures(futures, 30);
		}
		counters.wallMillis = elapsedMillis(wallStartNanos);
		return counters;
	}

	private void runStormIngestTask(
		UUID tenantId, String signature, String payload,
		CountDownLatch readyLatch, CountDownLatch startLatch,
		List<Long> latencySink, AtomicInteger errorCounter
	) {
		readyLatch.countDown();
		try {
			startLatch.await(10, TimeUnit.SECONDS);
			long startedNanos = System.nanoTime();
			ingestionService.ingest(tenantId, "BAEMIN_SIM", signature, payload);
			latencySink.add(elapsedMillis(startedNanos));
		} catch (Throwable failure) {
			errorCounter.incrementAndGet();
		}
	}

	private void runConcurrentDispatch(UUID tenantId, UUID voucherId, int threadCount) {
		CountDownLatch readyLatch = new CountDownLatch(threadCount);
		CountDownLatch startLatch = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int index = 0; index < threadCount; index++) {
				futures.add(pool.submit(() -> {
					readyLatch.countDown();
					try {
						startLatch.await(10, TimeUnit.SECONDS);
						voucherDispatchService.dispatch(tenantId, voucherId);
					} catch (InterruptedException interruptedException) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			awaitLatchOrThrow(readyLatch, 10);
			startLatch.countDown();
			awaitFutures(futures, 15);
		}
	}

	private SeededLabStore seedExperimentStore(String prefix, SettlementRuleSpec ruleSpec, Instant orderedAt) {
		return fixtureFactory.seedStore("EXP_" + prefix, "EXP-" + prefix, "Experiment Lab " + prefix, ruleSpec, orderedAt, CREATED_BY);
	}

	private DeliveryEventIngestionService.IngestionOutcome ingestOrder(
		SeededLabStore store, String eventId, String orderNo, String signature, Instant orderedAt
	) {
		return ingestionService.ingest(
			store.tenantId(), "BAEMIN_SIM", signature, baeminOrderPayload(eventId, store.storeCode(), orderNo, orderedAt)
		);
	}

	private static boolean isStormValid(StormResult result, long expectedRoyaltyKrw) {
		return result.errors() == 0 && result.orderCount() == 5 && result.royaltyFeeKrw() == expectedRoyaltyKrw;
	}

	private static Map<String, Object> buildC1Metrics(StormResult flat, StormResult tiered) {
		Map<String, Object> metrics = new LinkedHashMap<>();
		putStormMetrics(metrics, "flat", flat);
		putStormMetrics(metrics, "tiered", tiered);
		return metrics;
	}

	private static void putStormMetrics(Map<String, Object> metrics, String prefix, StormResult result) {
		metrics.put(prefix + ".wallMs", result.wallMs());
		metrics.put(prefix + ".freshP50Ms", result.freshP50Ms());
		metrics.put(prefix + ".freshP95Ms", result.freshP95Ms());
		metrics.put(prefix + ".dupP95Ms", result.dupP95Ms());
		metrics.put(prefix + ".orderCount", result.orderCount());
		metrics.put(prefix + ".royaltyFeeKrw", result.royaltyFeeKrw());
		metrics.put(prefix + ".errors", result.errors());
	}

	private static long elapsedMillis(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000L;
	}

	private record StormResult(
		long wallMs, int errors, long freshP50Ms, long freshP95Ms, long dupP95Ms, int orderCount, long royaltyFeeKrw
	) {
	}

	private static final class StormCounters {
		private final List<Long> freshLatenciesMs = Collections.synchronizedList(new ArrayList<>());
		private final List<Long> duplicateLatenciesMs = Collections.synchronizedList(new ArrayList<>());
		private final AtomicInteger errors = new AtomicInteger();
		private long wallMillis;
	}

	private static final class LiveReconciliationStats {
		private final List<Long> latenciesMs = Collections.synchronizedList(new ArrayList<>());
		private final AtomicInteger totalSnapshots = new AtomicInteger();
		private final AtomicInteger tornReads = new AtomicInteger();
		private final AtomicInteger falsePositives = new AtomicInteger();
		private final AtomicInteger inFlightClassified = new AtomicInteger();
		private final AtomicInteger lockConflicts = new AtomicInteger();
	}
}
