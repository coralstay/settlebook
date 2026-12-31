// ---
// title: settlebook-api/kernel/LogSanitizer
// description: 'CWE-117 로그 위조(CRLF·유니코드 줄 구분자·제어 문자)를 차단하는 순수 JDK 로그 문자열 정제 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] 보안 필터·전역 예외 처리기·Pub/Sub 소비자가 비신뢰 요청 경로·예외 메시지·헤더 값을 평문 로그로 남길 때
//   \r/\n 및 유니코드 줄 구분자(\u0085, \u2028, \u2029)가 로그 줄을 위조(CWE-117)할 수 있다.
// [동작] 입력 문자열에서 제어 문자·줄바꿈·탭·유니코드 줄 구분자를 공백 또는 밑줄로 치환하고 최대 256자로 절단해 반환한다.
// [확인] Strategy020304SecurityConcurrencyRegressionIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 로그 포맷팅 단계의 개행 위조만 차단하며 비밀값 마스킹은 각 도메인 마스커에 위임한다.

package com.settlebook.api.kernel;

/**
 * Pure-JDK log value sanitizer neutralizing CWE-117 line forging (CRLF, tabs, ISO controls, Unicode line separators).
 */
public final class LogSanitizer {

	private static final int MAX_LOG_VALUE_LENGTH = 256;

	private LogSanitizer() {
	}

	public static String sanitize(String rawValue) {
		if (rawValue == null || rawValue.isEmpty()) {
			return "-";
		}
		int limit = Math.min(rawValue.length(), MAX_LOG_VALUE_LENGTH);
		StringBuilder sanitizedBuilder = new StringBuilder(limit);
		for (int charIndex = 0; charIndex < limit; charIndex++) {
			char currentChar = rawValue.charAt(charIndex);
			if (isLineOrControlChar(currentChar)) {
				sanitizedBuilder.append('_');
			} else {
				sanitizedBuilder.append(currentChar);
			}
		}
		if (rawValue.length() > MAX_LOG_VALUE_LENGTH) {
			sanitizedBuilder.append("...");
		}
		return sanitizedBuilder.toString();
	}

	private static boolean isLineOrControlChar(char candidateChar) {
		return Character.isISOControl(candidateChar) || isUnicodeLineSeparator(candidateChar);
	}

	private static boolean isUnicodeLineSeparator(char candidateChar) {
		return candidateChar == '\u0085'
			|| candidateChar == '\u2028'
			|| candidateChar == '\u2029';
	}
}
