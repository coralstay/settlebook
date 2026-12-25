// ---
// title: settlebook-api/feature/domain/FeatureDefinitionRegistry
// description: '기능 플래그 정의 카탈로그 조회 및 런타임 등록을 추상화하는 순수 도메인 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] feature.application의 FeatureFlagService가 feature.infra의 OpenFeature FeatureProvider 구현체에
//   직접 결합하지 않고 정의 카탈로그를 조회·등록할 수 있도록 포트를 정의한다.
// [동작] 등록된 불변 정의 맵 조회(definitions)와 신규 정의 등록(registerDefinition) 계약을 선언한다.
// [확인] OpenFeatureOopTest, FeatureFlagServiceTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 플래그 평가는 OpenFeature Client가 수행하며 이 포트는 메타데이터 카탈로그 관리만 담당한다.

package com.settlebook.api.feature.domain;

import java.util.Map;

public interface FeatureDefinitionRegistry {

	String EXPERIMENT_ROLLOUT_OVERRIDE_PCT_ATTR = "experimentRolloutOverridePct";

	String providerName();

	Map<String, FeatureFlagDefinition> definitions();

	void registerDefinition(FeatureFlagDefinition definition);
}
