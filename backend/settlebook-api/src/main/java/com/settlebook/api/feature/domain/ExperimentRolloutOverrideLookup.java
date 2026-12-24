// ---
// title: settlebook-api/feature/domain/ExperimentRolloutOverrideLookup
// description: 'feature 계층이 영속성 어댑터에 직접 의존하지 않고 테넌트별 런타임 A/B 실험 트래픽 비율을 조회하는 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] ArchUnit 경계 규칙(openFeatureLayerMustStayDecoupledFromPersistenceAdapters, 무순환 모듈)을
//   유지하면서도 데이터베이스 기반 런타임 A/B 트래픽 비율(0~100%)을 OpenFeature 평가에 주입해야 한다.
// [동작] (tenantId, experimentKey)에 활성 DB 오버라이드가 있으면 OptionalInt(0..100)를, 없으면 empty를 반환한다.
// [확인] OpenFeatureOopTest, UxAnalyticsIntegrationTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 인스턴스 간 일관성 지연은 구현체의 짧은 읽기 캐시 TTL(2초 이내)에 종속된다.

package com.settlebook.api.feature.domain;

import java.util.OptionalInt;
import java.util.UUID;

@FunctionalInterface
public interface ExperimentRolloutOverrideLookup {

	ExperimentRolloutOverrideLookup NONE = (tenantId, experimentKey) -> OptionalInt.empty();

	OptionalInt findRolloutPercentage(UUID tenantId, String experimentKey);
}
