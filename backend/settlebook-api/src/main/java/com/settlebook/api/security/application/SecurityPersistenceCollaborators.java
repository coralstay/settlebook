// ---
// title: settlebook-api/security/application/SecurityPersistenceCollaborators
// description: '세션 토큰·계정 보안 서비스가 공유하는 사용자·테넌트·리프레시 토큰 영속성 협력자 묶음 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] SessionTokenService(11)와 AccountSecurityService(11)의 생성자 매개변수 비대를 해소하고
//   인증 영속성 협력자를 단일 응집 객체로 결합한다.
// [동작] UserRepository, TenantDirectoryLookup, RefreshTokenRepository, RefreshTokenRevocationService 접근자를 제공한다.
// [확인] M2SecurityAndRulesIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 트랜잭션 실행 자체는 호출 측 서비스가 SecurityRuntimeCollaborators를 통해 제어한다.

package com.settlebook.api.security.application;

import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.tenancy.domain.TenantDirectoryLookup;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.springframework.stereotype.Component;

@Component
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public class SecurityPersistenceCollaborators {

	private final UserRepository userRepository;
	private final TenantDirectoryLookup tenantDirectoryLookup;
	private final RefreshTokenRepository refreshTokenRepository;
	private final RefreshTokenRevocationService revocationService;
}
