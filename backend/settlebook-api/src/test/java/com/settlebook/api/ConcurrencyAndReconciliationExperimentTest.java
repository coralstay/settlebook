// ---
// title: settlebook-api/test/ConcurrencyAndReconciliationExperimentTest
// description: '동시성 쓰기 경합·단일 전표 호출 증폭·전송 중 거짓 불일치·3자 대사 4대 사각지대를 정량 측정하는 실험 하네스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 동시성 최적화와 2계층 외부 정본 3자 대사 개선 전후의 실제 지연·외부 호출 증폭·거짓 경보율·결함 탐지율을
//   추측이 아닌 실제 PostgreSQL 18 측정 수치로 비교 검증해야 한다.
// [동작] C1(워밍업 2회 후 교차 순서 5회 반복으로 중복 폭주+신규 주문 지연 및 정산 불변식 측정), C2(단일 전표 8스레드 동시 호출 증폭 및 회로 차단기 오개방),
//   C3(전송 중 3자 대사 거짓 불일치율), R1~R4(웹훅 누락·외부 회계 삭제/유령·상쇄 착시·커밋 후 타임아웃 재시도)를
//   실행하고 구조화된 JSON 측정치를 출력한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.ConcurrencyAndReconciliationExperimentTest 실행으로 검증한다.
// [한계] 로컬 Testcontainers PostgreSQL 18 및 가상 스레드 환경 실측치이며 운영 네트워크 RTT 편차와 다중 인스턴스 분산 경합은 반영하지 않는다.

package com.settlebook.api;

import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ConcurrencyAndReconciliationExperimentTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final Map<String, Object> METRICS = Collections.synchronizedMap(new LinkedHashMap<>());
	private static final Map<String, Object> RECON_FAULTS = Collections.synchronizedMap(new LinkedHashMap<>());

	private static HttpServer erpServer;
	private static final ConcurrentHashMap<String, StoredErpRecord> erpStore = new ConcurrentHashMap<>();
	private static final AtomicInteger erpPostAttempts = new AtomicInteger();
	private static final AtomicInteger erpGetProbes = new AtomicInteger();
	private static final AtomicInteger erpVoucherSeq = new AtomicInteger();
	private static final AtomicBoolean erpFail503 = new AtomicBoolean(false);
	private static final AtomicBoolean erpCommitThenTimeoutOnce = new AtomicBoolean(false);
	private static final AtomicInteger erpLatencyMs = new AtomicInteger(0);

	@BeforeAll
	static void startMockErp() throws IOException {
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			try {
				int delay = erpLatencyMs.get();
				if (delay > 0) {
					Thread.sleep(delay);
				}
				if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
					erpGetProbes.incrementAndGet();
					String query = exchange.getRequestURI().getQuery();
					String tenantParam = extractParam(query, "tenantId");
					String idemParam = extractParam(query, "idempotencyKey");
					String dateParam = extractParam(query, "businessDate");
					List<StoredErpRecord> matched = erpStore.values().stream()
						.filter(v -> tenantParam == null || tenantParam.equals(v.tenantId()))
						.filter(v -> idemParam == null || idemParam.equals(v.idempotencyKey()))
						.filter(v -> dateParam == null || dateParam.equals(v.businessDate()))
						.toList();
					byte[] resp = MAPPER.writeValueAsBytes(Map.of("count", matched.size(), "vouchers", matched));
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(200, resp.length);
					exchange.getResponseBody().write(resp);
					exchange.close();
					return;
				}
				erpPostAttempts.incrementAndGet();
				if (erpFail503.get()) {
					byte[] err = "{\"error\":\"SIM_503\"}".getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(503, err.length);
					exchange.getResponseBody().write(err);
					exchange.close();
					return;
				}
				String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
				JsonNode node = MAPPER.readTree(body);
				String tenantId = node.get("tenantId").asString();
				String idemKey = node.get("idempotencyKey").asString();
				String bizDate = node.get("businessDate").asString();
				String entryType = node.get("entryType").asString();
				long totalDebit = 0L;
				for (JsonNode line : node.get("lines")) {
					if ("DEBIT".equals(line.get("entrySide").asString())) {
						totalDebit += line.get("amountKrw").asLong();
					}
				}
				long finalTotal = totalDebit;
				StoredErpRecord stored = erpStore.computeIfAbsent(tenantId + ":" + idemKey, k ->
					new StoredErpRecord(
						"ERP-EXP-" + String.format("%05d", erpVoucherSeq.incrementAndGet()),
						tenantId, idemKey, bizDate, entryType, finalTotal, "2026-12-17T00:00:00Z"
					)
				);
				if (erpCommitThenTimeoutOnce.compareAndSet(true, false)) {
					byte[] timeout = "{\"error\":\"COMMITTED_THEN_504_TIMEOUT\"}".getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(504, timeout.length);
					exchange.getResponseBody().write(timeout);
					exchange.close();
					return;
				}
				byte[] resp = MAPPER.writeValueAsBytes(Map.of(
					"externalVoucherNo", stored.externalVoucherNo(),
					"status", "POSTED",
					"totalAmountKrw", stored.totalAmountKrw(),
					"postedAt", stored.postedAt()
				));
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, resp.length);
				exchange.getResponseBody().write(resp);
				exchange.close();
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
				exchange.close();
			}
		});
		erpServer.start();
	}

	@AfterAll
	static void stopAndDumpMetrics() throws IOException {
		if (erpServer != null) {
			erpServer.stop(0);
		}
		String outPath = System.getProperty("settlebook.experiment.output");
		if (outPath == null || outPath.isBlank()) {
			outPath = System.getenv("SETTLEBOOK_EXPERIMENT_OUTPUT");
		}
		if (outPath == null || outPath.isBlank()) {
			outPath = "build/reports/experiments/concurrency-reconciliation.json";
		}
		Path target = Path.of(outPath);
		if (target.getParent() != null) {
			Files.createDirectories(target.getParent());
		}
		Files.writeString(target, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(METRICS));
	}

	@DynamicPropertySource
	static void registerProps(DynamicPropertyRegistry registry) {
		registry.add("settlebook.erp.base-url", () -> "http://127.0.0.1:" + erpServer.getAddress().getPort());
	}

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private VoucherDispatchService voucherDispatchService;

	@Autowired
	private ReconciliationService reconciliationService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private DSLContext dsl;

	@Autowired
	private CircuitBreaker accountingErpCircuitBreaker;

	@BeforeEach
	void resetState() {
		erpStore.clear();
		erpPostAttempts.set(0);
		erpGetProbes.set(0);
		erpFail503.set(false);
		erpCommitThenTimeoutOnce.set(false);
		erpLatencyMs.set(0);
		accountingErpCircuitBreaker.reset();
	}

	private record StoreStormSample(
		long wallMs,
		int errors,
		List<Long> freshLatenciesMs,
		List<Long> dupLatenciesMs,
		int orderCount,
		long royaltyFeeKrw
	) {}

	@Test
	@Order(1)
	void expC1_measureWebhookDuplicateStormAndFreshOrderContention() throws Exception {
		final int warmupRounds = 2;
		final int measuredRounds = 5;
		Instant now = Instant.parse("2026-12-17T03:00:00Z");

		// Warm up JVM JIT, HikariCP pool, prepared statements, and PostgreSQL buffers symmetrically
		for (int w = 0; w < warmupRounds; w++) {
			runStoreStormRaw("WFLAT" + w, flatRule(), now);
			runStoreStormRaw("WTIER" + w, tieredRule(), now);
		}

		List<StoreStormSample> flatSamples = new ArrayList<>(measuredRounds);
		List<StoreStormSample> tierSamples = new ArrayList<>(measuredRounds);
		// Counterbalance execution order across rounds to eliminate ordering bias
		for (int r = 0; r < measuredRounds; r++) {
			if (r % 2 == 0) {
				flatSamples.add(runStoreStormRaw("FLAT" + r, flatRule(), now));
				tierSamples.add(runStoreStormRaw("TIER" + r, tieredRule(), now));
			} else {
				tierSamples.add(runStoreStormRaw("TIER" + r, tieredRule(), now));
				flatSamples.add(runStoreStormRaw("FLAT" + r, flatRule(), now));
			}
		}

		Map<String, Object> flatAgg = aggregateStoreStormSamples(flatSamples, warmupRounds, 3_000L);
		Map<String, Object> tierAgg = aggregateStoreStormSamples(tierSamples, warmupRounds, 4_400L);

		Map<String, Object> c1 = new LinkedHashMap<>();
		c1.put("flatRate", flatAgg);
		c1.put("tieredProgressive", tierAgg);
		METRICS.put("expC1_webhookContention", c1);
		assertThat(c1).containsKeys("flatRate", "tieredProgressive");
	}

	@Test
	@Order(2)
	void expC2_measureSingleVoucherConcurrentDispatchAmplification() throws Exception {
		Instant now = Instant.parse("2026-12-17T03:00:00Z");
		Seeded fx = seedTenant("C2", flatRule(), now);
		var order1 = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-1", baeminPayload("evt-c2-1", fx.storeCode(), "ORD-C2-1", now));
		var order2 = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-2", baeminPayload("evt-c2-2", fx.storeCode(), "ORD-C2-2", now));

		// Case A: 8 concurrent threads dispatching SAME voucher on success (60ms ERP latency)
		erpLatencyMs.set(60);
		runConcurrentDispatch(fx.tenantId(), order1.voucherId(), 8);
		int postCallsOnSuccess = erpPostAttempts.get();

		// Case B: 8 concurrent threads dispatching SAME voucher on 503 outage
		erpPostAttempts.set(0);
		accountingErpCircuitBreaker.reset();
		erpFail503.set(true);
		runConcurrentDispatch(fx.tenantId(), order2.voucherId(), 8);
		int postCallsOn503 = erpPostAttempts.get();
		int cbFailedOn503 = accountingErpCircuitBreaker.getMetrics().getNumberOfFailedCalls();
		String cbStateAfterSingleVoucher = accountingErpCircuitBreaker.getState().name();

		METRICS.put("expC2_singleVoucherAmplification", Map.of(
			"concurrentCallers", 8,
			"erpPostCallsOnSuccess", postCallsOnSuccess,
			"erpPostCallsOn503", postCallsOn503,
			"circuitBreakerFailedCallsFromSingleVoucher", cbFailedOn503,
			"circuitBreakerStateAfterSingleVoucher", cbStateAfterSingleVoucher
		));
		assertThat(postCallsOnSuccess).isEqualTo(1);
		assertThat(postCallsOn503).isEqualTo(1);
		assertThat(cbFailedOn503).isEqualTo(1);
		assertThat(cbStateAfterSingleVoucher).isEqualTo("CLOSED");
	}

	@Test
	@Order(3)
	void expC3_measureReconciliationDuringActiveInFlightTraffic() throws Exception {
		Instant now = Instant.parse("2026-12-17T04:00:00Z");
		LocalDate bizDate = LocalDate.of(2026, 12, 17);
		Seeded fx = seedTenant("C3", flatRule(), now);
		erpLatencyMs.set(120);

		int writers = 6;
		CountDownLatch ready = new CountDownLatch(writers + 1);
		CountDownLatch go = new CountDownLatch(1);
		List<Long> reconLatenciesMs = Collections.synchronizedList(new ArrayList<>());
		AtomicInteger totalSnapshots = new AtomicInteger();
		AtomicInteger tornReads = new AtomicInteger();
		AtomicInteger falsePositiveMismatchedOnFreshPending = new AtomicInteger();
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
							baeminPayload("evt-c3-" + idx, fx.storeCode(), "ORD-C3-" + idx, now.plusSeconds(idx * 10L))
						);
						Thread.sleep(60); // simulate normal async outbox/PubSub in-flight window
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
								falsePositiveMismatchedOnFreshPending.incrementAndGet();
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
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(30, TimeUnit.SECONDS);
			}
		}

		Collections.sort(reconLatenciesMs);
		METRICS.put("expC3_liveReconciliationInFlight", Map.of(
			"totalSnapshots", totalSnapshots.get(),
			"tornReads", tornReads.get(),
			"falsePositiveMismatchedOnFreshPending", falsePositiveMismatchedOnFreshPending.get(),
			"inFlightClassified", inFlightClassified.get(),
			"lockConflicts409", lockConflicts.get(),
			"p50LatencyMs", percentile(reconLatenciesMs, 50),
			"p95LatencyMs", percentile(reconLatenciesMs, 95)
		));
		assertThat(tornReads.get()).isZero();
		assertThat(falsePositiveMismatchedOnFreshPending.get()).isZero();
	}

	@Test
	@Order(4)
	void expR1_measureSilentWebhookDropDetection() {
		Instant now = Instant.parse("2026-12-17T05:00:00Z");
		LocalDate bizDate = LocalDate.of(2026, 12, 17);

		// R1: Silent Webhook Drop (Platform statement has 5 orders, Settlebook received only 4)
		Seeded fx1 = seedTenant("R1", flatRule(), now);
		List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> r1Statement = new ArrayList<>();
		for (int i = 1; i <= 5; i++) {
			r1Statement.add(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-R1-" + i, 22_000L));
			if (i <= 4) {
				var res = ingestionService.ingest(fx1.tenantId(), "BAEMIN_SIM", "sig", baeminPayload("evt-r1-" + i, fx1.storeCode(), "ORD-R1-" + i, now));
				voucherDispatchService.dispatch(fx1.tenantId(), res.voucherId());
			}
		}
		var r1Tier2 = reconciliationService.verifyExternalGroundTruth(fx1.tenantId(), bizDate, r1Statement);
		RECON_FAULTS.put("R1_silentWebhookDrop_1of5Missing", Map.of(
			"internalStatus", r1Tier2.internalRun().status(),
			"internalDiscrepancyKrw", r1Tier2.internalRun().discrepancyKrw(),
			"detectedByInternalTier1", "MISMATCHED".equals(r1Tier2.internalRun().status()),
			"tier2Status", r1Tier2.status(),
			"detectedByTier2External", "MISMATCHED".equals(r1Tier2.status()) && r1Tier2.missingInSettlebookOrders().contains("BAEMIN_SIM:ORD-R1-5"),
			"missingOrdersCount", r1Tier2.missingInSettlebookOrders().size()
		));
		METRICS.put("expR1_to_R4_reconciliationFaults", RECON_FAULTS);
		assertThat(r1Tier2.status()).isEqualTo("MISMATCHED");
		assertThat(r1Tier2.missingInSettlebookOrders()).containsExactly("BAEMIN_SIM:ORD-R1-5");
	}

	@Test
	@Order(5)
	void expR2_measureExternalErpManualDeleteAndOrphanDetection() {
		Instant now = Instant.parse("2026-12-17T05:00:00Z");
		LocalDate bizDate = LocalDate.of(2026, 12, 17);

		// R2: External ERP manual deletion (1 deleted) + PITR orphan voucher (1 added directly in ERP)
		Seeded fx2 = seedTenant("R2", flatRule(), now);
		List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> r2Statement = new ArrayList<>();
		for (int i = 1; i <= 3; i++) {
			r2Statement.add(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-R2-" + i, 22_000L));
			var res = ingestionService.ingest(fx2.tenantId(), "BAEMIN_SIM", "sig", baeminPayload("evt-r2-" + i, fx2.storeCode(), "ORD-R2-" + i, now));
			voucherDispatchService.dispatch(fx2.tenantId(), res.voucherId());
		}
		erpStore.remove(fx2.tenantId() + ":VCH:ORIG:BAEMIN_SIM:ORD-R2-1");
		erpStore.put(fx2.tenantId() + ":VCH:ORPHAN:999", new StoredErpRecord(
			"ERP-ORPHAN-999", fx2.tenantId().toString(), "VCH:ORPHAN:999", "2026-12-17", "ORIGINAL", 22_600L, "2026-12-17T05:05:00Z"
		));
		var r2Tier2 = reconciliationService.verifyExternalGroundTruth(fx2.tenantId(), bizDate, r2Statement);
		RECON_FAULTS.put("R2_erpManualDeleteAndOrphan", Map.of(
			"internalStatus", r2Tier2.internalRun().status(),
			"internalDiscrepancyKrw", r2Tier2.internalRun().discrepancyKrw(),
			"detectedByInternalTier1", "MISMATCHED".equals(r2Tier2.internalRun().status()),
			"tier2Status", r2Tier2.status(),
			"detectedByTier2External", "MISMATCHED".equals(r2Tier2.status())
				&& r2Tier2.missingInExternalErpVouchers().size() == 1
				&& r2Tier2.orphanInExternalErpVouchers().size() == 1,
			"missingInErpCount", r2Tier2.missingInExternalErpVouchers().size(),
			"orphanInErpCount", r2Tier2.orphanInExternalErpVouchers().size()
		));
		METRICS.put("expR1_to_R4_reconciliationFaults", RECON_FAULTS);
		assertThat(r2Tier2.status()).isEqualTo("MISMATCHED");
		assertThat(r2Tier2.missingInExternalErpVouchers()).containsExactly("VCH:ORIG:BAEMIN_SIM:ORD-R2-1");
		assertThat(r2Tier2.orphanInExternalErpVouchers()).hasSize(1);
	}

	@Test
	@Order(6)
	void expR3_measureOffsettingSumZeroKeyDivergenceDetection() {
		Instant now = Instant.parse("2026-12-17T05:00:00Z");
		LocalDate bizDate = LocalDate.of(2026, 12, 17);

		// R3: Offsetting +22,000 missing & -22,000 extra order (sum matches, keys diverge!)
		Seeded fx3 = seedTenant("R3", flatRule(), now);
		List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> r3Statement = List.of(
			new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-R3-A", 22_000L),
			new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-R3-B", 22_000L)
		);
		for (String oid : List.of("ORD-R3-B", "ORD-R3-EXTRA")) {
			var res = ingestionService.ingest(fx3.tenantId(), "BAEMIN_SIM", "sig", baeminPayload("evt-" + oid, fx3.storeCode(), oid, now));
			voucherDispatchService.dispatch(fx3.tenantId(), res.voucherId());
		}
		var r3Tier2 = reconciliationService.verifyExternalGroundTruth(fx3.tenantId(), bizDate, r3Statement);
		RECON_FAULTS.put("R3_offsettingSumZeroKeyDivergence", Map.of(
			"internalStatus", r3Tier2.internalRun().status(),
			"internalDiscrepancyKrw", r3Tier2.internalRun().discrepancyKrw(),
			"detectedByInternalTier1", "MISMATCHED".equals(r3Tier2.internalRun().status()),
			"tier2Status", r3Tier2.status(),
			"detectedByTier2External", "MISMATCHED".equals(r3Tier2.status())
				&& r3Tier2.missingInSettlebookOrders().contains("BAEMIN_SIM:ORD-R3-A")
				&& r3Tier2.extraInSettlebookOrders().contains("BAEMIN_SIM:ORD-R3-EXTRA"),
			"missingOrdersCount", r3Tier2.missingInSettlebookOrders().size(),
			"extraOrdersCount", r3Tier2.extraInSettlebookOrders().size()
		));
		METRICS.put("expR1_to_R4_reconciliationFaults", RECON_FAULTS);
		assertThat(r3Tier2.status()).isEqualTo("MISMATCHED");
		assertThat(r3Tier2.missingInSettlebookOrders()).containsExactly("BAEMIN_SIM:ORD-R3-A");
		assertThat(r3Tier2.extraInSettlebookOrders()).containsExactly("BAEMIN_SIM:ORD-R3-EXTRA");
	}

	@Test
	@Order(7)
	void expR4_measureCommitThenTimeoutReadBeforeRetry() {
		Instant now = Instant.parse("2026-12-17T05:00:00Z");

		// R4: Commit-then-504-Timeout followed by retry (measure blind duplicate POST vs GET probe)
		Seeded fx4 = seedTenant("R4", flatRule(), now);
		erpPostAttempts.set(0);
		erpGetProbes.set(0);
		var order4 = ingestionService.ingest(fx4.tenantId(), "BAEMIN_SIM", "sig", baeminPayload("evt-r4-1", fx4.storeCode(), "ORD-R4-1", now));
		erpCommitThenTimeoutOnce.set(true);
		var firstAttempt = voucherDispatchService.dispatch(fx4.tenantId(), order4.voucherId());
		var retryAttempt = voucherDispatchService.dispatch(fx4.tenantId(), order4.voucherId());
		RECON_FAULTS.put("R4_commitThenTimeoutRetry", Map.of(
			"firstAttemptStatus", firstAttempt.status(),
			"retryAttemptStatus", retryAttempt.status(),
			"totalErpPostCalls", erpPostAttempts.get(),
			"totalErpGetProbes", erpGetProbes.get()
		));
		METRICS.put("expR1_to_R4_reconciliationFaults", RECON_FAULTS);
		assertThat(retryAttempt.status()).isEqualTo("SENT");
		assertThat(erpGetProbes.get()).isEqualTo(1);
		assertThat(erpPostAttempts.get()).isEqualTo(1);
	}

	private StoreStormSample runStoreStormRaw(String prefix, SettlementRuleSpec rule, Instant now) throws Exception {
		Seeded fx = seedTenant(prefix, rule, now);
		String dupPayload = baeminPayload("evt-dup-" + prefix, fx.storeCode(), "ORD-DUP-" + prefix, now);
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
							baeminPayload("evt-f-" + prefix + "-" + idx, fx.storeCode(), "ORD-F-" + prefix + "-" + idx, now.plusSeconds(idx))
						);
						freshLatenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
					} catch (Throwable t) {
						errors.incrementAndGet();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(30, TimeUnit.SECONDS);
			}
		}
		long wallMs = (System.nanoTime() - wallStart) / 1_000_000L;
		var summary = tenantTx.executeAsTenant(fx.tenantId(), () -> dsl.selectFrom(DAILY_STORE_SETTLEMENTS).fetchSingle());
		return new StoreStormSample(
			wallMs,
			errors.get(),
			new ArrayList<>(freshLatenciesMs),
			new ArrayList<>(dupLatenciesMs),
			summary.getOrderCount(),
			summary.getRoyaltyFeeKrw()
		);
	}

	private Map<String, Object> aggregateStoreStormSamples(
		List<StoreStormSample> samples,
		int warmupRounds,
		long expectedRoyaltyKrw
	) {
		List<Long> allFresh = new ArrayList<>();
		List<Long> allDup = new ArrayList<>();
		List<Long> walls = new ArrayList<>(samples.size());
		int totalErrors = 0;
		for (StoreStormSample sample : samples) {
			totalErrors += sample.errors();
			assertThat(sample.errors()).isZero();
			assertThat(sample.orderCount()).isEqualTo(5);
			assertThat(sample.royaltyFeeKrw()).isEqualTo(expectedRoyaltyKrw);
			walls.add(sample.wallMs());
			allFresh.addAll(sample.freshLatenciesMs());
			allDup.addAll(sample.dupLatenciesMs());
		}
		Collections.sort(allFresh);
		Collections.sort(allDup);
		Collections.sort(walls);

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("wallMs", percentile(walls, 50));
		result.put("errors", totalErrors);
		result.put("freshP50Ms", percentile(allFresh, 50));
		result.put("freshP95Ms", percentile(allFresh, 95));
		result.put("dupP50Ms", percentile(allDup, 50));
		result.put("dupP95Ms", percentile(allDup, 95));
		result.put("orderCount", 5);
		result.put("royaltyFeeKrw", expectedRoyaltyKrw);
		result.put("warmupRounds", warmupRounds);
		result.put("measuredRounds", samples.size());
		result.put("freshSamples", allFresh.size());
		result.put("dupSamples", allDup.size());
		return result;
	}

	private void runConcurrentDispatch(UUID tenantId, UUID voucherId, int threads) throws Exception {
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
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}
	}

	private Seeded seedTenant(String prefix, SettlementRuleSpec rule, Instant now) {
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = prefix + "-ST-" + suf;
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, prefix + "_" + suf, prefix + " Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Store " + suf, "123-45-67890", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(tenantId, now.minusSeconds(3600), rule, "exp@settlebook.dev");
		return new Seeded(tenantId, storeCode);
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

	private static String extractParam(String query, String key) {
		if (query == null || query.isBlank()) {
			return null;
		}
		for (String part : query.split("&")) {
			String[] kv = part.split("=", 2);
			if (kv.length == 2 && key.equals(kv[0])) {
				return java.net.URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
			}
		}
		return null;
	}

	private record Seeded(UUID tenantId, String storeCode) {
	}

	private record StoredErpRecord(
		String externalVoucherNo,
		String tenantId,
		String idempotencyKey,
		String businessDate,
		String entryType,
		long totalAmountKrw,
		String postedAt
	) {
	}
}
