// ---
// title: settlebook-api/security/application/JwtTokenService
// description: 'RS256 액세스 토큰 클레임 조립, 보안 난수 리프레시 토큰 생성, SHA-256 해시 계산 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 인증 서비스에서 JWT 클레임 조립, 예측 불가능한 불투명 리프레시 토큰 생성, 데이터베이스 저장용
//   단방향 해시 계산 책임을 분리하고, 실제 RS256 서명 구현은 AccessTokenSigner 포트로 역전시킨다.
// [동작] UserEntity와 발급 시각을 AccessTokenClaims로 조립해 AccessTokenSigner에 위임하고,
//   32바이트 SecureRandom을 URL 안전 Base64로 인코딩하며 SHA-256 16진수 해시를 계산한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 리프레시 토큰 해시에 별도 서버 페퍼 없이 SHA-256을 사용하며 토큰 검증은 JwtDecoder가 담당한다.

package com.settlebook.api.security.application;

import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.security.domain.SecuritySettings;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class JwtTokenService {

	private static final SecureRandom SECURE_RANDOM = new SecureRandom();

	private final AccessTokenSigner accessTokenSigner;
	private final SecuritySettings securitySettings;

	public IssuedAccessToken issueAccessToken(UserEntity user, Instant now) {
		return issueAccessToken(user, null, now);
	}

	public IssuedAccessToken issueAccessToken(UserEntity user, @Nullable UUID sessionFamilyId, Instant now) {
		Instant expiresAt = now.plus(securitySettings.accessTokenTtl());
		Instant passwordChangedAt = user.getPasswordChangedAt();
		long passwordVersionMillis = passwordChangedAt != null ? passwordChangedAt.toEpochMilli() : 0L;
		AccessTokenSigner.AccessTokenClaims claims = new AccessTokenSigner.AccessTokenClaims(
			UUID.randomUUID().toString(),
			securitySettings.jwtIssuer(),
			now,
			expiresAt,
			user.getId(),
			user.getEmail(),
			user.getRole(),
			user.getTenantId(),
			sessionFamilyId,
			passwordVersionMillis
		);
		String tokenValue = accessTokenSigner.signAccessToken(claims);
		return new IssuedAccessToken(tokenValue, expiresAt);
	}

	public String generateOpaqueRefreshToken() {
		byte[] bytes = new byte[32];
		SECURE_RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	public String sha256Hex(String rawToken) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hash);
		} catch (NoSuchAlgorithmException digestException) {
			throw new IllegalStateException("SHA-256 algorithm unavailable", digestException);
		}
	}

	public record IssuedAccessToken(String token, Instant expiresAt) {
	}
}
