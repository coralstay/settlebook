// ---
// title: settlebook-api/domain/settlement/AccountingPeriodJpaRepository
// description: '불변 회계 기간 마감/해제 이력(AccountingPeriodEntity) 단건 추가 및 최신 마감 기준일 조회 Spring Data JPA 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 주문 취소 적재(ingestion)와 회계 기간 관리(accounting)가 순환 의존성 없이 현재 테넌트의 마감 기준일을 조회·저장해야 한다.
// [동작] tenant_id 기준 최신 마감 이벤트 1건과 최근 50건 감사 이력을 조회하는 파생 쿼리를 제공한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest 및 ArchitectureBoundaryTest(무순환 슬라이스)로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.domain.settlement;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountingPeriodJpaRepository extends JpaRepository<AccountingPeriodEntity, UUID> {

	Optional<AccountingPeriodEntity> findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(UUID tenantId);

	List<AccountingPeriodEntity> findTop50ByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(UUID tenantId);

	Optional<AccountingPeriodEntity> findTopByTenantIdOrderByCreatedAtDescIdDesc(UUID tenantId);

	List<AccountingPeriodEntity> findTop50ByTenantIdOrderByCreatedAtDescIdDesc(UUID tenantId);

	default Optional<LocalDate> findCurrentClosedThroughDate(UUID tenantId) {
		return findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)
			.map(AccountingPeriodEntity::getClosedThroughDate);
	}

	static void requireOpenBusinessDate(
		AccountingPeriodJpaRepository repository,
		UUID tenantId,
		LocalDate businessDate,
		String operationDescription
	) {
		repository.findCurrentClosedThroughDate(tenantId).ifPresent(closedThrough -> {
			if (!businessDate.isAfter(closedThrough)) {
				throw new IllegalStateException(
					"Cannot " + operationDescription + " in closed accounting period (closed through " + closedThrough + ")"
				);
			}
		});
	}
}
