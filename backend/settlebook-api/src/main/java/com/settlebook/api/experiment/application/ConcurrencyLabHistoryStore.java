// ---
// title: settlebook-api/experiment/application/ConcurrencyLabHistoryStore
// description: '동시성 제어 4축 비교 실험 이력을 단조 증가 시퀀스 키셋 커서로 보관·조회하는 인메모리 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ConcurrencyLabService에서 인메모리 이력 저장·필터링·키셋 페이지네이션 로직을 분리해
//   단일 책임 원칙과 순환 복잡도(CC <= 7)를 충족해야 한다.
// [동작] 기동 시 ConcurrencyLabReferenceSeeder의 3건 기준 스냅샷을 적재하고, 최대 200건 FIFO로
//   실행 이력을 보관하며 cursorSeq 미만 내림차순 키셋 페이지를 반환한다.
// [확인] ConcurrencyLabIntegrationTest(키셋 커서 중복 0건·내림차순 검증)로 확인한다.
// [한계] 인메모리 저장소이므로 서버 프로세스 재기동 시 라이브 누적 이력은 초기 3건으로 재설정된다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.experiment.application.ConcurrencyLabReferenceSeeder.SeedRunSpec;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabHistoryPageView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabRunRecordView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabVariantResultView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Thread-safe bounded in-memory history store with monotonic keyset cursor pagination for ConcurrencyLabService.
 */
@Component
class ConcurrencyLabHistoryStore {

	private static final int MAX_STORED_RUNS = 200;
	private static final int DEFAULT_PAGE_LIMIT = 4;
	private static final int MAX_PAGE_LIMIT = 50;

	private final ConcurrentSkipListMap<Long, ConcurrencyLabRunRecordView> historyBySeq = new ConcurrentSkipListMap<>();
	private final AtomicLong seqGenerator = new AtomicLong(0L);

	ConcurrencyLabHistoryStore() {
		for (SeedRunSpec seed : ConcurrencyLabReferenceSeeder.initialSeedRuns()) {
			appendRunRecord(seed.experimentId(), seed.variant(), seed.executedAt(), seed.totalDurationMs(), seed.results());
		}
	}

	ConcurrencyLabRunRecordView appendRunRecord(
		String experimentId,
		String variant,
		Instant executedAt,
		long totalDurationMs,
		List<ConcurrencyLabVariantResultView> results
	) {
		long sequenceNumber = seqGenerator.incrementAndGet();
		String runId = "concurrencylab-" + experimentId.toLowerCase(Locale.ROOT) + "-"
			+ variant.toLowerCase(Locale.ROOT) + "-" + sequenceNumber;
		ConcurrencyLabRunRecordView record = new ConcurrencyLabRunRecordView(
			sequenceNumber, runId, experimentId, variant, executedAt, totalDurationMs, results
		);
		historyBySeq.put(sequenceNumber, record);
		evictExcessRuns();
		return record;
	}

	ConcurrencyLabHistoryPageView listRuns(long cursorSeq, int requestedLimit, String rawExperimentFilter) {
		int pageLimit = requestedLimit <= 0 ? DEFAULT_PAGE_LIMIT : Math.clamp(requestedLimit, 1, MAX_PAGE_LIMIT);
		String normalizedFilter = normalizeFilter(rawExperimentFilter);
		int totalMatchingCount = countMatchingRuns(normalizedFilter);
		NavigableMap<Long, ConcurrencyLabRunRecordView> cursorWindow = selectCursorWindow(cursorSeq);
		List<ConcurrencyLabRunRecordView> candidates = collectPageCandidates(cursorWindow, normalizedFilter, pageLimit);
		boolean hasNext = candidates.size() > pageLimit;
		List<ConcurrencyLabRunRecordView> pageItems = hasNext ? candidates.subList(0, pageLimit) : candidates;
		long nextCursor = (hasNext && !pageItems.isEmpty()) ? pageItems.get(pageItems.size() - 1).seq() : 0L;
		return new ConcurrencyLabHistoryPageView(pageItems, hasNext, nextCursor, totalMatchingCount);
	}

	private void evictExcessRuns() {
		while (historyBySeq.size() > MAX_STORED_RUNS) {
			Long oldestSequence = historyBySeq.firstKey();
			if (oldestSequence == null) {
				break;
			}
			historyBySeq.remove(oldestSequence);
		}
	}

	private int countMatchingRuns(String experimentFilter) {
		int matchCount = 0;
		for (ConcurrencyLabRunRecordView record : historyBySeq.descendingMap().values()) {
			if (matchesFilter(record, experimentFilter)) {
				matchCount++;
			}
		}
		return matchCount;
	}

	private NavigableMap<Long, ConcurrencyLabRunRecordView> selectCursorWindow(long cursorSeq) {
		return cursorSeq > 0L
			? historyBySeq.headMap(cursorSeq, false).descendingMap()
			: historyBySeq.descendingMap();
	}

	private static List<ConcurrencyLabRunRecordView> collectPageCandidates(
		NavigableMap<Long, ConcurrencyLabRunRecordView> window,
		String experimentFilter,
		int pageLimit
	) {
		List<ConcurrencyLabRunRecordView> page = new ArrayList<>(pageLimit + 1);
		for (ConcurrencyLabRunRecordView record : window.values()) {
			if (matchesFilter(record, experimentFilter)) {
				page.add(record);
				if (page.size() > pageLimit) {
					break;
				}
			}
		}
		return page;
	}

	private static String normalizeFilter(String rawExperimentFilter) {
		String trimmed = rawExperimentFilter == null ? "ALL" : rawExperimentFilter.trim().toUpperCase(Locale.ROOT);
		return trimmed.isEmpty() ? "ALL" : trimmed;
	}

	private static boolean matchesFilter(ConcurrencyLabRunRecordView record, String experimentFilter) {
		if ("ALL".equals(experimentFilter) || experimentFilter.equalsIgnoreCase(record.experimentId())) {
			return true;
		}
		return record.results().stream().anyMatch(result -> experimentFilter.equalsIgnoreCase(result.experimentId()));
	}
}
