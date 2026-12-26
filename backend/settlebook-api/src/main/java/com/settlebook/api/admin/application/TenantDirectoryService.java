// ---
// title: settlebook-api/admin/application/TenantDirectoryService
// description: '테넌트 영속성(domain.tenant)을 캡슐화해 TenantDirectoryLookup 읽기 전용 포트를 구현하는 어댑터 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] Identity & Tenant 컨텍스트 외부의 모듈이 TenantRepository·TenantEntity에 직접 의존하지 않도록
//   시스템 트랜잭션 내부에서 불변 TenantSummary 레코드로 변환해 제공하는 단일 어댑터가 필요하다.
// [동작] TenantTransactionExecutor.executeSystemTransaction() 아래에서 TenantRepository를 조회해
//   TenantDirectoryLookup.TenantSummary 불변 레코드로 사상한다.
// [확인] ArchitectureBoundaryTest(43규칙), AcquisitionAttributionIntegrationTest 및 UxAnalyticsIntegrationTest로 검증한다.
// [한계] 활성 테넌트 전체 목록 조회는 현재 소수 프랜차이즈 본사 규모를 가정하며 대규모 멀티테넌트 확장 시 페이지네이션을 추가한다.

package com.settlebook.api.admin.application;

import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.tenancy.domain.TenantDirectoryLookup;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TenantDirectoryService implements TenantDirectoryLookup {

	private final TenantRepository tenantRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;

	@Override
	public Optional<TenantSummary> findById(@NonNull UUID tenantId) {
		return tenantTransactionExecutor.executeSystemTransaction(
			() -> tenantRepository.findById(tenantId).map(TenantDirectoryService::toSummary)
		);
	}

	@Override
	@Transactional(propagation = Propagation.REQUIRED, readOnly = true)
	public Optional<TenantSummary> findByIdParticipating(@NonNull UUID tenantId) {
		return tenantRepository.findById(tenantId).map(TenantDirectoryService::toSummary);
	}

	@Override
	public Optional<TenantSummary> findActiveByCode(@NonNull String normalizedTenantCode) {
		return tenantTransactionExecutor.executeSystemTransaction(
			() -> tenantRepository.findByCode(normalizedTenantCode)
				.filter(tenant -> "ACTIVE".equals(tenant.getStatus()))
				.map(TenantDirectoryService::toSummary)
		);
	}

	@Override
	public List<TenantSummary> findAllActive() {
		return tenantTransactionExecutor.executeSystemTransaction(
			() -> tenantRepository.findAll().stream()
				.filter(tenant -> "ACTIVE".equals(tenant.getStatus()))
				.map(TenantDirectoryService::toSummary)
				.toList()
		);
	}

	private static TenantSummary toSummary(TenantEntity tenant) {
		return new TenantSummary(
			tenant.getId(),
			tenant.getCode(),
			tenant.getName(),
			tenant.getStatus()
		);
	}
}
