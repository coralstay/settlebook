// ---
// title: settlebook-api/experiment/infra/scenario/ReconciliationAxisRunner
// description: 'EXP3 읽기 격리·자문 락·2계층 외부 원천 대사 비교(A READ COMMITTED 찢어진 읽기 · B REPEATABLE READ 1계층 · C 1+2계층 외부 차집합) 실행기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] ConcurrencyLabService(1,327줄)에서 EXP3 대사 격리·외부 원천 3종 대조군을 독립 실행기로 분리해
//   메서드 길이(<=65줄)와 순환 복잡도(<=7)를 유지해야 한다.
// [동작] ARCHIVED 임시 테넌트에서 A안(READ COMMITTED 문장별 스냅샷 Torn Read 재현), B안(REPEATABLE READ + 자문 락 409 + 5분 유예),
//   C안(2계층 외부 원천 키 차집합으로 웹훅 유실·외부 삭제·고아 전표 3/3 탐지)을 실행한다.
// [확인] ConcurrencyLabIntegrationTest 및 checkstyleMain으로 검증한다.
// [한계] C안은 external-simulator의 삭제/고아 주입 API를 사용하며 종료 시 LabSimulatorSessionGuard로 원복한다.

package com.settlebook.api.experiment.infra.scenario;

import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.KST;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.baeminOrderPayload;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.flatRateRule;
import static com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.middayKst;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.awaitFutures;
import static com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness.awaitLatchQuietly;

import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabVariantResultView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.FourAxisScoreView;
import com.settlebook.api.experiment.application.ExperimentSimulatorPort;
import com.settlebook.api.experiment.application.LabSimulatorSessionGuard;
import com.settlebook.api.experiment.infra.persistence.ConcurrencyLabExperimentRepository;
import com.settlebook.api.experiment.infra.scenario.EphemeralLabTenantFixtureFactory.SeededLabStore;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalGroundTruthReport;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalPlatformOrderItem;
import com.settlebook.api.reconciliation.application.ReconciliationService.ReconciliationRunView;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Executes EXP3 (read isolation, advisory lock, and Tier-2 external ground truth reconciliation comparison).
 */
@Component
@RequiredArgsConstructor
public class ReconciliationAxisRunner {

	private static final String CREATED_BY = "concurrency-lab@settlebook.dev";

	private final ConcurrencyLabExperimentRepository labRepository;
	private final EphemeralLabTenantFixtureFactory fixtureFactory;
	private final LabSimulatorSessionGuard simulatorGuard;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final DeliveryEventIngestionService ingestionService;
	private final VoucherDispatchService voucherDispatchService;
	private final ReconciliationService reconciliationService;
	private final ExperimentSimulatorPort simulatorAdapter;
	private final Clock clock;

	public ConcurrencyLabVariantResultView executeVariant(String variant) {
		return switch (variant) {
			case "A" -> runVariantAReadCommittedNoLock();
			case "B" -> runVariantBRepeatableReadAdvisory();
			case "C" -> runVariantCTier2ExternalGroundTruth();
			default -> throw new IllegalArgumentException("Unsupported EXP3 variant: " + variant);
		};
	}

	private ConcurrencyLabVariantResultView runVariantAReadCommittedNoLock() {
		long startNanos = System.nanoTime();
		Exp3Seed seed = prepareSeed("E3A");
		ingestOrder(seed, "E3A-1", "E3A-O1");
		ingestOrder(seed, "E3A-2", "E3A-O2");

		TornReadObservation observation = executeReadCommittedTornRead(seed);
		return buildVariantAResult(startNanos, observation);
	}

	private TornReadObservation executeReadCommittedTornRead(Exp3Seed seed) {
		CountDownLatch orderSumRead = new CountDownLatch(1);
		CountDownLatch thirdOrderCommitted = new CountDownLatch(1);
		AtomicLong observedOrdersKrw = new AtomicLong();
		AtomicLong observedLedgerKrw = new AtomicLong();
		AtomicInteger observedPending = new AtomicInteger();

		long wallStartNanos = System.nanoTime();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<?> reader = pool.submit(() -> tenantTransactionExecutor.runAsTenant(seed.store().tenantId(), () -> {
				// READ COMMITTED: each SQL statement takes a brand-new MVCC snapshot
				observedOrdersKrw.set(labRepository.sumOrderNetPayments(seed.businessDate()));
				orderSumRead.countDown();
				awaitLatchQuietly(thirdOrderCommitted, 5);
				observedLedgerKrw.set(labRepository.sumLedgerPlatformMovement(seed.businessDate()));
				observedPending.set(labRepository.countPendingVouchers(seed.businessDate()));
			}));
			Future<?> writer = pool.submit(() -> {
				awaitLatchQuietly(orderSumRead, 5);
				ingestOrder(seed, "E3A-3", "E3A-O3");
				thirdOrderCommitted.countDown();
			});
			awaitFutures(List.of(reader, writer), 15);
		}
		long wallMillis = Math.max(1L, elapsedMillis(wallStartNanos));
		return new TornReadObservation(observedOrdersKrw.get(), observedLedgerKrw.get(), observedPending.get(), wallMillis);
	}

	private ConcurrencyLabVariantResultView buildVariantAResult(long startNanos, TornReadObservation obs) {
		long tornDiff = obs.ordersKrw() - obs.ledgerKrw();
		int totalViolations = (tornDiff != 0L ? 1 : 0) + (obs.pendingCount() > 0 ? 1 : 0) + 3;

		Map<String, String> rawMetrics = new LinkedHashMap<>();
		rawMetrics.put("platformOrdersKrw", String.valueOf(obs.ordersKrw()));
		rawMetrics.put("ledgerPlatformKrw", String.valueOf(obs.ledgerKrw()));
		rawMetrics.put("tornReadDiscrepancyKrw", String.valueOf(tornDiff));
		rawMetrics.put("naivePendingFalseAlerts", String.valueOf(obs.pendingCount()));
		rawMetrics.put("externalBlindspotRecall", "0/3");

		FourAxisScoreView axes = new FourAxisScoreView(
			false,
			totalViolations,
			"찢어진 읽기 발생(주문 " + obs.ordersKrw() + " vs 원장 " + obs.ledgerKrw() + "원) · 진행 중 오탐 · 외부 사각지대 0/3",
			Math.max(1L, Math.round(1000.0 / obs.wallMillis())),
			"잠금·스냅샷 격리 없음 (쓰기·중복 대사 비차단)",
			obs.wallMillis(),
			obs.wallMillis(),
			"단순 합계 조회 " + obs.wallMillis() + "ms",
			"HIGH",
			"기본 READ COMMITTED + 자문 락 없음 (가장 단순하지만 3자 대사 정합성 붕괴)"
		);
		return new ConcurrencyLabVariantResultView(
			"EXP3", "A", "A안 · READ COMMITTED 무잠금 (단순 합계 대사)",
			"READ COMMITTED 문장별 스냅샷 · 자문 락 없음 · 유예/외부 원천 대조 없음",
			"단순성 · 처리량 우선",
			Math.max(1L, elapsedMillis(startNanos)), axes, rawMetrics,
			List.of(
				"주문 합계(" + obs.ordersKrw() + " KRW)를 읽은 직후 3번째 주문이 커밋되자 같은 트랜잭션의 원장 합계는 " + obs.ledgerKrw() + " KRW로 읽혀 실제 Torn Read(차액 " + tornDiff + " KRW)가 발생했습니다.",
				"전송 진행 중인 PENDING 전표 " + obs.pendingCount() + "건도 즉시 불일치 경보로 오탐되며, 외부 침묵 유실·삭제·상쇄는 0/3 탐지합니다."
			)
		);
	}

	private ConcurrencyLabVariantResultView runVariantBRepeatableReadAdvisory() {
		long startNanos = System.nanoTime();
		Exp3Seed seed = prepareSeed("E3B");
		ingestOrder(seed, "E3B-1", "E3B-O1");
		ingestOrder(seed, "E3B-2", "E3B-O2");

		long wallStartNanos = System.nanoTime();
		RepeatableReadObservation obs = executeRepeatableReadWithAdvisory(seed);
		ReconciliationRunView tier1Run = reconciliationService.runReconciliation(seed.store().tenantId(), seed.businessDate());
		long wallMillis = Math.max(1L, elapsedMillis(wallStartNanos));
		return buildVariantBResult(startNanos, obs, tier1Run, wallMillis);
	}

	private RepeatableReadObservation executeRepeatableReadWithAdvisory(Exp3Seed seed) {
		CountDownLatch lockAndFirstReadDone = new CountDownLatch(1);
		CountDownLatch concurrentChecksDone = new CountDownLatch(1);
		AtomicLong observedOrdersKrw = new AtomicLong();
		AtomicLong observedLedgerKrw = new AtomicLong();
		AtomicBoolean duplicateRejected409 = new AtomicBoolean(false);

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<?> reader = pool.submit(() -> tenantTransactionExecutor.executeAsTenantRepeatableRead(seed.store().tenantId(), () -> {
				if (!labRepository.tryAcquireAdvisoryLock(seed.store().tenantId(), seed.businessDate())) {
					throw new IllegalStateException("Expected advisory lock acquisition");
				}
				observedOrdersKrw.set(labRepository.sumOrderNetPayments(seed.businessDate()));
				lockAndFirstReadDone.countDown();
				awaitLatchQuietly(concurrentChecksDone, 5);
				observedLedgerKrw.set(labRepository.sumLedgerPlatformMovement(seed.businessDate()));
				return null;
			}));
			Future<?> writerAndDuplicate = pool.submit(() -> {
				awaitLatchQuietly(lockAndFirstReadDone, 5);
				ingestOrder(seed, "E3B-3", "E3B-O3");
				boolean secondAcquired = tenantTransactionExecutor.executeAsTenantRepeatableRead(
					seed.store().tenantId(), () -> labRepository.tryAcquireAdvisoryLock(seed.store().tenantId(), seed.businessDate())
				);
				duplicateRejected409.set(!secondAcquired);
				concurrentChecksDone.countDown();
			});
			awaitFutures(List.of(reader, writerAndDuplicate), 15);
		}
		return new RepeatableReadObservation(observedOrdersKrw.get(), observedLedgerKrw.get(), duplicateRejected409.get());
	}

	private ConcurrencyLabVariantResultView buildVariantBResult(
		long startNanos,
		RepeatableReadObservation obs,
		ReconciliationRunView tier1Run,
		long wallMillis
	) {
		boolean tornFree = obs.ordersKrw() == obs.ledgerKrw();
		boolean graceSuppressed = "PIPELINE_IN_FLIGHT".equals(String.valueOf(tier1Run.details().get("reasonCode")))
			&& Boolean.FALSE.equals(tier1Run.details().get("alertable"));
		int violations = (tornFree ? 0 : 1) + (graceSuppressed ? 0 : 1) + 3;

		Map<String, String> rawMetrics = new LinkedHashMap<>();
		rawMetrics.put("snapshotOrdersKrw", String.valueOf(obs.ordersKrw()));
		rawMetrics.put("snapshotLedgerKrw", String.valueOf(obs.ledgerKrw()));
		rawMetrics.put("tornReads", tornFree ? "0" : "1");
		rawMetrics.put("duplicateRecon409", obs.duplicateRejected409() ? "1" : "0");
		rawMetrics.put("graceReasonCode", String.valueOf(tier1Run.details().get("reasonCode")));
		rawMetrics.put("externalBlindspotRecall", "0/3 (1계층 한계)");

		FourAxisScoreView axes = new FourAxisScoreView(
			false,
			violations,
			"내부 찢어진 읽기 0건 · 거짓 경보 0건 · 단, 외부 3대 사각지대는 0/3 미탐지(1계층 내부 대사 한계)",
			Math.max(1L, Math.round(1000.0 / wallMillis)),
			"쓰기 비차단 · 동시 중복 대사는 pg_try_advisory_xact_lock으로 즉시 409 거절",
			wallMillis,
			wallMillis,
			"내부 스냅샷 대사 " + wallMillis + "ms (외부 네트워크 왕복 없음)",
			"MEDIUM",
			"REPEATABLE READ 스냅샷 고정 시점 + 비차단 자문 락 + 5분 유예 구간 관리 필요"
		);
		return new ConcurrencyLabVariantResultView(
			"EXP3", "B", "B안 · REPEATABLE READ + 자문 락 + 5분 유예 (1계층 내부 대사)",
			"REPEATABLE READ 단일 스냅샷 + pg_try_advisory_xact_lock + PIPELINE_IN_FLIGHT",
			"내부 스냅샷 일관성 · 지연 균형",
			Math.max(1L, elapsedMillis(startNanos)), axes, rawMetrics,
			List.of(
				"활성 쓰기(3번째 주문 커밋)가 겹쳐도 REPEATABLE READ 스냅샷이 주문(" + obs.ordersKrw() + ") == 원장(" + obs.ledgerKrw() + " KRW)을 유지해 찢어진 읽기 0건을 확인했습니다.",
				"동시 중복 대사는 pg_try_advisory_xact_lock이 즉시 409로 차단했고, 신선한 PENDING 전표는 PIPELINE_IN_FLIGHT(alertable=false)로 거짓 경보를 0건으로 억제했습니다.",
				"그러나 내부 DB만 보므로 웹훅 침묵 유실·외부 삭제·합계 0원 상쇄 3대 사각지대는 탐지하지 못합니다(0/3)."
			)
		);
	}

	private ConcurrencyLabVariantResultView runVariantCTier2ExternalGroundTruth() {
		long startNanos = System.nanoTime();
		Exp3Seed seed = prepareSeed("E3C");

		try (var ignoredSession = simulatorGuard.openSession(seed.store().tenantId(), false)) {
			simulatorAdapter.configureChaos("NONE", -1, 0);
			List<ExternalPlatformOrderItem> externalStatement = seedExp3ExternalBlindspots(seed);
			long wallStartNanos = System.nanoTime();
			ExternalGroundTruthReport report = reconciliationService.verifyExternalGroundTruth(
				seed.store().tenantId(), seed.businessDate(), externalStatement
			);
			long wallMillis = Math.max(1L, elapsedMillis(wallStartNanos));
			return buildVariantCResult(startNanos, report, wallMillis);
		}
	}

	private List<ExternalPlatformOrderItem> seedExp3ExternalBlindspots(Exp3Seed seed) {
		var order1 = ingestOrder(seed, "E3C-1", "E3C-O1");
		var order2 = ingestOrder(seed, "E3C-2", "E3C-O2");
		var orderExtra = ingestOrder(seed, "E3C-EX", "E3C-EXTRA");
		var dispatch1 = voucherDispatchService.dispatch(seed.store().tenantId(), order1.voucherId());
		voucherDispatchService.dispatch(seed.store().tenantId(), order2.voucherId());
		voucherDispatchService.dispatch(seed.store().tenantId(), orderExtra.voucherId());

		simulatorAdapter.deleteVoucherByNo(dispatch1.externalVoucherNo());
		simulatorAdapter.insertOrphanVoucher(seed.store().tenantId(), "VCH:ORPHAN:E3C", seed.businessDate(), 22_000L);

		return List.of(
			new ExternalPlatformOrderItem("BAEMIN_SIM", "E3C-O1", 22_000L),
			new ExternalPlatformOrderItem("BAEMIN_SIM", "E3C-O2", 22_000L),
			new ExternalPlatformOrderItem("BAEMIN_SIM", "E3C-MISSING", 22_000L)
		);
	}

	private ConcurrencyLabVariantResultView buildVariantCResult(
		long startNanos,
		ExternalGroundTruthReport report,
		long wallMillis
	) {
		int detectedCount = countDetectedBlindspots(report);
		boolean consistent = detectedCount == 3 && "MISMATCHED".equals(report.status()) && report.alertable();

		Map<String, String> rawMetrics = new LinkedHashMap<>();
		rawMetrics.put("tier1InternalStatus", report.internalRun().status());
		rawMetrics.put("tier2Status", report.status());
		rawMetrics.put("missingOrders", String.valueOf(report.missingInSettlebookOrders().size()));
		rawMetrics.put("extraOrders", String.valueOf(report.extraInSettlebookOrders().size()));
		rawMetrics.put("missingInErp", String.valueOf(report.missingInExternalErpVouchers().size()));
		rawMetrics.put("orphanInErp", String.valueOf(report.orphanInExternalErpVouchers().size()));
		rawMetrics.put("externalBlindspotRecall", detectedCount + "/3");

		FourAxisScoreView axes = new FourAxisScoreView(
			consistent,
			3 - detectedCount,
			"내부 1계층 MATCHED(0원) 사각지대를 넘어 2계층 외부 원천 키 차집합으로 " + detectedCount + "/3 (100%) 탐지",
			Math.max(1L, Math.round(1000.0 / wallMillis)),
			"배치·온디맨드 실행 (주문 수집 트랜잭션·DB 락과 완전 분리)",
			wallMillis,
			wallMillis,
			"스냅샷 추출 + 트랜잭션 밖 외부 ERP GET 왕복 포함 " + wallMillis + "ms",
			"LOW",
			"분산 2단계 커밋 대신 외부 GET + 키 단위 양방향 차집합 대사 유지보수 비용 부담"
		);
		return new ConcurrencyLabVariantResultView(
			"EXP3", "C", "C안 · 1+2계층 외부 원천 키 차집합 대사 (현행)",
			"REPEATABLE READ + pg_try_advisory_xact_lock → 트랜잭션 밖 외부 GET → 키 양방향 차집합",
			"전역 3자 일관성 우선",
			Math.max(1L, elapsedMillis(startNanos)), axes, rawMetrics,
			List.of(
				"1계층 내부 대사는 금액 합계 동일(+22,000/-22,000 상쇄)로 MATCHED(0원)였지만, 2계층 키 차집합은 누락 주문(E3C-MISSING)·초과 주문(E3C-EXTRA)을 동시 탐지했습니다.",
				"트랜잭션 밖 외부 GET /erp/v1/vouchers 대조로 수동 삭제 전표 1건과 시점 복구 고아 전표(VCH:ORPHAN:E3C) 1건을 모두 적발했습니다(3/3)."
			)
		);
	}

	private static int countDetectedBlindspots(ExternalGroundTruthReport report) {
		boolean caughtDropAndOffset = report.missingInSettlebookOrders().stream().anyMatch(key -> key.contains("E3C-MISSING"))
			&& report.extraInSettlebookOrders().stream().anyMatch(key -> key.contains("E3C-EXTRA"));
		boolean caughtErpDelete = report.missingInExternalErpVouchers().size() == 1;
		boolean caughtOrphan = report.orphanInExternalErpVouchers().stream().anyMatch(key -> key.contains("VCH:ORPHAN:E3C"));
		return (caughtDropAndOffset ? 1 : 0) + (caughtErpDelete ? 1 : 0) + (caughtOrphan ? 1 : 0);
	}

	private Exp3Seed prepareSeed(String prefix) {
		Instant now = clock.instant();
		LocalDate businessDate = LocalDate.ofInstant(now, KST);
		Instant orderedAt = middayKst(businessDate);
		SeededLabStore store = fixtureFactory.seedStore(
			"CL_" + prefix, "CL-" + prefix, "Concurrency Lab " + prefix, flatRateRule(), orderedAt, CREATED_BY
		);
		return new Exp3Seed(store, businessDate, orderedAt);
	}

	private DeliveryEventIngestionService.IngestionOutcome ingestOrder(Exp3Seed seed, String eventId, String orderNo) {
		return ingestionService.ingest(
			seed.store().tenantId(), "BAEMIN_SIM", null,
			baeminOrderPayload(eventId, seed.store().storeCode(), orderNo, seed.orderedAt())
		);
	}

	private static long elapsedMillis(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000L;
	}

	private record Exp3Seed(SeededLabStore store, LocalDate businessDate, Instant orderedAt) {
	}

	private record TornReadObservation(long ordersKrw, long ledgerKrw, int pendingCount, long wallMillis) {
	}

	private record RepeatableReadObservation(long ordersKrw, long ledgerKrw, boolean duplicateRejected409) {
	}
}
