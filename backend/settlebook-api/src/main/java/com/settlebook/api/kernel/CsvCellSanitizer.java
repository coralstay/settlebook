// ---
// title: settlebook-api/kernel/CsvCellSanitizer
// description: 'RFC 4180 CSV 인용과 OWASP 스프레드시트 수식 주입(=, +, -, @, TAB, CR) 무력화를 수행하는 순수 공유 커널'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-23'
// ---
// [왜] 정산 집계·원장 CSV 내보내기(reconciliation)와 보안 감사 로그 CSV 내보내기(audit)가 수식 주입 방어와
//   RFC 4180 이스케이프 규칙을 모듈 순환 의존 없이 동일하게 적용해야 한다.
// [동작] 입력: 임의 셀 문자열(null 허용) → 처리: 선두 공백 이후 위험 문자(=, +, -, @, \t, \r, \n)가 나타나면
//   작은따옴표(') 접두사로 무력화하고 쉼표·따옴표·개행 포함 시 RFC 4180 큰따옴표 이스케이프 적용 → 출력: 안전한 CSV 셀.
// [확인] CsvExportFormatterPropertyTest(PIT 변이 테스트 포함) 및 ComplianceHardeningIntegrationTest로 검증한다.
// [한계] UTF-8 BOM(\uFEFF) 접두와 CRLF 행 결합은 각 도메인 CSV 포매터가 담당한다.

package com.settlebook.api.kernel;

/**
 * Pure RFC 4180 CSV cell escaping and OWASP CSV formula-injection neutralization utility.
 */
public final class CsvCellSanitizer {

	public static final String UTF8_BOM = "\uFEFF";
	private static final String DANGEROUS_LEADING_CHARS = "=+-@\t\r\n";

	private CsvCellSanitizer() {
	}

	/**
	 * Neutralizes spreadsheet formula prefixes (=, +, -, @, TAB, CR, LF) and applies RFC 4180 quoting.
	 */
	public static String escapeCell(String rawValue) {
		if (rawValue == null || rawValue.isEmpty()) {
			return "";
		}
		String safeValue = neutralizeFormulaPrefix(rawValue);
		if (!containsQuotingChar(safeValue)) {
			return safeValue;
		}
		return "\"" + safeValue.replace("\"", "\"\"") + "\"";
	}

	private static boolean containsQuotingChar(String value) {
		return value.indexOf(',') >= 0
			|| value.indexOf('"') >= 0
			|| value.indexOf('\r') >= 0
			|| value.indexOf('\n') >= 0;
	}

	private static String neutralizeFormulaPrefix(String value) {
		char first = value.charAt(0);
		if (isDangerousLeadingChar(first)) {
			return "'" + value;
		}
		int firstNonSpace = 0;
		while (firstNonSpace < value.length() && isIgnorableLeadingSpace(value.charAt(firstNonSpace))) {
			firstNonSpace++;
		}
		if (firstNonSpace < value.length() && isDangerousLeadingChar(value.charAt(firstNonSpace))) {
			return "'" + value;
		}
		return value;
	}

	private static boolean isIgnorableLeadingSpace(char ch) {
		return ch == ' ' || ch == '\u00A0' || ch == '\uFEFF' || Character.isWhitespace(ch);
	}

	private static boolean isDangerousLeadingChar(char ch) {
		return DANGEROUS_LEADING_CHARS.indexOf(ch) >= 0;
	}
}
