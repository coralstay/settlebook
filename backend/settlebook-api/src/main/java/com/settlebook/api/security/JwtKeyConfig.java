// ---
// title: settlebook-api/security/JwtKeyConfig
// description: 'RS256 비대칭 JWT 서명·검증 키와 BCrypt 비밀번호 인코더 스프링 빈 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] 액세스 토큰 서명에 비대칭 RSA(RS256) 키를 사용하고, 운영 환경의 PEM 키 주입과 로컬·테스트 환경의
//   무설정 임시 키 자동 생성을 단일 스프링 설정 클래스에서 일관되게 제공해야 했다.
// [동작] 입력: SecurityProperties(PEM 공개키·개인키 설정) → 처리: PEM이 설정되어 있으면 X.509/PKCS#8 디코딩,
//   미설정이면 2048비트 임시 RSA 키 쌍을 생성해 RSAKey·NimbusJwtEncoder·NimbusJwtDecoder·BCryptPasswordEncoder 빈 등록 →
//   출력: JWT 인코더·디코더·비밀번호 인코더 스프링 빈.
// [확인] M2SecurityAndRulesIntegrationTest · M3EndToEndPipelineIntegrationTest ·
//   SettlebookApiApplicationTests(./gradlew check, 2026-12-13).
// [한계] 다중 키 식별자(JWKS 키 회전)나 외부 KMS 연동을 지원하지 않으며, 운영 환경에서 PEM 미설정 시
//   임시 키로 조용히 폴백되므로 기동 시 재시작마다 기존 액세스 토큰이 무효화된다.

package com.settlebook.api.security;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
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
 * Configures RS256 asymmetric JWT signing/verification keys and BCrypt password hashing.
 * Fails fast in the 'prod' profile when PEM keys are missing; generates an ephemeral 2048-bit RSA keypair locally.
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(SecurityProperties.class)
public class JwtKeyConfig {

	@Bean
	RSAKey jwtRsaKey(SecurityProperties props, Environment environment) throws Exception {
		String pubPem = props.jwt().publicKeyPem();
		String privPem = props.jwt().privateKeyPem();

		RSAPublicKey publicKey;
		RSAPrivateKey privateKey;

		if (pubPem != null && !pubPem.isBlank() && privPem != null && !privPem.isBlank()) {
			KeyFactory keyFactory = KeyFactory.getInstance("RSA");
			publicKey = (RSAPublicKey) keyFactory.generatePublic(new X509EncodedKeySpec(decodePem(pubPem)));
			privateKey = (RSAPrivateKey) keyFactory.generatePrivate(new PKCS8EncodedKeySpec(decodePem(privPem)));
			if (publicKey.getModulus().bitLength() < 2048) {
				throw new IllegalStateException("Configured RSA JWT key must be at least 2048 bits");
			}
		} else {
			var activeProfiles = Arrays.asList(environment.getActiveProfiles());
			boolean prodActive = activeProfiles.contains("prod");
			boolean nonDemoServerless = activeProfiles.contains("serverless")
				&& !activeProfiles.contains("demo")
				&& !activeProfiles.contains("test");
			if (prodActive || nonDemoServerless) {
				throw new IllegalStateException(
					"Persistent RS256 PEM keys are required when 'prod' or non-demo 'serverless' profile is active"
				);
			}
			log.warn("RS256 PEM keys not configured; generating ephemeral 2048-bit RSA keypair for non-prod environment");
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			KeyPair keyPair = generator.generateKeyPair();
			publicKey = (RSAPublicKey) keyPair.getPublic();
			privateKey = (RSAPrivateKey) keyPair.getPrivate();
		}

		return new RSAKey.Builder(publicKey)
			.privateKey(privateKey)
			.keyID(UUID.randomUUID().toString())
			.build();
	}

	@Bean
	JwtEncoder jwtEncoder(RSAKey rsaKey) {
		return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsaKey)));
	}

	@Bean
	JwtDecoder jwtDecoder(RSAKey rsaKey, SecurityProperties props) throws Exception {
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(rsaKey.toRSAPublicKey()).build();
		decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(props.jwt().issuer()));
		return decoder;
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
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
