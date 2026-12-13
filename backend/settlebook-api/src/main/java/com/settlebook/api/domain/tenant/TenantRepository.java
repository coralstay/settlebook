// ---
// title: settlebook-api/domain/tenant/TenantRepository
// description: '테넌트 코드 기준 조회와 테넌트 마스터 영속화를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 웹훅 서명 검증 필터가 X-Tenant-Code 헤더로 테넌트를 식별하고 로컬 시더가 기존 데모 테넌트
//   존재 여부를 확인할 수 있도록 유일 코드 기반 조회가 필요하다.
// [동작] JpaRepository<TenantEntity, UUID>를 상속하며 findByCode(String code) 파생 메서드로
//   tenants.code 유일 인덱스를 조회해 Optional<TenantEntity>를 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest·M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest
//   의 웹훅 테넌트 코드 조회 및 정지 테넌트 차단 경로와 M1FoundationIntegrationTest·
//   M3PubSubEmulatorIntegrationTest·M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로
//   검증됨.
// [한계] tenants 테이블은 행 수준 보안 대상이 아니므로 조회 결과의 ACTIVE 상태 여부 검증은 호출부
//   (예: WebhookSignatureVerificationFilter)가 직접 수행해야 한다.

package com.settlebook.api.domain.tenant;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantRepository extends JpaRepository<TenantEntity, UUID> {
	Optional<TenantEntity> findByCode(String code);
}
