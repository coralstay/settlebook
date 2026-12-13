// ---
// title: settlebook-api/domain/tenant/TenantSettlementRuleRepository
// description: '테넌트별 정산 규칙 버전 이력 조회와 기준 시점 유효 규칙 해석용 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 신규 규칙 버전 채번, 버전 목록 조회, 주문 시각 기준 유효 규칙 해석, 그리고 취소 역분개 시 원
//   분개에 사용된 정확히 같은 규칙 버전 재조회를 모두 지원해야 한다.
// [동작] 파생 쿼리 3개(findAllByTenantIdOrderByVersionDesc, findTopByTenantIdOrderByVersionDesc,
//   findByTenantIdAndVersion)와 자바 영속성 질의어 기반 findEffectiveRule을 제공한다. findEffectiveRule은
//   effectiveFrom <= :asOf 조건에서 effectiveFrom 내림차순·version 내림차순으로 정렬해 최상위 1건
//   (LIMIT 1)을 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest(버전 1·2 생성·목록 조회·11월/12월 시점별 규칙 해석),
//   M3EndToEndPipelineIntegrationTest(주문 수집 시 유효 규칙 적용 및 취소 역분개 시 원 규칙 버전 조회),
//   M3HardeningAndEdgeCaseTest·M3PubSubEmulatorIntegrationTest·M4ReconciliationAndQueryOptimizationTest와
//   ArchitectureBoundaryTest로 4개 메서드 모두 검증됨.
// [한계] findEffectiveRule의 LIMIT 1 구문은 표준 JPA 이전 명세가 아닌 Hibernate 6/7 JPA 질의어 확장에
//   의존한다. 동일 테넌트에서 동시에 규칙을 등록할 때의 버전 충돌 방지는 애플리케이션 락이 아닌
//   데이터베이스 유일 제약(uq_tenant_rules_version)에 맡긴다.

package com.settlebook.api.domain.tenant;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TenantSettlementRuleRepository extends JpaRepository<TenantSettlementRuleEntity, UUID> {

	List<TenantSettlementRuleEntity> findTop100ByTenantIdOrderByVersionDesc(UUID tenantId);

	Optional<TenantSettlementRuleEntity> findTopByTenantIdOrderByVersionDesc(UUID tenantId);

	Optional<TenantSettlementRuleEntity> findByTenantIdAndVersion(UUID tenantId, int version);

	@Query("""
		SELECT r
		  FROM TenantSettlementRuleEntity r
		 WHERE r.tenantId = :tenantId
		   AND r.effectiveFrom <= :asOf
		 ORDER BY r.effectiveFrom DESC, r.version DESC
		 LIMIT 1
		""")
	Optional<TenantSettlementRuleEntity> findEffectiveRule(
		@Param("tenantId") UUID tenantId,
		@Param("asOf") Instant asOf
	);
}
