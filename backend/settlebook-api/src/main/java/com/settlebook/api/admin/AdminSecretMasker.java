// ---
// title: settlebook-api/admin/AdminSecretMasker
// description: '웹훅 HMAC 비밀키 마스킹·256비트 난수 키 생성 및 매장/플랫폼/이메일/비밀번호 입력 검증을 담당하는 순수 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-21'
// ---
// [왜] 웹훅 HMAC 비밀키 마스킹이 원문을 노출하지 않도록 보장하고, 256비트 키 생성과 KISA·개인정보보호위원회
//   비밀번호 작성규칙(2종류 이상 10자 또는 3종류 이상 8자, 동일 문자 4연속·공백·계정 ID 포함 차단)을
//   부수효과 없는 순수 함수로 분리해 변이 테스트(PIT)로 보증해야 한다.
// [동작] maskSecret(길이<=8은 "****", 그 외 앞4+****+뒤4), generateHexSecret(32바이트 64자 소문자 hex),
//   지원 플랫폼·매장 코드·이메일·KISA 기준 비밀번호 복잡도 검증 함수를 제공한다.
// [확인] AdminSecretMaskerPropertyTest(QuickTheories 500회 + PIT 변이 테스트) 및 ComplianceHardeningIntegrationTest로 검증한다.
// [한계] 문자 집합·반복·계정 식별자 기반 규칙을 검증하며 외부 유출 비밀번호 사전 대조는 포함하지 않는다.

package com.settlebook.api.admin;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Pure security and validation helpers for admin operations and HMAC webhook secret masking/generation.
 */
public final class AdminSecretMasker {

	private static final SecureRandom DEFAULT_RANDOM = new SecureRandom();
	private static final Set<String> SUPPORTED_PLATFORMS = Set.of("BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM");
	private static final Pattern STORE_CODE_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,63}$");
	private static final int SECRET_BYTES = 32;
	private static final int MIN_VISIBLE_MASK_LENGTH = 9;
	private static final int MAX_EMAIL_LENGTH = 254;
	private static final int MIN_PASSWORD_LENGTH_THREE_CLASSES = 8;
	private static final int MIN_PASSWORD_LENGTH_TWO_CLASSES = 10;
	private static final int MAX_PASSWORD_LENGTH = 128;
	private static final int MAX_IDENTICAL_CONSECUTIVE_CHARS = 3;
	private static final int MIN_EMAIL_LOCAL_PART_FOR_REUSE_CHECK = 4;

	private AdminSecretMasker() {
		throw new UnsupportedOperationException("Utility class");
	}

	public static String maskSecret(String rawSecret) {
		if (rawSecret == null || rawSecret.isBlank()) {
			throw new IllegalArgumentException("Webhook secret must not be blank");
		}
		String trimmed = rawSecret.trim();
		if (trimmed.length() < MIN_VISIBLE_MASK_LENGTH) {
			return "****";
		}
		return trimmed.substring(0, 4) + "****" + trimmed.substring(trimmed.length() - 4);
	}

	public static String generateHexSecret() {
		return generateHexSecret(DEFAULT_RANDOM);
	}

	public static String generateHexSecret(SecureRandom random) {
		if (random == null) {
			throw new IllegalArgumentException("SecureRandom must not be null");
		}
		byte[] bytes = new byte[SECRET_BYTES];
		random.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	public static String normalizeAndValidatePlatformCode(String rawPlatformCode) {
		if (rawPlatformCode == null || rawPlatformCode.isBlank()) {
			throw new IllegalArgumentException("platformCode must not be blank");
		}
		String normalized = rawPlatformCode.trim().toUpperCase(Locale.ROOT);
		if (!SUPPORTED_PLATFORMS.contains(normalized)) {
			throw new IllegalArgumentException("Unsupported platformCode: " + normalized);
		}
		return normalized;
	}

	public static String normalizeAndValidateStoreCode(String rawStoreCode) {
		if (rawStoreCode == null || rawStoreCode.isBlank()) {
			throw new IllegalArgumentException("storeCode must not be blank");
		}
		String normalized = rawStoreCode.trim().toUpperCase(Locale.ROOT);
		if (!STORE_CODE_PATTERN.matcher(normalized).matches()) {
			throw new IllegalArgumentException("Invalid storeCode format (expected 2..64 chars of A-Z, 0-9, -, _): " + normalized);
		}
		return normalized;
	}

	public static String normalizeAndValidateEmail(String rawEmail) {
		if (rawEmail == null || rawEmail.isBlank()) {
			throw new IllegalArgumentException("email must not be blank");
		}
		String normalized = rawEmail.trim().toLowerCase(Locale.ROOT);
		if (normalized.length() > MAX_EMAIL_LENGTH) {
			throw new IllegalArgumentException("email exceeds maximum length of " + MAX_EMAIL_LENGTH);
		}
		for (int i = 0; i < normalized.length(); i++) {
			if (Character.isWhitespace(normalized.charAt(i))) {
				throw new IllegalArgumentException("email must not contain whitespace");
			}
		}
		int at = normalized.indexOf('@');
		if (at <= 0 || at != normalized.lastIndexOf('@') || at == normalized.length() - 1) {
			throw new IllegalArgumentException("Invalid email format");
		}
		String domain = normalized.substring(at + 1);
		int dot = domain.indexOf('.');
		if (dot <= 0 || domain.endsWith(".")) {
			throw new IllegalArgumentException("Invalid email domain");
		}
		return normalized;
	}

	public static void validateStrongPassword(String rawPassword) {
		validateStrongPassword(rawPassword, null);
	}

	/**
	 * Enforces Korean KISA / PIPA Safety Measures password composition rules:
	 * - 8..128 chars, no whitespace or control characters
	 * - >= 3 character classes (upper/lower/digit/special) for 8+ chars, OR 2 classes for 10+ chars
	 * - no 4+ consecutive identical characters
	 * - must not contain the user's email local-part (when length >= 4)
	 */
	public static void validateStrongPassword(String rawPassword, @Nullable String email) {
		if (rawPassword == null) {
			throw new IllegalArgumentException("password must not be null");
		}
		int len = rawPassword.length();
		if (len < MIN_PASSWORD_LENGTH_THREE_CLASSES || len > MAX_PASSWORD_LENGTH) {
			throw new IllegalArgumentException("password length must be between 8 and 128 characters");
		}
		boolean hasUpper = false;
		boolean hasLower = false;
		boolean hasDigit = false;
		boolean hasSpecial = false;
		int consecutiveRun = 0;
		char previousNormalized = '\0';

		for (int i = 0; i < len; i++) {
			char ch = rawPassword.charAt(i);
			if (Character.isWhitespace(ch) || Character.isISOControl(ch)) {
				throw new IllegalArgumentException("password must not contain whitespace or control characters");
			}
			char normalizedCh = Character.toLowerCase(ch);
			if (i > 0 && normalizedCh == previousNormalized) {
				consecutiveRun += 1;
				if (consecutiveRun > MAX_IDENTICAL_CONSECUTIVE_CHARS) {
					throw new IllegalArgumentException(
						"password must not contain 4 or more identical consecutive characters"
					);
				}
			} else {
				consecutiveRun = 1;
				previousNormalized = normalizedCh;
			}
			if (ch >= 'A' && ch <= 'Z') {
				hasUpper = true;
			} else if (ch >= 'a' && ch <= 'z') {
				hasLower = true;
			} else if (ch >= '0' && ch <= '9') {
				hasDigit = true;
			} else {
				hasSpecial = true;
			}
		}

		int classCount = (hasUpper ? 1 : 0) + (hasLower ? 1 : 0) + (hasDigit ? 1 : 0) + (hasSpecial ? 1 : 0);
		if (classCount < 2) {
			throw new IllegalArgumentException(
				"password must combine at least 2 character classes (uppercase, lowercase, digit, special)"
			);
		}
		if (classCount == 2 && len < MIN_PASSWORD_LENGTH_TWO_CLASSES) {
			throw new IllegalArgumentException(
				"password with 2 character classes must be at least 10 characters long"
			);
		}
		if (email != null && !email.isBlank()) {
			String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
			int at = normalizedEmail.indexOf('@');
			if (at >= MIN_EMAIL_LOCAL_PART_FOR_REUSE_CHECK) {
				String localPart = normalizedEmail.substring(0, at);
				if (rawPassword.toLowerCase(Locale.ROOT).contains(localPart)) {
					throw new IllegalArgumentException("password must not contain the account email identifier");
				}
			}
		}
	}
}
