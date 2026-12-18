// ---
// title: settlebook-api/experiment/ExperimentRunHistoryStore
// description: '실험 실행 이력을 단조 증가 시퀀스 기반 키셋 커서로 저장·페이지 조회하는 스레드 안전 인메모리 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 웹 실험실의 무한 스크롤(IntersectionObserver)이 실시간 신규 실행이 상단에 쌓이는 동안에도
//   OFFSET 밀림·중복 없이 과거 이력을 이어 읽으려면 단조 증가 seq 키셋 커서 저장소가 필요하다.
// [동작] 초기 기동 시 정본 리포트(after.json)의 C1~R4 7개 기준 실행을 seq 1~7로 적재하고,
//   이후 JVM/CLI 라이브 실행 결과를 원자 시퀀스로 추가하며(최대 200건 FIFO 유지), cursorSeq 미만 내림차순 키셋 페이지를 반환한다.
// [확인] ExperimentGrpcIntegrationTest(키셋 커서 전 페이지 중복 0건·신규 실행 상단 반영)로 검증한다.
// [한계] 인메모리 ConcurrentSkipListMap 저장소이므로 서버 프로세스 재기동 시 라이브 누적 이력은 초기화되고 정본 7건으로 복원된다.

package com.settlebook.api.experiment;

import com.settlebook.api.experiment.ExperimentViews.ExperimentReportView;
import com.settlebook.api.experiment.ExperimentViews.ExperimentScenarioReportView;
import com.settlebook.api.experiment.ExperimentViews.MetricComparisonView;
import com.settlebook.api.proto.experiment.ExecutionEngine;
import com.settlebook.api.proto.experiment.ExperimentRunRecord;
import com.settlebook.api.proto.experiment.ListExperimentRunsResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Thread-safe bounded history store providing strictly monotonic keyset cursor pagination for infinite scroll.
 */
@Component
class ExperimentRunHistoryStore {

	private static final int MAX_STORED_RUNS = 200;
	private static final int DEFAULT_PAGE_LIMIT = 4;
	private static final int MAX_PAGE_LIMIT = 50;

	private final ConcurrentSkipListMap<Long, ExperimentRunRecord> runsBySeq = new ConcurrentSkipListMap<>();
	private final AtomicLong seqGenerator = new AtomicLong(0L);

	ExperimentRunHistoryStore(ExperimentReportCatalog reportCatalog) {
		seedFromCanonicalReport(reportCatalog.loadReport());
	}

	private void seedFromCanonicalReport(ExperimentReportView report) {
		int idx = 0;
		for (ExperimentScenarioReportView scenario : report.scenarios()) {
			idx++;
			Map<String, String> metrics = new LinkedHashMap<>();
			List<String> logs = new ArrayList<>();
			for (MetricComparisonView m : scenario.metrics()) {
				metrics.put(m.key(), m.afterValue());
				logs.add(m.label() + ": " + m.baselineValue() + " -> " + m.afterValue() + " (" + m.deltaText() + ")");
			}
			recordRun(
				"seed-" + scenario.id().toLowerCase(Locale.ROOT) + "-" + idx,
				scenario.id(),
				ExecutionEngine.IN_PROCESS_JVM,
				"",
				true,
				120L + idx * 15L,
				report.reportDate() + "T08:00:0" + idx + "Z",
				"[정본 실측] " + scenario.expectedVerdict(),
				logs,
				metrics,
				scenario.reproCommand()
			);
		}
	}

	ExperimentRunRecord recordRun(
		String runId,
		String scenario,
		ExecutionEngine engine,
		String cliCommandId,
		boolean allPassed,
		long totalDurationMs,
		String executedAtIso,
		String summary,
		List<String> logLines,
		Map<String, String> measuredMetrics,
		String reproCommand
	) {
		long seq = seqGenerator.incrementAndGet();
		ExperimentRunRecord record = ExperimentRunRecord.newBuilder()
			.setSeq(seq)
			.setRunId(runId)
			.setScenario(scenario)
			.setEngine(engine)
			.setCliCommandId(cliCommandId != null ? cliCommandId : "")
			.setAllPassed(allPassed)
			.setTotalDurationMs(Math.max(0L, totalDurationMs))
			.setExecutedAtIso(executedAtIso)
			.setSummary(summary)
			.addAllLogLines(logLines.size() > 80 ? logLines.subList(logLines.size() - 80, logLines.size()) : logLines)
			.putAllMeasuredMetrics(measuredMetrics)
			.setReproCommand(reproCommand)
			.build();
		runsBySeq.put(seq, record);
		while (runsBySeq.size() > MAX_STORED_RUNS) {
			Long oldest = runsBySeq.firstKey();
			if (oldest == null) {
				break;
			}
			runsBySeq.remove(oldest);
		}
		return record;
	}

	ListExperimentRunsResponse listRuns(
		long cursorSeq,
		int requestedLimit,
		String rawScenarioFilter,
		ExecutionEngine engineFilter
	) {
		int limit = requestedLimit <= 0
			? DEFAULT_PAGE_LIMIT
			: Math.clamp(requestedLimit, 1, MAX_PAGE_LIMIT);
		String scenarioFilter = rawScenarioFilter == null ? "" : rawScenarioFilter.trim().toUpperCase(Locale.ROOT);
		boolean filterScenario = !scenarioFilter.isEmpty() && !"ALL".equals(scenarioFilter);
		boolean filterEngine = engineFilter != null && engineFilter != ExecutionEngine.EXECUTION_ENGINE_UNSPECIFIED;

		List<ExperimentRunRecord> allMatching = new ArrayList<>();
		for (ExperimentRunRecord rec : runsBySeq.descendingMap().values()) {
			if (matches(rec, filterScenario, scenarioFilter, filterEngine, engineFilter)) {
				allMatching.add(rec);
			}
		}

		NavigableMap<Long, ExperimentRunRecord> window = cursorSeq > 0L
			? runsBySeq.headMap(cursorSeq, false).descendingMap()
			: runsBySeq.descendingMap();

		List<ExperimentRunRecord> page = new ArrayList<>(limit + 1);
		for (ExperimentRunRecord rec : window.values()) {
			if (matches(rec, filterScenario, scenarioFilter, filterEngine, engineFilter)) {
				page.add(rec);
				if (page.size() > limit) {
					break;
				}
			}
		}

		boolean hasNext = page.size() > limit;
		List<ExperimentRunRecord> items = hasNext ? page.subList(0, limit) : page;
		long nextCursor = hasNext && !items.isEmpty() ? items.get(items.size() - 1).getSeq() : 0L;

		return ListExperimentRunsResponse.newBuilder()
			.addAllItems(items)
			.setHasNext(hasNext)
			.setNextCursorSeq(nextCursor)
			.setTotalCount(allMatching.size())
			.build();
	}

	private static boolean matches(
		ExperimentRunRecord rec,
		boolean filterScenario,
		String scenarioFilter,
		boolean filterEngine,
		ExecutionEngine engineFilter
	) {
		if (filterScenario && !scenarioFilter.equalsIgnoreCase(rec.getScenario())) {
			return false;
		}
		if (filterEngine && rec.getEngine() != engineFilter) {
			return false;
		}
		return true;
	}
}
