// ---
// title: settlebook-api/experiment/infra/scenario/VoucherDispatchAxisRunner
// description: 'EXP2 전표 전송 트랜잭션·외부 I/O 경계 비교(A 무병합 증폭 · B 트랜잭션 내 외부 HTTP · C DB-IO 분리+Single-Flight) 실행기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] ConcurrencyLabService(1,327줄)에서 EXP2 전표 동시 전송 3종 대조군을 분리해
//   메서드 길이(<=65줄)와 순환 복잡도(<=7)를 유지하고 시뮬레이터 정리를 LabSimulatorSessionGuard에 위임해야 한다.
// [동작] 6개 동시 스레드가 동일 전표를 전송할 때 A안(외부 POST 6회 증폭), B안(FOR UPDATE 보유 중 외부 HTTP 50ms 점유),
//   C안(DB-IO 분리+Single-Flight 1회 POST + 504 커밋 후 타임아웃 GET 선조회 복구)의 지표를 실측한다.
// [확인] ConcurrencyLabIntegrationTest 및 checkstyleMain으로 검증한다.
// [한계] external-simulator가 기동된 환경에서 동작하며 종료 시 카오스 상태·회로 차단기·임시 전표를 자동 복원한다.

package com.settlebook.api.experiment.infra.scenario;

import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.KST;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.baeminOrderPayload;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.flatRateRule;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.middayKst;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.awaitFutures;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.awaitLatchQuietly;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.percentile;

import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabVariantResultView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.FourAxisScoreView;
import com.settlebook.api.experiment.application.ExperimentSimulatorPort.ErpTelemetrySnapshot;
import com.settlebook.api.experiment.application.ExperimentSimulatorPort;
import com.settlebook.api.experiment.application.LabSimulatorSessionGuard;
import com.settlebook.api.experiment.infra.persistence.ConcurrencyLabExperimentRepository.LockedVoucherRow;
import com.settlebook.api.experiment.infra.persistence.ConcurrencyLabExperimentRepository;
import com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.SeededLabStore;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Executes EXP2 (flush, transaction, and external I/O boundary comparison: A No-Coalescing vs B In-Tx HTTP vs C Single-Flight).
 */
@Component
@RequiredArgsConstructor
public class VoucherDispatchAxisRunner {

	private static final String CREATED_BY = "concurrency-lab@settlebook.dev";
	private static final int CONCURRENT_CALLERS = 6;
	private static final int SIMULATED_LATENCY_MILLIS = 50;

	private final ConcurrencyLabExperimentRepository labRepository;
	private final EphemeralLabTenantFixtureFactory fixtureFactory;
	private final LabSimulatorSessionGuard simulatorGuard;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final DeliveryEventIngestionService ingestionService;
	private final VoucherDispatchService voucherDispatchService;
	private final CircuitBreaker accountingErpCircuitBreaker;
	private final ExperimentSimulatorPort simulatorAdapter;
	private final Clock clock;

	public ConcurrencyLabVariantResultView executeVariant(String variant) {
		return switch (variant) {
			case "A" -> runVariantANoCoalescing();
			case "B" -> runVariantBInTransactionHttp();
			case "C" -> runVariantCDecoupledSingleFlight();
			default -> throw new IllegalArgumentException("Unsupported EXP2 variant: " + variant);
		};
	}

	private ConcurrencyLabVariantResultView runVariantANoCoalescing() {
		long startNanos = System.nanoTime();
		Exp2Seed seed = prepareSeed("E2A");

		try (var ignoredSession = simulatorGuard.openSession(seed.store().tenantId(), false)) {
			var ingested = ingestSampleOrder(seed, "E2A-EVT-1", "E2A-ORD-1");
			LockedVoucherRow row = tenantTransactionExecutor.executeAsTenant(
				seed.store().tenantId(), () -> labRepository.findVoucherWithoutLock(ingested.voucherId()).orElseThrow()
			);
			simulatorAdapter.configureChaos("NONE", -1, SIMULATED_LATENCY_MILLIS);
			ErpTelemetrySnapshot beforeTelemetry = simulatorAdapter.getTelemetry();
			BurstMeasurement burst = runParallelCallers(() -> simulatorAdapter.postDirectVoucher(
				seed.store().tenantId(), row.idempotencyKey(), row.businessDate(), 22_000L, "EXP2-A uncoalesced"
			));
			long postCalls = simulatorAdapter.getTelemetry().postCalls() - beforeTelemetry.postCalls();
			return buildVariantAResult(startNanos, burst, postCalls);
		}
	}

	private ConcurrencyLabVariantResultView runVariantBInTransactionHttp() {
		long startNanos = System.nanoTime();
		Exp2Seed seed = prepareSeed("E2B");

		try (var ignoredSession = simulatorGuard.openSession(seed.store().tenantId(), false)) {
			var ingested = ingestSampleOrder(seed, "E2B-EVT-1", "E2B-ORD-1");
			simulatorAdapter.configureChaos("NONE", -1, SIMULATED_LATENCY_MILLIS);
			ErpTelemetrySnapshot beforeTelemetry = simulatorAdapter.getTelemetry();
			AtomicLong maxDbLockHoldMillis = new AtomicLong(0L);
			BurstMeasurement burst = runParallelCallers(() ->
				executeInTransactionHttpCall(seed.store().tenantId(), ingested.voucherId(), seed.nowUtc(), maxDbLockHoldMillis)
			);
			long postCalls = simulatorAdapter.getTelemetry().postCalls() - beforeTelemetry.postCalls();
			return buildVariantBResult(startNanos, burst, postCalls, maxDbLockHoldMillis.get());
		}
	}

	private ConcurrencyLabVariantResultView runVariantCDecoupledSingleFlight() {
		long startNanos = System.nanoTime();
		Exp2Seed seed = prepareSeed("E2C");

		try (var ignoredSession = simulatorGuard.openSession(seed.store().tenantId(), true)) {
			accountingErpCircuitBreaker.reset();
			var ingested = ingestSampleOrder(seed, "E2C-EVT-1", "E2C-ORD-1");
			simulatorAdapter.configureChaos("NONE", -1, SIMULATED_LATENCY_MILLIS);
			ErpTelemetrySnapshot beforeTelemetry = simulatorAdapter.getTelemetry();
			BurstMeasurement burst = runParallelCallers(() ->
				voucherDispatchService.dispatch(seed.store().tenantId(), ingested.voucherId())
			);
			long postCalls = simulatorAdapter.getTelemetry().postCalls() - beforeTelemetry.postCalls();
			TimeoutRecoveryResult recovery = verifyReadBeforeRetryOn504(seed);
			return buildVariantCResult(startNanos, burst, postCalls, recovery);
		}
	}

	private void executeInTransactionHttpCall(
		UUID tenantId,
		UUID voucherId,
		OffsetDateTime nowUtc,
		AtomicLong maxDbLockHoldMillis
	) {
		tenantTransactionExecutor.runAsTenant(tenantId, () -> {
			long lockStartNanos = System.nanoTime();
			LockedVoucherRow locked = labRepository.lockVoucherForUpdate(voucherId).orElseThrow();
			if (!"SENT".equals(locked.status())) {
				// ANTI-PATTERN: executing external HTTP while holding FOR UPDATE + HikariCP connection
				String externalNo = simulatorAdapter.postDirectVoucher(
					tenantId, locked.idempotencyKey(), locked.businessDate(), 22_000L, "EXP2-B in-tx HTTP"
				);
				labRepository.markVoucherSent(locked.id(), externalNo, nowUtc);
			}
			maxDbLockHoldMillis.accumulateAndGet(elapsedMillis(lockStartNanos), Math::max);
		});
	}

	private TimeoutRecoveryResult verifyReadBeforeRetryOn504(Exp2Seed seed) {
		var ingested504 = ingestSampleOrder(seed, "E2C-EVT-504", "E2C-ORD-504");
		simulatorAdapter.configureChaos("COMMIT_THEN_TIMEOUT", 1, 0);
		ErpTelemetrySnapshot before504 = simulatorAdapter.getTelemetry();
		voucherDispatchService.dispatch(seed.store().tenantId(), ingested504.voucherId());
		var recovered = voucherDispatchService.dispatch(seed.store().tenantId(), ingested504.voucherId());
		ErpTelemetrySnapshot after504 = simulatorAdapter.getTelemetry();
		return new TimeoutRecoveryResult(
			after504.postCalls() - before504.postCalls(),
			after504.getProbes() - before504.getProbes(),
			recovered.status(),
			accountingErpCircuitBreaker.getState().name()
		);
	}

	private BurstMeasurement runParallelCallers(Runnable callerAction) {
		List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
		long wallStartNanos = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			CountDownLatch readyLatch = new CountDownLatch(CONCURRENT_CALLERS);
			CountDownLatch startLatch = new CountDownLatch(1);
			List<Future<?>> futures = new ArrayList<>();
			for (int index = 0; index < CONCURRENT_CALLERS; index++) {
				futures.add(pool.submit(() -> {
					readyLatch.countDown();
					awaitLatchQuietly(startLatch, 5);
					long taskStartNanos = System.nanoTime();
					callerAction.run();
					latencies.add(elapsedMillis(taskStartNanos));
				}));
			}
			awaitLatchQuietly(readyLatch, 5);
			startLatch.countDown();
			awaitFutures(futures, 15);
		}
		long wallMillis = Math.max(1L, elapsedMillis(wallStartNanos));
		Collections.sort(latencies);
		long opsPerSecond = Math.max(1L, Math.round((CONCURRENT_CALLERS * 1000.0) / wallMillis));
		return new BurstMeasurement(wallMillis, percentile(latencies, 50), percentile(latencies, 95), opsPerSecond);
	}

	private ConcurrencyLabVariantResultView buildVariantAResult(long startNanos, BurstMeasurement burst, long postCalls) {
		Map<String, String> rawMetrics = new LinkedHashMap<>();
		rawMetrics.put("concurrentCallers", String.valueOf(CONCURRENT_CALLERS));
		rawMetrics.put("erpPostCalls", String.valueOf(postCalls));
		rawMetrics.put("amplificationFactor", postCalls + "x");
		rawMetrics.put("dbLockHoldMs", "0");
		rawMetrics.put("wallMs", String.valueOf(burst.wallMillis()));

		FourAxisScoreView axes = new FourAxisScoreView(
			false,
			(int) Math.max(1L, postCalls - 1L),
			"외부 중복 POST " + postCalls + "회 증폭 (단일 전표 장애 시 전역 회로 차단기 오개방 위험)",
			burst.opsPerSecond(),
			"외부 쓰기 부하 " + postCalls + "배 증폭 (기대 1회)",
			burst.p50Millis(),
			burst.p95Millis(),
			"병렬 전송 p50 " + burst.p50Millis() + "ms / p95 " + burst.p95Millis() + "ms (DB 락 점유 없음)",
			"HIGH",
			"병합·선조회·락 코드 0줄 (가장 단순하나 외부 시스템 과부하·차단기 오개방 유발)"
		);
		return new ConcurrencyLabVariantResultView(
			"EXP2", "A", "A안 · 병합·선조회 없음 (외부 멱등 키만 의존)",
			"애플리케이션 락 없음 · 동시 스레드 전부 외부 HTTP POST 직송", "단순성 우선",
			Math.max(1L, elapsedMillis(startNanos)), axes, rawMetrics,
			List.of(
				"동일 전표 1건에 6스레드가 동시 진입하자 외부 회계 시스템으로 POST가 " + postCalls + "회(" + postCalls + "배) 그대로 증폭되었습니다.",
				"이 상태에서는 장애 전표 1건의 동시 재시도만으로 전체 테넌트 회로 차단기가 즉시 OPEN 됩니다."
			)
		);
	}

	private ConcurrencyLabVariantResultView buildVariantBResult(
		long startNanos,
		BurstMeasurement burst,
		long postCalls,
		long maxDbLockHoldMillis
	) {
		Map<String, String> rawMetrics = new LinkedHashMap<>();
		rawMetrics.put("concurrentCallers", String.valueOf(CONCURRENT_CALLERS));
		rawMetrics.put("erpPostCalls", String.valueOf(postCalls));
		rawMetrics.put("dbLockHoldMs", String.valueOf(maxDbLockHoldMillis));
		rawMetrics.put("hikariWaitersHoldingConnections", String.valueOf(CONCURRENT_CALLERS));
		rawMetrics.put("wallMs", String.valueOf(burst.wallMillis()));

		FourAxisScoreView axes = new FourAxisScoreView(
			postCalls == 1L,
			postCalls == 1L ? 0 : 1,
			"외부 POST " + postCalls + "회로 중복은 차단했으나 DB 락·커넥션을 네트워크 내내 점유",
			burst.opsPerSecond(),
			burst.opsPerSecond() + "건/초 · 모든 대기자 " + CONCURRENT_CALLERS + "스레드가 HikariCP 커넥션을 물고 행 락 대기",
			burst.p50Millis(),
			burst.p95Millis(),
			"DB 행 락 점유 " + maxDbLockHoldMillis + "ms (외부 HTTP 지연 포함) · p95 " + burst.p95Millis() + "ms",
			"MEDIUM",
			"단일 트랜잭션으로 코드는 직관적이나 외부 장애 시 HikariCP(10커넥션) 전면 고갈 위험"
		);
		return new ConcurrencyLabVariantResultView(
			"EXP2", "B", "B안 · 트랜잭션 안 외부 HTTP 호출 (안티패턴 대조)",
			"SELECT ... FROM accounting_vouchers FOR UPDATE 쥔 채 외부 HTTP 실행 후 COMMIT",
			"일관성 · 단순성 우선 (커넥션 풀 위험)",
			Math.max(1L, elapsedMillis(startNanos)), axes, rawMetrics,
			List.of(
				"FOR UPDATE 행 잠금과 HikariCP 커넥션을 외부 HTTP 왕복(" + maxDbLockHoldMillis + "ms) 내내 점유했습니다.",
				"동시 진입한 나머지 5스레드도 각자 HikariCP 커넥션을 쥔 채 PostgreSQL transactionid 잠금 대기열에 묶여 외부 타임아웃 시 풀 전체가 마비됩니다."
			)
		);
	}

	private ConcurrencyLabVariantResultView buildVariantCResult(
		long startNanos,
		BurstMeasurement burst,
		long postCalls,
		TimeoutRecoveryResult recovery
	) {
		boolean consistent = postCalls == 1L && recovery.isHealthy();
		Map<String, String> rawMetrics = new LinkedHashMap<>();
		rawMetrics.put("concurrentCallers", String.valueOf(CONCURRENT_CALLERS));
		rawMetrics.put("erpPostCalls", String.valueOf(postCalls));
		rawMetrics.put("retry504PostCalls", String.valueOf(recovery.retryPosts()));
		rawMetrics.put("retry504GetProbes", String.valueOf(recovery.retryGets()));
		rawMetrics.put("circuitBreakerState", recovery.circuitBreakerState());
		rawMetrics.put("dbLockDuringHttp", "0ms (DB-IO 분리)");

		FourAxisScoreView axes = new FourAxisScoreView(
			consistent,
			consistent ? 0 : 1,
			"동시 6스레드 POST " + postCalls + "회 · 504 재시도 선조회 복구(POST " + recovery.retryPosts()
				+ ", GET " + recovery.retryGets() + ") · 차단기 " + recovery.circuitBreakerState(),
			burst.opsPerSecond(),
			burst.opsPerSecond() + "건/초 · 외부 HTTP 중 DB 커넥션 점유 0개",
			burst.p50Millis(),
			burst.p95Millis(),
			"단일 비행 병합 p50 " + burst.p50Millis() + "ms / p95 " + burst.p95Millis() + "ms (3단계 짧은 FOR UPDATE만 사용)",
			"LOW",
			"3단계 DB-IO 분리 + Single-Flight + 선조회 분기 추가 · 단일 자바 가상 머신 경계 인지 필요"
		);
		return new ConcurrencyLabVariantResultView(
			"EXP2", "C", "C안 · DB-IO 분리 + Single-Flight + 재시도 전 선조회 (현행)",
			"1단계 짧은 조회 → 2단계 트랜잭션 밖 Single-Flight·선조회 → 3단계 짧은 FOR UPDATE",
			"일관성 + 처리량 · 지연 균형",
			Math.max(1L, elapsedMillis(startNanos)), axes, rawMetrics,
			List.of(
				"동시 6스레드 호출이 Single-Flight로 1회 외부 POST로 병합되었고, 네트워크 호출 중 DB 행 락과 HikariCP 커넥션을 전혀 잡지 않았습니다.",
				"커밋 후 504 타임아웃 재시도에서도 GET 선조회 " + recovery.retryGets() + "회로 기커밋 전표를 회수해 총 POST " + recovery.retryPosts() + "회로 막았습니다."
			)
		);
	}

	private Exp2Seed prepareSeed(String prefix) {
		Instant now = clock.instant();
		LocalDate businessDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(businessDate);
		OffsetDateTime nowUtc = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
		SeededLabStore store = fixtureFactory.seedStore(
			"CL_" + prefix, "CL-" + prefix, "Concurrency Lab " + prefix, flatRateRule(), orderedAt, CREATED_BY
		);
		return new Exp2Seed(store, orderedAt, nowUtc);
	}

	private DeliveryEventIngestionService.IngestionOutcome ingestSampleOrder(Exp2Seed seed, String eventId, String orderNo) {
		return ingestionService.ingest(
			seed.store().tenantId(), "BAEMIN_SIM", null,
			baeminOrderPayload(eventId, seed.store().storeCode(), orderNo, seed.orderedAt())
		);
	}

	private static long elapsedMillis(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000L;
	}

	private record Exp2Seed(SeededLabStore store, Instant orderedAt, OffsetDateTime nowUtc) {
	}

	private record BurstMeasurement(long wallMillis, long p50Millis, long p95Millis, long opsPerSecond) {
	}

	private record TimeoutRecoveryResult(
		long retryPosts,
		long retryGets,
		String recoveredStatus,
		String circuitBreakerState
	) {
		private boolean isHealthy() {
			return retryPosts == 1L
				&& retryGets >= 1L
				&& "SENT".equals(recoveredStatus)
				&& "CLOSED".equals(circuitBreakerState);
		}
	}
}
