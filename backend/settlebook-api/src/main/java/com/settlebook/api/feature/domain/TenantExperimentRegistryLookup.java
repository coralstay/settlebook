// ---
// title: settlebook-api/feature/domain/TenantExperimentRegistryLookup
// description: 'feature 계층이 영속성에 의존하지 않고 테넌트 ID별 동적 A/B 실험 정의를 OpenFeature 평가에 주입하는 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] ArchUnit 무순환·영속성 격리 규칙을 지키면서 각 테넌트가 동적 등록한 커스텀 A/B 실험을
//   GET /api/v1/capabilities 및 UX 텔레메트리 변형 귀속에 즉시 반영해야 한다.
// [동작] tenantId에 활성 등록된 TenantExperimentDescriptor 목록(실험 키·대조/실험 변형명·비율)을 반환한다.
// [확인] UxAnalyticsIntegrationTest, OpenFeatureOopTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 캐시 전파 지연은 구현체의 2초 TTL 범위 내로 제한된다.

package com.settlebook.api.feature.domain;

import java.util.List;
import java.util.UUID;

@FunctionalInterface
public interface TenantExperimentRegistryLookup {

	record TenantExperimentDescriptor(
		String experimentKey,
		String controlVariant,
		String treatmentVariant,
		int rolloutPercentage
	) {
	}

	TenantExperimentRegistryLookup NONE = tenantId -> List.of();

	List<TenantExperimentDescriptor> findActiveExperimentsForTenant(UUID tenantId);
}
