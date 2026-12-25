// ---
// title: settlebook-api/security/infra/crypto/TotpAuthenticator
// description: 'RFC 4226·RFC 6238 순수 JDK TOTP 2차 인증 검증기(시간 오차 허용·단조 스텝 재전송 차단·1회용 복구코드 SHA-256 검증)'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 개인정보의 안전성 확보조치 기준 제6조 제2항(외부 접속 2차 인증)과 OWASP 다중 인증 기준을 유료 외부
//   라이브러리나 클라우드 비용 없이 표준 RFC 6238(TOTP) + 1회용 복구코드로 안전하게 구현해야 한다.
// [동작] 160비트 SecureRandom Base32 비밀키 생성, RFC 4226 HmacSHA1 동적 절삭 6자리 코드 산출,
//   ±1 스텝(±30초) 오차 허용 + 상수 시간 비교(MessageDigest.isEqual) + lastUsedStep 단조 증가 재전송 차단,
//   표준 otpauth://totp URI 생성, 1회용 복구코드 생성·SHA-256 해싱·소모 검증을 순수 JDK로 수행한다.
// [확인] TotpAuthenticatorTest(RFC 4226/6238 공식 테스트 벡터·PIT 변이 테스트) 및 ComplianceHardeningIntegrationTest로 검증한다.
// [한계] Google Authenticator·Aegis·1Password 등 대중 인증 앱과의 상호운용성을 위해 RFC 6238 기본값인
//   HmacSHA1·6자리·30초 스텝을 사용한다.

package com.settlebook.api.security.infra.crypto;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * Pure JDK RFC 4226 (HOTP) / RFC 6238 (TOTP) authenticator with monotonic step anti-replay
 * and SHA-256 hashed single-use recovery backup codes.
 */
public final class TotpAuthenticator {

	public static final int DEFAULT_DIGITS = 6;
	public static final long TIME_STEP_SECONDS = 30L;
	public static final int ALLOWED_SKEW_STEPS = 1;
	public static final int DEFAULT_BACKUP_CODE_COUNT = 8;

	private static final int SECRET_BYTE_LENGTH = 20; // 160 bits per RFC 4226 Section 4
	private static final int CODE_MODULUS = 1_000_000;
	private static final char[] BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
	private static final int[] BASE32_LOOKUP = buildBase32Lookup();
	private static final SecureRandom SECURE_RANDOM = new SecureRandom();
	private static final HexFormat HEX = HexFormat.of();

	private TotpAuthenticator() {
	}

	/**
	 * Generates a cryptographically strong 160-bit Base32 secret (32 characters, no padding).
	 */
	public static String generateSecretBase32() {
		byte[] bytes = new byte[SECRET_BYTE_LENGTH];
		SECURE_RANDOM.nextBytes(bytes);
		return encodeBase32(bytes);
	}

	public static long timeStepFor(Instant instant) {
		if (instant == null) {
			throw new IllegalArgumentException("instant must not be null");
		}
		return Math.floorDiv(instant.getEpochSecond(), TIME_STEP_SECONDS);
	}

	/**
	 * Computes the 6-digit RFC 4226 / RFC 6238 code for a given Base32 secret and time step.
	 */
	public static String computeCode(String base32Secret, long timeStep) {
		byte[] keyBytes = decodeBase32(base32Secret);
		return computeCodeFromRawKey(keyBytes, timeStep);
	}

	/**
	 * Computes the 6-digit RFC 4226 / RFC 6238 code from raw secret bytes (supports RFC test vectors directly).
	 */
	public static String computeCodeFromRawKey(byte[] rawKey, long timeStep) {
		if (rawKey == null || rawKey.length == 0) {
			throw new IllegalArgumentException("TOTP secret key must not be empty");
		}
		byte[] counterBytes = ByteBuffer.allocate(8).putLong(timeStep).array();
		byte[] hmac = hmacSha1(rawKey, counterBytes);
		int offset = hmac[hmac.length - 1] & 0x0F;
		int binary = ByteBuffer.wrap(hmac, offset, Integer.BYTES).getInt() & 0x7FFF_FFFF;
		int otp = binary % CODE_MODULUS;
		return String.format(Locale.ROOT, "%06d", otp);
	}

	/**
	 * Verifies a 6-digit TOTP code across [currentStep - 1, currentStep + 1] with constant-time comparison
	 * and strict monotonic anti-replay against lastUsedStep.
	 */
	public static OptionalLong verifyCode(
		String base32Secret,
		@Nullable String candidateCode,
		Instant now,
		@Nullable Long lastUsedStep
	) {
		String normalized = candidateCode == null ? "" : normalizeCode(candidateCode);
		if (normalized.length() != DEFAULT_DIGITS) {
			return OptionalLong.empty();
		}
		byte[] keyBytes = decodeBase32Quietly(base32Secret);
		if (keyBytes == null) {
			return OptionalLong.empty();
		}
		byte[] candidateBytes = normalized.getBytes(StandardCharsets.US_ASCII);
		return findMatchingTimeStep(keyBytes, candidateBytes, timeStepFor(now), lastUsedStep);
	}

	private static byte @Nullable [] decodeBase32Quietly(String base32Secret) {
		try {
			return decodeBase32(base32Secret);
		} catch (IllegalArgumentException ignored) {
			return null;
		}
	}

	private static OptionalLong findMatchingTimeStep(
		byte[] keyBytes,
		byte[] candidateBytes,
		long currentStep,
		@Nullable Long lastUsedStep
	) {
		long matchedStep = Long.MIN_VALUE;
		for (long offset = -ALLOWED_SKEW_STEPS; offset <= ALLOWED_SKEW_STEPS; offset++) {
			long candidateStep = currentStep + offset;
			if (candidateStep >= 0
				&& isValidUnreplayedStep(keyBytes, candidateBytes, candidateStep, lastUsedStep)
				&& matchedStep == Long.MIN_VALUE) {
				matchedStep = candidateStep;
			}
		}
		return matchedStep == Long.MIN_VALUE ? OptionalLong.empty() : OptionalLong.of(matchedStep);
	}

	private static boolean isValidUnreplayedStep(
		byte[] keyBytes,
		byte[] candidateBytes,
		long candidateStep,
		@Nullable Long lastUsedStep
	) {
		String expected = computeCodeFromRawKey(keyBytes, candidateStep);
		boolean matches = MessageDigest.isEqual(
			expected.getBytes(StandardCharsets.US_ASCII),
			candidateBytes
		);
		boolean notReplayed = lastUsedStep == null || candidateStep > lastUsedStep;
		return matches && notReplayed;
	}

	/**
	 * Builds a standard otpauth://totp URI compatible with RFC 6238 authenticator applications.
	 */
	public static String buildOtpAuthUri(String issuer, String accountEmail, String base32Secret) {
		if (issuer == null || issuer.isBlank()) {
			throw new IllegalArgumentException("issuer must not be blank");
		}
		if (accountEmail == null || accountEmail.isBlank()) {
			throw new IllegalArgumentException("accountEmail must not be blank");
		}
		String cleanSecret = decodeAndReencodeBase32(base32Secret);
		String encodedIssuer = urlEncode(issuer.trim());
		String encodedLabel = urlEncode(issuer.trim() + ":" + accountEmail.trim());
		return "otpauth://totp/" + encodedLabel
			+ "?secret=" + cleanSecret
			+ "&issuer=" + encodedIssuer
			+ "&algorithm=SHA1&digits=" + DEFAULT_DIGITS
			+ "&period=" + TIME_STEP_SECONDS;
	}

	/**
	 * Generates human-readable single-use recovery backup codes in XXXX-XXXX Base32 format (40 bits each).
	 */
	public static List<String> generateBackupCodes(int count) {
		if (count <= 0 || count > 20) {
			throw new IllegalArgumentException("count must be between 1 and 20");
		}
		List<String> codes = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			byte[] raw = new byte[5]; // 40 bits -> 8 Base32 chars
			SECURE_RANDOM.nextBytes(raw);
			String encoded = encodeBase32(raw);
			codes.add(encoded.substring(0, 4) + "-" + encoded.substring(4, 8));
		}
		return List.copyOf(codes);
	}

	public static String hashBackupCode(String rawBackupCode) {
		String normalized = normalizeBackupCode(rawBackupCode);
		if (normalized.length() < 8) {
			throw new IllegalArgumentException("Backup code must contain at least 8 characters");
		}
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return HEX.formatHex(digest.digest(normalized.getBytes(StandardCharsets.UTF_8)));
		} catch (GeneralSecurityException digestException) {
			throw new IllegalStateException("SHA-256 unavailable", digestException);
		}
	}

	/**
	 * Verifies a single-use backup code in constant time across all stored hashes.
	 * If valid, returns the remaining unconsumed hashes list; otherwise returns Optional.empty().
	 */
	public static Optional<List<String>> consumeBackupCode(List<String> storedHashes, @Nullable String candidateCode) {
		if (storedHashes == null || storedHashes.isEmpty() || candidateCode == null) {
			return Optional.empty();
		}
		String normalized = normalizeBackupCode(candidateCode);
		if (normalized.length() < 8) {
			return Optional.empty();
		}
		byte[] candidateHashBytes = hashBackupCode(normalized).getBytes(StandardCharsets.US_ASCII);
		int matchedIndex = findMatchingHashIndex(storedHashes, candidateHashBytes);
		if (matchedIndex < 0) {
			return Optional.empty();
		}
		return Optional.of(copyWithoutIndex(storedHashes, matchedIndex));
	}

	private static int findMatchingHashIndex(List<String> storedHashes, byte[] candidateHashBytes) {
		int matchedIndex = -1;
		for (int i = 0; i < storedHashes.size(); i++) {
			String stored = storedHashes.get(i);
			if (stored == null) {
				continue;
			}
			boolean equal = MessageDigest.isEqual(stored.getBytes(StandardCharsets.US_ASCII), candidateHashBytes);
			if (equal && matchedIndex < 0) {
				matchedIndex = i;
			}
		}
		return matchedIndex;
	}

	private static List<String> copyWithoutIndex(List<String> items, int excludedIndex) {
		List<String> remaining = new ArrayList<>(items.size() - 1);
		for (int i = 0; i < items.size(); i++) {
			if (i != excludedIndex) {
				remaining.add(items.get(i));
			}
		}
		return List.copyOf(remaining);
	}

	static String encodeBase32(byte[] data) {
		if (data == null || data.length == 0) {
			throw new IllegalArgumentException("Base32 input must not be empty");
		}
		StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
		int buffer = 0;
		int bitsLeft = 0;
		for (byte base32Byte : data) {
			buffer = (buffer << 8) | (base32Byte & 0xFF);
			bitsLeft += 8;
			while (bitsLeft >= 5) {
				bitsLeft -= 5;
				out.append(BASE32_ALPHABET[(buffer >> bitsLeft) & 0x1F]);
			}
		}
		if (bitsLeft > 0) {
			out.append(BASE32_ALPHABET[(buffer << (5 - bitsLeft)) & 0x1F]);
		}
		return out.toString();
	}

	static byte[] decodeBase32(String encoded) {
		String clean = normalizeBase32Input(encoded);
		byte[] out = new byte[(clean.length() * 5) / 8];
		int buffer = 0;
		int bitsLeft = 0;
		int outIndex = 0;
		for (int i = 0; i < clean.length(); i++) {
			int value = decodeBase32Char(clean.charAt(i));
			buffer = (buffer << 5) | value;
			bitsLeft += 5;
			if (bitsLeft >= 8) {
				bitsLeft -= 8;
				out[outIndex++] = (byte) ((buffer >> bitsLeft) & 0xFF);
			}
		}
		return Arrays.copyOf(out, outIndex);
	}

	private static String normalizeBase32Input(String encoded) {
		if (encoded == null || encoded.isBlank()) {
			throw new IllegalArgumentException("Base32 secret must not be blank");
		}
		String clean = encoded.trim().toUpperCase(Locale.ROOT).replace(" ", "").replace("-", "").replace("=", "");
		if (clean.isEmpty()) {
			throw new IllegalArgumentException("Base32 secret must not be empty");
		}
		return clean;
	}

	private static int decodeBase32Char(char ch) {
		int value = ch < BASE32_LOOKUP.length ? BASE32_LOOKUP[ch] : -1;
		if (value < 0) {
			throw new IllegalArgumentException("Invalid Base32 character in TOTP secret");
		}
		return value;
	}

	private static String decodeAndReencodeBase32(String secret) {
		return encodeBase32(decodeBase32(secret));
	}

	private static byte[] hmacSha1(byte[] key, byte[] message) {
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(key, "HmacSHA1"));
			return mac.doFinal(message);
		} catch (GeneralSecurityException macException) {
			throw new IllegalStateException("HmacSHA1 unavailable", macException);
		}
	}

	private static String normalizeCode(String raw) {
		String trimmed = raw.trim().replace(" ", "").replace("-", "");
		for (int i = 0; i < trimmed.length(); i++) {
			if (!Character.isDigit(trimmed.charAt(i))) {
				return "";
			}
		}
		return trimmed;
	}

	private static String normalizeBackupCode(String raw) {
		return raw.trim().toUpperCase(Locale.ROOT).replace("-", "").replace(" ", "");
	}

	private static String urlEncode(String raw) {
		return URLEncoder.encode(raw, StandardCharsets.UTF_8).replace("+", "%20");
	}

	private static int[] buildBase32Lookup() {
		int[] table = new int[128];
		Arrays.fill(table, -1);
		for (int i = 0; i < BASE32_ALPHABET.length; i++) {
			table[BASE32_ALPHABET[i]] = i;
		}
		return table;
	}
}
