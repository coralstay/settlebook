// ---
// title: settlebook-api/experiment/application/ExperimentLabService
// description: '격리된 임시 테넌트로 C1~C3 동시성 실험과 R1~R4 3자 대사 실험 실행을 직렬화해 위임하는 파사드 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 웹 콘솔과 운영자가 정적 리포트만 보는 데 그치지 않고 실제 백엔드 서비스·PostgreSQL 18 잠금·외부 시뮬레이터를 대상으로
//   7개 동시성 및 3자 대사 시나리오를 버튼 한 번으로 재현 실행하고 측정 수치를 즉시 검증해야 한다.
// [동작] 비운영 플래그 검증과 ReentrantLock 직렬화 경계 안에서 시나리오 식별자(C1~R4·ALL)를
//   ConcurrencyExperimentScenarios와 ReconciliationExperimentScenarios에 위임해 실행 결과를 수집한다.
// [확인] ExperimentLabIntegrationTest(전체 7개 시나리오 개별/일괄 실행·격리·권한 검증) 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 동시 실험 충돌을 막기 위해 단일 인스턴스 ReentrantLock으로 직렬화하며, C2~R4는 external-simulator 기동이 필요하다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.experiment.application.ExperimentViews.ExperimentExecutionView;
import com.settlebook.api.experiment.application.ExperimentViews.ExperimentReportView;
import com.settlebook.api.experiment.application.ExperimentViews.ScenarioExecutionResultView;
import com.settlebook.api.experiment.infra.scenario.ConcurrencyExperimentScenarios;
import com.settlebook.api.experiment.infra.scenario.LabConcurrencyHarness;
import com.settlebook.api.experiment.infra.scenario.ReconciliationExperimentScenarios;
import com.settlebook.api.kernel.ContractGuards;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Live reproducible experiment facade orchestrating C1-C3 concurrency and R1-R4 reconciliation scenarios
 * against isolated ephemeral ARCHIVED tenants under a single-instance execution lock.
 */
@Service
public class ExperimentLabService {

	private static final List<String> ALL_SCENARIO_ORDER = List.of("C1", "C2", "C3", "R1", "R2", "R3", "R4");

	private final ExperimentReportCatalog reportCatalog;
	private final Map<String, Supplier<ScenarioExecutionResultView>> scenarioRunners;
	private final Clock clock;
	private final boolean liveExecutionEnabled;
	private final ReentrantLock runLock = new ReentrantLock();

	public ExperimentLabService(
		ExperimentReportCatalog reportCatalog,
		ConcurrencyExperimentScenarios concurrencyScenarios,
		ReconciliationExperimentScenarios reconciliationScenarios,
		Clock clock,
		@Value("${settlebook.experiment.enabled:false}") boolean liveExecutionEnabled
	) {
		this.reportCatalog = reportCatalog;
		this.scenarioRunners = buildScenarioRegistry(concurrencyScenarios, reconciliationScenarios);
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

		LabConcurrencyHarness.acquireRunLockOrThrow(runLock, "이미 다른 실험 시나리오가 실행 중입니다. 완료 후 다시 시도하세요.");
		long totalStartNanos = System.nanoTime();
		try {
			List<String> targetScenarios = "ALL".equals(scenario) ? ALL_SCENARIO_ORDER : List.of(scenario);
			List<ScenarioExecutionResultView> results = new ArrayList<>(targetScenarios.size());
			for (String targetScenario : targetScenarios) {
				results.add(executeSingle(targetScenario));
			}
			long totalDurationMillis = (System.nanoTime() - totalStartNanos) / 1_000_000L;
			boolean allPassed = results.stream().allMatch(ScenarioExecutionResultView::passed);
			return new ExperimentExecutionView(scenario, clock.instant(), totalDurationMillis, allPassed, results);
		} finally {
			runLock.unlock();
		}
	}

	private ScenarioExecutionResultView executeSingle(String scenarioId) {
		Supplier<ScenarioExecutionResultView> runner = scenarioRunners.get(scenarioId);
		if (runner == null) {
			throw new IllegalArgumentException("Unsupported scenario: " + scenarioId);
		}
		return runner.get();
	}

	private static Map<String, Supplier<ScenarioExecutionResultView>> buildScenarioRegistry(
		ConcurrencyExperimentScenarios concurrencyScenarios,
		ReconciliationExperimentScenarios reconciliationScenarios
	) {
		if (concurrencyScenarios == null || reconciliationScenarios == null) {
			return Map.of();
		}
		return Map.of(
			"C1", concurrencyScenarios::runC1,
			"C2", concurrencyScenarios::runC2,
			"C3", concurrencyScenarios::runC3,
			"R1", reconciliationScenarios::runR1,
			"R2", reconciliationScenarios::runR2,
			"R3", reconciliationScenarios::runR3,
			"R4", reconciliationScenarios::runR4
		);
	}
}
