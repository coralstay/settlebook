// ---
// title: settlebook-api/test/JwtKeyConfigTest
// description: 'prod·비데모 serverless RS256 fail-fast, RFC 7517 JWKS kid 다중 키 무중단 회전, 위조 키 거부 및 공개키 전용 노출 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 운영 환경의 영구 RS256 키 누락 시 즉시 기동 실패와, 키 회전 시 구 키·신 키로 서명된 JWT를
//   kid 기반으로 무중단 병행 검증하며 /.well-known/jwks.json에 개인키 파라미터를 노출하지 않음을 보장해야 한다.
// [동작] MockEnvironment로 prod·serverless fail-fast를 검증하고, RSA 2048비트 키 쌍 3개(구 키·신 키·외부 위조 키)로
//   JWKS 다중 키 검증 통과·위조 키 거부·JwksController 공개키 JSON 응답(d/p/q 미포함)을 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.security.infra.config.JwtKeyConfigTest 실행으로 검증한다.
// [한계] 실제 HTTP SecurityFilterChain의 /.well-known/jwks.json 익명 허용은 P0AndP1HardeningIntegrationTest가 보완한다.

package com.settlebook.api.security.infra.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.security.application.SecurityProperties;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.settlebook.api.security.api.JwksController;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;

class JwtKeyConfigTest {

	@Test
	void failsFastWhenKeysMissingInProdOrNonDemoServerlessProfile() throws Exception {
		JwtKeyConfig config = new JwtKeyConfig();
		SecurityProperties emptyKeyProps = new SecurityProperties(null, null, null);

		MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "prod");
		prodEnv.setActiveProfiles("prod");
		assertThatThrownBy(() -> config.jwtRsaKey(emptyKeyProps, prodEnv))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Persistent RS256 PEM keys are required");

		MockEnvironment serverlessOnlyEnv = new MockEnvironment();
		serverlessOnlyEnv.setActiveProfiles("serverless");
		assertThatThrownBy(() -> config.jwtRsaKey(emptyKeyProps, serverlessOnlyEnv))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Persistent RS256 PEM keys are required");

		MockEnvironment serverlessDemoEnv = new MockEnvironment();
		serverlessDemoEnv.setActiveProfiles("serverless", "demo");
		RSAKey ephemeralKey = config.jwtRsaKey(emptyKeyProps, serverlessDemoEnv);
		assertThat(ephemeralKey.size()).isGreaterThanOrEqualTo(2048);
	}

	@Test
	void supportsZeroDowntimeJwksKidRotationRejectsForgedKeysAndPublishesPublicKeysOnly() throws Exception {
		KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
		kpg.initialize(2048);
		KeyPair oldPair = kpg.generateKeyPair();
		KeyPair newPair = kpg.generateKeyPair();
		KeyPair roguePair = kpg.generateKeyPair();

		JwtKeyConfig config = new JwtKeyConfig();
		MockEnvironment prodEnv = new MockEnvironment();
		prodEnv.setActiveProfiles("prod");

		// 1. Token signed by old key (kid=key-2026-q3) before rotation
		SecurityProperties oldProps = new SecurityProperties(
			new SecurityProperties.JwtProperties(
				"settlebook-settlement-api", Duration.ofMinutes(15), Duration.ofDays(7),
				toPem("PUBLIC KEY", oldPair.getPublic().getEncoded()),
				toPem("PRIVATE KEY", oldPair.getPrivate().getEncoded()),
				"key-2026-q3", null, null
			),
			null,
			null
		);
		RSAKey oldKey = config.jwtRsaKey(oldProps, prodEnv);
		JwtEncoder oldEncoder = config.jwtEncoder(oldKey);
		String oldToken = encodeSampleToken(oldEncoder, oldKey.getKeyID(), "old-user");

		// 2. Rotated config: new key active (kid=key-2026-q4), old public key retained as previous (kid=key-2026-q3)
		SecurityProperties rotatedProps = new SecurityProperties(
			new SecurityProperties.JwtProperties(
				"settlebook-settlement-api", Duration.ofMinutes(15), Duration.ofDays(7),
				toPem("PUBLIC KEY", newPair.getPublic().getEncoded()),
				toPem("PRIVATE KEY", newPair.getPrivate().getEncoded()),
				"key-2026-q4",
				toPem("PUBLIC KEY", oldPair.getPublic().getEncoded()),
				"key-2026-q3"
			),
			null,
			null
		);
		RSAKey activeKey = config.jwtRsaKey(rotatedProps, prodEnv);
		JWKSet jwkSet = config.jwtJwkSet(activeKey, rotatedProps);
		JwtEncoder newEncoder = config.jwtEncoder(activeKey);
		JwtDecoder rotatedDecoder = config.jwtDecoder(jwkSet, rotatedProps);

		String newToken = encodeSampleToken(newEncoder, activeKey.getKeyID(), "new-user");

		// Both old-kid and new-kid tokens decode cleanly
		Jwt decodedOld = rotatedDecoder.decode(oldToken);
		Jwt decodedNew = rotatedDecoder.decode(newToken);
		assertThat(decodedOld.getSubject()).isEqualTo("old-user");
		assertThat(decodedNew.getSubject()).isEqualTo("new-user");

		// Token signed by an unknown rogue key is rejected even if it spoofs the active kid
		SecurityProperties rogueProps = new SecurityProperties(
			new SecurityProperties.JwtProperties(
				"settlebook-settlement-api", Duration.ofMinutes(15), Duration.ofDays(7),
				toPem("PUBLIC KEY", roguePair.getPublic().getEncoded()),
				toPem("PRIVATE KEY", roguePair.getPrivate().getEncoded()),
				"key-2026-q4", null, null
			),
			null,
			null
		);
		RSAKey rogueKey = config.jwtRsaKey(rogueProps, prodEnv);
		String forgedToken = encodeSampleToken(config.jwtEncoder(rogueKey), "key-2026-q4", "attacker");
		assertThatThrownBy(() -> rotatedDecoder.decode(forgedToken))
			.isInstanceOf(JwtException.class);

		// Public JWKS controller exposes both public keys and NEVER exposes private RSA parameters
		JwksController controller = new JwksController(jwkSet);
		Map<String, Object> body = controller.jwks().getBody();
		assertThat(body).isNotNull();
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> publishedKeys = (List<Map<String, Object>>) body.get("keys");
		assertThat(publishedKeys).hasSize(2);
		assertThat(publishedKeys).extracting(k -> k.get("kid")).containsExactlyInAnyOrder("key-2026-q4", "key-2026-q3");
		for (Map<String, Object> jwk : publishedKeys) {
			assertThat(jwk).doesNotContainKeys("d", "p", "q", "dp", "dq", "qi");
		}
	}

	private static String encodeSampleToken(JwtEncoder encoder, String kid, String subject) {
		Instant now = Instant.now();
		JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(kid).build();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.issuer("settlebook-settlement-api")
			.subject(subject)
			.issuedAt(now)
			.expiresAt(now.plusSeconds(300))
			.claim("role", "TENANT_ADMIN")
			.build();
		return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

	private static String toPem(String label, byte[] der) {
		return "-----BEGIN " + label + "-----\n"
			+ Base64.getEncoder().encodeToString(der)
			+ "\n-----END " + label + "-----";
	}
}
