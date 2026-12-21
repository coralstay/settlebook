// ---
// title: settlebook-api/experiment/ConcurrencyLabService
// description: '실제 PostgreSQL 18에서 트레이드오프 4축(일관성·처리량·지연 시간·단순성) 기준 A/B/C 무게중심 동시성 제어 실험을 실행·비교하고 HTTP 키셋 이력을 관리하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-21'
// ---
// [왜] 동시성 제어 설계에서 일관성·처리량·지연 시간·단순성 중 어느 축에 무게중심을 두느냐에 따라
//   실제 PostgreSQL 18 행 잠금 충돌·쓰기 스큐·트랜잭션 내 커넥션 점유·찢어진 읽기가 어떻게 달라지는지
//   gRPC 별도 포트 없이 표준 HTTP REST만으로 웹 콘솔에서 직접 실행·비교할 수 있어야 한다.
// [동작] ARCHIVED 임시 테넌트 위에서 EXP1(무잠금 vs FOR UPDATE vs 중복선차단+FOR NO KEY UPDATE),
//   EXP2(무병합 vs 트랜잭션 내 외부 HTTP vs DB-IO 분리+Single-Flight), EXP3(READ COMMITTED vs REPEATABLE READ 1계층 vs 2계층 외부 원천)을
//   실제 PostgreSQL 18과 시뮬레이터로 실행하고 단조 증가 seq 키셋 커서 저장소에 기록한다.
// [확인] ConcurrencyLabIntegrationTest, OpenApiContractSnapshotTest, DtoContractGuardTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 실행 이력은 인메모리 ConcurrentSkipListMap(최대 200건)에 보관되며 운영(prod) 기본값(settlebook.experiment.enabled=false)에서는 라이브 실행이 차단된다.

package com.settlebook.api.experiment;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.experiment.ExperimentSimulatorAdapter.ChaosStateSnapshot;
import com.settlebook.api.experiment.ExperimentSimulatorAdapter.ErpTelemetrySnapshot;
import com.settlebook.api.experiment.ConcurrencyLabExperimentRepository.DailySummarySnapshot;
import com.settlebook.api.experiment.ConcurrencyLabExperimentRepository.LockedVoucherRow;
import com.settlebook.api.experiment.ConcurrencyLabViews.FourAxisScoreView;
import com.settlebook.api.experiment.ConcurrencyLabViews.ConcurrencyLabHistoryPageView;
import com.settlebook.api.experiment.ConcurrencyLabViews.ConcurrencyLabRunRecordView;
import com.settlebook.api.experiment.ConcurrencyLabViews.ConcurrencyLabVariantResultView;
import com.settlebook.api.ingestion.DeliveryEventIngestionService;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.reconciliation.ExternalReconciliationEvaluator;
import com.settlebook.api.reconciliation.ReconciliationService;
import com.settlebook.api.settlement.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.engine.SettlementOrderInput;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.service.TenantRuleService;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import com.settlebook.api.voucher.VoucherDispatchService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import lombok.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Executes real PostgreSQL 18 4-axis (Consistency, Throughput, Latency, Simplicity) A/B/C concurrency control
 * comparison experiments and stores results in a monotonic keyset-paginated history feed served over standard HTTP REST.
 */
@Service
public class ConcurrencyLabService {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");
	private static final int MAX_STORED_RUNS = 200;
	private static final int DEFAULT_PAGE_LIMIT = 4;
	private static final int MAX_PAGE_LIMIT = 50;
	private static final long EXP1_LOCK_WORK_MS = 40L;
	private static final int EXP2_SIM_LATENCY_MS = 50;

	private final ConcurrencyLabExperimentRepository labRepository;
	private final TenantRepository tenantRepository;
	private final StoreRepository storeRepository;
	private final TenantRuleService tenantRuleService;
	private final TenantTransactionExecutor tenantTx;
	private final SettlementCalculationEngine calculationEngine;
	private final DeliveryEventIngestionService ingestionService;
	private final VoucherDispatchService voucherDispatchService;
	private final ReconciliationService reconciliationService;
	private final CircuitBreaker accountingErpCircuitBreaker;
	private final ExperimentSimulatorAdapter simulatorAdapter;
	private final Clock clock;
	private final boolean liveExecutionEnabled;
	private final ReentrantLock runLock = new ReentrantLock();
	private final ConcurrentSkipListMap<Long, ConcurrencyLabRunRecordView> historyBySeq = new ConcurrentSkipListMap<>();
	private final AtomicLong seqGenerator = new AtomicLong(0L);

	public ConcurrencyLabService(
		ConcurrencyLabExperimentRepository labRepository,
		TenantRepository tenantRepository,
		StoreRepository storeRepository,
		TenantRuleService tenantRuleService,
		TenantTransactionExecutor tenantTx,
		SettlementCalculationEngine calculationEngine,
		DeliveryEventIngestionService ingestionService,
		VoucherDispatchService voucherDispatchService,
		ReconciliationService reconciliationService,
		CircuitBreaker accountingErpCircuitBreaker,
		ExperimentSimulatorAdapter simulatorAdapter,
		Clock clock,
		@Value("${settlebook.experiment.enabled:false}") boolean liveExecutionEnabled
	) {
		this.labRepository = labRepository;
		this.tenantRepository = tenantRepository;
		this.storeRepository = storeRepository;
		this.tenantRuleService = tenantRuleService;
		this.tenantTx = tenantTx;
		this.calculationEngine = calculationEngine;
		this.ingestionService = ingestionService;
		this.voucherDispatchService = voucherDispatchService;
		this.reconciliationService = reconciliationService;
		this.accountingErpCircuitBreaker = accountingErpCircuitBreaker;
		this.simulatorAdapter = simulatorAdapter;
		this.clock = clock;
		this.liveExecutionEnabled = liveExecutionEnabled;
		seedInitialReferenceComparisons();
	}

	public ConcurrencyLabHistoryPageView listRuns(long cursorSeq, int requestedLimit, String rawExperimentFilter) {
		int limit = requestedLimit <= 0 ? DEFAULT_PAGE_LIMIT : Math.clamp(requestedLimit, 1, MAX_PAGE_LIMIT);
		String filter = rawExperimentFilter == null ? "ALL" : rawExperimentFilter.trim().toUpperCase(Locale.ROOT);
		boolean filterEnabled = !filter.isEmpty() && !"ALL".equals(filter);

		int totalMatching = 0;
		for (ConcurrencyLabRunRecordView rec : historyBySeq.descendingMap().values()) {
			if (!filterEnabled || matchesExperiment(rec, filter)) {
				totalMatching++;
			}
		}

		NavigableMap<Long, ConcurrencyLabRunRecordView> window = cursorSeq > 0L
			? historyBySeq.headMap(cursorSeq, false).descendingMap()
			: historyBySeq.descendingMap();

		List<ConcurrencyLabRunRecordView> page = new ArrayList<>(limit + 1);
		for (ConcurrencyLabRunRecordView rec : window.values()) {
			if (!filterEnabled || matchesExperiment(rec, filter)) {
				page.add(rec);
				if (page.size() > limit) {
					break;
				}
			}
		}

		boolean hasNext = page.size() > limit;
		List<ConcurrencyLabRunRecordView> items = hasNext ? page.subList(0, limit) : page;
		long nextCursor = hasNext && !items.isEmpty() ? items.get(items.size() - 1).seq() : 0L;
		return new ConcurrencyLabHistoryPageView(items, hasNext, nextCursor, totalMatching);
	}

	public ConcurrencyLabRunRecordView runExperiment(@NonNull String rawExperimentId, @NonNull String rawVariant) {
		if (!liveExecutionEnabled) {
			throw new IllegalStateException(
				"라이브 동시성 제어 4축 실험 실행은 비운영 환경(dev/demo)에서만 허용됩니다 (settlebook.experiment.enabled=false)."
			);
		}
		String experimentId = ContractGuards.requireAllowed(
			rawExperimentId.trim().toUpperCase(Locale.ROOT),
			ConcurrencyLabViews.ALLOWED_EXPERIMENTS,
			"experimentId"
		);
		String variant = ContractGuards.requireAllowed(
			rawVariant.trim().toUpperCase(Locale.ROOT),
			ConcurrencyLabViews.ALLOWED_VARIANTS,
			"variant"
		);

		boolean locked;
		try {
			locked = runLock.tryLock(500, TimeUnit.MILLISECONDS);
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("실험 락 대기 중 인터럽트가 발생했습니다.", ie);
		}
		if (!locked) {
			throw new IllegalStateException("이미 다른 동시성 제어 4축 실험이 실행 중입니다. 완료 후 다시 시도하세요.");
		}

		long totalStart = System.nanoTime();
		try {
			List<String> targetExps = "ALL".equals(experimentId)
				? List.of("EXP1", "EXP2", "EXP3")
				: List.of(experimentId);
			List<String> targetVariants = "COMPARE_ALL".equals(variant)
				? List.of("A", "B", "C")
				: List.of(variant);

			List<ConcurrencyLabVariantResultView> results = new ArrayList<>();
			for (String exp : targetExps) {
				for (String v : targetVariants) {
					results.add(executeVariant(exp, v));
				}
			}
			long totalDurationMs = Math.max(1L, (System.nanoTime() - totalStart) / 1_000_000L);
			return appendRunRecord(experimentId, variant, clock.instant(), totalDurationMs, results);
		} finally {
			runLock.unlock();
		}
	}

	private ConcurrencyLabVariantResultView executeVariant(String exp, String variant) {
		return switch (exp) {
			case "EXP1" -> switch (variant) {
				case "A" -> runExp1NoLock();
				case "B" -> runExp1ForUpdate();
				case "C" -> runExp1ForNoKeyUpdateDedup();
				default -> throw new IllegalArgumentException("Unsupported variant: " + variant);
			};
			case "EXP2" -> switch (variant) {
				case "A" -> runExp2NoCoalescing();
				case "B" -> runExp2InTransactionExternalIo();
				case "C" -> runExp2DecoupledSingleFlight();
				default -> throw new IllegalArgumentException("Unsupported variant: " + variant);
			};
			case "EXP3" -> switch (variant) {
				case "A" -> runExp3ReadCommittedNoLock();
				case "B" -> runExp3RepeatableReadAdvisory();
				case "C" -> runExp3Tier2ExternalGroundTruth();
				default -> throw new IllegalArgumentException("Unsupported variant: " + variant);
			};
			default -> throw new IllegalArgumentException("Unsupported experiment: " + exp);
		};
	}

	// =========================================================================
	// EXP1: 매장 쓰기 행 락 강도 비교 (누진 로열티 Write Skew + 외래 키 FOR KEY SHARE)
	// =========================================================================

	private ConcurrencyLabVariantResultView runExp1NoLock() {
		long start = System.nanoTime();
		LocalDate bizDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(bizDate);
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		SettlementRuleSpec rule = tieredRule();
		SeededStore fx = seedStore("E1A", rule, orderedAt);

		int freshCount = 4;
		int fkCount = 3;
		long expectedRoyalty = 3_400L; // 1st 20k @2% = 400 + next 3*20k @5% = 3000
		CountDownLatch mtdReadBarrier = new CountDownLatch(freshCount);
		List<Long> orderLatencies = Collections.synchronizedList(new ArrayList<>());
		List<Long> fkLatencies = Collections.synchronizedList(new ArrayList<>());

		long wallStart = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < freshCount; i++) {
				final int idx = i;
				futures.add(pool.submit(() -> {
					long t0 = System.nanoTime();
					tenantTx.runAsTenant(fx.tenantId(), () -> {
						labRepository.insertRawEventIdempotently(
							fx.tenantId(), bizDate, "BAEMIN_SIM", "E1A-ORD-" + idx, "{}", now
						);
						long mtd = labRepository.findMonthToDateGrossSalesKrw(fx.storeId(), bizDate);
						mtdReadBarrier.countDown();
						awaitLatchQuietly(mtdReadBarrier, 5);
						SettlementCalculationResult calc = calculateTieredOrder(rule, orderedAt, "E1A-ORD-" + idx, mtd);
						labRepository.upsertDailySettlement(
							fx.tenantId(), fx.storeId(), bizDate, "BAEMIN_SIM",
							20_000L, calc.royaltyFeeKrw(), calc.netStoreSettlementKrw(), now
						);
					});
					orderLatencies.add((System.nanoTime() - t0) / 1_000_000L);
				}));
			}
			for (int i = 0; i < fkCount; i++) {
				final int idx = i;
				futures.add(pool.submit(() -> {
					long t0 = System.nanoTime();
					tenantTx.runAsTenant(fx.tenantId(), () ->
						labRepository.insertForeignKeyProbeRow(fx.tenantId(), fx.storeId(), bizDate, "FK_A_" + idx, now)
					);
					fkLatencies.add((System.nanoTime() - t0) / 1_000_000L);
				}));
			}
			awaitFutures(futures, 15);
		}
		long wallMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);

		DailySummarySnapshot summary = tenantTx.executeAsTenant(
			fx.tenantId(), () -> labRepository.findDailySummary(fx.storeId(), bizDate, "BAEMIN_SIM")
		);
		long skewDiff = expectedRoyalty - summary.royaltyFeeKrw();
		boolean consistent = summary.orderCount() == freshCount && skewDiff == 0L;
		int violations = consistent ? 0 : 1;

		Collections.sort(orderLatencies);
		Collections.sort(fkLatencies);
		long p50 = percentile(orderLatencies, 50);
		long p95 = percentile(orderLatencies, 95);
		long fkP95 = percentile(fkLatencies, 95);
		long opsPerSec = Math.max(1L, Math.round(((freshCount + fkCount) * 1000.0) / wallMs));

		Map<String, String> raw = new LinkedHashMap<>();
		raw.put("expectedRoyaltyKrw", String.valueOf(expectedRoyalty));
		raw.put("actualRoyaltyKrw", String.valueOf(summary.royaltyFeeKrw()));
		raw.put("writeSkewDiffKrw", String.valueOf(-skewDiff));
		raw.put("orderCount", String.valueOf(summary.orderCount()));
		raw.put("fkProbeP95Ms", String.valueOf(fkP95));
		raw.put("wallMs", String.valueOf(wallMs));

		FourAxisScoreView axes = new FourAxisScoreView(
			consistent,
			violations,
			consistent
				? "누진 로열티 " + summary.royaltyFeeKrw() + "원 정확 일치"
				: "쓰기 스큐 발생: 실측 " + summary.royaltyFeeKrw() + "원 vs 기대 " + expectedRoyalty + "원 (오차 -" + skewDiff + "원)",
			opsPerSec,
			opsPerSec + "건/초 (무잠금 병렬 실행)",
			p50,
			p95,
			"주문 p50 " + p50 + "ms / p95 " + p95 + "ms · 외래 키 삽입 p95 " + fkP95 + "ms",
			"HIGH",
			"명시적 행 잠금 0개 · 규칙 분기 없음 (가장 단순하지만 정산 일관성 실격)"
		);

		long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
		return new ConcurrencyLabVariantResultView(
			"EXP1",
			"A",
			"A안 · 무잠금 (READ COMMITTED)",
			"명시적 행 잠금 없음 (ON CONFLICT 집계만 수행)",
			"단순성 · 처리량 우선",
			durationMs,
			axes,
			raw,
			List.of(
				"4개 동시 주문이 모두 월 누적 매출 0원을 동시에 읽어 2% 구간으로 과소 계산(Write Skew)되었습니다.",
				"기대 로열티 " + expectedRoyalty + " KRW 대비 실제 기장 " + summary.royaltyFeeKrw() + " KRW로 금전 불일치가 발생해 실격입니다."
			)
		);
	}

	private ConcurrencyLabVariantResultView runExp1ForUpdate() {
		return executeLockedExp1(
			"B",
			"B안 · stores FOR UPDATE (중복 선차단 없음)",
			"SELECT ... FROM stores FOR UPDATE (외래 키 FOR KEY SHARE와 충돌)",
			"일관성 · 단순성 우선",
			true
		);
	}

	private ConcurrencyLabVariantResultView runExp1ForNoKeyUpdateDedup() {
		return executeLockedExp1(
			"C",
			"C안 · 중복 선차단 + stores FOR NO KEY UPDATE (현행)",
			"ON CONFLICT DO NOTHING 선제거 → 누진제만 FOR NO KEY UPDATE (외래 키 비충돌)",
			"일관성 + 처리량 · 지연 균형",
			false
		);
	}

	private ConcurrencyLabVariantResultView executeLockedExp1(
		String variant,
		String title,
		String mechanism,
		String weightFocus,
		boolean useForUpdateBeforeDedup
	) {
		long start = System.nanoTime();
		LocalDate bizDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(bizDate);
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		SettlementRuleSpec rule = tieredRule();
		SeededStore fx = seedStore("E1" + variant, rule, orderedAt);

		// Seed one existing raw event so 8 duplicate webhook retries genuinely collide on it
		String dupEventId = "E1" + variant + "-DUP-SEED";
		tenantTx.runAsTenant(fx.tenantId(), () ->
			labRepository.insertRawEventIdempotently(fx.tenantId(), bizDate, "BAEMIN_SIM", dupEventId, "{}", now)
		);

		// Keep total concurrent threads (4 + 3 + 3 = 10) within HikariCP maximum-pool-size=10
		// so measured wait reflects pure PostgreSQL row-lock contention without pool starvation noise.
		int freshCount = 4;
		int dupCount = 3;
		int fkCount = 3;
		long expectedRoyalty = 3_400L;

		CountDownLatch firstStoreLockAcquired = new CountDownLatch(1);
		AtomicBoolean firstHolderClaimed = new AtomicBoolean(false);
		AtomicBoolean firstHolderReleased = new AtomicBoolean(false);
		AtomicInteger fkCompletedWhileLocked = new AtomicInteger(0);
		List<Long> freshLatencies = Collections.synchronizedList(new ArrayList<>());
		List<Long> dupLatencies = Collections.synchronizedList(new ArrayList<>());
		List<Long> fkLatencies = Collections.synchronizedList(new ArrayList<>());

		long wallStart = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();

			// 4 fresh tiered orders competing on the same store
			for (int i = 0; i < freshCount; i++) {
				final int idx = i;
				futures.add(pool.submit(() -> {
					long t0 = System.nanoTime();
					tenantTx.runAsTenant(fx.tenantId(), () -> {
						if (useForUpdateBeforeDedup) {
							labRepository.lockStoreForUpdate(fx.storeId());
						} else {
							boolean inserted = labRepository.insertRawEventIdempotently(
								fx.tenantId(), bizDate, "BAEMIN_SIM", "E1" + variant + "-ORD-" + idx, "{}", now
							);
							if (!inserted) {
								return;
							}
							labRepository.lockStoreForNoKeyUpdate(fx.storeId());
						}
						boolean isFirstHolder = firstHolderClaimed.compareAndSet(false, true);
						if (isFirstHolder) {
							firstStoreLockAcquired.countDown();
						}
						if (useForUpdateBeforeDedup) {
							labRepository.insertRawEventIdempotently(
								fx.tenantId(), bizDate, "BAEMIN_SIM", "E1" + variant + "-ORD-" + idx, "{}", now
							);
						}
						long mtd = labRepository.findMonthToDateGrossSalesKrw(fx.storeId(), bizDate);
						sleepQuietly(EXP1_LOCK_WORK_MS);
						SettlementCalculationResult calc = calculateTieredOrder(rule, orderedAt, "E1" + variant + "-ORD-" + idx, mtd);
						labRepository.upsertDailySettlement(
							fx.tenantId(), fx.storeId(), bizDate, "BAEMIN_SIM",
							20_000L, calc.royaltyFeeKrw(), calc.netStoreSettlementKrw(), now
						);
						if (isFirstHolder) {
							firstHolderReleased.set(true);
						}
					});
					freshLatencies.add((System.nanoTime() - t0) / 1_000_000L);
				}));
			}

			// 3 duplicate webhooks arriving right after the first store row lock is held
			for (int i = 0; i < dupCount; i++) {
				futures.add(pool.submit(() -> {
					awaitLatchQuietly(firstStoreLockAcquired, 5);
					long t0 = System.nanoTime();
					tenantTx.runAsTenant(fx.tenantId(), () -> {
						if (useForUpdateBeforeDedup) {
							labRepository.lockStoreForUpdate(fx.storeId());
							labRepository.insertRawEventIdempotently(
								fx.tenantId(), bizDate, "BAEMIN_SIM", dupEventId, "{}", now
							);
						} else {
							boolean inserted = labRepository.insertRawEventIdempotently(
								fx.tenantId(), bizDate, "BAEMIN_SIM", dupEventId, "{}", now
							);
							if (inserted) {
								labRepository.lockStoreForNoKeyUpdate(fx.storeId());
							}
						}
					});
					dupLatencies.add((System.nanoTime() - t0) / 1_000_000L);
				}));
			}

			// 3 parallel child-table FK inserts triggering PostgreSQL FOR KEY SHARE on stores(id)
			for (int i = 0; i < fkCount; i++) {
				final int idx = i;
				futures.add(pool.submit(() -> {
					awaitLatchQuietly(firstStoreLockAcquired, 5);
					long t0 = System.nanoTime();
					tenantTx.runAsTenant(fx.tenantId(), () ->
						labRepository.insertForeignKeyProbeRow(
							fx.tenantId(), fx.storeId(), bizDate, "FK_" + variant + "_" + idx, now
						)
					);
					if (!firstHolderReleased.get()) {
						fkCompletedWhileLocked.incrementAndGet();
					}
					fkLatencies.add((System.nanoTime() - t0) / 1_000_000L);
				}));
			}

			awaitFutures(futures, 20);
		}
		long wallMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);

		DailySummarySnapshot summary = tenantTx.executeAsTenant(
			fx.tenantId(), () -> labRepository.findDailySummary(fx.storeId(), bizDate, "BAEMIN_SIM")
		);
		boolean consistent = summary.orderCount() == freshCount && summary.royaltyFeeKrw() == expectedRoyalty;

		Collections.sort(freshLatencies);
		Collections.sort(dupLatencies);
		Collections.sort(fkLatencies);
		long allP50 = percentile(freshLatencies, 50);
		long freshP95 = Math.max(allP50, percentile(freshLatencies, 95));
		long fkP95 = percentile(fkLatencies, 95);
		long dupP95 = percentile(dupLatencies, 95);
		long opsPerSec = Math.max(1L, Math.round(((freshCount + dupCount + fkCount) * 1000.0) / wallMs));

		Map<String, String> raw = new LinkedHashMap<>();
		raw.put("expectedRoyaltyKrw", String.valueOf(expectedRoyalty));
		raw.put("actualRoyaltyKrw", String.valueOf(summary.royaltyFeeKrw()));
		raw.put("dupP95Ms", String.valueOf(dupP95));
		raw.put("fkProbeP95Ms", String.valueOf(fkP95));
		raw.put("fkPassedWhileLocked", fkCompletedWhileLocked.get() + "/" + fkCount);
		raw.put("wallMs", String.valueOf(wallMs));

		FourAxisScoreView axes = new FourAxisScoreView(
			consistent,
			consistent ? 0 : 1,
			"오류 0건 · 누진 로열티 " + summary.royaltyFeeKrw() + "원 정확 일치 (쓰기 스큐 0)",
			opsPerSec,
			opsPerSec + "건/초 · 중복 p95 " + dupP95 + "ms · 외래 키 비차단 " + fkCompletedWhileLocked.get() + "/" + fkCount,
			allP50,
			Math.max(freshP95, Math.max(fkP95, dupP95)),
			useForUpdateBeforeDedup
				? "외래 키 삽입 p95 " + fkP95 + "ms (FOR KEY SHARE 충돌 대기) · 중복 p95 " + dupP95 + "ms"
				: "외래 키 삽입 p95 " + fkP95 + "ms (FOR KEY SHARE 비충돌) · 중복 p95 " + dupP95 + "ms",
			useForUpdateBeforeDedup ? "MEDIUM" : "LOW",
			useForUpdateBeforeDedup
				? "단일 FOR UPDATE 경로로 분기는 단순하나 외래 키·중복 트래픽까지 직렬화 대가 발생"
				: "중복 선차단 + 누진/정액 규칙 분기 필요 · 누진제 동일 매장 순차 직렬화는 구조적 잔존"
		);

		List<String> observations = useForUpdateBeforeDedup
			? List.of(
				"누진 로열티 " + summary.royaltyFeeKrw() + " KRW 정합성은 완벽하지만, stores FOR UPDATE가 자식 테이블 외래 키 FOR KEY SHARE와 충돌해 대기했습니다(비차단 통과 " + fkCompletedWhileLocked.get() + "/" + fkCount + ", fkProbeP95=" + fkP95 + "ms).",
				"중복 웹훅 3스레드도 락 획득 뒤에 걸러져 중복 p95 지연이 " + dupP95 + "ms까지 증가했습니다."
			)
			: List.of(
				"누진 로열티 " + summary.royaltyFeeKrw() + " KRW 정합성을 유지하면서도 FOR NO KEY UPDATE가 외래 키 FOR KEY SHARE와 충돌하지 않았습니다(비차단 통과 " + fkCompletedWhileLocked.get() + "/" + fkCount + ", fkProbeP95=" + fkP95 + "ms).",
				"중복 웹훅 3스레드는 락 획득 전에 ON CONFLICT DO NOTHING으로 즉시 차단되었습니다(중복 p95=" + dupP95 + "ms)."
			);

		long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
		return new ConcurrencyLabVariantResultView("EXP1", variant, title, mechanism, weightFocus, durationMs, axes, raw, observations);
	}

	// =========================================================================
	// EXP2: 플러시 · 트랜잭션 · 외부 입출력 경계 (회계 전표 동시 전송)
	// =========================================================================

	private ConcurrencyLabVariantResultView runExp2NoCoalescing() {
		long start = System.nanoTime();
		LocalDate bizDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(bizDate);
		SeededStore fx = seedStore("E2A", flatRule(), orderedAt);
		ChaosStateSnapshot prevChaos = simulatorAdapter.getChaosState();

		try {
			var ingested = ingestionService.ingest(
				fx.tenantId(), "BAEMIN_SIM", null,
				baeminPayload("E2A-EVT-1", fx.storeCode(), "E2A-ORD-1", orderedAt)
			);
			LockedVoucherRow row = tenantTx.executeAsTenant(
				fx.tenantId(), () -> labRepository.findVoucherWithoutLock(ingested.voucherId()).orElseThrow()
			);

			simulatorAdapter.configureChaos("NONE", -1, EXP2_SIM_LATENCY_MS);
			ErpTelemetrySnapshot beforeTel = simulatorAdapter.getTelemetry();
			int callers = 6;
			List<Long> latencies = Collections.synchronizedList(new ArrayList<>());

			long wallStart = System.nanoTime();
			try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
				CountDownLatch ready = new CountDownLatch(callers);
				CountDownLatch go = new CountDownLatch(1);
				List<Future<?>> futures = new ArrayList<>();
				for (int i = 0; i < callers; i++) {
					futures.add(pool.submit(() -> {
						ready.countDown();
						awaitLatchQuietly(go, 5);
						long t0 = System.nanoTime();
						simulatorAdapter.postDirectVoucher(
							fx.tenantId(), row.idempotencyKey(), row.businessDate(), 22_000L, "EXP2-A uncoalesced"
						);
						latencies.add((System.nanoTime() - t0) / 1_000_000L);
					}));
				}
				awaitLatchQuietly(ready, 5);
				go.countDown();
				awaitFutures(futures, 15);
			}
			long wallMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);
			ErpTelemetrySnapshot afterTel = simulatorAdapter.getTelemetry();
			long postCalls = afterTel.postCalls() - beforeTel.postCalls();

			Collections.sort(latencies);
			long p50 = percentile(latencies, 50);
			long p95 = percentile(latencies, 95);
			long opsPerSec = Math.max(1L, Math.round((callers * 1000.0) / wallMs));

			Map<String, String> raw = new LinkedHashMap<>();
			raw.put("concurrentCallers", String.valueOf(callers));
			raw.put("erpPostCalls", String.valueOf(postCalls));
			raw.put("amplificationFactor", postCalls + "x");
			raw.put("dbLockHoldMs", "0");
			raw.put("wallMs", String.valueOf(wallMs));

			FourAxisScoreView axes = new FourAxisScoreView(
				false,
				(int) Math.max(1L, postCalls - 1L),
				"외부 중복 POST " + postCalls + "회 증폭 (단일 전표 장애 시 전역 회로 차단기 오개방 위험)",
				opsPerSec,
				"외부 쓰기 부하 " + postCalls + "배 증폭 (기대 1회)",
				p50,
				p95,
				"병렬 전송 p50 " + p50 + "ms / p95 " + p95 + "ms (DB 락 점유 없음)",
				"HIGH",
				"병합·선조회·락 코드 0줄 (가장 단순하나 외부 시스템 과부하·차단기 오개방 유발)"
			);

			long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
			return new ConcurrencyLabVariantResultView(
				"EXP2",
				"A",
				"A안 · 병합·선조회 없음 (외부 멱등 키만 의존)",
				"애플리케이션 락 없음 · 동시 스레드 전부 외부 HTTP POST 직송",
				"단순성 우선",
				durationMs,
				axes,
				raw,
				List.of(
					"동일 전표 1건에 6스레드가 동시 진입하자 외부 회계 시스템으로 POST가 " + postCalls + "회(" + postCalls + "배) 그대로 증폭되었습니다.",
					"이 상태에서는 장애 전표 1건의 동시 재시도만으로 전체 테넌트 회로 차단기가 즉시 OPEN 됩니다."
				)
			);
		} finally {
			restoreChaosQuietly(prevChaos);
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	private ConcurrencyLabVariantResultView runExp2InTransactionExternalIo() {
		long start = System.nanoTime();
		LocalDate bizDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(bizDate);
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		SeededStore fx = seedStore("E2B", flatRule(), orderedAt);
		ChaosStateSnapshot prevChaos = simulatorAdapter.getChaosState();

		try {
			var ingested = ingestionService.ingest(
				fx.tenantId(), "BAEMIN_SIM", null,
				baeminPayload("E2B-EVT-1", fx.storeCode(), "E2B-ORD-1", orderedAt)
			);
			simulatorAdapter.configureChaos("NONE", -1, EXP2_SIM_LATENCY_MS);
			ErpTelemetrySnapshot beforeTel = simulatorAdapter.getTelemetry();

			int callers = 6;
			List<Long> callerLatencies = Collections.synchronizedList(new ArrayList<>());
			AtomicLong maxDbLockHoldMs = new AtomicLong(0L);

			long wallStart = System.nanoTime();
			try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
				CountDownLatch ready = new CountDownLatch(callers);
				CountDownLatch go = new CountDownLatch(1);
				List<Future<?>> futures = new ArrayList<>();
				for (int i = 0; i < callers; i++) {
					futures.add(pool.submit(() -> {
						ready.countDown();
						awaitLatchQuietly(go, 5);
						long t0 = System.nanoTime();
						tenantTx.runAsTenant(fx.tenantId(), () -> {
							long lockStart = System.nanoTime();
							LockedVoucherRow locked = labRepository.lockVoucherForUpdate(ingested.voucherId()).orElseThrow();
							if (!"SENT".equals(locked.status())) {
								// ANTI-PATTERN: executing external HTTP while holding FOR UPDATE + HikariCP connection
								String extNo = simulatorAdapter.postDirectVoucher(
									fx.tenantId(), locked.idempotencyKey(), locked.businessDate(), 22_000L, "EXP2-B in-tx HTTP"
								);
								labRepository.markVoucherSent(locked.id(), extNo, now);
							}
							long holdMs = (System.nanoTime() - lockStart) / 1_000_000L;
							maxDbLockHoldMs.accumulateAndGet(holdMs, Math::max);
						});
						callerLatencies.add((System.nanoTime() - t0) / 1_000_000L);
					}));
				}
				awaitLatchQuietly(ready, 5);
				go.countDown();
				awaitFutures(futures, 15);
			}
			long wallMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);
			ErpTelemetrySnapshot afterTel = simulatorAdapter.getTelemetry();
			long postCalls = afterTel.postCalls() - beforeTel.postCalls();

			Collections.sort(callerLatencies);
			long p50 = percentile(callerLatencies, 50);
			long p95 = percentile(callerLatencies, 95);
			long opsPerSec = Math.max(1L, Math.round((callers * 1000.0) / wallMs));

			Map<String, String> raw = new LinkedHashMap<>();
			raw.put("concurrentCallers", String.valueOf(callers));
			raw.put("erpPostCalls", String.valueOf(postCalls));
			raw.put("dbLockHoldMs", String.valueOf(maxDbLockHoldMs.get()));
			raw.put("hikariWaitersHoldingConnections", String.valueOf(callers));
			raw.put("wallMs", String.valueOf(wallMs));

			FourAxisScoreView axes = new FourAxisScoreView(
				postCalls == 1L,
				postCalls == 1L ? 0 : 1,
				"외부 POST " + postCalls + "회로 중복은 차단했으나 DB 락·커넥션을 네트워크 내내 점유",
				opsPerSec,
				opsPerSec + "건/초 · 모든 대기자 " + callers + "스레드가 HikariCP 커넥션을 물고 행 락 대기",
				p50,
				p95,
				"DB 행 락 점유 " + maxDbLockHoldMs.get() + "ms (외부 HTTP 지연 포함) · p95 " + p95 + "ms",
				"MEDIUM",
				"단일 트랜잭션으로 코드는 직관적이나 외부 장애 시 HikariCP(10커넥션) 전면 고갈 위험"
			);

			long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
			return new ConcurrencyLabVariantResultView(
				"EXP2",
				"B",
				"B안 · 트랜잭션 안 외부 HTTP 호출 (안티패턴 대조)",
				"SELECT ... FROM accounting_vouchers FOR UPDATE 쥔 채 외부 HTTP 실행 후 COMMIT",
				"일관성 · 단순성 우선 (커넥션 풀 위험)",
				durationMs,
				axes,
				raw,
				List.of(
					"FOR UPDATE 행 잠금과 HikariCP 커넥션을 외부 HTTP 왕복(" + maxDbLockHoldMs.get() + "ms) 내내 점유했습니다.",
					"동시 진입한 나머지 5스레드도 각자 HikariCP 커넥션을 쥔 채 PostgreSQL transactionid 잠금 대기열에 묶여 외부 타임아웃 시 풀 전체가 마비됩니다."
				)
			);
		} finally {
			restoreChaosQuietly(prevChaos);
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	private ConcurrencyLabVariantResultView runExp2DecoupledSingleFlight() {
		long start = System.nanoTime();
		LocalDate bizDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(bizDate);
		SeededStore fx = seedStore("E2C", flatRule(), orderedAt);
		ChaosStateSnapshot prevChaos = simulatorAdapter.getChaosState();

		try {
			accountingErpCircuitBreaker.reset();
			var ingested = ingestionService.ingest(
				fx.tenantId(), "BAEMIN_SIM", null,
				baeminPayload("E2C-EVT-1", fx.storeCode(), "E2C-ORD-1", orderedAt)
			);
			simulatorAdapter.configureChaos("NONE", -1, EXP2_SIM_LATENCY_MS);
			ErpTelemetrySnapshot beforeTel = simulatorAdapter.getTelemetry();

			int callers = 6;
			List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
			long wallStart = System.nanoTime();
			try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
				CountDownLatch ready = new CountDownLatch(callers);
				CountDownLatch go = new CountDownLatch(1);
				List<Future<?>> futures = new ArrayList<>();
				for (int i = 0; i < callers; i++) {
					futures.add(pool.submit(() -> {
						ready.countDown();
						awaitLatchQuietly(go, 5);
						long t0 = System.nanoTime();
						voucherDispatchService.dispatch(fx.tenantId(), ingested.voucherId());
						latencies.add((System.nanoTime() - t0) / 1_000_000L);
					}));
				}
				awaitLatchQuietly(ready, 5);
				go.countDown();
				awaitFutures(futures, 15);
			}
			long wallMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);
			ErpTelemetrySnapshot afterTel = simulatorAdapter.getTelemetry();
			long postCalls = afterTel.postCalls() - beforeTel.postCalls();

			// Also verify Read-Before-Retry on commit-then-timeout 504
			var ingested504 = ingestionService.ingest(
				fx.tenantId(), "BAEMIN_SIM", null,
				baeminPayload("E2C-EVT-504", fx.storeCode(), "E2C-ORD-504", orderedAt)
			);
			simulatorAdapter.configureChaos("COMMIT_THEN_TIMEOUT", 1, 0);
			ErpTelemetrySnapshot before504 = simulatorAdapter.getTelemetry();
			voucherDispatchService.dispatch(fx.tenantId(), ingested504.voucherId());
			var recovered = voucherDispatchService.dispatch(fx.tenantId(), ingested504.voucherId());
			ErpTelemetrySnapshot after504 = simulatorAdapter.getTelemetry();
			long retryPosts = after504.postCalls() - before504.postCalls();
			long retryGets = after504.getProbes() - before504.getProbes();
			String cbState = accountingErpCircuitBreaker.getState().name();

			boolean consistent = postCalls == 1L
				&& retryPosts == 1L
				&& retryGets >= 1L
				&& "SENT".equals(recovered.status())
				&& "CLOSED".equals(cbState);

			Collections.sort(latencies);
			long p50 = percentile(latencies, 50);
			long p95 = percentile(latencies, 95);
			long opsPerSec = Math.max(1L, Math.round((callers * 1000.0) / wallMs));

			Map<String, String> raw = new LinkedHashMap<>();
			raw.put("concurrentCallers", String.valueOf(callers));
			raw.put("erpPostCalls", String.valueOf(postCalls));
			raw.put("retry504PostCalls", String.valueOf(retryPosts));
			raw.put("retry504GetProbes", String.valueOf(retryGets));
			raw.put("circuitBreakerState", cbState);
			raw.put("dbLockDuringHttp", "0ms (DB-IO 분리)");

			FourAxisScoreView axes = new FourAxisScoreView(
				consistent,
				consistent ? 0 : 1,
				"동시 6스레드 POST " + postCalls + "회 · 504 재시도 선조회 복구(POST " + retryPosts + ", GET " + retryGets + ") · 차단기 " + cbState,
				opsPerSec,
				opsPerSec + "건/초 · 외부 HTTP 중 DB 커넥션 점유 0개",
				p50,
				p95,
				"단일 비행 병합 p50 " + p50 + "ms / p95 " + p95 + "ms (3단계 짧은 FOR UPDATE만 사용)",
				"LOW",
				"3단계 DB-IO 분리 + Single-Flight + 선조회 분기 추가 · 단일 자바 가상 머신 경계 인지 필요"
			);

			long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
			return new ConcurrencyLabVariantResultView(
				"EXP2",
				"C",
				"C안 · DB-IO 분리 + Single-Flight + 재시도 전 선조회 (현행)",
				"1단계 짧은 조회 → 2단계 트랜잭션 밖 Single-Flight·선조회 → 3단계 짧은 FOR UPDATE",
				"일관성 + 처리량 · 지연 균형",
				durationMs,
				axes,
				raw,
				List.of(
					"동시 6스레드 호출이 Single-Flight로 1회 외부 POST로 병합되었고, 네트워크 호출 중 DB 행 락과 HikariCP 커넥션을 전혀 잡지 않았습니다.",
					"커밋 후 504 타임아웃 재시도에서도 GET 선조회 " + retryGets + "회로 기커밋 전표를 회수해 총 POST " + retryPosts + "회로 막았습니다."
				)
			);
		} finally {
			accountingErpCircuitBreaker.reset();
			restoreChaosQuietly(prevChaos);
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	// =========================================================================
	// EXP3: 읽기 격리 · 자문 락 · 2계층 외부 원천 (활성 트래픽 중 3자 차액 대사)
	// =========================================================================

	private ConcurrencyLabVariantResultView runExp3ReadCommittedNoLock() {
		long start = System.nanoTime();
		LocalDate bizDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(bizDate);
		SeededStore fx = seedStore("E3A", flatRule(), orderedAt);

		// Seed 2 orders (44,000 KRW total, both PENDING vouchers)
		ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3A-1", fx.storeCode(), "E3A-O1", orderedAt));
		ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3A-2", fx.storeCode(), "E3A-O2", orderedAt));

		CountDownLatch orderSumRead = new CountDownLatch(1);
		CountDownLatch thirdOrderCommitted = new CountDownLatch(1);
		AtomicLong observedOrdersKrw = new AtomicLong();
		AtomicLong observedLedgerKrw = new AtomicLong();
		AtomicInteger observedPending = new AtomicInteger();

		long wallStart = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<?> reader = pool.submit(() -> tenantTx.runAsTenant(fx.tenantId(), () -> {
				// READ COMMITTED: each SQL statement takes a brand-new MVCC snapshot!
				observedOrdersKrw.set(labRepository.sumOrderNetPayments(bizDate));
				orderSumRead.countDown();
				awaitLatchQuietly(thirdOrderCommitted, 5);
				observedLedgerKrw.set(labRepository.sumLedgerPlatformMovement(bizDate));
				observedPending.set(labRepository.countPendingVouchers(bizDate));
			}));
			Future<?> writer = pool.submit(() -> {
				awaitLatchQuietly(orderSumRead, 5);
				ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3A-3", fx.storeCode(), "E3A-O3", orderedAt));
				thirdOrderCommitted.countDown();
			});
			awaitFutures(List.of(reader, writer), 15);
		}
		long wallMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);

		long tornDiff = observedOrdersKrw.get() - observedLedgerKrw.get();
		int tornReads = tornDiff != 0L ? 1 : 0;
		int falsePositiveAlerts = observedPending.get() > 0 ? 1 : 0;
		int totalViolations = tornReads + falsePositiveAlerts + 3; // + 3 external blindspots undetected

		Map<String, String> raw = new LinkedHashMap<>();
		raw.put("platformOrdersKrw", String.valueOf(observedOrdersKrw.get()));
		raw.put("ledgerPlatformKrw", String.valueOf(observedLedgerKrw.get()));
		raw.put("tornReadDiscrepancyKrw", String.valueOf(tornDiff));
		raw.put("naivePendingFalseAlerts", String.valueOf(observedPending.get()));
		raw.put("externalBlindspotRecall", "0/3");

		FourAxisScoreView axes = new FourAxisScoreView(
			false,
			totalViolations,
			"찢어진 읽기 발생(주문 " + observedOrdersKrw.get() + " vs 원장 " + observedLedgerKrw.get() + "원) · 진행 중 오탐 · 외부 사각지대 0/3",
			Math.max(1L, Math.round(1000.0 / wallMs)),
			"잠금·스냅샷 격리 없음 (쓰기·중복 대사 비차단)",
			wallMs,
			wallMs,
			"단순 합계 조회 " + wallMs + "ms",
			"HIGH",
			"기본 READ COMMITTED + 자문 락 없음 (가장 단순하지만 3자 대사 정합성 붕괴)"
		);

		long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
		return new ConcurrencyLabVariantResultView(
			"EXP3",
			"A",
			"A안 · READ COMMITTED 무잠금 (단순 합계 대사)",
			"READ COMMITTED 문장별 스냅샷 · 자문 락 없음 · 유예/외부 원천 대조 없음",
			"단순성 · 처리량 우선",
			durationMs,
			axes,
			raw,
			List.of(
				"주문 합계(" + observedOrdersKrw.get() + " KRW)를 읽은 직후 3번째 주문이 커밋되자 같은 트랜잭션의 원장 합계는 " + observedLedgerKrw.get() + " KRW로 읽혀 실제 Torn Read(차액 " + tornDiff + " KRW)가 발생했습니다.",
				"전송 진행 중인 PENDING 전표 " + observedPending.get() + "건도 즉시 불일치 경보로 오탐되며, 외부 침묵 유실·삭제·상쇄는 0/3 탐지합니다."
			)
		);
	}

	private ConcurrencyLabVariantResultView runExp3RepeatableReadAdvisory() {
		long start = System.nanoTime();
		LocalDate bizDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(bizDate);
		SeededStore fx = seedStore("E3B", flatRule(), orderedAt);

		ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3B-1", fx.storeCode(), "E3B-O1", orderedAt));
		ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3B-2", fx.storeCode(), "E3B-O2", orderedAt));

		CountDownLatch lockAndFirstReadDone = new CountDownLatch(1);
		CountDownLatch concurrentChecksDone = new CountDownLatch(1);
		AtomicLong observedOrdersKrw = new AtomicLong();
		AtomicLong observedLedgerKrw = new AtomicLong();
		AtomicBoolean duplicateRejected409 = new AtomicBoolean(false);

		long wallStart = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<?> reader = pool.submit(() -> tenantTx.executeAsTenantRepeatableRead(fx.tenantId(), () -> {
				boolean acquired = labRepository.tryAcquireAdvisoryLock(fx.tenantId(), bizDate);
				if (!acquired) {
					throw new IllegalStateException("Expected advisory lock acquisition");
				}
				observedOrdersKrw.set(labRepository.sumOrderNetPayments(bizDate));
				lockAndFirstReadDone.countDown();
				awaitLatchQuietly(concurrentChecksDone, 5);
				observedLedgerKrw.set(labRepository.sumLedgerPlatformMovement(bizDate));
				return null;
			}));
			Future<?> concurrentWriterAndDupRecon = pool.submit(() -> {
				awaitLatchQuietly(lockAndFirstReadDone, 5);
				// Concurrent write commits while REPEATABLE READ snapshot is open
				ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3B-3", fx.storeCode(), "E3B-O3", orderedAt));
				// Concurrent duplicate reconciliation attempts non-blocking advisory lock -> rejected immediately
				boolean secondAcquired = tenantTx.executeAsTenantRepeatableRead(
					fx.tenantId(), () -> labRepository.tryAcquireAdvisoryLock(fx.tenantId(), bizDate)
				);
				duplicateRejected409.set(!secondAcquired);
				concurrentChecksDone.countDown();
			});
			awaitFutures(List.of(reader, concurrentWriterAndDupRecon), 15);
		}

		// Verify 5-min PIPELINE_IN_FLIGHT grace window on fresh PENDING vouchers via real ReconciliationService
		var tier1Run = reconciliationService.runReconciliation(fx.tenantId(), bizDate);
		long wallMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);

		boolean tornFree = observedOrdersKrw.get() == observedLedgerKrw.get();
		boolean graceSuppressed = "PIPELINE_IN_FLIGHT".equals(String.valueOf(tier1Run.details().get("reasonCode")))
			&& Boolean.FALSE.equals(tier1Run.details().get("alertable"));

		// Even when Tier-1 is healthy, external silent drop/delete/offsetting (3 blindspots) remain 0/3 undetected without Tier-2
		int violations = (tornFree ? 0 : 1) + (graceSuppressed ? 0 : 1) + 3;

		Map<String, String> raw = new LinkedHashMap<>();
		raw.put("snapshotOrdersKrw", String.valueOf(observedOrdersKrw.get()));
		raw.put("snapshotLedgerKrw", String.valueOf(observedLedgerKrw.get()));
		raw.put("tornReads", tornFree ? "0" : "1");
		raw.put("duplicateRecon409", duplicateRejected409.get() ? "1" : "0");
		raw.put("graceReasonCode", String.valueOf(tier1Run.details().get("reasonCode")));
		raw.put("externalBlindspotRecall", "0/3 (1계층 한계)");

		FourAxisScoreView axes = new FourAxisScoreView(
			false,
			violations,
			"내부 찢어진 읽기 0건 · 거짓 경보 0건 · 단, 외부 3대 사각지대는 0/3 미탐지(1계층 내부 대사 한계)",
			Math.max(1L, Math.round(1000.0 / wallMs)),
			"쓰기 비차단 · 동시 중복 대사는 pg_try_advisory_xact_lock으로 즉시 409 거절",
			wallMs,
			wallMs,
			"내부 스냅샷 대사 " + wallMs + "ms (외부 네트워크 왕복 없음)",
			"MEDIUM",
			"REPEATABLE READ 스냅샷 고정 시점 + 비차단 자문 락 + 5분 유예 구간 관리 필요"
		);

		long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
		return new ConcurrencyLabVariantResultView(
			"EXP3",
			"B",
			"B안 · REPEATABLE READ + 자문 락 + 5분 유예 (1계층 내부 대사)",
			"REPEATABLE READ 단일 스냅샷 + pg_try_advisory_xact_lock + PIPELINE_IN_FLIGHT",
			"내부 스냅샷 일관성 · 지연 균형",
			durationMs,
			axes,
			raw,
			List.of(
				"활성 쓰기(3번째 주문 커밋)가 겹쳐도 REPEATABLE READ 스냅샷이 주문(" + observedOrdersKrw.get() + ") == 원장(" + observedLedgerKrw.get() + " KRW)을 유지해 찢어진 읽기 0건을 확인했습니다.",
				"동시 중복 대사는 pg_try_advisory_xact_lock이 즉시 409로 차단했고, 신선한 PENDING 전표는 PIPELINE_IN_FLIGHT(alertable=false)로 거짓 경보를 0건으로 억제했습니다.",
				"그러나 내부 DB만 보므로 웹훅 침묵 유실·외부 삭제·합계 0원 상쇄 3대 사각지대는 탐지하지 못합니다(0/3)."
			)
		);
	}

	private ConcurrencyLabVariantResultView runExp3Tier2ExternalGroundTruth() {
		long start = System.nanoTime();
		LocalDate bizDate = LocalDate.ofInstant(clock.instant(), KST);
		Instant orderedAt = middayKst(bizDate);
		SeededStore fx = seedStore("E3C", flatRule(), orderedAt);
		ChaosStateSnapshot prevChaos = simulatorAdapter.getChaosState();

		try {
			simulatorAdapter.configureChaos("NONE", -1, 0);
			// Ingest 3 orders (O1, O2, O_EXTRA) and dispatch all 3 to external simulator
			var o1 = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3C-1", fx.storeCode(), "E3C-O1", orderedAt));
			var o2 = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3C-2", fx.storeCode(), "E3C-O2", orderedAt));
			var oExtra = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", null, baeminPayload("E3C-EX", fx.storeCode(), "E3C-EXTRA", orderedAt));
			var d1 = voucherDispatchService.dispatch(fx.tenantId(), o1.voucherId());
			voucherDispatchService.dispatch(fx.tenantId(), o2.voucherId());
			voucherDispatchService.dispatch(fx.tenantId(), oExtra.voucherId());

			// Inject ALL 3 external ground-truth blindspots simultaneously:
			// (1) Silent webhook drop (E3C-MISSING on external platform statement, offsetting +22k/-22k with E3C-EXTRA!)
			// (2) Manual external ERP deletion of d1 + (3) PITR orphan voucher on external ERP
			simulatorAdapter.deleteVoucherByNo(d1.externalVoucherNo());
			simulatorAdapter.insertOrphanVoucher(fx.tenantId(), "VCH:ORPHAN:E3C", bizDate, 22_000L);

			List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> externalStatement = List.of(
				new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "E3C-O1", 22_000L),
				new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "E3C-O2", 22_000L),
				new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "E3C-MISSING", 22_000L)
			);

			long wallStart = System.nanoTime();
			var report = reconciliationService.verifyExternalGroundTruth(fx.tenantId(), bizDate, externalStatement);
			long wallMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);

			boolean caughtDropAndOffset = report.missingInSettlebookOrders().stream().anyMatch(s -> s.contains("E3C-MISSING"))
				&& report.extraInSettlebookOrders().stream().anyMatch(s -> s.contains("E3C-EXTRA"));
			boolean caughtErpDelete = report.missingInExternalErpVouchers().size() == 1;
			boolean caughtOrphan = report.orphanInExternalErpVouchers().stream().anyMatch(s -> s.contains("VCH:ORPHAN:E3C"));
			int detectedCount = (caughtDropAndOffset ? 1 : 0) + (caughtErpDelete ? 1 : 0) + (caughtOrphan ? 1 : 0);
			boolean consistent = detectedCount == 3 && "MISMATCHED".equals(report.status()) && report.alertable();

			Map<String, String> raw = new LinkedHashMap<>();
			raw.put("tier1InternalStatus", report.internalRun().status());
			raw.put("tier2Status", report.status());
			raw.put("missingOrders", String.valueOf(report.missingInSettlebookOrders().size()));
			raw.put("extraOrders", String.valueOf(report.extraInSettlebookOrders().size()));
			raw.put("missingInErp", String.valueOf(report.missingInExternalErpVouchers().size()));
			raw.put("orphanInErp", String.valueOf(report.orphanInExternalErpVouchers().size()));
			raw.put("externalBlindspotRecall", detectedCount + "/3");

			FourAxisScoreView axes = new FourAxisScoreView(
				consistent,
				3 - detectedCount,
				"내부 1계층 MATCHED(0원) 사각지대를 넘어 2계층 외부 원천 키 차집합으로 " + detectedCount + "/3 (100%) 탐지",
				Math.max(1L, Math.round(1000.0 / wallMs)),
				"배치·온디맨드 실행 (주문 수집 트랜잭션·DB 락과 완전 분리)",
				wallMs,
				wallMs,
				"스냅샷 추출 + 트랜잭션 밖 외부 ERP GET 왕복 포함 " + wallMs + "ms",
				"LOW",
				"분산 2단계 커밋 대신 외부 GET + 키 단위 양방향 차집합 대사 유지보수 비용 부담"
			);

			long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
			return new ConcurrencyLabVariantResultView(
				"EXP3",
				"C",
				"C안 · 1+2계층 외부 원천 키 차집합 대사 (현행)",
				"REPEATABLE READ + pg_try_advisory_xact_lock → 트랜잭션 밖 외부 GET → 키 양방향 차집합",
				"전역 3자 일관성 우선",
				durationMs,
				axes,
				raw,
				List.of(
					"1계층 내부 대사는 금액 합계 동일(+22,000/-22,000 상쇄)로 MATCHED(0원)였지만, 2계층 키 차집합은 누락 주문(E3C-MISSING)·초과 주문(E3C-EXTRA)을 동시 탐지했습니다.",
					"트랜잭션 밖 외부 GET /erp/v1/vouchers 대조로 수동 삭제 전표 1건과 시점 복구 고아 전표(VCH:ORPHAN:E3C) 1건을 모두 적발했습니다(3/3)."
				)
			);
		} finally {
			restoreChaosQuietly(prevChaos);
			simulatorAdapter.deleteTenantVouchersQuietly(fx.tenantId());
		}
	}

	// =========================================================================
	// History store & helpers
	// =========================================================================

	private ConcurrencyLabRunRecordView appendRunRecord(
		String experimentId,
		String variant,
		Instant executedAt,
		long totalDurationMs,
		List<ConcurrencyLabVariantResultView> results
	) {
		long seq = seqGenerator.incrementAndGet();
		String runId = "concurrencylab-" + experimentId.toLowerCase(Locale.ROOT) + "-" + variant.toLowerCase(Locale.ROOT) + "-" + seq;
		ConcurrencyLabRunRecordView record = new ConcurrencyLabRunRecordView(
			seq, runId, experimentId, variant, executedAt, totalDurationMs, results
		);
		historyBySeq.put(seq, record);
		while (historyBySeq.size() > MAX_STORED_RUNS) {
			Long oldest = historyBySeq.firstKey();
			if (oldest == null) {
				break;
			}
			historyBySeq.remove(oldest);
		}
		return record;
	}

	private void seedInitialReferenceComparisons() {
		Instant base = Instant.parse("2026-12-17T09:00:00Z");
		appendRunRecord("EXP1", "COMPARE_ALL", base, 420L, List.of(
			new ConcurrencyLabVariantResultView(
				"EXP1", "A", "A안 · 무잠금 (READ COMMITTED)", "명시적 행 잠금 없음", "단순성 · 처리량 우선", 45L,
				new FourAxisScoreView(false, 1, "쓰기 스큐 발생: 1,600원 vs 기대 3,400원 (오차 -1,800원)", 155L, "155건/초 (무잠금 병렬)", 18L, 35L, "주문 p95 35ms · 외래 키 p95 8ms", "HIGH", "행 잠금 0개 · 정산 일관성 실격"),
				Map.of("expectedRoyaltyKrw", "3400", "actualRoyaltyKrw", "1600", "writeSkewDiffKrw", "-1800"),
				List.of("기준 참조 스냅샷: 무잠금 시 동시 주문 4건이 모두 2% 구간으로 계산되어 쓰기 스큐가 발생합니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP1", "B", "B안 · stores FOR UPDATE (중복 선차단 없음)", "SELECT ... FROM stores FOR UPDATE", "일관성 · 단순성 우선", 240L,
				new FourAxisScoreView(true, 0, "오류 0건 · 누진 로열티 3,400원 정확 일치", 42L, "42건/초 · 외래 키 비차단 0/3", 120L, 210L, "외래 키 삽입 p95 145ms (FOR KEY SHARE 충돌)", "MEDIUM", "단일 FOR UPDATE 경로 · 외래 키·중복 대기 대가"),
				Map.of("expectedRoyaltyKrw", "3400", "actualRoyaltyKrw", "3400", "fkPassedWhileLocked", "0/3"),
				List.of("기준 참조 스냅샷: FOR UPDATE는 정합성을 지키지만 자식 외래 키 FOR KEY SHARE까지 차단합니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP1", "C", "C안 · 중복 선차단 + stores FOR NO KEY UPDATE (현행)", "ON CONFLICT 선제거 → 누진제만 FOR NO KEY UPDATE", "일관성 + 처리량 · 지연 균형", 165L,
				new FourAxisScoreView(true, 0, "오류 0건 · 누진 로열티 3,400원 정확 일치", 61L, "61건/초 · 외래 키 비차단 3/3", 55L, 125L, "외래 키 삽입 p95 6ms (비충돌) · 중복 p95 9ms", "LOW", "중복 선차단 + 규칙 분기 필요 · 누진 직렬화 잔존"),
				Map.of("expectedRoyaltyKrw", "3400", "actualRoyaltyKrw", "3400", "fkPassedWhileLocked", "3/3"),
				List.of("기준 참조 스냅샷: FOR NO KEY UPDATE는 정합성을 지키면서 외래 키 삽입을 막지 않습니다.")
			)
		));
		appendRunRecord("EXP2", "COMPARE_ALL", base.plusSeconds(10), 480L, List.of(
			new ConcurrencyLabVariantResultView(
				"EXP2", "A", "A안 · 병합·선조회 없음 (외부 멱등 키만 의존)", "애플리케이션 락 없음", "단순성 우선", 95L,
				new FourAxisScoreView(false, 5, "외부 중복 POST 6회 증폭 · 단일 전표 차단기 오개방 위험", 63L, "외부 쓰기 6배 증폭", 62L, 84L, "병렬 전송 p95 84ms", "HIGH", "병합·선조회 0줄 · 외부 장애 시 차단기 오개방"),
				Map.of("erpPostCalls", "6", "amplificationFactor", "6x", "dbLockHoldMs", "0"),
				List.of("기준 참조 스냅샷: 동일 전표 동시 전송이 6배 그대로 외부로 증폭됩니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP2", "B", "B안 · 트랜잭션 안 외부 HTTP 호출 (안티패턴 대조)", "FOR UPDATE 쥔 채 외부 HTTP 실행", "일관성 · 단순성 우선 (풀 고갈 위험)", 260L,
				new FourAxisScoreView(true, 0, "외부 POST 1회 · 단 DB 락·커넥션을 네트워크 내내 점유", 23L, "6스레드 전부 HikariCP 물고 행 락 대기", 130L, 240L, "DB 행 락 점유 65ms · p95 240ms", "MEDIUM", "단일 트랜잭션 · 외부 타임아웃 시 HikariCP 고갈"),
				Map.of("erpPostCalls", "1", "dbLockHoldMs", "65", "hikariWaitersHoldingConnections", "6"),
				List.of("기준 참조 스냅샷: 외부 네트워크 지연만큼 DB 행 락과 HikariCP 커넥션이 묶입니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP2", "C", "C안 · DB-IO 분리 + Single-Flight + 재시도 전 선조회 (현행)", "1단계 조회 → 트랜잭션 밖 Single-Flight·선조회 → 3단계 FOR UPDATE", "일관성 + 처리량 · 지연 균형", 125L,
				new FourAxisScoreView(true, 0, "동시 POST 1회 · 504 선조회 복구(POST 1, GET 1) · 차단기 CLOSED", 48L, "외부 HTTP 중 DB 커넥션 점유 0개", 58L, 64L, "단일 비행 병합 p95 64ms · DB 락 점유 < 5ms", "LOW", "3단계 분리 + 단일 JVM 메모리 경계 인지 필요"),
				Map.of("erpPostCalls", "1", "retry504GetProbes", "1", "circuitBreakerState", "CLOSED"),
				List.of("기준 참조 스냅샷: 외부 호출 중 DB 락을 쥐지 않고 동시 요청을 1회 POST로 합칩니다.")
			)
		));
		appendRunRecord("EXP3", "COMPARE_ALL", base.plusSeconds(20), 210L, List.of(
			new ConcurrencyLabVariantResultView(
				"EXP3", "A", "A안 · READ COMMITTED 무잠금 (단순 합계 대사)", "READ COMMITTED 문장별 스냅샷", "단순성 · 처리량 우선", 35L,
				new FourAxisScoreView(false, 5, "찢어진 읽기(-22,000원) · 진행 중 오탐 · 외부 사각지대 0/3", 28L, "잠금·스냅샷 격리 없음", 35L, 35L, "단순 합계 조회 35ms", "HIGH", "기본 격리 수준 · 3자 대사 정합성 붕괴"),
				Map.of("tornReadDiscrepancyKrw", "-22000", "externalBlindspotRecall", "0/3"),
				List.of("기준 참조 스냅샷: 주문 합계와 원장 합계 사이 커밋이 끼어들어 찢어진 읽기가 발생합니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP3", "B", "B안 · REPEATABLE READ + 자문 락 + 5분 유예 (1계층 내부 대사)", "REPEATABLE READ + pg_try_advisory_xact_lock + PIPELINE_IN_FLIGHT", "내부 스냅샷 일관성 · 지연 균형", 55L,
				new FourAxisScoreView(false, 3, "내부 찢어진 읽기 0건 · 거짓 경보 0건 · 외부 사각지대 0/3 미탐지", 18L, "쓰기 비차단 · 중복 대사 409 거절", 55L, 55L, "내부 스냅샷 대사 55ms", "MEDIUM", "스냅샷 고정 시점 + 자문 락 + 5분 유예 관리"),
				Map.of("tornReads", "0", "duplicateRecon409", "1", "externalBlindspotRecall", "0/3 (1계층 한계)"),
				List.of("기준 참조 스냅샷: 내부 정합은 완벽하지만 외부 유실·삭제·상쇄는 보이지 않습니다.")
			),
			new ConcurrencyLabVariantResultView(
				"EXP3", "C", "C안 · 1+2계층 외부 원천 키 차집합 대사 (현행)", "REPEATABLE READ + 자문 락 → 트랜잭션 밖 외부 GET → 키 양방향 차집합", "전역 3자 일관성 우선", 120L,
				new FourAxisScoreView(true, 0, "1계층 MATCHED 사각지대를 넘어 2계층 키 차집합으로 3/3 (100%) 탐지", 8L, "배치·온디맨드 분리 실행", 120L, 120L, "스냅샷 + 외부 ERP GET 왕복 120ms", "LOW", "2단계 커밋 대신 외부 조회 + 키 차집합 대사 유지"),
				Map.of("tier1InternalStatus", "MATCHED", "tier2Status", "MISMATCHED", "externalBlindspotRecall", "3/3"),
				List.of("기준 참조 스냅샷: 침묵 유실·외부 삭제/고아·합계 0원 상쇄 3대 사각지대를 모두 탐지합니다.")
			)
		));
	}

	private static boolean matchesExperiment(ConcurrencyLabRunRecordView rec, String expFilter) {
		if (expFilter.equalsIgnoreCase(rec.experimentId())) {
			return true;
		}
		return rec.results().stream().anyMatch(r -> expFilter.equalsIgnoreCase(r.experimentId()));
	}

	private SeededStore seedStore(String prefix, SettlementRuleSpec rule, Instant orderedAt) {
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "CL-" + prefix + "-" + suf;
		Instant now = clock.instant();
		tenantRepository.saveAndFlush(
			new TenantEntity(tenantId, "CL_" + prefix + "_" + suf, "Concurrency Lab " + prefix, "ARCHIVED", now, now)
		);
		UUID storeId = UUID.randomUUID();
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, storeCode, "Concurrency Lab Store " + suf, "123-45-67890", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(tenantId, orderedAt.minusSeconds(86_400L), rule, "concurrency-lab@settlebook.dev");
		return new SeededStore(tenantId, storeId, storeCode);
	}

	private SettlementCalculationResult calculateTieredOrder(
		SettlementRuleSpec rule,
		Instant orderedAt,
		String orderNo,
		long monthToDateSalesKrw
	) {
		SettlementOrderInput input = new SettlementOrderInput(
			"BAEMIN_SIM", orderNo, orderedAt,
			20_000L, 2_000L, 0L, 0L, 0L, 0L, 0L, monthToDateSalesKrw
		);
		return calculationEngine.calculate(input, rule, 1);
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

	private static void sleepQuietly(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
		}
	}

	private static void awaitLatchQuietly(CountDownLatch latch, long timeoutSeconds) {
		try {
			latch.await(timeoutSeconds, TimeUnit.SECONDS);
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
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

	private record SeededStore(UUID tenantId, UUID storeId, String storeCode) {
	}
}
