// ---
// title: settlebook-api/analytics/infra/persistence/VisitorIdentityLinkJpaRepository
// description: 'visitor_identity_links 익명->로그인 신원 연결 조회·저장 Spring Data JPA 리포지토리'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 동일 익명 방문자와 사용자가 재로그인할 때 중복 INSERT 오류 없이 멱등하게 신원 연결 여부를 확인해야 한다.
// [동작] existsByTenantIdAndAnonymousVisitorIdAndUserId 메서드로 기존 연결 존재 여부를 행 수준 보안(RLS) 안에서 확인한다.
// [확인] AcquisitionAttributionIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 내부에서 호출해야 한다.

package com.settlebook.api.analytics.infra.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VisitorIdentityLinkJpaRepository extends JpaRepository<VisitorIdentityLinkEntity, UUID> {

	boolean existsByTenantIdAndAnonymousVisitorIdAndUserId(
		UUID tenantId,
		String anonymousVisitorId,
		UUID userId
	);
}
