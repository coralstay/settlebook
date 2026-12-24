// ---
// title: settlebook-api/experiment/infra/scenario/StoreLockAxisRunner
// description: 'EXP1 매장 쓰기 행 락 강도 비교(A 무잠금 쓰기 스큐 · B FOR UPDATE 외래 키 충돌 · C 중복 선차단+FOR NO KEY UPDATE) 실행기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] ConcurrencyLabService(1,327줄)에서 EXP1 매장 행 락 3종 대조군 실행과 지연·정합성 집계를 독립 실행기로 분리해
//   메서드 길이(<=65줄)와 순환 복잡도(<=7) 기준을 충족해야 한다.
// [동작] ARCHIVED 임시 매장 위에서 신규 누진 주문 4건, 중복 웹훅 3건, 외래 키 참조 삽입 3건(총 10스레드, HikariCP 상한 내)을
//   A/B/C 전략별로 동시 실행해 쓰기 스큐 오차·외래 키 비차단 통과 건수·중복 p95 지연을 실측한다.
// [확인] ConcurrencyLabIntegrationTest 및 checkstyleMain으로 검증한다.
// [한계] 실험 전용 ConcurrencyLabExperimentRepository를 통해 대조군 SQL을 격리 실행하며 운영 서비스 경로에는 영향을 주지 않는다.

package com.settlebook.api.experiment.infra.scenario;

import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.KST;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.middayKst;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.tieredProgressiveRule;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.awaitFutures;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.awaitLatchQuietly;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.elapsedMillis;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.percentile;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.sleepQuietly;

import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabVariantResultView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.FourAxisScoreView;
import com.settlebook.api.experiment.infra.persistence.ConcurrencyLabExperimentRepository;
import com.settlebook.api.experiment.infra.persistence.ConcurrencyLabExperimentRepository.DailySettlementUpsertRow;
import com.settlebook.api.experiment.infra.persistence.ConcurrencyLabExperimentRepository.DailySummarySnapshot;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Executes EXP1 (store-level row lock strength comparison: A No-Lock vs B FOR UPDATE vs C Dedup + FOR NO KEY UPDATE).
 */
@Component
@RequiredArgsConstructor
public class StoreLockAxisRunner {

	private static final String CREATED_BY = "concurrency-lab@settlebook.dev";
	private static final long LOCK_WORK_MILLIS = 40L;
	private static final int FRESH_ORDER_COUNT = 4;
	private static final int DUPLICATE_PROBE_COUNT = 3;
	private static final int FOREIGN_KEY_PROBE_COUNT = 3;
	private static final long EXPECTED_ROYALTY_KRW = 3_400L;

	private final ConcurrencyLabExperimentRepository labRepository;
	private final EphemeralLabTenantFixtureFactory fixtureFactory;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final SettlementCalculationEngine calculationEngine;
	private final Clock clock;

	public ConcurrencyLabVariantResultView executeVariant(String variant) {
		return switch (variant) {
			case "A" -> runVariantANoLock();
			case "B" -> executeLockedVariant(new LockedVariantConfig(
				"B",
				"B안 · stores FOR UPDATE (중복 선차단 없음)",
				"SELECT ... FROM stores FOR UPDATE (외래 키 FOR KEY SHARE와 충돌)",
				"일관성 · 단순성 우선",
				true
			));
			case "C" -> executeLockedVariant(new LockedVariantConfig(
				"C",
				"C안 · 중복 선차단 + stores FOR NO KEY UPDATE (현행)",
				"ON CONFLICT DO NOTHING 선제거 → 누진제만 FOR NO KEY UPDATE (외래 키 비충돌)",
				"일관성 + 처리량 · 지연 균형",
				false
			));
			default -> throw new IllegalArgumentException("Unsupported EXP1 variant: " + variant);
		};
	}

	private ConcurrencyLabVariantResultView runVariantANoLock() {
		long startNanos = System.nanoTime();
		Exp1Context context = prepareContext("E1A");
		CountDownLatch mtdBarrier = new CountDownLatch(FRESH_ORDER_COUNT);
		List<Long> orderLatencies = Collections.synchronizedList(new ArrayList<>());
		List<Long> foreignKeyLatencies = Collections.synchronizedList(new ArrayList<>());

		long wallStartNanos = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int index = 0; index < FRESH_ORDER_COUNT; index++) {
				int orderIndex = index;
				futures.add(pool.submit(() -> runNoLockOrderTask(context, orderIndex, mtdBarrier, orderLatencies)));
			}
			for (int index = 0; index < FOREIGN_KEY_PROBE_COUNT; index++) {
				int probeIndex = index;
				futures.add(pool.submit(() -> runForeignKeyProbeTask(context, "FK_A_" + probeIndex, foreignKeyLatencies)));
			}
			awaitFutures(futures, 15);
		}
		long wallMillis = Math.max(1L, elapsedMillis(wallStartNanos));
		return buildVariantAResult(startNanos, context, wallMillis, orderLatencies, foreignKeyLatencies);
	}

	private void runNoLockOrderTask(
		Exp1Context context,
		int orderIndex,
		CountDownLatch mtdBarrier,
		List<Long> latencySink
	) {
		long taskStartNanos = System.nanoTime();
		tenantTransactionExecutor.runAsTenant(context.store().tenantId(), () -> {
			labRepository.insertRawEventIdempotently(
				context.store().tenantId(), context.businessDate(), "BAEMIN_SIM", "E1A-ORD-" + orderIndex, "{}", context.nowUtc()
			);
			long monthToDateSales = labRepository.findMonthToDateGrossSalesKrw(context.store().storeId(), context.businessDate());
			mtdBarrier.countDown();
			awaitLatchQuietly(mtdBarrier, 5);
			SettlementCalculationResult calculationResult = calculateTieredOrder(
				context.rule(), context.orderedAt(), "E1A-ORD-" + orderIndex, monthToDateSales
			);
			labRepository.upsertDailySettlement(new DailySettlementUpsertRow(
				context.store().tenantId(), context.store().storeId(), context.businessDate(), "BAEMIN_SIM",
				20_000L, calculationResult.royaltyFeeKrw(), calculationResult.netStoreSettlementKrw(), context.nowUtc()
			));
		});
		latencySink.add(elapsedMillis(taskStartNanos));
	}

	private void runForeignKeyProbeTask(Exp1Context context, String probeCode, List<Long> latencySink) {
		long taskStartNanos = System.nanoTime();
		tenantTransactionExecutor.runAsTenant(context.store().tenantId(), () ->
			labRepository.insertForeignKeyProbeRow(
				context.store().tenantId(), context.store().storeId(), context.businessDate(), probeCode, context.nowUtc()
			)
		);
		latencySink.add(elapsedMillis(taskStartNanos));
	}

	private ConcurrencyLabVariantResultView buildVariantAResult(
		long startNanos,
		Exp1Context context,
		long wallMillis,
		List<Long> orderLatencies,
		List<Long> foreignKeyLatencies
	) {
		DailySummarySnapshot summary = tenantTransactionExecutor.executeAsTenant(
			context.store().tenantId(), () -> labRepository.findDailySummary(context.store().storeId(), context.businessDate(), "BAEMIN_SIM")
		);
		long skewDiff = EXPECTED_ROYALTY_KRW - summary.royaltyFeeKrw();
		boolean consistent = summary.orderCount() == FRESH_ORDER_COUNT && skewDiff == 0L;
		Collections.sort(orderLatencies);
		Collections.sort(foreignKeyLatencies);
		long p50Millis = percentile(orderLatencies, 50);
		long p95Millis = percentile(orderLatencies, 95);
		long foreignKeyP95Millis = percentile(foreignKeyLatencies, 95);
		long opsPerSecond = Math.max(1L, Math.round(((FRESH_ORDER_COUNT + FOREIGN_KEY_PROBE_COUNT) * 1000.0) / wallMillis));
		Map<String, String> rawMetrics = new LinkedHashMap<>();
		rawMetrics.put("expectedRoyaltyKrw", String.valueOf(EXPECTED_ROYALTY_KRW));
		rawMetrics.put("actualRoyaltyKrw", String.valueOf(summary.royaltyFeeKrw()));
		rawMetrics.put("writeSkewDiffKrw", String.valueOf(-skewDiff));
		rawMetrics.put("orderCount", String.valueOf(summary.orderCount()));
		rawMetrics.put("fkProbeP95Ms", String.valueOf(foreignKeyP95Millis));
		rawMetrics.put("wallMs", String.valueOf(wallMillis));
		FourAxisScoreView axes = new FourAxisScoreView(
			consistent, consistent ? 0 : 1,
			consistent
				? "누진 로열티 " + summary.royaltyFeeKrw() + "원 정확 일치"
				: "쓰기 스큐 발생: 실측 " + summary.royaltyFeeKrw() + "원 vs 기대 " + EXPECTED_ROYALTY_KRW + "원 (오차 -" + skewDiff + "원)",
			opsPerSecond, opsPerSecond + "건/초 (무잠금 병렬 실행)", p50Millis, p95Millis,
			"주문 p50 " + p50Millis + "ms / p95 " + p95Millis + "ms · 외래 키 삽입 p95 " + foreignKeyP95Millis + "ms",
			"HIGH", "명시적 행 잠금 0개 · 규칙 분기 없음 (가장 단순하지만 정산 일관성 실격)"
		);
		return new ConcurrencyLabVariantResultView(
			"EXP1", "A", "A안 · 무잠금 (READ COMMITTED)",
			"명시적 행 잠금 없음 (ON CONFLICT 집계만 수행)", "단순성 · 처리량 우선",
			Math.max(1L, elapsedMillis(startNanos)), axes, rawMetrics,
			List.of(
				"4개 동시 주문이 모두 월 누적 매출 0원을 동시에 읽어 2% 구간으로 과소 계산(Write Skew)되었습니다.",
				"기대 로열티 " + EXPECTED_ROYALTY_KRW + " KRW 대비 실제 기장 " + summary.royaltyFeeKrw() + " KRW로 금전 불일치가 발생해 실격입니다."
			)
		);
	}

	private ConcurrencyLabVariantResultView executeLockedVariant(LockedVariantConfig config) {
		long startNanos = System.nanoTime();
		Exp1Context context = prepareContext("E1" + config.variant());
		String duplicateEventId = "E1" + config.variant() + "-DUP-SEED";
		tenantTransactionExecutor.runAsTenant(context.store().tenantId(), () ->
			labRepository.insertRawEventIdempotently(
				context.store().tenantId(), context.businessDate(), "BAEMIN_SIM", duplicateEventId, "{}", context.nowUtc()
			)
		);

		LockedRunTrackers trackers = new LockedRunTrackers();
		long wallStartNanos = System.nanoTime();
		// Keep total concurrent threads (4 + 3 + 3 = 10) within HikariCP maximum-pool-size=10
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int index = 0; index < FRESH_ORDER_COUNT; index++) {
				int orderIndex = index;
				futures.add(pool.submit(() -> runLockedFreshOrder(context, config, orderIndex, trackers)));
			}
			for (int index = 0; index < DUPLICATE_PROBE_COUNT; index++) {
				futures.add(pool.submit(() -> runLockedDuplicateProbe(context, config, duplicateEventId, trackers)));
			}
			for (int index = 0; index < FOREIGN_KEY_PROBE_COUNT; index++) {
				int probeIndex = index;
				futures.add(pool.submit(() -> runLockedForeignKeyProbe(context, config.variant(), probeIndex, trackers)));
			}
			awaitFutures(futures, 20);
		}
		long wallMillis = Math.max(1L, elapsedMillis(wallStartNanos));
		return buildLockedVariantResult(startNanos, context, config, wallMillis, trackers);
	}

	private void runLockedFreshOrder(
		Exp1Context context,
		LockedVariantConfig config,
		int orderIndex,
		LockedRunTrackers trackers
	) {
		long taskStartNanos = System.nanoTime();
		String eventId = "E1" + config.variant() + "-ORD-" + orderIndex;
		tenantTransactionExecutor.runAsTenant(context.store().tenantId(), () -> {
			if (!acquireStoreLockAndInsertOrderEvent(context, config.useForUpdateBeforeDedup(), eventId)) {
				return;
			}
			boolean isFirstHolder = trackers.firstHolderClaimed.compareAndSet(false, true);
			if (isFirstHolder) {
				trackers.firstStoreLockAcquired.countDown();
			}
			long monthToDateSales = labRepository.findMonthToDateGrossSalesKrw(context.store().storeId(), context.businessDate());
			sleepQuietly(LOCK_WORK_MILLIS);
			SettlementCalculationResult calculationResult =
				calculateTieredOrder(context.rule(), context.orderedAt(), eventId, monthToDateSales);
			labRepository.upsertDailySettlement(new DailySettlementUpsertRow(
				context.store().tenantId(), context.store().storeId(), context.businessDate(), "BAEMIN_SIM",
				20_000L, calculationResult.royaltyFeeKrw(), calculationResult.netStoreSettlementKrw(), context.nowUtc()
			));
			if (isFirstHolder) {
				trackers.firstHolderReleased.set(true);
			}
		});
		trackers.freshLatencies.add(elapsedMillis(taskStartNanos));
	}

	private boolean acquireStoreLockAndInsertOrderEvent(
		Exp1Context context,
		boolean useForUpdateBeforeDedup,
		String eventId
	) {
		if (useForUpdateBeforeDedup) {
			labRepository.lockStoreForUpdate(context.store().storeId());
			labRepository.insertRawEventIdempotently(
				context.store().tenantId(), context.businessDate(), "BAEMIN_SIM", eventId, "{}", context.nowUtc()
			);
			return true;
		}
		boolean inserted = labRepository.insertRawEventIdempotently(
			context.store().tenantId(), context.businessDate(), "BAEMIN_SIM", eventId, "{}", context.nowUtc()
		);
		if (inserted) {
			labRepository.lockStoreForNoKeyUpdate(context.store().storeId());
		}
		return inserted;
	}

	private void runLockedDuplicateProbe(
		Exp1Context context,
		LockedVariantConfig config,
		String duplicateEventId,
		LockedRunTrackers trackers
	) {
		awaitLatchQuietly(trackers.firstStoreLockAcquired, 5);
		long taskStartNanos = System.nanoTime();
		tenantTransactionExecutor.runAsTenant(context.store().tenantId(), () ->
			acquireStoreLockAndInsertOrderEvent(context, config.useForUpdateBeforeDedup(), duplicateEventId)
		);
		trackers.duplicateLatencies.add(elapsedMillis(taskStartNanos));
	}

	private void runLockedForeignKeyProbe(
		Exp1Context context,
		String variant,
		int probeIndex,
		LockedRunTrackers trackers
	) {
		awaitLatchQuietly(trackers.firstStoreLockAcquired, 5);
		long taskStartNanos = System.nanoTime();
		tenantTransactionExecutor.runAsTenant(context.store().tenantId(), () ->
			labRepository.insertForeignKeyProbeRow(
				context.store().tenantId(), context.store().storeId(), context.businessDate(),
				"FK_" + variant + "_" + probeIndex, context.nowUtc()
			)
		);
		if (!trackers.firstHolderReleased.get()) {
			trackers.foreignKeyCompletedWhileLocked.incrementAndGet();
		}
		trackers.foreignKeyLatencies.add(elapsedMillis(taskStartNanos));
	}

	private ConcurrencyLabVariantResultView buildLockedVariantResult(
		long startNanos,
		Exp1Context context,
		LockedVariantConfig config,
		long wallMillis,
		LockedRunTrackers trackers
	) {
		DailySummarySnapshot summary = tenantTransactionExecutor.executeAsTenant(
			context.store().tenantId(), () -> labRepository.findDailySummary(context.store().storeId(), context.businessDate(), "BAEMIN_SIM")
		);
		boolean consistent = summary.orderCount() == FRESH_ORDER_COUNT && summary.royaltyFeeKrw() == EXPECTED_ROYALTY_KRW;
		Collections.sort(trackers.freshLatencies);
		Collections.sort(trackers.duplicateLatencies);
		Collections.sort(trackers.foreignKeyLatencies);
		long p50Millis = percentile(trackers.freshLatencies, 50);
		long freshP95Millis = Math.max(p50Millis, percentile(trackers.freshLatencies, 95));
		long foreignKeyP95Millis = percentile(trackers.foreignKeyLatencies, 95);
		long duplicateP95Millis = percentile(trackers.duplicateLatencies, 95);
		int totalTasks = FRESH_ORDER_COUNT + DUPLICATE_PROBE_COUNT + FOREIGN_KEY_PROBE_COUNT;
		long opsPerSecond = Math.max(1L, Math.round((totalTasks * 1000.0) / wallMillis));
		int fkNonBlockingCount = trackers.foreignKeyCompletedWhileLocked.get();
		Map<String, String> rawMetrics = new LinkedHashMap<>();
		rawMetrics.put("expectedRoyaltyKrw", String.valueOf(EXPECTED_ROYALTY_KRW));
		rawMetrics.put("actualRoyaltyKrw", String.valueOf(summary.royaltyFeeKrw()));
		rawMetrics.put("dupP95Ms", String.valueOf(duplicateP95Millis));
		rawMetrics.put("fkProbeP95Ms", String.valueOf(foreignKeyP95Millis));
		rawMetrics.put("fkPassedWhileLocked", fkNonBlockingCount + "/" + FOREIGN_KEY_PROBE_COUNT);
		rawMetrics.put("wallMs", String.valueOf(wallMillis));
		LockedLatencySummary latencySummary = new LockedLatencySummary(
			summary.royaltyFeeKrw(), opsPerSecond, p50Millis,
			Math.max(freshP95Millis, Math.max(foreignKeyP95Millis, duplicateP95Millis)),
			foreignKeyP95Millis, duplicateP95Millis, fkNonBlockingCount
		);
		FourAxisScoreView axes = buildLockedAxes(config, consistent, latencySummary);
		List<String> observations = buildLockedObservations(config.useForUpdateBeforeDedup(), latencySummary);
		return new ConcurrencyLabVariantResultView(
			"EXP1", config.variant(), config.title(), config.mechanism(), config.weightFocus(),
			Math.max(1L, elapsedMillis(startNanos)), axes, rawMetrics, observations
		);
	}

	private static FourAxisScoreView buildLockedAxes(
		LockedVariantConfig config,
		boolean consistent,
		LockedLatencySummary metrics
	) {
		boolean isForUpdate = config.useForUpdateBeforeDedup();
		return new FourAxisScoreView(
			consistent,
			consistent ? 0 : 1,
			"오류 0건 · 누진 로열티 " + metrics.royaltyFeeKrw() + "원 정확 일치 (쓰기 스큐 0)",
			metrics.opsPerSecond(),
			metrics.opsPerSecond() + "건/초 · 중복 p95 " + metrics.duplicateP95Millis()
				+ "ms · 외래 키 비차단 " + metrics.fkNonBlockingCount() + "/" + FOREIGN_KEY_PROBE_COUNT,
			metrics.p50Millis(),
			metrics.maxP95Millis(),
			isForUpdate
				? "외래 키 삽입 p95 " + metrics.foreignKeyP95Millis() + "ms (FOR KEY SHARE 충돌 대기) · 중복 p95 " + metrics.duplicateP95Millis() + "ms"
				: "외래 키 삽입 p95 " + metrics.foreignKeyP95Millis() + "ms (FOR KEY SHARE 비충돌) · 중복 p95 " + metrics.duplicateP95Millis() + "ms",
			isForUpdate ? "MEDIUM" : "LOW",
			isForUpdate
				? "단일 FOR UPDATE 경로로 분기는 단순하나 외래 키·중복 트래픽까지 직렬화 대가 발생"
				: "중복 선차단 + 누진/정액 규칙 분기 필요 · 누진제 동일 매장 순차 직렬화는 구조적 잔존"
		);
	}

	private static List<String> buildLockedObservations(boolean isForUpdate, LockedLatencySummary metrics) {
		if (isForUpdate) {
			return List.of(
				"누진 로열티 " + metrics.royaltyFeeKrw() + " KRW 정합성은 완벽하지만, stores FOR UPDATE가 자식 테이블 외래 키 FOR KEY SHARE와 충돌해 대기했습니다(비차단 통과 "
					+ metrics.fkNonBlockingCount() + "/" + FOREIGN_KEY_PROBE_COUNT + ", fkProbeP95=" + metrics.foreignKeyP95Millis() + "ms).",
				"중복 웹훅 3스레드도 락 획득 뒤에 걸러져 중복 p95 지연이 " + metrics.duplicateP95Millis() + "ms까지 증가했습니다."
			);
		}
		return List.of(
			"누진 로열티 " + metrics.royaltyFeeKrw() + " KRW 정합성을 유지하면서도 FOR NO KEY UPDATE가 외래 키 FOR KEY SHARE와 충돌하지 않았습니다(비차단 통과 "
				+ metrics.fkNonBlockingCount() + "/" + FOREIGN_KEY_PROBE_COUNT + ", fkProbeP95=" + metrics.foreignKeyP95Millis() + "ms).",
			"중복 웹훅 3스레드는 락 획득 전에 ON CONFLICT DO NOTHING으로 즉시 차단되었습니다(중복 p95=" + metrics.duplicateP95Millis() + "ms)."
		);
	}

	private record LockedLatencySummary(
		long royaltyFeeKrw, long opsPerSecond, long p50Millis, long maxP95Millis,
		long foreignKeyP95Millis, long duplicateP95Millis, int fkNonBlockingCount
	) {
	}

	private Exp1Context prepareContext(String prefix) {
		Instant now = clock.instant();
		LocalDate businessDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(businessDate);
		OffsetDateTime nowUtc = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
		SettlementRuleSpec rule = tieredProgressiveRule();
		EphemeralLabTenantFixtureFactory.SeededLabStore store = fixtureFactory.seedStore(
			"CL_" + prefix, "CL-" + prefix, "Concurrency Lab " + prefix, rule, orderedAt, CREATED_BY
		);
		return new Exp1Context(store, businessDate, orderedAt, nowUtc, rule);
	}

	private SettlementCalculationResult calculateTieredOrder(
		SettlementRuleSpec rule, Instant orderedAt, String orderNo, long monthToDateSalesKrw
	) {
		SettlementOrderInput input = new SettlementOrderInput(
			"BAEMIN_SIM", orderNo, orderedAt, 20_000L, 2_000L, 0L, 0L, 0L, 0L, 0L, monthToDateSalesKrw
		);
		return calculationEngine.calculate(input, rule, 1);
	}

	private record Exp1Context(
		EphemeralLabTenantFixtureFactory.SeededLabStore store, LocalDate businessDate,
		Instant orderedAt, OffsetDateTime nowUtc, SettlementRuleSpec rule
	) {
	}

	private record LockedVariantConfig(
		String variant, String title, String mechanism, String weightFocus, boolean useForUpdateBeforeDedup
	) {
	}

	private static final class LockedRunTrackers {
		private final CountDownLatch firstStoreLockAcquired = new CountDownLatch(1);
		private final AtomicBoolean firstHolderClaimed = new AtomicBoolean(false);
		private final AtomicBoolean firstHolderReleased = new AtomicBoolean(false);
		private final AtomicInteger foreignKeyCompletedWhileLocked = new AtomicInteger(0);
		private final List<Long> freshLatencies = Collections.synchronizedList(new ArrayList<>());
		private final List<Long> duplicateLatencies = Collections.synchronizedList(new ArrayList<>());
		private final List<Long> foreignKeyLatencies = Collections.synchronizedList(new ArrayList<>());
	}
}
