// ---
// title: settlebook-api/admin/application/AdminPersistenceCollaborators
// description: '관리자·온보딩·컴플라이언스 서비스가 공유하는 영속성 저장소 묶음 파사드 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] AdminService(11), TenantComplianceService(12), TenantOnboardingService(13)의 생성자 매개변수 비대를 해소하고
//   공통으로 사용하는 관리자 영속성 저장소 접근을 응집된 단일 협력자 객체로 정리한다.
// [동작] 테넌트·매장·사용자·리프레시 토큰·웹훅 비밀키·정산 규칙·관리자 jOOQ 저장소 접근자를 제공한다.
// [확인] ComplianceHardeningIntegrationTest, TenantOnboardingAndComplianceIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 트랜잭션 경계는 호출 측 응용 서비스가 TenantTransactionExecutor로 제어한다.

package com.settlebook.api.admin.application;

import com.settlebook.api.admin.infra.AdminRepository;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.domain.tenant.UserRepository;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.springframework.stereotype.Component;

@Component
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public class AdminPersistenceCollaborators {

	private final TenantRepository tenantRepository;
	private final StoreRepository storeRepository;
	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final TenantSettlementRuleRepository ruleRepository;
	private final AdminRepository adminRepository;
}
