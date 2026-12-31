// ---
// title: settlebook-api/security/infra/crypto/WebhookSecretCipher
// description: '테넌트 웹훅 HMAC 비밀 키의 저장 시 AES-256-GCM 인증 봉투 암호화 및 무중단 키 회전 복호화 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2027-01-01'
// ---
// [왜] tenant_webhook_secrets.secret_key를 평문으로만 저장하면 DB 백업·스냅샷 유출 시 모든 고객사의 웹훅 서명 키가
//   노출되므로 애플리케이션 계층 AES-256-GCM 인증 암호화와 키 ID 기반 무중단 회전을 제공해야 한다.
// [동작] encryptionKeyBase64(32바이트 AES-256) 설정 시 랜덤 12바이트 IV와 AAD(keyId 바인딩)로 암호화해
//   enc:v1:<kid>:<base64> 형식으로 저장하고, 복호화 시 현재·이전 키로 검증하며 평문 레거시 행도 하위 호환 복호화한다.
// [확인] WebhookSecretCipherTest(암복호화·키 회전·태그 변조 차단·평문 하위 호환) 및 통합 테스트로 검증한다.
// [한계] 마스터 키 미설정 로컬·데모 환경에서는 평문 패스스루로 동작하며, 외부 Cloud KMS 원격 래핑은 별도 구현체로 확장 가능하다.

package com.settlebook.api.security.infra.crypto;

import com.settlebook.api.security.application.WebhookSecretProtector;
import com.settlebook.api.security.infra.config.SecurityProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Application-layer AES-256-GCM envelope cipher for tenant webhook HMAC secrets with dual-key rotation,
 * fail-fast production enforcement, and seamless backwards-compatible decryption of legacy plaintext rows.
 */
@Component
public class WebhookSecretCipher implements WebhookSecretProtector {

	private static final String PREFIX = "enc:v1:";
	private static final String ALGORITHM = "AES/GCM/NoPadding";
	private static final int AES_256_KEY_BYTES = 32;
	private static final int GCM_IV_BYTES = 12;
	private static final int GCM_TAG_BITS = 128;
	private static final SecureRandom SECURE_RANDOM = new SecureRandom();

	private final String activeKeyId;
	private final SecretKey activeKey;
	private final Map<String, SecretKey> decryptionKeys;

	public WebhookSecretCipher(SecurityProperties properties) {
		this(properties, null);
	}

	@Autowired
	public WebhookSecretCipher(SecurityProperties properties, Environment environment) {
		SecurityProperties.WebhookProperties webhook = properties.webhook();
		Map<String, SecretKey> keys = new HashMap<>();

		SecretKey primary = decodeAes256Key(webhook.encryptionKeyBase64(), "encryptionKeyBase64");
		if (primary != null) {
			String primaryId = validateKeyId(webhook.encryptionKeyId());
			this.activeKeyId = primaryId;
			this.activeKey = primary;
			keys.put(primaryId, primary);
		} else {
			assertPlaintextFallbackPermitted(environment);
			this.activeKeyId = null;
			this.activeKey = null;
		}

		SecretKey previous = decodeAes256Key(webhook.previousEncryptionKeyBase64(), "previousEncryptionKeyBase64");
		if (previous != null) {
			String prevId = validateKeyId(webhook.previousEncryptionKeyId());
			keys.putIfAbsent(prevId, previous);
		}

		this.decryptionKeys = Map.copyOf(keys);
	}

	private static void assertPlaintextFallbackPermitted(Environment environment) {
		if (environment == null) {
			return;
		}
		List<String> activeProfiles = Arrays.asList(environment.getActiveProfiles());
		boolean prodActive = activeProfiles.contains("prod");
		boolean nonDemoServerless = activeProfiles.contains("serverless")
			&& !activeProfiles.contains("demo")
			&& !activeProfiles.contains("test");
		if (prodActive || nonDemoServerless) {
			throw new IllegalStateException(
				"AES-256-GCM secret encryption key (settlebook.security.webhook.encryption-key-base64) "
					+ "is required when 'prod' or non-demo 'serverless' profile is active"
			);
		}
	}

	public static WebhookSecretCipher noop() {
		return new WebhookSecretCipher(new SecurityProperties(null, null, null));
	}

	public boolean isEncryptionEnabled() {
		return activeKey != null;
	}

	public boolean isEncryptedFormat(String storedValue) {
		return storedValue != null && storedValue.startsWith(PREFIX);
	}

	@Override
	public boolean needsReencryption(String storedValue) {
		if (activeKey == null || storedValue == null || storedValue.isBlank()) {
			return false;
		}
		if (!storedValue.startsWith(PREFIX)) {
			return true;
		}
		EncryptedEnvelope envelope = parseEnvelope(storedValue);
		return !activeKeyId.equals(envelope.keyId());
	}

	@Override
	public String reencrypt(String storedValue) {
		if (!needsReencryption(storedValue)) {
			return storedValue;
		}
		return encrypt(decrypt(storedValue));
	}

	public String encrypt(String plaintext) {
		if (plaintext == null || plaintext.isBlank()) {
			throw new IllegalArgumentException("Webhook secret plaintext must not be blank");
		}
		if (activeKey == null) {
			return plaintext;
		}
		try {
			byte[] iv = new byte[GCM_IV_BYTES];
			SECURE_RANDOM.nextBytes(iv);
			Cipher cipher = Cipher.getInstance(ALGORITHM);
			cipher.init(Cipher.ENCRYPT_MODE, activeKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
			cipher.updateAAD(aadForKeyId(activeKeyId));
			byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

			ByteBuffer combined = ByteBuffer.allocate(iv.length + ciphertext.length);
			combined.put(iv);
			combined.put(ciphertext);
			return PREFIX + activeKeyId + ":" + Base64.getEncoder().encodeToString(combined.array());
		} catch (GeneralSecurityException exception) {
			throw new IllegalStateException("Failed to encrypt webhook secret", exception);
		}
	}

	public String decrypt(String storedValue) {
		if (storedValue == null || storedValue.isBlank()) {
			throw new IllegalArgumentException("Stored webhook secret must not be blank");
		}
		if (!storedValue.startsWith(PREFIX)) {
			// Legacy plaintext row compatibility
			return storedValue;
		}
		EncryptedEnvelope envelope = parseEnvelope(storedValue);
		SecretKey key = decryptionKeys.get(envelope.keyId());
		if (key == null) {
			throw new IllegalStateException("No decryption key configured for webhook secret keyId=" + envelope.keyId());
		}
		return decryptAesGcm(key, envelope.keyId(), envelope.payloadBase64());
	}

	private static EncryptedEnvelope parseEnvelope(String storedValue) {
		String remainder = storedValue.substring(PREFIX.length());
		int sep = remainder.indexOf(':');
		if (sep <= 0 || sep == remainder.length() - 1) {
			throw new IllegalStateException("Malformed encrypted webhook secret envelope");
		}
		return new EncryptedEnvelope(remainder.substring(0, sep), remainder.substring(sep + 1));
	}

	private static String decryptAesGcm(SecretKey key, String keyId, String payloadBase64) {
		try {
			byte[] combined = Base64.getDecoder().decode(payloadBase64);
			if (combined.length <= GCM_IV_BYTES + (GCM_TAG_BITS / 8)) {
				throw new IllegalStateException("Truncated AES-GCM webhook secret ciphertext");
			}
			byte[] iv = new byte[GCM_IV_BYTES];
			byte[] ciphertext = new byte[combined.length - GCM_IV_BYTES];
			System.arraycopy(combined, 0, iv, 0, GCM_IV_BYTES);
			System.arraycopy(combined, GCM_IV_BYTES, ciphertext, 0, ciphertext.length);

			Cipher cipher = Cipher.getInstance(ALGORITHM);
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
			cipher.updateAAD(aadForKeyId(keyId));
			byte[] plainBytes = cipher.doFinal(ciphertext);
			return new String(plainBytes, StandardCharsets.UTF_8);
		} catch (IllegalArgumentException | GeneralSecurityException exception) {
			throw new IllegalStateException("Failed to decrypt webhook secret for keyId=" + keyId, exception);
		}
	}

	private record EncryptedEnvelope(String keyId, String payloadBase64) {
	}

	private static SecretKey decodeAes256Key(String base64, String fieldName) {
		if (base64 == null || base64.isBlank()) {
			return null;
		}
		byte[] raw;
		try {
			raw = Base64.getDecoder().decode(base64.trim());
		} catch (IllegalArgumentException exception) {
			throw new IllegalStateException("Invalid Base64 in settlebook.security.webhook." + fieldName, exception);
		}
		if (raw.length != AES_256_KEY_BYTES) {
			throw new IllegalStateException(
				"settlebook.security.webhook." + fieldName + " must decode to exactly 32 bytes (AES-256), got " + raw.length
			);
		}
		return new SecretKeySpec(raw, "AES");
	}

	private static String validateKeyId(String keyId) {
		String trimmed = keyId != null ? keyId.trim() : "";
		if (trimmed.isEmpty() || trimmed.contains(":") || trimmed.length() > 32) {
			throw new IllegalStateException("Invalid webhook encryption keyId: " + keyId);
		}
		return trimmed;
	}

	private static byte[] aadForKeyId(String keyId) {
		return ("settlebook:webhook-secret:v1:" + keyId).getBytes(StandardCharsets.UTF_8);
	}
}
