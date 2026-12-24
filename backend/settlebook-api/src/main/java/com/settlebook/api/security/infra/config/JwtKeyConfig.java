// ---
// title: settlebook-api/security/infra/config/JwtKeyConfig
// description: 'RS256 비대칭 JWT 다중 키(JWKS kid 회전) 서명·검증 및 BCrypt 비밀번호 인코더 스프링 빈 설정'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 단일 RSA 키는 교체 시 기존 활성 액세스 토큰(최대 15분)을 즉시 무효화하므로,
//   RFC 7517 JWKS 기반 활성 서명 키 + 이전 공개키(검증 전용) 병행 회전과 결정론적 kid를 지원해야 한다.
// [동작] 활성 PEM(미설정 비운영 시 2048비트 임시 키, prod·비데모 serverless는 fail-fast)에 명시 kid 또는
//   RFC 7638 공개키 SHA-256 thumbprint를 부여하고, previousPublicKeyPem이 있으면 검증 전용 공개키로 JWKSet에 함께 등록해
//   JwtEncoder(활성 키 서명)·JwtDecoder(kid 기반 다중 키 검증)·/.well-known/jwks.json 공개키 노출을 구성한다.
// [확인] JwtKeyConfigTest(다중 키 무중단 회전·위조 키 거부·fail-fast), M2SecurityAndRulesIntegrationTest로 검증한다.
// [한계] 동시 병행 키는 활성 1개 + 이전 검증 전용 1개(총 2개)로 제한하며, 키 수명 주기 자동 교체는 Secret Manager 버전 배포에 의존한다.

package com.settlebook.api.security.infra.config;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.ConfigurableJWTProcessor;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Configures RS256 asymmetric JWT signing/verification with RFC 7517 JWKS kid rotation support.
 * Fails fast in 'prod' or non-demo 'serverless' profiles when PEM keys are missing.
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(SecurityProperties.class)
public class JwtKeyConfig {

	@Bean
	RSAKey jwtRsaKey(SecurityProperties securityProperties, Environment environment) throws Exception {
		RsaKeyPairMaterial keyMaterial = hasConfiguredPemPair(securityProperties.jwt())
			? loadConfiguredRsaKeyPair(securityProperties.jwt().publicKeyPem(), securityProperties.jwt().privateKeyPem())
			: generateEphemeralRsaKeyPair(environment);

		RSAKey withoutKid = new RSAKey.Builder(keyMaterial.publicKey())
			.privateKey(keyMaterial.privateKey())
			.keyUse(KeyUse.SIGNATURE)
			.algorithm(JWSAlgorithm.RS256)
			.build();
		String resolvedKid = resolveKeyId(securityProperties.jwt().keyId(), withoutKid);
		return new RSAKey.Builder(withoutKid)
			.keyID(resolvedKid)
			.build();
	}

	private static boolean hasConfiguredPemPair(SecurityProperties.JwtProperties jwt) {
		return isNonBlank(jwt.publicKeyPem()) && isNonBlank(jwt.privateKeyPem());
	}

	private static boolean isNonBlank(String value) {
		return value != null && !value.isBlank();
	}

	private static RsaKeyPairMaterial loadConfiguredRsaKeyPair(String publicKeyPem, String privateKeyPem)
		throws Exception {
		KeyFactory keyFactory = KeyFactory.getInstance("RSA");
		RSAPublicKey publicKey = (RSAPublicKey) keyFactory.generatePublic(
			new X509EncodedKeySpec(decodePem(publicKeyPem))
		);
		RSAPrivateKey privateKey = (RSAPrivateKey) keyFactory.generatePrivate(
			new PKCS8EncodedKeySpec(decodePem(privateKeyPem))
		);
		if (publicKey.getModulus().bitLength() < 2048) {
			throw new IllegalStateException("Configured RSA JWT key must be at least 2048 bits");
		}
		return new RsaKeyPairMaterial(publicKey, privateKey);
	}

	private static RsaKeyPairMaterial generateEphemeralRsaKeyPair(Environment environment) throws Exception {
		assertEphemeralKeysPermitted(environment);
		log.warn("RS256 PEM keys not configured; generating ephemeral 2048-bit RSA keypair for non-prod environment");
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair keyPair = generator.generateKeyPair();
		return new RsaKeyPairMaterial((RSAPublicKey) keyPair.getPublic(), (RSAPrivateKey) keyPair.getPrivate());
	}

	private static void assertEphemeralKeysPermitted(Environment environment) {
		List<String> activeProfiles = Arrays.asList(environment.getActiveProfiles());
		boolean prodActive = activeProfiles.contains("prod");
		boolean nonDemoServerless = activeProfiles.contains("serverless")
			&& !activeProfiles.contains("demo")
			&& !activeProfiles.contains("test");
		if (prodActive || nonDemoServerless) {
			throw new IllegalStateException(
				"Persistent RS256 PEM keys are required when 'prod' or non-demo 'serverless' profile is active"
			);
		}
	}

	private record RsaKeyPairMaterial(RSAPublicKey publicKey, RSAPrivateKey privateKey) {
	}

	@Bean
	JWKSet jwtJwkSet(RSAKey jwtRsaKey, SecurityProperties securityProperties) throws Exception {
		List<JWK> keys = new ArrayList<>();
		keys.add(jwtRsaKey);

		String previousPublicKeyPem = securityProperties.jwt().previousPublicKeyPem();
		if (previousPublicKeyPem != null && !previousPublicKeyPem.isBlank()) {
			KeyFactory keyFactory = KeyFactory.getInstance("RSA");
			RSAPublicKey previousPublicKey = (RSAPublicKey) keyFactory.generatePublic(
				new X509EncodedKeySpec(decodePem(previousPublicKeyPem))
			);
			if (previousPublicKey.getModulus().bitLength() < 2048) {
				throw new IllegalStateException("Configured previous RSA JWT public key must be at least 2048 bits");
			}
			RSAKey previousWithoutKid = new RSAKey.Builder(previousPublicKey)
				.keyUse(KeyUse.SIGNATURE)
				.algorithm(JWSAlgorithm.RS256)
				.build();
			String previousKeyId = resolveKeyId(securityProperties.jwt().previousKeyId(), previousWithoutKid);
			if (previousKeyId.equals(jwtRsaKey.getKeyID())) {
				throw new IllegalStateException("Previous JWT keyId must differ from active keyId: " + previousKeyId);
			}
			keys.add(new RSAKey.Builder(previousWithoutKid).keyID(previousKeyId).build());
		}

		return new JWKSet(keys);
	}

	@Bean
	JwtEncoder jwtEncoder(RSAKey rsaKey) {
		return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsaKey)));
	}

	@Bean
	JwtDecoder jwtDecoder(JWKSet jwtJwkSet, SecurityProperties securityProperties) {
		JWKSource<SecurityContext> keySource = new ImmutableJWKSet<>(jwtJwkSet.toPublicJWKSet());
		ConfigurableJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
		processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, keySource));
		NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
		decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(securityProperties.jwt().issuer()));
		return decoder;
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	private static String resolveKeyId(String configuredKeyId, RSAKey key) throws Exception {
		if (configuredKeyId != null && !configuredKeyId.isBlank()) {
			return configuredKeyId.trim();
		}
		return key.computeThumbprint().toString();
	}

	private static byte[] decodePem(String pem) {
		String normalized = pem
			.replace("\\n", "\n")
			.replaceAll("-----BEGIN [A-Z ]+-----", "")
			.replaceAll("-----END [A-Z ]+-----", "")
			.replaceAll("\\s+", "");
		return Base64.getDecoder().decode(normalized);
	}
}
