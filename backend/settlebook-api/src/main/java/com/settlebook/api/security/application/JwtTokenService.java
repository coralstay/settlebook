// ---
// title: settlebook-api/security/application/JwtTokenService
// description: 'RS256 액세스 토큰 발급, 보안 난수 리프레시 토큰 생성, SHA-256 해시 계산 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 인증 서비스에서 JWT 클레임 조립, 예측 불가능한 불투명 리프레시 토큰 생성, 데이터베이스 저장용
//   단방향 해시 계산이라는 암호·토큰 책임을 분리해 일관된 규격으로 재사용할 필요가 있었다.
// [동작] 입력: UserEntity·발급 시각 또는 원문 토큰 문자열 → 처리: issuer·subject·email·role·tenant_id 클레임을
//   JwtEncoder로 서명하고, 32바이트 SecureRandom을 URL 안전 Base64로 인코딩하며, SHA-256 16진수 문자열 생성 →
//   출력: IssuedAccessToken 레코드, 불투명 리프레시 토큰 문자열, 64자리 SHA-256 16진수 해시.
// [확인] M2SecurityAndRulesIntegrationTest · M3EndToEndPipelineIntegrationTest ·
//   M4ReconciliationAndQueryOptimizationTest(./gradlew check, 2026-12-13).
// [한계] 리프레시 토큰 해시에 별도 서버 페퍼(Pepper)나 HMAC을 쓰지 않고 순수 SHA-256을 사용하며,
//   토큰 검증·디코딩 책임은 Spring Security의 JwtDecoder에 위임한다.

package com.settlebook.api.security.application;

import com.nimbusds.jose.jwk.RSAKey;
import com.settlebook.api.domain.tenant.UserEntity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class JwtTokenService {

	private static final SecureRandom SECURE_RANDOM = new SecureRandom();

	private final JwtEncoder jwtEncoder;
	private final RSAKey signingKey;
	private final SecurityProperties properties;

	public IssuedAccessToken issueAccessToken(UserEntity user, Instant now) {
		Instant expiresAt = now.plus(properties.jwt().accessTokenTtl());
		JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
			.id(UUID.randomUUID().toString())
			.issuer(properties.jwt().issuer())
			.issuedAt(now)
			.expiresAt(expiresAt)
			.subject(user.getId().toString())
			.claim("email", user.getEmail())
			.claim("role", user.getRole());

		if (user.getTenantId() != null) {
			claims.claim("tenant_id", user.getTenantId().toString());
		}

		JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
			.keyId(signingKey.getKeyID())
			.build();
		String tokenValue = jwtEncoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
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
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 algorithm unavailable", e);
		}
	}

	public record IssuedAccessToken(String token, Instant expiresAt) {
	}
}
