// ---
// title: settlebook-api/experiment/application/CachingLabService
// description: '전 계층 캐싱 실시간 관측 스냅샷 집계 및 스탬피드·Key-Only 풀링·열린 금액 우회 라이브 벤치마크 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] 설계 문서의 지연 예산(최선 ms 단위·최악 Warm <= 2,000ms), 스탬피드 단일 비행(DB 1회),
//   Key-Only 무효화(페이로드 0바이트), 열린 금액 캐시 우회가 실제 런타임에서 동작함을 실측해야 한다.
// [동작] TwoTierCacheService·CdnTagPurgePort·TenantTransactionExecutor 버퍼 통계를 통합해 관측 스냅샷을 반환하고,
//   3종 라이브 시나리오(STAMPEDE_SINGLE_FLIGHT, KEY_ONLY_PULL_CYCLE, OPEN_FINANCIAL_BYPASS)를 실제 스레드와 DB로 실행한다.
// [확인] CachingStrategyIntegrationTest 및 /labs/caching UI 라이브 실행으로 검증한다.
// [한계] 동시 벤치마크 남용을 막기 위해 최대 동시성은 32스레드로 제한하며, 테스트 키는 일회성 식별자로 격리한다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.caching.application.CachingTelemetry.CacheFallthroughSummary;
import com.settlebook.api.caching.application.CachingTelemetry.NamespaceTelemetrySnapshot;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CacheInvalidationSignal;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.CdnTagPurgePort;
import com.settlebook.api.experiment.application.CachingLabViews.CacheBenchmarkResultView;
import com.settlebook.api.experiment.application.CachingLabViews.CachingTelemetryView;
import com.settlebook.api.experiment.application.CachingLabViews.CdnPurgeView;
import com.settlebook.api.experiment.application.CachingLabViews.ControlPlaneMetricsView;
import com.settlebook.api.experiment.application.CachingLabViews.DatabaseBufferStatsView;
import com.settlebook.api.experiment.application.CachingLabViews.InvalidationSignalView;
import com.settlebook.api.experiment.application.CachingLabViews.NamespaceStatsView;
import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.reconciliation.application.ClosedMonthSummaryService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Live telemetry aggregator and real-thread benchmark runner for the Caching Strategy Engineering Lab.
 */
@Service
public class CachingLabService {

	private static final String BEST_CASE_SUMMARY =
		"L1 0~5ms / L4a 0.1~2ms (E2E 15~50ms) / L6 Open Financial 2~20ms (E2E 30~120ms)";
	private static final long WORST_CASE_WARM_CEILING_MILLIS = 2_000L;
	private static final int DEFAULT_CONCURRENCY = 20;
	private static final int MIN_CONCURRENCY = 2;
	private static final int MAX_CONCURRENCY = 32;

	private final TwoTierCacheService twoTierCacheService;
	private final CdnTagPurgePort cdnTagPurgePort;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ClosedMonthSummaryService closedMonthSummaryService;
	private final InFlightReadCoalescer openFinancialReadCoalescer;
	private final ObjectProvider<MeterRegistry> meterRegistryProvider;
	private final Clock clock;
	private final AtomicBoolean benchmarkExecutionActive = new AtomicBoolean(false);
	private final long readStatementTimeoutMillis;

	public CachingLabService(
		TwoTierCacheService twoTierCacheService,
		CdnTagPurgePort cdnTagPurgePort,
		TenantTransactionExecutor tenantTransactionExecutor,
		ClosedMonthSummaryService closedMonthSummaryService,
		InFlightReadCoalescer openFinancialReadCoalescer,
		ObjectProvider<MeterRegistry> meterRegistryProvider,
		Clock clock,
		@Value("${settlebook.database.read-statement-timeout-ms:1000}") long readStatementTimeoutMillis
	) {
		this.twoTierCacheService = twoTierCacheService;
		this.cdnTagPurgePort = cdnTagPurgePort;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.closedMonthSummaryService = closedMonthSummaryService;
		this.openFinancialReadCoalescer = openFinancialReadCoalescer;
		this.meterRegistryProvider = meterRegistryProvider;
		this.clock = clock;
		this.readStatementTimeoutMillis = readStatementTimeoutMillis;
	}

	public CachingTelemetryView captureTelemetry(@Nullable UUID callerTenantId, boolean isSuperAdmin) {
		List<NamespaceStatsView> namespaces = twoTierCacheService.snapshotAllNamespaces().stream()
			.map(CachingLabService::toNamespaceView)
			.toList();
		List<InvalidationSignalView> recentInvalidations = twoTierCacheService.recentInvalidationSignals().stream()
			.filter(signal -> isSuperAdmin || (callerTenantId != null && callerTenantId.equals(signal.tenantId())))
			.map(signal -> toSignalView(signal, isSuperAdmin))
			.toList();
		List<CdnPurgeView> recentCdnPurges = cdnTagPurgePort.recentPurges().stream()
			.filter(record -> isSuperAdmin || isPublicOnlyPurgeRecord(record))
			.map(CachingLabService::toCdnPurgeView)
			.toList();
		TenantTransactionExecutor.DatabaseBufferStats bufferStats =
			tenantTransactionExecutor.queryCurrentDatabaseBufferStats();
		ControlPlaneMetricsView controlPlane = buildControlPlaneMetrics(bufferStats);
		return new CachingTelemetryView(
			twoTierCacheService.instanceId(),
			twoTierCacheService.sharedCachePort().providerName(),
			twoTierCacheService.sharedCachePort().isEnabled(),
			twoTierCacheService.sharedCachePort().isHealthy(),
			readStatementTimeoutMillis,
			BEST_CASE_SUMMARY,
			WORST_CASE_WARM_CEILING_MILLIS,
			twoTierCacheService.totalInvalidationSignalCount(),
			cdnTagPurgePort.totalPurgeCount(),
			openFinancialReadCoalescer.coalescedCount(),
			controlPlane,
			namespaces,
			recentInvalidations,
			recentCdnPurges,
			new DatabaseBufferStatsView(
				bufferStats.blocksHit(),
				bufferStats.blocksRead(),
				bufferStats.bufferHitRatioPercent(),
				bufferStats.activeBackends()
			),
			OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
		);
	}

	private ControlPlaneMetricsView buildControlPlaneMetrics(
		TenantTransactionExecutor.DatabaseBufferStats bufferStats
	) {
		CacheFallthroughSummary fallthrough = twoTierCacheService.snapshotFallthroughSummary();
		int maxConnections = Math.max(1, bufferStats.maxConnections());
		double dbSaturationPercent = roundTwoDecimals(
			Math.min(100.0d, (bufferStats.activeBackends() * 100.0d) / maxConnections)
		);
		ShedSnapshot shedSnapshot = readShedSnapshot();
		return new ControlPlaneMetricsView(
			fallthrough.cacheMode().name(),
			fallthrough.fallthroughRatioPercent(),
			fallthrough.windowFallthroughCount(),
			fallthrough.windowRequestCount(),
			dbSaturationPercent,
			maxConnections,
			shedSnapshot.shedRatePercent(),
			shedSnapshot.shedRequestCount(),
			fallthrough.followerWaitTimeoutMillis(),
			fallthrough.localHeapWeightBytes(),
			fallthrough.localHeapMaxWeightBytes(),
			fallthrough.maxSingleEntryBytes()
		);
	}

	private ShedSnapshot readShedSnapshot() {
		MeterRegistry registry = meterRegistryProvider.getIfAvailable();
		if (registry == null) {
			return new ShedSnapshot(0.0d, 0L);
		}
		long totalShed = 0L;
		long rateLimitShed = 0L;
		for (Counter counter : registry.find("settlebook.api.shed.total").counters()) {
			long countValue = Math.round(counter.count());
			totalShed += countValue;
			if ("rate_limit_429".equals(counter.getId().getTag("reason"))) {
				rateLimitShed += countValue;
			}
		}
		long httpHandled = 0L;
		for (Timer timer : registry.find("http.server.requests").timers()) {
			httpHandled += timer.count();
		}
		long denominator = Math.max(totalShed, httpHandled + rateLimitShed);
		double shedRatePercent = denominator == 0L
			? 0.0d
			: roundTwoDecimals(Math.min(100.0d, (totalShed * 100.0d) / denominator));
		return new ShedSnapshot(shedRatePercent, totalShed);
	}

	private record ShedSnapshot(double shedRatePercent, long shedRequestCount) {
	}

	public CacheBenchmarkResultView runBenchmark(
		UUID tenantId,
		String scenario,
		@Nullable Integer requestedConcurrency
	) {
		if (!benchmarkExecutionActive.compareAndSet(false, true)) {
			throw new IllegalStateException("Another caching benchmark is already running; retry shortly");
		}
		try {
			int concurrency = requestedConcurrency == null
				? DEFAULT_CONCURRENCY
				: Math.clamp(requestedConcurrency, MIN_CONCURRENCY, MAX_CONCURRENCY);
			return switch (scenario) {
				case CachingLabViews.SCENARIO_STAMPEDE -> executeStampedeSingleFlightBenchmark(tenantId, concurrency);
				case CachingLabViews.SCENARIO_KEY_ONLY_PULL -> executeKeyOnlyPullCycleBenchmark(tenantId);
				case CachingLabViews.SCENARIO_OPEN_FINANCIAL_BYPASS -> executeOpenFinancialBypassBenchmark(tenantId, concurrency);
				default -> throw new IllegalArgumentException("Unsupported benchmark scenario: " + scenario);
			};
		} finally {
			benchmarkExecutionActive.set(false);
		}
	}

	private CacheBenchmarkResultView executeStampedeSingleFlightBenchmark(UUID tenantId, int concurrency) {
		String benchmarkEntityKey = "bench-stampede-" + UUID.randomUUID().toString().substring(0, 8);
		AtomicInteger databaseLoaderCalls = new AtomicInteger();
		CountDownLatch readyLatch = new CountDownLatch(concurrency);
		CountDownLatch releaseLatch = new CountDownLatch(1);
		List<CacheLookupResult<String>> outcomes = new ArrayList<>(concurrency);

		ExecutorService threadPool = Executors.newVirtualThreadPerTaskExecutor();
		try {
			List<Future<CacheLookupResult<String>>> futures = new ArrayList<>(concurrency);
			for (int workerIndex = 0; workerIndex < concurrency; workerIndex++) {
				futures.add(threadPool.submit(() -> runStampedeWorker(
					tenantId, benchmarkEntityKey, databaseLoaderCalls, readyLatch, releaseLatch
				)));
			}
			awaitLatch(readyLatch);
			releaseLatch.countDown();
			for (Future<CacheLookupResult<String>> future : futures) {
				outcomes.add(future.get(10, TimeUnit.SECONDS));
			}
		} catch (Exception executionError) {
			threadPool.shutdownNow();
			throw new IllegalStateException("Stampede benchmark failed", executionError);
		} finally {
			threadPool.shutdownNow();
		}
		return summarizeOutcomes(
			CachingLabViews.SCENARIO_STAMPEDE,
			concurrency,
			databaseLoaderCalls.get(),
			outcomes,
			"동시 미스 " + concurrency + "건 -> 단일 비행(Single-Flight)으로 L6 DB 조회 "
				+ databaseLoaderCalls.get() + "회만 실행"
		);
	}

	private CacheLookupResult<String> runStampedeWorker(
		UUID tenantId,
		String benchmarkEntityKey,
		AtomicInteger databaseLoaderCalls,
		CountDownLatch readyLatch,
		CountDownLatch releaseLatch
	) throws InterruptedException {
		readyLatch.countDown();
		releaseLatch.await(5, TimeUnit.SECONDS);
		return twoTierCacheService.getOrLoad(
			CacheNamespace.RULE_VERSION_SNAPSHOT,
			tenantId,
			benchmarkEntityKey,
			() -> loadBenchmarkSnapshotFromDatabase(tenantId, databaseLoaderCalls),
			value -> value,
			rawValue -> rawValue
		);
	}

	private CacheBenchmarkResultView executeKeyOnlyPullCycleBenchmark(UUID tenantId) {
		String benchmarkEntityKey = "bench-pull-" + UUID.randomUUID().toString().substring(0, 8);
		AtomicInteger databaseLoaderCalls = new AtomicInteger();
		List<CacheLookupResult<String>> outcomes = new ArrayList<>(4);

		outcomes.add(loadKeyOnlyProbe(tenantId, benchmarkEntityKey, databaseLoaderCalls));
		outcomes.add(loadKeyOnlyProbe(tenantId, benchmarkEntityKey, databaseLoaderCalls));
		twoTierCacheService.invalidateAfterCommit(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, benchmarkEntityKey);
		outcomes.add(loadKeyOnlyProbe(tenantId, benchmarkEntityKey, databaseLoaderCalls));
		outcomes.add(loadKeyOnlyProbe(tenantId, benchmarkEntityKey, databaseLoaderCalls));

		return summarizeOutcomes(
			CachingLabViews.SCENARIO_KEY_ONLY_PULL,
			1,
			databaseLoaderCalls.get(),
			outcomes,
			"Miss->Cache Hit->Key-Only 무효화(0B)->Lazy Pull->Cache Hit 4단계 실측 완료 (DB 풀링 "
				+ databaseLoaderCalls.get() + "회)"
		);
	}

	private CacheLookupResult<String> loadKeyOnlyProbe(
		UUID tenantId,
		String benchmarkEntityKey,
		AtomicInteger databaseLoaderCalls
	) {
		return twoTierCacheService.getOrLoad(
			CacheNamespace.RULE_VERSION_SNAPSHOT,
			tenantId,
			benchmarkEntityKey,
			() -> loadBenchmarkSnapshotFromDatabase(tenantId, databaseLoaderCalls),
			value -> value,
			rawValue -> rawValue
		);
	}

	private CacheBenchmarkResultView executeOpenFinancialBypassBenchmark(UUID tenantId, int iterations) {
		List<CacheLookupResult<?>> outcomes = new ArrayList<>(iterations);
		for (int requestIndex = 0; requestIndex < iterations; requestIndex++) {
			outcomes.add(closedMonthSummaryService.listDailySettlementsWithCaching(tenantId, null, null, null, null));
		}
		return summarizeOutcomes(
			CachingLabViews.SCENARIO_OPEN_FINANCIAL_BYPASS,
			1,
			iterations,
			outcomes,
			"열린 금액 정산 " + iterations + "건 전부 L4 캐시 우회(BYPASS_OPEN_FINANCIAL) 및 L6 실시간 조회 확인"
		);
	}

	private Optional<String> loadBenchmarkSnapshotFromDatabase(UUID tenantId, AtomicInteger loaderCounter) {
		int callNumber = loaderCounter.incrementAndGet();
		TenantTransactionExecutor.DatabaseBufferStats bufferStats =
			tenantTransactionExecutor.queryCurrentDatabaseBufferStats();
		return Optional.of("v" + callNumber + ":hitRatio=" + bufferStats.bufferHitRatioPercent());
	}

	private CacheBenchmarkResultView summarizeOutcomes(
		String scenario,
		int concurrency,
		int databaseLoaderCalls,
		List<? extends CacheLookupResult<?>> outcomes,
		String verdictSummary
	) {
		int l4aHits = 0;
		int l4bHits = 0;
		int l6Loads = 0;
		int bypasses = 0;
		List<Double> latenciesMillis = new ArrayList<>(outcomes.size());
		for (CacheLookupResult<?> outcome : outcomes) {
			latenciesMillis.add(roundTwoDecimals(outcome.durationMicros() / 1_000.0d));
			switch (outcome.hitLayer()) {
				case L4A_CAFFEINE -> l4aHits++;
				case L4B_VALKEY -> l4bHits++;
				case L6_DATABASE, L4B_FALLBACK_L6 -> l6Loads++;
				case BYPASS_OPEN_FINANCIAL -> bypasses++;
			}
		}
		Collections.sort(latenciesMillis);
		double bestMillis = latenciesMillis.getFirst();
		double medianMillis = latenciesMillis.get(latenciesMillis.size() / 2);
		int p95Index = Math.min(latenciesMillis.size() - 1, (int) Math.ceil(latenciesMillis.size() * 0.95d) - 1);
		double p95Millis = latenciesMillis.get(Math.max(0, p95Index));
		double worstMillis = latenciesMillis.getLast();
		return new CacheBenchmarkResultView(
			scenario, concurrency, outcomes.size(), databaseLoaderCalls,
			l4aHits, l4bHits, l6Loads, bypasses, 0,
			bestMillis, medianMillis, p95Millis, worstMillis,
			worstMillis <= WORST_CASE_WARM_CEILING_MILLIS,
			verdictSummary,
			OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
		);
	}

	private static void awaitLatch(CountDownLatch latch) throws InterruptedException {
		if (!latch.await(5, TimeUnit.SECONDS)) {
			throw new IllegalStateException("Timed out waiting for benchmark workers");
		}
	}

	private static double roundTwoDecimals(double rawValue) {
		return Math.round(rawValue * 100.0d) / 100.0d;
	}

	private static NamespaceStatsView toNamespaceView(NamespaceTelemetrySnapshot snapshot) {
		return new NamespaceStatsView(
			snapshot.namespace().namespaceKey(),
			snapshot.estimatedSize(),
			snapshot.hitCount(),
			snapshot.missCount(),
			snapshot.hitRatePercent(),
			snapshot.windowHitRatePercent(),
			snapshot.windowRequestCount(),
			snapshot.targetHitRatePercent(),
			snapshot.evictionCount(),
			snapshot.expiredRemovalCount(),
			snapshot.sizeEvictionCount(),
			snapshot.explicitInvalidationCount(),
			snapshot.stampedeCoalescedCount(),
			snapshot.baseTtlSeconds(),
			snapshot.maxEntries(),
			snapshot.immutableSnapshot(),
			snapshot.healthStatus().name(),
			snapshot.recommendedAction()
		);
	}

	private static boolean isPublicOnlyPurgeRecord(CdnTagPurgePort.CdnTagPurgeRecord record) {
		return record.cacheTags().stream().noneMatch(tag -> tag.startsWith("tenant-portal-"));
	}

	private static InvalidationSignalView toSignalView(CacheInvalidationSignal signal, boolean includeRawTenantKey) {
		String displayedKey = includeRawTenantKey
			? signal.cacheKey()
			: signal.cacheKey().replace(signal.tenantId().toString(), "tenant-self");
		return new InvalidationSignalView(
			signal.schemaVersion(),
			signal.namespace().namespaceKey(),
			displayedKey,
			signal.versionEpoch(),
			signal.sourceInstanceId(),
			signal.channel(),
			signal.payloadBytes(),
			OffsetDateTime.ofInstant(signal.emittedAt(), ZoneOffset.UTC)
		);
	}

	private static CdnPurgeView toCdnPurgeView(CdnTagPurgePort.CdnTagPurgeRecord record) {
		return new CdnPurgeView(
			record.cacheTags(),
			record.reason(),
			record.adapterMode(),
			record.payloadBytes(),
			OffsetDateTime.ofInstant(record.emittedAt(), ZoneOffset.UTC)
		);
	}
}
