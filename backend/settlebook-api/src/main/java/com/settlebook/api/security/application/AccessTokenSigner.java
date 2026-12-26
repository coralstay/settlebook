// ---
// title: settlebook-api/security/application/AccessTokenSigner
// description: 'RS256 액세스 토큰 서명 생성 책임을 추상화하는 보안 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] security.application의 JwtTokenService가 Nimbus RSAKey와 Spring JwtEncoder 구현체에 직접 결합하지 않도록
//   서명 생성 계약을 포트로 분리한다.
// [동작] 클레임 페이로드(AccessTokenClaims: 세션 패밀리 sid·비밀번호 세대 pwd_ver 포함)를 받아 서명된 직렬화 JWT 문자열을 반환하는 계약을 정의한다.
// [확인] M2SecurityAndRulesIntegrationTest, SecurityAndFinancialHardeningCycle2IntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 RS256 서명 구현은 security.infra.jwt.SpringJwtAccessTokenSigner가 담당한다.

package com.settlebook.api.security.application;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface AccessTokenSigner {

	record AccessTokenClaims(
		String tokenId,
		String issuer,
		Instant issuedAt,
		Instant expiresAt,
		UUID subjectUserId,
		String email,
		String role,
		@Nullable UUID tenantId,
		@Nullable UUID sessionFamilyId,
		long passwordVersionMillis
	) {
		public AccessTokenClaims(
			String tokenId,
			String issuer,
			Instant issuedAt,
			Instant expiresAt,
			UUID subjectUserId,
			String email,
			String role,
			@Nullable UUID tenantId
		) {
			this(tokenId, issuer, issuedAt, expiresAt, subjectUserId, email, role, tenantId, null, 0L);
		}
	}

	String signAccessToken(AccessTokenClaims claims);
}
