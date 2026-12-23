// ---
// title: settlebook-api/kernel/PasswordPolicyValidator
// description: '개인정보의 안전성 확보조치 기준 제5조·ISMS-P 2.5.3·NIST SP 800-63B-4 비밀번호 강도·순차문자·오프라인 흔한 비밀번호 검증 순수 공유 커널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-23'
// ---
// [왜] 신규 사용자 생성(admin 패키지)과 자가 비밀번호 변경(security 패키지)이 동일한 KISA·NIST 비밀번호 규칙을
//   모듈 순환 의존 없이 단일 정본으로 공유하고, 유출 빈도가 높은 흔한 비밀번호와 순차 문자열·키보드 배열을 차단해야 한다.
// [동작] 입력: 평문 비밀번호·계정 이메일(선택) → 처리: 길이(8~128자), 공백·제어문자 금지, 4연속 동일 문자 금지,
//   4연속 오름/내림차순 영숫자(1234·abcd 등) 및 키보드 배열(qwer·asdf·zxcv) 금지, 오프라인 흔한 비밀번호 사전 차단,
//   문자 종류 조합(3종류 이상 8자+ 또는 2종류 이상 10자+), 이메일 로컬부(4자+) 포함 차단을 순수 자바로 검사 →
//   출력: 위반 시 IllegalArgumentException 발생, 통과 시 정상 반환.
// [확인] AdminSecretMaskerPropertyTest(PIT 변이 테스트 포함) 및 ComplianceHardeningIntegrationTest로 검증한다.
// [한계] 외부 유출 비밀번호 사전(HIBP 등) 원격 조회는 오프라인 경계 밖으로 제외하고 핵심 오프라인 차단 목록으로 대체한다.

package com.settlebook.api.kernel;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure zero-dependency password strength policy validator aligned with Korean PIPA Safety Measures
 * Article 5(5), KISA ISMS-P 2.5.3, and NIST SP 800-63B-4.
 */
public final class PasswordPolicyValidator {

	public static final int MIN_PASSWORD_LENGTH = 8;
	public static final int MIN_TWO_CLASS_PASSWORD_LENGTH = 10;
	public static final int MAX_PASSWORD_LENGTH = 128;
	private static final int MAX_CONSECUTIVE_IDENTICAL_CHARS = 3;
	private static final int MAX_SEQUENTIAL_RUN_LENGTH = 3;
	private static final int MIN_EMAIL_LOCAL_PART_FOR_REJECTION = 4;

	// Offline NIST SP 800-63B-4 compromised / default password denylist (lowercased exact matches)
	private static final Set<String> COMMON_COMPROMISED_PASSWORDS = Set.of(
		"password1", "password1!", "password12", "password123", "password123!", "p@ssw0rd", "p@ssword1",
		"qwerty123", "qwer1234", "qwer1234!", "admin123", "admin1234", "admin1234!", "administrator1",
		"welcome1", "welcome123", "welcome1!", "letmein123", "changeme1", "changeme1!", "1q2w3e4r",
		"1q2w3e4r!", "zaq12wsx", "iloveyou1", "abc12345", "abcd1234", "settlebook1", "settlebook123"
	);

	// 4-character QWERTY keyboard walk patterns (forward and reverse)
	private static final List<String> KEYBOARD_WALK_PATTERNS = List.of(
		"qwer", "wert", "erty", "rtyu", "tyui", "yuio", "uiop",
		"asdf", "sdfg", "dfgh", "fghj", "ghjk", "hjkl",
		"zxcv", "xcvb", "cvbn", "vbnm",
		"rewq", "fdsa", "vcxz"
	);

	private PasswordPolicyValidator() {
	}

	/**
	 * Validates password strength against KISA / PIPA / NIST rules without leaking the password in error messages.
	 */
	public static void validateStrongPassword(String rawPassword, String accountEmail) {
		validatePasswordLength(rawPassword);

		CharacterClassCount classes = scanCharactersAndRejectWeakSequences(rawPassword);
		int classCount = classes.distinctClassCount();
		boolean meetsClassPolicy = classCount >= 3
			|| (classCount >= 2 && rawPassword.length() >= MIN_TWO_CLASS_PASSWORD_LENGTH);
		if (!meetsClassPolicy) {
			throw new IllegalArgumentException(
				"Password must combine at least 3 character classes (8+ chars) or 2 classes (10+ chars)"
			);
		}

		rejectCompromisedAndKeyboardPatterns(rawPassword);
		rejectEmailLocalPartInclusion(rawPassword, accountEmail);
	}

	private static void validatePasswordLength(String rawPassword) {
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
	}

	private static CharacterClassCount scanCharactersAndRejectWeakSequences(String rawPassword) {
		boolean hasUpper = false;
		boolean hasLower = false;
		boolean hasDigit = false;
		boolean hasSpecial = false;
		SequenceRunState runState = SequenceRunState.initial();

		for (int charIndex = 0; charIndex < rawPassword.length(); charIndex++) {
			char currentChar = rawPassword.charAt(charIndex);
			rejectWhitespaceOrControl(currentChar);
			runState = advanceAndRejectWeakRun(runState, charIndex, Character.toLowerCase(currentChar));

			if (Character.isUpperCase(currentChar)) {
				hasUpper = true;
			} else if (Character.isLowerCase(currentChar)) {
				hasLower = true;
			} else if (Character.isDigit(currentChar)) {
				hasDigit = true;
			} else {
				hasSpecial = true;
			}
		}
		return new CharacterClassCount(hasUpper, hasLower, hasDigit, hasSpecial);
	}

	private static void rejectWhitespaceOrControl(char currentChar) {
		if (Character.isWhitespace(currentChar) || Character.isISOControl(currentChar)) {
			throw new IllegalArgumentException("Password must not contain whitespace or control characters");
		}
	}

	private static SequenceRunState advanceAndRejectWeakRun(
		SequenceRunState previousState,
		int charIndex,
		char normalizedChar
	) {
		if (charIndex == 0) {
			return new SequenceRunState(normalizedChar, 1, 1, 1);
		}
		char previousChar = previousState.previousLowerChar();
		int consecutiveIdentical = nextIdenticalRun(previousChar, normalizedChar, previousState.consecutiveIdentical());
		if (consecutiveIdentical > MAX_CONSECUTIVE_IDENTICAL_CHARS) {
			throw new IllegalArgumentException(
				"Password must not contain 4 or more consecutive identical characters"
			);
		}
		int ascendingRun = nextSequentialRun(previousChar, normalizedChar, 1, previousState.ascendingRun());
		int descendingRun = nextSequentialRun(previousChar, normalizedChar, -1, previousState.descendingRun());
		if (ascendingRun > MAX_SEQUENTIAL_RUN_LENGTH || descendingRun > MAX_SEQUENTIAL_RUN_LENGTH) {
			throw new IllegalArgumentException(
				"Password must not contain 4 or more sequential characters"
			);
		}
		return new SequenceRunState(normalizedChar, consecutiveIdentical, ascendingRun, descendingRun);
	}

	private static int nextIdenticalRun(char previousChar, char currentChar, int previousRun) {
		return currentChar == previousChar ? previousRun + 1 : 1;
	}

	private static int nextSequentialRun(char previousChar, char currentChar, int step, int previousRun) {
		boolean sequential = isAsciiAlphanumeric(previousChar)
			&& isAsciiAlphanumeric(currentChar)
			&& currentChar == previousChar + step;
		return sequential ? previousRun + 1 : 1;
	}

	private record SequenceRunState(
		char previousLowerChar,
		int consecutiveIdentical,
		int ascendingRun,
		int descendingRun
	) {
		static SequenceRunState initial() {
			return new SequenceRunState((char) 0, 1, 1, 1);
		}
	}

	private static void rejectCompromisedAndKeyboardPatterns(String rawPassword) {
		String lowered = rawPassword.toLowerCase(Locale.ROOT);
		if (COMMON_COMPROMISED_PASSWORDS.contains(lowered)) {
			throw new IllegalArgumentException("Password appears on the common compromised password denylist");
		}
		for (String pattern : KEYBOARD_WALK_PATTERNS) {
			if (lowered.contains(pattern)) {
				throw new IllegalArgumentException("Password must not contain sequential keyboard patterns");
			}
		}
	}

	private static boolean isAsciiAlphanumeric(char ch) {
		return (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9');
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
