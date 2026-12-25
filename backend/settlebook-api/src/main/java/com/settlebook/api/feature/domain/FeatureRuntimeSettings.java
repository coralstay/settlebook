// ---
// title: settlebook-api/feature/domain/FeatureRuntimeSettings
// description: '환경·리비전·실험 기본 롤아웃 비율을 feature.application에 노출하는 순수 도메인 설정 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] feature.application의 FeatureFlagService가 Spring @ConfigurationProperties 구현체(FeatureProperties)에
//   직접 결합하지 않고 환경·리비전·실험 비율 설정을 읽을 수 있도록 도메인 포트를 정의한다.
// [동작] environment(), revision(), experimentRollouts() 읽기 계약을 선언하며 FeatureProperties가 구현한다.
// [확인] FeatureFlagServiceTest, OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 런타임 설정 변경 감지는 제공하지 않으며 불변 시작 설정 조회에 한정한다.

package com.settlebook.api.feature.domain;

import java.util.Map;

public interface FeatureRuntimeSettings {

	String environment();

	String revision();

	Map<String, Integer> experimentRollouts();
}
