// ---
// title: settlebook-api/security/infra/jwt/SpringJwtAccessTokenSigner
// description: 'Nimbus RSAKey와 Spring Security JwtEncoder로 RS256 JWT 서명을 생성하는 인프라 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] JwtTokenService에서 Nimbus RSAKey·JwtEncoder 의존성을 제거하고 서명 구현을 security.infra.jwt로 격리한다.
// [동작] AccessTokenClaims를 JwtClaimsSet과 RS256 JwsHeader(kid 포함)로 변환해 JwtEncoder로 서명 문자열을 생성한다.
// [확인] M2SecurityAndRulesIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] RS256 단일 서명 알고리즘만 지원하며 토큰 검증은 JwtDecoder가 담당한다.

package com.settlebook.api.security.infra.jwt;

import com.nimbusds.jose.jwk.RSAKey;
import com.settlebook.api.security.application.AccessTokenSigner;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SpringJwtAccessTokenSigner implements AccessTokenSigner {

	private final JwtEncoder jwtEncoder;
	private final RSAKey signingKey;

	@Override
	public String signAccessToken(AccessTokenClaims claims) {
		JwtClaimsSet.Builder claimsBuilder = JwtClaimsSet.builder()
			.id(claims.tokenId())
			.issuer(claims.issuer())
			.issuedAt(claims.issuedAt())
			.expiresAt(claims.expiresAt())
			.subject(claims.subjectUserId().toString())
			.claim("email", claims.email())
			.claim("role", claims.role())
			.claim("pwd_ver", claims.passwordVersionMillis());
		if (claims.tenantId() != null) {
			claimsBuilder.claim("tenant_id", claims.tenantId().toString());
		}
		if (claims.sessionFamilyId() != null) {
			claimsBuilder.claim("sid", claims.sessionFamilyId().toString());
		}
		JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
			.keyId(signingKey.getKeyID())
			.build();
		return jwtEncoder.encode(JwtEncoderParameters.from(header, claimsBuilder.build())).getTokenValue();
	}
}
