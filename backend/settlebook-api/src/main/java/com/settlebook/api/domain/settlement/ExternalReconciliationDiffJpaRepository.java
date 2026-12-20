// ---
// title: settlebook-api/domain/settlement/ExternalReconciliationDiffJpaRepository
// description: '2계층 외부 정본 대사 차집합(ExternalReconciliationDiffEntity) 영속화 및 이력 조회 Spring Data JPA 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] 2계층 외부 정본 대사 실행 결과를 단건 불변 저장하고 운영 콘솔에서 최근 50건 감사 이력을 조회해야 한다.
// [동작] tenant_id 및 선택적 businessDate 범위 기준 최신 50건 조회 파생 쿼리를 제공한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.domain.settlement;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExternalReconciliationDiffJpaRepository extends JpaRepository<ExternalReconciliationDiffEntity, UUID> {

	List<ExternalReconciliationDiffEntity> findTop50ByTenantIdOrderByBusinessDateDescExecutedAtDesc(UUID tenantId);

	List<ExternalReconciliationDiffEntity> findTop50ByTenantIdAndBusinessDateBetweenOrderByBusinessDateDescExecutedAtDesc(
		UUID tenantId,
		LocalDate from,
		LocalDate to
	);
}
