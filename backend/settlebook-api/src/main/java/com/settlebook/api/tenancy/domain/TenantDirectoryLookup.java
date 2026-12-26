// ---
// title: settlebook-api/tenancy/domain/TenantDirectoryLookup
// description: '성장·실험 등 외부 컨텍스트가 테넌트 영속성(domain.tenant)에 직접 결합하지 않고 테넌트 메타데이터를 조회하는 읽기 전용 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] 성장·실험 컨텍스트(analytics)가 domain.tenant.TenantRepository와 TenantEntity를 직접 참조하면
//   모듈러 모놀리스의 영속성 경계가 무너지므로, 읽기 전용 포트 인터페이스를 통해 테넌트 요약 정보만 전달해야 한다.
// [동작] 식별자·활성 테넌트 코드·전체 활성 테넌트 목록을 불변 TenantSummary 레코드로 조회하는 계약을 정의한다.
// [확인] ArchitectureBoundaryTest(43규칙), AcquisitionAttributionIntegrationTest 및 UxAnalyticsIntegrationTest로 검증한다.
// [한계] 읽기 전용 테넌트 메타데이터 조회만 담당하며, 테넌트 생성·수정·오프보딩은 admin 컨텍스트가 소유한다.

package com.settlebook.api.tenancy.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.NonNull;

/**
 * Read-only cross-context port exposing immutable tenant summary metadata without leaking domain.tenant entities.
 */
public interface TenantDirectoryLookup {

	record TenantSummary(
		@NonNull UUID id,
		@NonNull String code,
		@NonNull String name,
		@NonNull String status
	) {
		public boolean isActive() {
			return "ACTIVE".equals(status);
		}
	}

	Optional<TenantSummary> findById(@NonNull UUID tenantId);

	default Optional<TenantSummary> findByIdParticipating(@NonNull UUID tenantId) {
		return findById(tenantId);
	}

	Optional<TenantSummary> findActiveByCode(@NonNull String normalizedTenantCode);

	List<TenantSummary> findAllActive();
}
