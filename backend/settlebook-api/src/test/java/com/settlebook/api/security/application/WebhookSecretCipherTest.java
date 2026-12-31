// ---
// title: settlebook-api/test/WebhookSecretCipherTest
// description: 'AES-256-GCM 웹훅 비밀 키 봉투 암호화, 키 회전 무중단 복호화, 태그 변조 차단 및 평문 하위 호환 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2027-01-01'
// ---
// [왜] DB 백업·스냅샷 유출 시 고객사 웹훅 HMAC 비밀 키가 평문 노출되지 않도록 AES-256-GCM 인증 암호화와
//   무중단 키 회전(k0 -> k1), 변조 탐지(fail-closed), 평문 레거시 하위 호환을 단위 테스트로 고정해야 한다.
// [동작] 32바이트 AES-256 키 2개를 생성해 암복호화·랜덤 IV 비결정성·키 회전 복호화·암호문/키ID 변조 차단·
//   잘못된 키 길이 거부·미설정 평문 패스스루를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.security.infra.crypto.WebhookSecretCipherTest 실행으로 검증한다.
// [한계] 실제 DB 저장·필터 복호화 통합은 AdminService 및 WebhookSignatureVerificationFilter 통합 테스트가 보완한다.

package com.settlebook.api.security.application;

import com.settlebook.api.security.infra.crypto.WebhookSecretCipher;
import com.settlebook.api.security.infra.config.SecurityProperties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class WebhookSecretCipherTest {

	@Test
	void encryptsWithRandomIvRotatesKeysWithoutDowntimeAndRejectsTampering() {
		String keyV1 = randomAes256Base64();
		String keyV2 = randomAes256Base64();

		WebhookSecretCipher v1Cipher = new WebhookSecretCipher(new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), keyV1, "k1", null, null),
			null
		));
		assertThat(v1Cipher.isEncryptionEnabled()).isTrue();

		String rawSecret = randomHex64();
		String enc1 = v1Cipher.encrypt(rawSecret);
		String enc2 = v1Cipher.encrypt(rawSecret);
		assertThat(enc1).startsWith("enc:v1:k1:");
		assertThat(enc1).isNotEqualTo(enc2);
		assertThat(enc1.length()).isLessThanOrEqualTo(256);
		assertThat(v1Cipher.decrypt(enc1)).isEqualTo(rawSecret);

		// Key rotation: k2 becomes active, k1 remains configured as previous for zero-downtime decryption
		WebhookSecretCipher rotatedCipher = new WebhookSecretCipher(new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), keyV2, "k2", keyV1, "k1"),
			null
		));
		assertThat(rotatedCipher.decrypt(enc1)).isEqualTo(rawSecret);
		assertThat(rotatedCipher.needsReencryption(enc1)).isTrue();
		assertThat(rotatedCipher.needsReencryption("legacy-plaintext-secret")).isTrue();
		String reencryptedFromV1 = rotatedCipher.reencrypt(enc1);
		assertThat(reencryptedFromV1).startsWith("enc:v1:k2:");
		assertThat(rotatedCipher.needsReencryption(reencryptedFromV1)).isFalse();
		assertThat(rotatedCipher.reencrypt(reencryptedFromV1)).isEqualTo(reencryptedFromV1);
		assertThat(rotatedCipher.decrypt(reencryptedFromV1)).isEqualTo(rawSecret);

		// Retire k1 completely: k2-only cipher MUST still decrypt re-encrypted envelope and reject un-migrated k1 envelope
		WebhookSecretCipher k2OnlyCipher = new WebhookSecretCipher(new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), keyV2, "k2", null, null),
			null
		));
		assertThat(k2OnlyCipher.decrypt(reencryptedFromV1)).isEqualTo(rawSecret);
		assertThatThrownBy(() -> k2OnlyCipher.decrypt(enc1))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("keyId=k1");

		String encV2 = rotatedCipher.encrypt(rawSecret);
		assertThat(encV2).startsWith("enc:v1:k2:");
		assertThat(rotatedCipher.decrypt(encV2)).isEqualTo(rawSecret);

		// Legacy plaintext row remains readable
		assertThat(rotatedCipher.decrypt("legacy-plaintext-secret")).isEqualTo("legacy-plaintext-secret");

		// Tampered keyId (AAD mismatch) or tampered ciphertext fails closed
		String swappedKid = enc1.replace("enc:v1:k1:", "enc:v1:k2:");
		assertThatThrownBy(() -> rotatedCipher.decrypt(swappedKid))
			.isInstanceOf(IllegalStateException.class);

		String flippedTail = encV2.substring(0, encV2.length() - 2) + "AA";
		assertThatThrownBy(() -> rotatedCipher.decrypt(flippedTail))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void rejectsInvalidKeyLengthAndSupportsNoopPassThroughWhenUnconfigured() {
		WebhookSecretCipher noop = WebhookSecretCipher.noop();
		assertThat(noop.isEncryptionEnabled()).isFalse();
		assertThat(noop.encrypt("plain-dev-secret")).isEqualTo("plain-dev-secret");
		assertThat(noop.decrypt("plain-dev-secret")).isEqualTo("plain-dev-secret");

		String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
		assertThatThrownBy(() -> new WebhookSecretCipher(new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), shortKey, "k1", null, null),
			null
		)))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("exactly 32 bytes");
	}

	@Test
	void failsClosedInProductionOrNonDemoServerlessWhenEncryptionKeyMissing() {
		SecurityProperties unconfigured = new SecurityProperties(null, null, null);

		MockEnvironment prodEnv = new MockEnvironment().withProperty("dummy", "1");
		prodEnv.setActiveProfiles("prod");
		assertThatThrownBy(() -> new WebhookSecretCipher(unconfigured, prodEnv))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("encryption-key-base64");

		MockEnvironment serverlessProdEnv = new MockEnvironment();
		serverlessProdEnv.setActiveProfiles("serverless");
		assertThatThrownBy(() -> new WebhookSecretCipher(unconfigured, serverlessProdEnv))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("encryption-key-base64");

		MockEnvironment serverlessDemoEnv = new MockEnvironment();
		serverlessDemoEnv.setActiveProfiles("serverless", "demo");
		assertThat(new WebhookSecretCipher(unconfigured, serverlessDemoEnv).isEncryptionEnabled()).isFalse();
	}

	private static String randomAes256Base64() {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		return Base64.getEncoder().encodeToString(bytes);
	}

	private static String randomHex64() {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}
}
