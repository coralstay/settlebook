// ---
// title: settlebook-api/experiment/domain/ConcurrencyLabFilterPolicy
// description: '동시성 4축 실험 이력 저장소의 보관 상한·키셋 페이지 크기·실험 필터 정규화 순수 도메인 정책'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 동시성 실험 이력의 키셋 조회 상한과 필터 정규화 규칙을 저장소 구현에서 분리해
//   experiment.domain 순수 도메인 정책으로 관리한다.
// [동작] 보관 상한(200건)·기본/최대 페이지 크기 보정(clampPageLimit)·실험 필터 대문자 정규화(normalizeFilter)를 제공한다.
// [확인] ConcurrencyLabIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 인메모리 저장 및 동시성 동기화는 ConcurrencyLabHistoryStore가 담당한다.

package com.settlebook.api.experiment.domain;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Pure domain bounds and filter normalization rules for concurrency-lab history keyset queries.
 */
public final class ConcurrencyLabFilterPolicy {

	public static final int MAX_STORED_RUNS = 200;
	public static final int DEFAULT_PAGE_LIMIT = 4;
	public static final int MAX_PAGE_LIMIT = 50;
	public static final String ALL_EXPERIMENTS_FILTER = "ALL";

	private ConcurrencyLabFilterPolicy() {
	}

	public static int clampPageLimit(int requestedLimit) {
		return requestedLimit <= 0 ? DEFAULT_PAGE_LIMIT : Math.clamp(requestedLimit, 1, MAX_PAGE_LIMIT);
	}

	public static String normalizeFilter(@Nullable String rawExperimentFilter) {
		if (rawExperimentFilter == null) {
			return ALL_EXPERIMENTS_FILTER;
		}
		String trimmed = rawExperimentFilter.trim().toUpperCase(Locale.ROOT);
		return trimmed.isEmpty() ? ALL_EXPERIMENTS_FILTER : trimmed;
	}
}
