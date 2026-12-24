// ---
// title: settlebook-api/experiment/application/ConcurrencyLabService
// description: '트레이드오프 4축(일관성·처리량·지연 시간·단순성) A/B/C 동시성 제어 비교 실험 실행과 키셋 이력을 조율하는 파사드 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 동시성 제어 설계에서 일관성·처리량·지연 시간·단순성 중 어느 축에 무게중심을 두느냐에 따라
//   실제 PostgreSQL 18 행 잠금 충돌·쓰기 스큐·트랜잭션 내 커넥션 점유·찢어진 읽기가 어떻게 달라지는지
//   gRPC 별도 포트 없이 표준 HTTP REST만으로 웹 콘솔에서 직접 실행·비교할 수 있어야 한다.
// [동작] 비운영 플래그 검증과 ReentrantLock 직렬화 경계 안에서 EXP1(StoreLockAxisRunner),
//   EXP2(VoucherDispatchAxisRunner), EXP3(ReconciliationAxisRunner)에 위임하고
//   실행 결과를 ConcurrencyLabHistoryStore의 단조 증가 seq 키셋 저장소에 기록한다.
// [확인] ConcurrencyLabIntegrationTest, OpenApiContractSnapshotTest, DtoContractGuardTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 실행 이력은 인메모리 ConcurrentSkipListMap(최대 200건)에 보관되며 운영(prod) 기본값(settlebook.experiment.enabled=false)에서는 라이브 실행이 차단된다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabHistoryPageView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabRunRecordView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabVariantResultView;
import com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness;
import com.settlebook.api.experiment.infra.scenario.ReconciliationAxisRunner;
import com.settlebook.api.experiment.infra.scenario.StoreLockAxisRunner;
import com.settlebook.api.experiment.infra.scenario.VoucherDispatchAxisRunner;
import com.settlebook.api.kernel.ContractGuards;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import lombok.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Facade orchestrating real PostgreSQL 18 4-axis A/B/C concurrency control comparisons
 * across EXP1 (store row lock), EXP2 (voucher dispatch I/O boundary), and EXP3 (reconciliation isolation).
 */
@Service
public class ConcurrencyLabService {

	private static final List<String> ALL_EXPERIMENTS = List.of("EXP1", "EXP2", "EXP3");
	private static final List<String> ALL_VARIANTS = List.of("A", "B", "C");

	private final ConcurrencyLabHistoryStore historyStore;
	private final Map<String, Function<String, ConcurrencyLabVariantResultView>> axisRunners;
	private final Clock clock;
	private final boolean liveExecutionEnabled;
	private final ReentrantLock runLock = new ReentrantLock();

	public ConcurrencyLabService(
		ConcurrencyLabHistoryStore historyStore,
		StoreLockAxisRunner storeLockAxisRunner,
		VoucherDispatchAxisRunner voucherDispatchAxisRunner,
		ReconciliationAxisRunner reconciliationAxisRunner,
		Clock clock,
		@Value("${settlebook.experiment.enabled:false}") boolean liveExecutionEnabled
	) {
		this.historyStore = historyStore;
		this.axisRunners = Map.of(
			"EXP1", storeLockAxisRunner::executeVariant,
			"EXP2", voucherDispatchAxisRunner::executeVariant,
			"EXP3", reconciliationAxisRunner::executeVariant
		);
		this.clock = clock;
		this.liveExecutionEnabled = liveExecutionEnabled;
	}

	public ConcurrencyLabHistoryPageView listRuns(long cursorSeq, int requestedLimit, String rawExperimentFilter) {
		return historyStore.listRuns(cursorSeq, requestedLimit, rawExperimentFilter);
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

		LabConcurrencyHarness.acquireRunLockOrThrow(
			runLock, "이미 다른 동시성 제어 4축 실험이 실행 중입니다. 완료 후 다시 시도하세요."
		);
		long totalStartNanos = System.nanoTime();
		try {
			List<ConcurrencyLabVariantResultView> results = executeRequestedMatrix(experimentId, variant);
			long totalDurationMillis = Math.max(1L, (System.nanoTime() - totalStartNanos) / 1_000_000L);
			return historyStore.appendRunRecord(experimentId, variant, clock.instant(), totalDurationMillis, results);
		} finally {
			runLock.unlock();
		}
	}

	private List<ConcurrencyLabVariantResultView> executeRequestedMatrix(String experimentId, String variant) {
		List<String> targetExperiments = "ALL".equals(experimentId) ? ALL_EXPERIMENTS : List.of(experimentId);
		List<String> targetVariants = "COMPARE_ALL".equals(variant) ? ALL_VARIANTS : List.of(variant);
		List<ConcurrencyLabVariantResultView> results = new ArrayList<>();
		for (String targetExperiment : targetExperiments) {
			for (String targetVariant : targetVariants) {
				results.add(executeSingleVariant(targetExperiment, targetVariant));
			}
		}
		return results;
	}

	private ConcurrencyLabVariantResultView executeSingleVariant(String experimentId, String variant) {
		Function<String, ConcurrencyLabVariantResultView> runner = axisRunners.get(experimentId);
		if (runner == null) {
			throw new IllegalArgumentException("Unsupported experiment: " + experimentId);
		}
		return runner.apply(variant);
	}
}
