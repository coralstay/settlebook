// ---
// title: settlebook-api/experiment/infra/grpc/ExperimentRunHistoryStore
// description: '실험 실행 이력을 단조 증가 시퀀스 기반 키셋 커서로 저장·페이지 조회하는 스레드 안전 인메모리 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 웹 실험실의 무한 스크롤(IntersectionObserver)이 실시간 신규 실행이 상단에 쌓이는 동안에도
//   OFFSET 밀림·중복 없이 과거 이력을 이어 읽으려면 단조 증가 seq 키셋 커서 저장소가 필요하다.
// [동작] 초기 기동 시 정본 리포트(after.json)의 C1~R4 7개 기준 실행을 seq 1~7로 적재하고,
//   이후 JVM/CLI 라이브 실행 결과를 원자 시퀀스로 추가하며(최대 200건 FIFO 유지), cursorSeq 미만 내림차순 키셋 페이지를 반환한다.
// [확인] ExperimentGrpcIntegrationTest(키셋 커서 전 페이지 중복 0건·신규 실행 상단 반영)로 검증한다.
// [한계] 인메모리 ConcurrentSkipListMap 저장소이므로 서버 프로세스 재기동 시 라이브 누적 이력은 초기화되고 정본 7건으로 복원된다.

package com.settlebook.api.experiment.infra.grpc;

import com.settlebook.api.experiment.application.ExperimentReportCatalog;
import com.settlebook.api.experiment.application.ExperimentViews.ExperimentReportView;
import com.settlebook.api.experiment.application.ExperimentViews.ExperimentScenarioReportView;
import com.settlebook.api.experiment.application.ExperimentViews.MetricComparisonView;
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
		int scenarioIndex = 0;
		for (ExperimentScenarioReportView scenario : report.scenarios()) {
			scenarioIndex++;
			Map<String, String> metrics = new LinkedHashMap<>();
			List<String> logs = new ArrayList<>();
			for (MetricComparisonView metric : scenario.metrics()) {
				metrics.put(metric.key(), metric.afterValue());
				logs.add(metric.label() + ": " + metric.baselineValue() + " -> " + metric.afterValue() + " (" + metric.deltaText() + ")");
			}
			recordRun(new ExperimentRunEntry(
				"seed-" + scenario.id().toLowerCase(Locale.ROOT) + "-" + scenarioIndex,
				scenario.id(),
				ExecutionEngine.IN_PROCESS_JVM,
				"",
				true,
				120L + scenarioIndex * 15L,
				report.reportDate() + "T08:00:0" + scenarioIndex + "Z",
				"[정본 실측] " + scenario.expectedVerdict(),
				logs,
				metrics,
				scenario.reproCommand()
			));
		}
	}

	ExperimentRunRecord recordRun(ExperimentRunEntry entry) {
		long sequenceNumber = seqGenerator.incrementAndGet();
		List<String> boundedLogs = trimRecentLogs(entry.logLines());
		ExperimentRunRecord record = ExperimentRunRecord.newBuilder()
			.setSeq(sequenceNumber)
			.setRunId(entry.runId())
			.setScenario(entry.scenario())
			.setEngine(entry.engine())
			.setCliCommandId(entry.cliCommandId() != null ? entry.cliCommandId() : "")
			.setAllPassed(entry.allPassed())
			.setTotalDurationMs(Math.max(0L, entry.totalDurationMs()))
			.setExecutedAtIso(entry.executedAtIso())
			.setSummary(entry.summary())
			.addAllLogLines(boundedLogs)
			.putAllMeasuredMetrics(entry.measuredMetrics())
			.setReproCommand(entry.reproCommand())
			.build();
		runsBySeq.put(sequenceNumber, record);
		evictExcessRuns();
		return record;
	}

	ListExperimentRunsResponse listRuns(
		long cursorSeq,
		int requestedLimit,
		String rawScenarioFilter,
		ExecutionEngine engineFilter
	) {
		int pageLimit = normalizePageLimit(requestedLimit);
		RunFilterCriteria criteria = RunFilterCriteria.of(rawScenarioFilter, engineFilter);
		int totalMatchingCount = countMatchingRuns(criteria);
		NavigableMap<Long, ExperimentRunRecord> cursorWindow = selectCursorWindow(cursorSeq);
		List<ExperimentRunRecord> pageCandidates = collectPageCandidates(cursorWindow, criteria, pageLimit);
		return buildPageResponse(pageCandidates, pageLimit, totalMatchingCount);
	}

	private static int normalizePageLimit(int requestedLimit) {
		return requestedLimit <= 0 ? DEFAULT_PAGE_LIMIT : Math.clamp(requestedLimit, 1, MAX_PAGE_LIMIT);
	}

	private static List<String> trimRecentLogs(List<String> logLines) {
		return logLines.size() > 80 ? logLines.subList(logLines.size() - 80, logLines.size()) : logLines;
	}

	private void evictExcessRuns() {
		while (runsBySeq.size() > MAX_STORED_RUNS) {
			Long oldestSequence = runsBySeq.firstKey();
			if (oldestSequence == null) {
				break;
			}
			runsBySeq.remove(oldestSequence);
		}
	}

	private int countMatchingRuns(RunFilterCriteria criteria) {
		int matchCount = 0;
		for (ExperimentRunRecord runRecord : runsBySeq.descendingMap().values()) {
			if (criteria.matches(runRecord)) {
				matchCount++;
			}
		}
		return matchCount;
	}

	private NavigableMap<Long, ExperimentRunRecord> selectCursorWindow(long cursorSeq) {
		return cursorSeq > 0L
			? runsBySeq.headMap(cursorSeq, false).descendingMap()
			: runsBySeq.descendingMap();
	}

	private static List<ExperimentRunRecord> collectPageCandidates(
		NavigableMap<Long, ExperimentRunRecord> window,
		RunFilterCriteria criteria,
		int pageLimit
	) {
		List<ExperimentRunRecord> candidates = new ArrayList<>(pageLimit + 1);
		for (ExperimentRunRecord runRecord : window.values()) {
			if (criteria.matches(runRecord)) {
				candidates.add(runRecord);
				if (candidates.size() > pageLimit) {
					break;
				}
			}
		}
		return candidates;
	}

	private static ListExperimentRunsResponse buildPageResponse(
		List<ExperimentRunRecord> candidates,
		int pageLimit,
		int totalMatchingCount
	) {
		boolean hasNext = candidates.size() > pageLimit;
		List<ExperimentRunRecord> pageItems = hasNext ? candidates.subList(0, pageLimit) : candidates;
		long nextCursor = (hasNext && !pageItems.isEmpty()) ? pageItems.get(pageItems.size() - 1).getSeq() : 0L;
		return ListExperimentRunsResponse.newBuilder()
			.addAllItems(pageItems)
			.setHasNext(hasNext)
			.setNextCursorSeq(nextCursor)
			.setTotalCount(totalMatchingCount)
			.build();
	}

	record ExperimentRunEntry(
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
	}

	private record RunFilterCriteria(
		boolean filterScenario,
		String scenarioFilter,
		boolean filterEngine,
		ExecutionEngine engineFilter
	) {
		private static RunFilterCriteria of(String rawScenarioFilter, ExecutionEngine engineFilter) {
			String normalizedScenario = rawScenarioFilter == null ? "" : rawScenarioFilter.trim().toUpperCase(Locale.ROOT);
			boolean shouldFilterScenario = !normalizedScenario.isEmpty() && !"ALL".equals(normalizedScenario);
			boolean shouldFilterEngine = engineFilter != null && engineFilter != ExecutionEngine.EXECUTION_ENGINE_UNSPECIFIED;
			return new RunFilterCriteria(shouldFilterScenario, normalizedScenario, shouldFilterEngine, engineFilter);
		}

		private boolean matches(ExperimentRunRecord runRecord) {
			if (filterScenario && !scenarioFilter.equalsIgnoreCase(runRecord.getScenario())) {
				return false;
			}
			return !filterEngine || runRecord.getEngine() == engineFilter;
		}
	}
}
