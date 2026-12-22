// ---
// title: settlebook-api/domain/tenant/TenantUiProfileJpaRepository
// description: '테넌트별 UI 프로필(tenant_ui_profiles) Spring Data JPA 영속성 리포지토리'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 행 수준 보안(RLS) 트랜잭션 내에서 테넌트별 UI 프로필을 단건 조회·저장할 Spring Data JPA 어댑터가 필요하다.
// [동작] JpaRepository<TenantUiProfileEntity, UUID>를 확장해 tenant_id 기준 단건 조회 및 병합 저장을 제공한다.
// [확인] TenantUiProfileIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 모든 호출은 TenantTransactionExecutor 행 수준 보안 트랜잭션 내부에서 실행해야 한다.

package com.settlebook.api.domain.tenant;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantUiProfileJpaRepository extends JpaRepository<TenantUiProfileEntity, UUID> {
}
