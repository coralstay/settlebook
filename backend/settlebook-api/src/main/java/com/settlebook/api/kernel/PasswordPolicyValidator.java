// ---
// title: settlebook-api/kernel/PasswordPolicyValidator
// description: '개인정보의 안전성 확보조치 기준 제5조·ISMS-P 2.5.3·NIST SP 800-63B-4 비밀번호 강도 검증 순수 공유 커널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 신규 사용자 생성(admin 패키지)과 자가 비밀번호 변경(security 패키지)이 동일한 KISA·NIST 비밀번호 규칙을
//   모듈 순환 의존 없이 단일 정본으로 공유해야 한다.
// [동작] 입력: 평문 비밀번호·계정 이메일(선택) → 처리: 길이(8~128자), 공백·제어문자 금지, 대소문자 무관 4연속 동일 문자 차단,
//   문자 종류 조합(3종류 이상 8자+ 또는 2종류 이상 10자+), 이메일 로컬부(4자+) 포함 차단을 순수 자바로 검사 →
//   출력: 위반 시 IllegalArgumentException 발생, 통과 시 정상 반환.
// [확인] AdminSecretMaskerPropertyTest(PIT 변이 테스트 포함) 및 ComplianceHardeningIntegrationTest로 검증한다.
// [한계] 외부 유출 비밀번호 사전(HIBP 등) 원격 조회는 오프라인 경계 밖으로 제외한다.

package com.settlebook.api.kernel;

import java.util.Locale;

/**
 * Pure zero-dependency password strength policy validator aligned with Korean PIPA Safety Measures
 * Article 5(5), KISA ISMS-P 2.5.3, and NIST SP 800-63B-4.
 */
public final class PasswordPolicyValidator {

	public static final int MIN_PASSWORD_LENGTH = 8;
	public static final int MIN_TWO_CLASS_PASSWORD_LENGTH = 10;
	public static final int MAX_PASSWORD_LENGTH = 128;
	private static final int MAX_CONSECUTIVE_IDENTICAL_CHARS = 3;
	private static final int MIN_EMAIL_LOCAL_PART_FOR_REJECTION = 4;

	private PasswordPolicyValidator() {
	}

	/**
	 * Validates password strength against KISA / PIPA / NIST rules without leaking the password in error messages.
	 */
	public static void validateStrongPassword(String rawPassword, String accountEmail) {
		if (rawPassword == null || rawPassword.length() < MIN_PASSWORD_LENGTH) {
			throw new IllegalArgumentException(
				"Password must be at least " + MIN_PASSWORD_LENGTH + " characters long"
			);
		}
		if (rawPassword.length() > MAX_PASSWORD_LENGTH) {
			throw new IllegalArgumentException(
				"Password must not exceed " + MAX_PASSWORD_LENGTH + " characters"
			);
		}

		CharacterClassCount classes = scanCharactersAndRejectWeakSequences(rawPassword);
		int classCount = classes.distinctClassCount();
		boolean meetsThreeClassRule = classCount >= 3;
		boolean meetsTwoClassRule = classCount >= 2 && rawPassword.length() >= MIN_TWO_CLASS_PASSWORD_LENGTH;
		if (!meetsThreeClassRule && !meetsTwoClassRule) {
			throw new IllegalArgumentException(
				"Password must combine at least 3 character classes (8+ chars) or 2 classes (10+ chars)"
			);
		}

		rejectEmailLocalPartInclusion(rawPassword, accountEmail);
	}

	private static CharacterClassCount scanCharactersAndRejectWeakSequences(String rawPassword) {
		boolean hasUpper = false;
		boolean hasLower = false;
		boolean hasDigit = false;
		boolean hasSpecial = false;
		int consecutiveIdentical = 1;
		char previousLower = 0;

		for (int i = 0; i < rawPassword.length(); i++) {
			char ch = rawPassword.charAt(i);
			if (Character.isWhitespace(ch) || Character.isISOControl(ch)) {
				throw new IllegalArgumentException("Password must not contain whitespace or control characters");
			}

			char normalized = Character.toLowerCase(ch);
			if (i > 0 && normalized == previousLower) {
				consecutiveIdentical += 1;
				if (consecutiveIdentical > MAX_CONSECUTIVE_IDENTICAL_CHARS) {
					throw new IllegalArgumentException(
						"Password must not contain 4 or more consecutive identical characters"
					);
				}
			} else {
				consecutiveIdentical = 1;
			}
			previousLower = normalized;

			if (Character.isUpperCase(ch)) {
				hasUpper = true;
			} else if (Character.isLowerCase(ch)) {
				hasLower = true;
			} else if (Character.isDigit(ch)) {
				hasDigit = true;
			} else {
				hasSpecial = true;
			}
		}
		return new CharacterClassCount(hasUpper, hasLower, hasDigit, hasSpecial);
	}

	private static void rejectEmailLocalPartInclusion(String rawPassword, String accountEmail) {
		if (accountEmail == null || accountEmail.isBlank()) {
			return;
		}
		int atIndex = accountEmail.indexOf('@');
		if (atIndex < MIN_EMAIL_LOCAL_PART_FOR_REJECTION) {
			return;
		}
		String localPart = accountEmail.substring(0, atIndex).trim().toLowerCase(Locale.ROOT);
		if (localPart.length() >= MIN_EMAIL_LOCAL_PART_FOR_REJECTION
			&& rawPassword.toLowerCase(Locale.ROOT).contains(localPart)) {
			throw new IllegalArgumentException("Password must not contain the account email identifier");
		}
	}

	private record CharacterClassCount(boolean hasUpper, boolean hasLower, boolean hasDigit, boolean hasSpecial) {
		int distinctClassCount() {
			return (hasUpper ? 1 : 0) + (hasLower ? 1 : 0) + (hasDigit ? 1 : 0) + (hasSpecial ? 1 : 0);
		}
	}
}
