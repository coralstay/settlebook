// ---
// title: settlebook-api/experiment/ExperimentLabService
// description: '격리된 임시 테넌트로 C1~C3 동시성 실험과 R1~R4 3자 대사 실험을 실제 PostgreSQL 18과 시뮬레이터에서 재현 실행하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 웹 콘솔과 운영자가 정적 리포트만 보는 데 그치지 않고 실제 백엔드 서비스·PostgreSQL 18 잠금·외부 시뮬레이터를 대상으로
//   7개 동시성 및 3자 대사 시나리오를 버튼 한 번으로 재현 실행하고 측정 수치를 즉시 검증해야 한다.
// [동작] ARCHIVED 상태의 격리 임시 테넌트를 생성해 운영/데모 테넌트(CHICKEN_KING)와 아웃박스 워커에 영향을 주지 않고
//   C1~R4를 ReentrantLock 직렬화 하에 실행한다. 종료 시 카오스 상태·회로 차단기·시뮬레이터 임시 전표를 원복한다.
// [확인] ExperimentLabIntegrationTest(전체 7개 시나리오 개별/일괄 실행·격리·권한 검증) 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 동시 실험 충돌을 막기 위해 단일 인스턴스 ReentrantLock으로 직렬화하며, C2~R4는 external-simulator 기동이 필요하다.

package com.settlebook.api.experiment;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.experiment.ExperimentSimulatorAdapter.ChaosStateSnapshot;
import com.settlebook.api.experiment.ExperimentSimulatorAdapter.ErpTelemetrySnapshot;
import com.settlebook.api.experiment.ExperimentViews.ExperimentExecutionView;
import com.settlebook.api.experiment.ExperimentViews.ExperimentReportView;
import com.settlebook.api.experiment.ExperimentViews.ScenarioExecutionResultView;
import com.settlebook.api.ingestion.DeliveryEventIngestionService;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.reconciliation.ExternalReconciliationEvaluator.ExternalPlatformOrderItem;
import com.settlebook.api.reconciliation.ReconciliationService;
import com.settlebook.api.reconciliation.SettlementReportService;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.service.TenantRuleService;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import com.settlebook.api.voucher.VoucherDispatchService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import lombok.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Live reproducible experiment runner executing real concurrency and 3-way reconciliation scenarios
 * against isolated ephemeral ARCHIVED tenants in PostgreSQL 18 and external-simulator.
 */
@Service
public class ExperimentLabService {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");
	private static final List<String> ALL_SCENARIO_ORDER = List.of("C1", "C2", "C3", "R1", "R2", "R3", "R4");

	private final TenantRepository tenantRepository;
	private final StoreRepository storeRepository;
	private final TenantRuleService tenantRuleService;
	private final TenantTransactionExecutor tenantTx;
	private final DeliveryEventIngestionService ingestionService;
	private final VoucherDispatchService voucherDispatchService;
	private final ReconciliationService reconciliationService;
	private final SettlementReportService reportService;
	private final CircuitBreaker accountingErpCircuitBreaker;
	private final ExperimentSimulatorAdapter simulatorAdapter;
	private final ExperimentReportCatalog reportCatalog;
	private final Clock clock;
	private final boolean liveExecutionEnabled;
	private final ReentrantLock runLock = new ReentrantLock();

	public ExperimentLabService(
		TenantRepository tenantRepository,
		StoreRepository storeRepository,
		TenantRuleService tenantRuleService,
		TenantTransactionExecutor tenantTx,
		DeliveryEventIngestionService ingestionService,
		VoucherDispatchService voucherDispatchService,
		ReconciliationService reconciliationService,
		SettlementReportService reportService,
		CircuitBreaker accountingErpCircuitBreaker,
		ExperimentSimulatorAdapter simulatorAdapter,
		ExperimentReportCatalog reportCatalog,
		Clock clock,
		@Value("${settlebook.experiment.enabled:false}") boolean liveExecutionEnabled
	) {
		this.tenantRepository = tenantRepository;
		this.storeRepository = storeRepository;
		this.tenantRuleService = tenantRuleService;
		this.tenantTx = tenantTx;
		this.ingestionService = ingestionService;
		this.voucherDispatchService = voucherDispatchService;
		this.reconciliationService = reconciliationService;
		this.reportService = reportService;
		this.accountingErpCircuitBreaker = accountingErpCircuitBreaker;
		this.simulatorAdapter = simulatorAdapter;
		this.reportCatalog = reportCatalog;
		this.clock = clock;
		this.liveExecutionEnabled = liveExecutionEnabled;
	}

	public ExperimentReportView getReport() {
		return reportCatalog.loadReport();
	}

	public ExperimentExecutionView runScenario(@NonNull String rawScenario) {
		if (!liveExecutionEnabled) {
			throw new IllegalStateException("라이브 실험 실행은 비운영 환경(dev/demo)에서만 허용됩니다 (settlebook.experiment.enabled=false).");
		}
		String scenario = ContractGuards.requireAllowed(
			rawScenario.trim().toUpperCase(Locale.ROOT),
			ExperimentViews.ALLOWED_SCENARIOS,
			"scenario"
		);

		boolean locked;
		try {
			locked = runLock.tryLock(500, TimeUnit.MILLISECONDS);
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("실험 락 대기 중 인터럽트가 발생했습니다.", ie);
		}
		if (!locked) {
			throw new IllegalStateException("이미 다른 실험 시나리오가 실행 중입니다. 완료 후 다시 시도하세요.");
		}

		long totalStart = System.nanoTime();
		try {
			List<String> targets = "ALL".equals(scenario) ? ALL_SCENARIO_ORDER : List.of(scenario);
			List<ScenarioExecutionResultView> results = new ArrayList<>(targets.size());
			for (String target : targets) {
				results.add(executeSingle(target));
			}
			long totalDurationMs = (System.nanoTime() - totalStart) / 1_000_000L;
			boolean allPassed = results.stream().allMatch(ScenarioExecutionResultView::passed);
			return new ExperimentExecutionView(scenario, clock.instant(), totalDurationMs, allPassed, results);
		} finally {
			runLock.unlock();
		}
	}

	private ScenarioExecutionResultView executeSingle(String id) {
		return switch (id) {
			case "C1" -> runC1();
			case "C2" -> runC2();
			case "C3" -> runC3();
			case "R1" -> runR1();
			case "R2" -> runR2();
			case "R3" -> runR3();
			case "R4" -> runR4();
			default -> throw new IllegalArgumentException("Unsupported scenario: " + id);
		};
	}

	private ScenarioExecutionResultView runC1() {
		long start = System.nanoTime();
		Instant now = clock.instant();
		LocalDate bizDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(bizDate);

		StormResult flat = runStoreStorm("C1F", flatRule(), orderedAt, bizDate);
		StormResult tiered = runStoreStorm("C1T", tieredRule(), orderedAt, bizDate);

		Map<String, Object> metrics = new LinkedHashMap<>();
		metrics.put("flat.wallMs", flat.wallMs());
		metrics.put("flat.freshP50Ms", flat.freshP50Ms());
		metrics.put("flat.freshP95Ms", flat.freshP95Ms());
		metrics.put("flat.dupP95Ms", flat.dupP95Ms());
		metrics.put("flat.orderCount", flat.orderCount());
		metrics.put("flat.royaltyFeeKrw", flat.royaltyFeeKrw());
		metrics.put("flat.errors", flat.errors());
		metrics.put("tiered.wallMs", tiered.wallMs());
		metrics.put("tiered.freshP50Ms", tiered.freshP50Ms());
		metrics.put("tiered.freshP95Ms", tiered.freshP95Ms());
		metrics.put("tiered.dupP95Ms", tiered.dupP95Ms());
		metrics.put("tiered.orderCount", tiered.orderCount());
		metrics.put("tiered.royaltyFeeKrw", tiered.royaltyFeeKrw());
		metrics.put("tiered.errors", tiered.errors());

		boolean passed = flat.errors() == 0
			&& tiered.errors() == 0
			&& flat.orderCount() == 5
			&& tiered.orderCount() == 5
			&& flat.royaltyFeeKrw() == 3_000L
			&& tiered.royaltyFeeKrw() == 4_400L;

		List<String> assertions = List.of(
			"정액제(FLAT_RATE): 오류 " + flat.errors() + "건, 주문 " + flat.orderCount() + "건, 로열티 " + flat.royaltyFeeKrw() + " KRW (기대: 3000 KRW)",
			"누진제(TIERED_PROGRESSIVE): 오류 " + tiered.errors() + "건, 주문 " + tiered.orderCount() + "건, 로열티 " + tiered.royaltyFeeKrw() + " KRW (기대: 4400 KRW)",
			"누진제 신규 주문 지연: p50=" + tiered.freshP50Ms() + "ms, p95=" + tiered.freshP95Ms() + "ms (전체 " + tiered.wallMs() + "ms)"
		);

		long durationMs = (System.nanoTime() - start) / 1_000_000L;
		return new ScenarioExecutionResultView(
			"C1",
			"CONCURRENCY",
			"웹훅 중복 폭주(12스레드) + 신규 주문(4스레드) 동시 경합",
			passed,
			durationMs,
			passed
				? "중복 선차단 및 누진 요율 선택적 잠금으로 오류 0건·정확한 로열티 합계(3,000 / 4,400 KRW)를 확인했습니다."
				: "웹훅 동시 경합 검증 조건 중 일부가 기대치와 다릅니다.",
			"make experiment SCENARIO=C1",
			metrics,
			assertions
		);
	}

	private ScenarioExecutionResultView runC2() {
		long start = System.nanoTime();
		Instant now = clock.instant();
		LocalDate bizDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(bizDate);
		Seeded fx = seedEphemeralTenant("C2", flatRule(), orderedAt);

		ChaosStateSnapshot previousChaos = simulatorAdapter.getChaosState();
		try {
			var order1 = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-c2-1", baeminPayload("evt-c2-1-" + fx.suffix(), fx.storeCode(), "ORD-C2-1-" + fx.suffix(), orderedAt));
			var order2 = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-c2-2", baeminPayload("evt-c2-2-" + fx.suffix(), fx.storeCode(), "ORD-C2-2-" + fx.suffix(), orderedAt));

			// Case A: 8 concurrent callers on 1 voucher (success with 60ms latency)
			simulatorAdapter.configureChaos("NONE", -1, 60);
			accountingErpCircuitBreaker.reset();
			ErpTelemetrySnapshot telBeforeSuccess = simulatorAdapter.getTelemetry();
			runConcurrentDispatch(fx.tenantId(), order1.voucherId(), 8);
			ErpTelemetrySnapshot telAfterSuccess = simulatorAdapter.getTelemetry();
			long postCallsOnSuccess = telAfterSuccess.postCalls() - telBeforeSuccess.postCalls();

			// Case B: 8 concurrent callers on 1 voucher during HTTP 503 outage
			simulatorAdapter.configureChaos("HTTP_503", -1, 0);
			accountingErpCircuitBreaker.reset();
			ErpTelemetrySnapshot telBefore503 = simulatorAdapter.getTelemetry();
			runConcurrentDispatch(fx.tenantId(), order2.voucherId(), 8);
			ErpTelemetrySnapshot telAfter503 = simulatorAdapter.getTelemetry();
			long postCallsOn503 = telAfter503.postCalls() - telBefore503.postCalls();
			int cbFailedOn503 = accountingErpCircuitBreaker.getMetrics().getNumberOfFailedCalls();
			String cbStateAfterSingleVoucher = accountingErpCircuitBreaker.getState().name();

			Map<String, Object> metrics = new LinkedHashMap<>();
			metrics.put("concurrentCallers", 8);
			metrics.put("erpPostCallsOnSuccess", postCallsOnSuccess);
			metrics.put("erpPostCallsOn503", postCallsOn503);
			metrics.put("circuitBreakerFailedCallsFromSingleVoucher", cbFailedOn503);
			metrics.put("circuitBreakerStateAfterSingleVoucher", cbStateAfterSingleVoucher);

			boolean passed = postCallsOnSuccess == 1L
				&& postCallsOn503 == 1L
				&& cbFailedOn503 == 1
				&& "CLOSED".equals(cbStateAfterSingleVoucher);

			List<String> assertions = List.of(
				"정상 응답 8스레드 동시 전송 → 외부 POST 호출 " + postCallsOnSuccess + "회 (기대: 1회)",
				"HTTP 503 장애 8스레드 동시 전송 → 외부 POST 호출 " + postCallsOn503 + "회 (기대: 1회)",
				"회로 차단기 실패 누적 " + cbFailedOn503 + "회, 최종 상태 " + cbStateAfterSingleVoucher + " (기대: 1회 · CLOSED)"
			);

			long durationMs = (System.nanoTime() - start) / 1_000_000L;
			return new ScenarioExecutionResultView(
				"C2",
				"CONCURRENCY",
				"단일 전표 8스레드 동시 전송 증폭 및 회로 차단기 오개방",
				passed,
				durationMs,
				passed
					? "단일 비행 병합(Single-Flight)이 8스레드 동시 호출을 1회로 병합해 회로 차단기 오개방(OPEN)을 차단했습니다."
					: "단일 전표 동시 전송 병합 기대치와 다릅니다.",
				"make experiment SCENARIO=C2",
				metrics,
				assertions
			);
		} finally {
			restoreChaosQuietly(previousChaos);
			accountingErpCircuitBreaker.reset();
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	private ScenarioExecutionResultView runC3() {
		long start = System.nanoTime();
		Instant now = clock.instant();
		LocalDate bizDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(bizDate);
		Seeded fx = seedEphemeralTenant("C3", flatRule(), orderedAt);

		ChaosStateSnapshot previousChaos = simulatorAdapter.getChaosState();
		try {
			simulatorAdapter.configureChaos("NONE", -1, 120);
			accountingErpCircuitBreaker.reset();

			int writers = 6;
			CountDownLatch ready = new CountDownLatch(writers + 1);
			CountDownLatch go = new CountDownLatch(1);
			List<Long> reconLatenciesMs = Collections.synchronizedList(new ArrayList<>());
			AtomicInteger totalSnapshots = new AtomicInteger();
			AtomicInteger tornReads = new AtomicInteger();
			AtomicInteger falsePositives = new AtomicInteger();
			AtomicInteger inFlightClassified = new AtomicInteger();
			AtomicInteger lockConflicts = new AtomicInteger();

			try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
				List<Future<?>> futures = new ArrayList<>();
				for (int i = 0; i < writers; i++) {
					int idx = i;
					futures.add(pool.submit(() -> {
						ready.countDown();
						try {
							go.await(10, TimeUnit.SECONDS);
							var ingested = ingestionService.ingest(
								fx.tenantId(), "BAEMIN_SIM", "sig-c3-" + idx,
								baeminPayload("evt-c3-" + fx.suffix() + "-" + idx, fx.storeCode(), "ORD-C3-" + fx.suffix() + "-" + idx, orderedAt.plusSeconds(idx * 10L))
							);
							Thread.sleep(60);
							voucherDispatchService.dispatch(fx.tenantId(), ingested.voucherId());
						} catch (InterruptedException ie) {
							Thread.currentThread().interrupt();
						}
					}));
				}
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						for (int iter = 0; iter < 8; iter++) {
							long t0 = System.nanoTime();
							try {
								var snap = reconciliationService.runReconciliation(fx.tenantId(), bizDate);
								reconLatenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
								totalSnapshots.incrementAndGet();
								long pVsL = ((Number) snap.details().get("platformVsLedgerDiscrepancyKrw")).longValue();
								int pending = ((Number) snap.details().get("pendingVoucherCount")).intValue();
								int failed = ((Number) snap.details().get("failedVoucherCount")).intValue();
								int dead = ((Number) snap.details().get("deadLetterVoucherCount")).intValue();
								String reason = String.valueOf(snap.details().getOrDefault("reasonCode", snap.status()));
								boolean alertable = !snap.details().containsKey("alertable")
									|| Boolean.TRUE.equals(snap.details().get("alertable"));
								if (pVsL != 0L) {
									tornReads.incrementAndGet();
								}
								if ("MISMATCHED".equals(snap.status()) && alertable && pVsL == 0L && pending > 0 && failed == 0 && dead == 0) {
									falsePositives.incrementAndGet();
								}
								if ("PIPELINE_IN_FLIGHT".equals(reason) && !alertable) {
									inFlightClassified.incrementAndGet();
								}
							} catch (IllegalStateException conflict) {
								lockConflicts.incrementAndGet();
							}
							Thread.sleep(30);
						}
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
				awaitLatch(ready, 10);
				go.countDown();
				awaitFutures(futures, 30);
			}

			Collections.sort(reconLatenciesMs);
			long p50 = percentile(reconLatenciesMs, 50);
			long p95 = percentile(reconLatenciesMs, 95);

			Map<String, Object> metrics = new LinkedHashMap<>();
			metrics.put("totalSnapshots", totalSnapshots.get());
			metrics.put("tornReads", tornReads.get());
			metrics.put("falsePositiveMismatchedOnFreshPending", falsePositives.get());
			metrics.put("inFlightClassified", inFlightClassified.get());
			metrics.put("lockConflicts409", lockConflicts.get());
			metrics.put("p50LatencyMs", p50);
			metrics.put("p95LatencyMs", p95);

			boolean passed = tornReads.get() == 0 && falsePositives.get() == 0 && totalSnapshots.get() == 8;

			List<String> assertions = List.of(
				"실시간 대사 스냅샷 " + totalSnapshots.get() + "회 중 찢어진 읽기(Torn Read) " + tornReads.get() + "건 (기대: 0건)",
				"진행 중(PENDING) 전표 거짓 불일치 경보 " + falsePositives.get() + "건 (기대: 0건)",
				"5분 유예 구간 PIPELINE_IN_FLIGHT(alertable=false) 분류 " + inFlightClassified.get() + "회, p50=" + p50 + "ms / p95=" + p95 + "ms"
			);

			long durationMs = (System.nanoTime() - start) / 1_000_000L;
			return new ScenarioExecutionResultView(
				"C3",
				"CONCURRENCY",
				"활성 트래픽 중 실시간 3자 대사 및 진행 중 오탐 경보",
				passed,
				durationMs,
				passed
					? "REPEATABLE READ 스냅샷과 5분 유예 구간으로 찢어진 읽기 0건·거짓 불일치 경보 0건을 달성했습니다."
					: "실시간 3자 대사 일관성 검증에 실패했습니다.",
				"make experiment SCENARIO=C3",
				metrics,
				assertions
			);
		} finally {
			restoreChaosQuietly(previousChaos);
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	private ScenarioExecutionResultView runR1() {
		long start = System.nanoTime();
		Instant now = clock.instant();
		LocalDate bizDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(bizDate);
		Seeded fx = seedEphemeralTenant("R1", flatRule(), orderedAt);

		ChaosStateSnapshot previousChaos = simulatorAdapter.getChaosState();
		try {
			simulatorAdapter.configureChaos("NONE", -1, 0);
			accountingErpCircuitBreaker.reset();

			List<ExternalPlatformOrderItem> statement = new ArrayList<>();
			for (int i = 1; i <= 5; i++) {
				String oid = "ORD-R1-" + fx.suffix() + "-" + i;
				statement.add(new ExternalPlatformOrderItem("BAEMIN_SIM", oid, 22_000L));
				if (i <= 4) {
					var res = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-r1-" + i, baeminPayload("evt-r1-" + fx.suffix() + "-" + i, fx.storeCode(), oid, orderedAt));
					voucherDispatchService.dispatch(fx.tenantId(), res.voucherId());
				}
			}

			var report = reconciliationService.verifyExternalGroundTruth(fx.tenantId(), bizDate, statement);
			String expectedMissingKey = "BAEMIN_SIM:ORD-R1-" + fx.suffix() + "-5";
			boolean tier1Detected = "MISMATCHED".equals(report.internalRun().status());
			boolean tier2Detected = "MISMATCHED".equals(report.status())
				&& report.missingInSettlebookOrders().contains(expectedMissingKey);

			Map<String, Object> metrics = new LinkedHashMap<>();
			metrics.put("internalStatus", report.internalRun().status());
			metrics.put("internalDiscrepancyKrw", report.internalRun().discrepancyKrw());
			metrics.put("detectedByInternalTier1", tier1Detected);
			metrics.put("tier2Status", report.status());
			metrics.put("detectedByTier2External", tier2Detected);
			metrics.put("missingOrdersCount", report.missingInSettlebookOrders().size());

			boolean passed = !tier1Detected && tier2Detected && report.missingInSettlebookOrders().size() == 1;
			List<String> assertions = List.of(
				"1계층 내부 대사: " + report.internalRun().status() + " (차액 " + report.internalRun().discrepancyKrw() + " KRW — 웹훅 침묵 유실 미탐지 재현)",
				"2계층 외부 원천 대사: " + report.status() + ", 누락 주문 " + report.missingInSettlebookOrders().size() + "건 (" + expectedMissingKey + ")"
			);

			long durationMs = (System.nanoTime() - start) / 1_000_000L;
			return new ScenarioExecutionResultView(
				"R1",
				"RECONCILIATION",
				"배달 플랫폼 웹훅 침묵 유실 (정산서 5건 중 1건 미도달)",
				passed,
				durationMs,
				passed
					? "1계층 내부 대사가 놓친 침묵 유실 주문 1건을 2계층 외부 원천 키 차집합으로 정확히 탐지했습니다."
					: "웹훅 침묵 유실 탐지 결과가 기대치와 다릅니다.",
				"make experiment SCENARIO=R1",
				metrics,
				assertions
			);
		} finally {
			restoreChaosQuietly(previousChaos);
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	private ScenarioExecutionResultView runR2() {
		long start = System.nanoTime();
		Instant now = clock.instant();
		LocalDate bizDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(bizDate);
		Seeded fx = seedEphemeralTenant("R2", flatRule(), orderedAt);

		ChaosStateSnapshot previousChaos = simulatorAdapter.getChaosState();
		try {
			simulatorAdapter.configureChaos("NONE", -1, 0);
			accountingErpCircuitBreaker.reset();

			List<ExternalPlatformOrderItem> statement = new ArrayList<>();
			String firstExternalVoucherNo = null;
			String firstOrderId = "ORD-R2-" + fx.suffix() + "-1";
			for (int i = 1; i <= 3; i++) {
				String oid = "ORD-R2-" + fx.suffix() + "-" + i;
				statement.add(new ExternalPlatformOrderItem("BAEMIN_SIM", oid, 22_000L));
				var res = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-r2-" + i, baeminPayload("evt-r2-" + fx.suffix() + "-" + i, fx.storeCode(), oid, orderedAt));
				var dispatched = voucherDispatchService.dispatch(fx.tenantId(), res.voucherId());
				if (i == 1) {
					firstExternalVoucherNo = dispatched.externalVoucherNo();
				}
			}

			if (firstExternalVoucherNo == null || firstExternalVoucherNo.isBlank()) {
				throw new IllegalStateException("R2 사전 전표 전송이 externalVoucherNo를 반환하지 않았습니다.");
			}
			// Simulate manual ERP deletion of voucher #1 and PITR orphan voucher created directly in ERP
			simulatorAdapter.deleteVoucherByNo(firstExternalVoucherNo);
			String orphanKey = "VCH:ORPHAN:" + fx.suffix();
			simulatorAdapter.insertOrphanVoucher(fx.tenantId(), orphanKey, bizDate, 22_600L);

			var report = reconciliationService.verifyExternalGroundTruth(fx.tenantId(), bizDate, statement);
			String expectedMissingVoucherKey = "VCH:ORIG:BAEMIN_SIM:" + firstOrderId;
			boolean tier1Detected = "MISMATCHED".equals(report.internalRun().status());
			boolean tier2Detected = "MISMATCHED".equals(report.status())
				&& report.missingInExternalErpVouchers().contains(expectedMissingVoucherKey)
				&& report.orphanInExternalErpVouchers().size() == 1;

			Map<String, Object> metrics = new LinkedHashMap<>();
			metrics.put("internalStatus", report.internalRun().status());
			metrics.put("internalDiscrepancyKrw", report.internalRun().discrepancyKrw());
			metrics.put("detectedByInternalTier1", tier1Detected);
			metrics.put("tier2Status", report.status());
			metrics.put("detectedByTier2External", tier2Detected);
			metrics.put("missingInErpCount", report.missingInExternalErpVouchers().size());
			metrics.put("orphanInErpCount", report.orphanInExternalErpVouchers().size());

			boolean passed = !tier1Detected && tier2Detected
				&& report.missingInExternalErpVouchers().size() == 1
				&& report.orphanInExternalErpVouchers().size() == 1;

			List<String> assertions = List.of(
				"1계층 내부 대사: " + report.internalRun().status() + " (차액 " + report.internalRun().discrepancyKrw() + " KRW — 외부 변조 미탐지 재현)",
				"외부 원장 수동 삭제 전표 탐지: " + report.missingInExternalErpVouchers().size() + "건 (" + expectedMissingVoucherKey + ")",
				"외부 원장 시점 복구(PITR) 고아 전표 탐지: " + report.orphanInExternalErpVouchers().size() + "건 (" + orphanKey + ")"
			);

			long durationMs = (System.nanoTime() - start) / 1_000_000L;
			return new ScenarioExecutionResultView(
				"R2",
				"RECONCILIATION",
				"외부 회계 수동 삭제(1건) + 시점 복구 고아 전표(1건)",
				passed,
				durationMs,
				passed
					? "외부 회계 GET 원천 조회 대조로 수동 삭제 1건과 고아 전표 1건을 동시에 탐지했습니다."
					: "외부 원장 누락/고아 탐지 결과가 기대치와 다릅니다.",
				"make experiment SCENARIO=R2",
				metrics,
				assertions
			);
		} finally {
			restoreChaosQuietly(previousChaos);
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	private ScenarioExecutionResultView runR3() {
		long start = System.nanoTime();
		Instant now = clock.instant();
		LocalDate bizDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(bizDate);
		Seeded fx = seedEphemeralTenant("R3", flatRule(), orderedAt);

		ChaosStateSnapshot previousChaos = simulatorAdapter.getChaosState();
		try {
			simulatorAdapter.configureChaos("NONE", -1, 0);
			accountingErpCircuitBreaker.reset();

			String oidA = "ORD-R3-A-" + fx.suffix();
			String oidB = "ORD-R3-B-" + fx.suffix();
			String oidExtra = "ORD-R3-EXTRA-" + fx.suffix();
			List<ExternalPlatformOrderItem> statement = List.of(
				new ExternalPlatformOrderItem("BAEMIN_SIM", oidA, 22_000L),
				new ExternalPlatformOrderItem("BAEMIN_SIM", oidB, 22_000L)
			);
			for (String oid : List.of(oidB, oidExtra)) {
				var res = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-" + oid, baeminPayload("evt-" + oid, fx.storeCode(), oid, orderedAt));
				voucherDispatchService.dispatch(fx.tenantId(), res.voucherId());
			}

			var report = reconciliationService.verifyExternalGroundTruth(fx.tenantId(), bizDate, statement);
			boolean tier1Detected = "MISMATCHED".equals(report.internalRun().status());
			boolean tier2Detected = "MISMATCHED".equals(report.status())
				&& report.missingInSettlebookOrders().contains("BAEMIN_SIM:" + oidA)
				&& report.extraInSettlebookOrders().contains("BAEMIN_SIM:" + oidExtra);

			Map<String, Object> metrics = new LinkedHashMap<>();
			metrics.put("internalStatus", report.internalRun().status());
			metrics.put("internalDiscrepancyKrw", report.internalRun().discrepancyKrw());
			metrics.put("detectedByInternalTier1", tier1Detected);
			metrics.put("tier2Status", report.status());
			metrics.put("detectedByTier2External", tier2Detected);
			metrics.put("missingOrdersCount", report.missingInSettlebookOrders().size());
			metrics.put("extraOrdersCount", report.extraInSettlebookOrders().size());

			boolean passed = !tier1Detected && tier2Detected
				&& report.missingInSettlebookOrders().size() == 1
				&& report.extraInSettlebookOrders().size() == 1;

			List<String> assertions = List.of(
				"1계층 합계 대사: " + report.internalRun().status() + " (합계 44,000 KRW 동일 · 차액 0 KRW 상쇄 착시 재현)",
				"2계층 키 차집합 누락 주문: " + report.missingInSettlebookOrders().size() + "건 (BAEMIN_SIM:" + oidA + ")",
				"2계층 키 차집합 초과 주문: " + report.extraInSettlebookOrders().size() + "건 (BAEMIN_SIM:" + oidExtra + ")"
			);

			long durationMs = (System.nanoTime() - start) / 1_000_000L;
			return new ScenarioExecutionResultView(
				"R3",
				"RECONCILIATION",
				"합계 0원 상쇄 불일치 (+22,000 누락 / -22,000 초과)",
				passed,
				durationMs,
				passed
					? "합계 금액이 완전히 상쇄(0 KRW)되는 불일치에서 누락 1건과 초과 1건을 모두 분리 탐지했습니다."
					: "합계 0원 상쇄 불일치 탐지 결과가 기대치와 다릅니다.",
				"make experiment SCENARIO=R3",
				metrics,
				assertions
			);
		} finally {
			restoreChaosQuietly(previousChaos);
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	private ScenarioExecutionResultView runR4() {
		long start = System.nanoTime();
		Instant now = clock.instant();
		LocalDate bizDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(bizDate);
		Seeded fx = seedEphemeralTenant("R4", flatRule(), orderedAt);

		ChaosStateSnapshot previousChaos = simulatorAdapter.getChaosState();
		try {
			accountingErpCircuitBreaker.reset();
			var order4 = ingestionService.ingest(
				fx.tenantId(), "BAEMIN_SIM", "sig-r4",
				baeminPayload("evt-r4-" + fx.suffix(), fx.storeCode(), "ORD-R4-" + fx.suffix(), orderedAt)
			);

			simulatorAdapter.configureChaos("COMMIT_THEN_TIMEOUT", 1, 0);
			ErpTelemetrySnapshot before = simulatorAdapter.getTelemetry();
			var firstAttempt = voucherDispatchService.dispatch(fx.tenantId(), order4.voucherId());
			var retryAttempt = voucherDispatchService.dispatch(fx.tenantId(), order4.voucherId());
			ErpTelemetrySnapshot after = simulatorAdapter.getTelemetry();

			long postCalls = after.postCalls() - before.postCalls();
			long getProbes = after.getProbes() - before.getProbes();

			Map<String, Object> metrics = new LinkedHashMap<>();
			metrics.put("firstAttemptStatus", firstAttempt.status());
			metrics.put("retryAttemptStatus", retryAttempt.status());
			metrics.put("totalErpPostCalls", postCalls);
			metrics.put("totalErpGetProbes", getProbes);

			boolean passed = "FAILED".equals(firstAttempt.status())
				&& "SENT".equals(retryAttempt.status())
				&& getProbes == 1L
				&& postCalls == 1L;

			List<String> assertions = List.of(
				"1차 시도(COMMIT_THEN_TIMEOUT 504): " + firstAttempt.status() + " (외부 커밋 완료 후 응답 시간 초과)",
				"2차 재시도: " + retryAttempt.status() + " (외부 전표번호 " + retryAttempt.externalVoucherNo() + " 회수)",
				"호출 횟수 실측: 외부 GET 선조회 " + getProbes + "회, 누적 외부 POST " + postCalls + "회 (중복 POST 0회)"
			);

			long durationMs = (System.nanoTime() - start) / 1_000_000L;
			return new ScenarioExecutionResultView(
				"R4",
				"RECONCILIATION",
				"외부 커밋 후 504 시간 초과 재시도 (재시도 전 선조회)",
				passed,
				durationMs,
				passed
					? "재시도 전 선조회(GET ?idempotencyKey=...)가 기커밋 전표를 회수해 중복 POST 없이 SENT로 복구했습니다."
					: "재시도 전 선조회 호출 횟수 또는 최종 상태가 기대치와 다릅니다.",
				"make experiment SCENARIO=R4",
				metrics,
				assertions
			);
		} finally {
			restoreChaosQuietly(previousChaos);
			accountingErpCircuitBreaker.reset();
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	private StormResult runStoreStorm(String prefix, SettlementRuleSpec rule, Instant orderedAt, LocalDate bizDate) {
		Seeded fx = seedEphemeralTenant(prefix, rule, orderedAt);
		String dupPayload = baeminPayload("evt-dup-" + fx.suffix(), fx.storeCode(), "ORD-DUP-" + fx.suffix(), orderedAt);
		ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-seed", dupPayload);

		int dupThreads = 12;
		int freshThreads = 4;
		CountDownLatch ready = new CountDownLatch(dupThreads + freshThreads);
		CountDownLatch go = new CountDownLatch(1);
		List<Long> freshLatenciesMs = Collections.synchronizedList(new ArrayList<>());
		List<Long> dupLatenciesMs = Collections.synchronizedList(new ArrayList<>());
		AtomicInteger errors = new AtomicInteger();

		long wallStart = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < dupThreads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						long t0 = System.nanoTime();
						ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-dup", dupPayload);
						dupLatenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
					} catch (Throwable t) {
						errors.incrementAndGet();
					}
				}));
			}
			for (int i = 1; i <= freshThreads; i++) {
				int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						long t0 = System.nanoTime();
						ingestionService.ingest(
							fx.tenantId(), "BAEMIN_SIM", "sig-f-" + idx,
							baeminPayload("evt-f-" + fx.suffix() + "-" + idx, fx.storeCode(), "ORD-F-" + fx.suffix() + "-" + idx, orderedAt.plusSeconds(idx))
						);
						freshLatenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
					} catch (Throwable t) {
						errors.incrementAndGet();
					}
				}));
			}
			awaitLatch(ready, 10);
			go.countDown();
			awaitFutures(futures, 30);
		}
		long wallMs = (System.nanoTime() - wallStart) / 1_000_000L;
		Collections.sort(freshLatenciesMs);
		Collections.sort(dupLatenciesMs);

		List<SettlementReportService.DailySettlementView> daily = reportService.listDailyStoreSettlements(
			fx.tenantId(), bizDate, bizDate, null, null
		);
		int orderCount = daily.stream().mapToInt(SettlementReportService.DailySettlementView::orderCount).sum();
		long royaltyFeeKrw = daily.stream().mapToLong(SettlementReportService.DailySettlementView::royaltyFeeKrw).sum();
		return new StormResult(
			wallMs,
			errors.get(),
			percentile(freshLatenciesMs, 50),
			percentile(freshLatenciesMs, 95),
			percentile(dupLatenciesMs, 95),
			orderCount,
			royaltyFeeKrw
		);
	}

	private void runConcurrentDispatch(UUID tenantId, UUID voucherId, int threads) {
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						voucherDispatchService.dispatch(tenantId, voucherId);
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			awaitLatch(ready, 10);
			go.countDown();
			awaitFutures(futures, 15);
		}
	}

	private Seeded seedEphemeralTenant(String prefix, SettlementRuleSpec rule, Instant orderedAt) {
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "EXP-" + prefix + "-" + suf;
		Instant now = clock.instant();
		// ARCHIVED isolates ephemeral experiments from OutboxRelayWorker (which only polls ACTIVE tenants)
		tenantRepository.saveAndFlush(
			new TenantEntity(tenantId, "EXP_" + prefix + "_" + suf, "Experiment Lab " + prefix, "ARCHIVED", now, now)
		);
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Lab Store " + suf, "123-45-67890", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(tenantId, orderedAt.minusSeconds(86_400L), rule, "experiment-lab@settlebook.dev");
		return new Seeded(tenantId, storeCode, suf);
	}

	private void restoreChaosQuietly(ChaosStateSnapshot previous) {
		try {
			simulatorAdapter.configureChaos(previous.erpFailureMode(), previous.remainingFailures(), previous.latencyMs());
		} catch (RuntimeException ignored) {
			// Best-effort restore
		}
	}

	private static Instant middayKst(LocalDate bizDate) {
		return bizDate.atTime(12, 0).atZone(KST).toInstant();
	}

	private static void awaitLatch(CountDownLatch latch, long timeoutSeconds) {
		try {
			if (!latch.await(timeoutSeconds, TimeUnit.SECONDS)) {
				throw new IllegalStateException("실험 스레드 준비 대기 시간이 초과되었습니다.");
			}
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("실험 스레드 준비 중 인터럽트가 발생했습니다.", ie);
		}
	}

	private static void awaitFutures(List<Future<?>> futures, long timeoutSeconds) {
		for (Future<?> f : futures) {
			try {
				f.get(timeoutSeconds, TimeUnit.SECONDS);
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("실험 스레드 실행 중 인터럽트가 발생했습니다.", ie);
			} catch (ExecutionException | TimeoutException ex) {
				throw new IllegalStateException("실험 스레드 실행 중 오류가 발생했습니다: " + ex.getMessage(), ex);
			}
		}
	}

	private static SettlementRuleSpec flatRule() {
		return new SettlementRuleSpec(
			0, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	private static SettlementRuleSpec tieredRule() {
		return new SettlementRuleSpec(
			0, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0, 0L, true,
				List.of(new SettlementRuleSpec.RoyaltyTier(20_000L, 200)),
				500
			),
			SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	private static String baeminPayload(String eventId, String storeCode, String orderNo, Instant orderedAt) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "%s",
			  "amounts": {"foodAmount": 20000, "deliveryTip": 2000}
			}
			""".formatted(eventId, storeCode, orderNo, orderedAt);
	}

	private static long percentile(List<Long> sorted, int pct) {
		if (sorted.isEmpty()) {
			return 0L;
		}
		int idx = Math.min(sorted.size() - 1, Math.max(0, (int) Math.ceil((pct / 100.0) * sorted.size()) - 1));
		return sorted.get(idx);
	}

	private record Seeded(UUID tenantId, String storeCode, String suffix) {
	}

	private record StormResult(
		long wallMs,
		int errors,
		long freshP50Ms,
		long freshP95Ms,
		long dupP95Ms,
		int orderCount,
		long royaltyFeeKrw
	) {
	}
}
