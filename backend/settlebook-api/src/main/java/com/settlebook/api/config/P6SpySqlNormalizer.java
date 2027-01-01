// ---
// title: settlebook-api/config/P6SpySqlNormalizer
// description: '바인딩 파라미터 비노출 SQL 템플릿 정규화·리터럴 마스킹·쿼리 분류·테이블 추출·위험 패턴 탐지 및 JSONL 직렬화 순수 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] P6Spy가 바인딩 값을 그대로 기록하면 개인정보(이메일·해시·비밀키)와 CWE-117 로그 위조가 발생하므로,
//   준비된 SQL 템플릿(?)만 정규화·리터럴 마스킹하고 CTE·RLS 배관·위험 패턴을 결정론적으로 분류해야 한다.
// [동작] SQL 주석 제거·공백 압축·비허용 문자열 리터럴 '[REDACTED]' 치환·CWE-117 정제 후 쿼리 유형(RLS_PLUMBING/DDL/CUD/SELECT),
//   대상 테이블, 3종 위험 패턴(OFFSET_PAGINATION/SELECT_STAR/IMMUTABLE_TABLE_MUTATION), SHA-256 지문, JSONL 문자열을 생성한다.
// [확인] P6SpySqlObservabilityIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 정규식 기반 정적 SQL 분류기이므로 복잡한 동적 PL/pgSQL 함수 내부의 간접 테이블 변경은 DB 불변 트리거가 최종 차단한다.

package com.settlebook.api.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure static normalizer, redactor, anomaly detector, and JSONL serializer for parameter-free P6Spy templates.
 */
public final class P6SpySqlNormalizer {

	private static final int MAX_SQL_TEMPLATE_CHARS = 1000;
	private static final int MAX_EXTRACTED_TABLES = 8;
	private static final Pattern BLOCK_COMMENT_PATTERN = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
	private static final Pattern LINE_COMMENT_PATTERN = Pattern.compile("--[^\\r\\n]*");
	private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
	private static final Pattern SINGLE_QUOTED_LITERAL_PATTERN = Pattern.compile("'(?:''|[^'])*'");
	private static final Pattern TABLE_REFERENCE_PATTERN = Pattern.compile(
		"\\b(?:FROM|JOIN|INTO|UPDATE)\\s+(?:ONLY\\s+)?(?:\"public\"\\.|public\\.)?\"?([a-zA-Z_][a-zA-Z0-9_]*)\"?",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern OFFSET_PATTERN = Pattern.compile("\\bOFFSET\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern SELECT_STAR_PATTERN = Pattern.compile("\\bSELECT\\s+(?:[a-zA-Z0-9_]+\\.)?\\*", Pattern.CASE_INSENSITIVE);
	private static final Pattern CUD_VERB_PATTERN = Pattern.compile("\\b(INSERT|UPDATE|DELETE|MERGE)\\b", Pattern.CASE_INSENSITIVE);

	private static final Set<String> SAFE_CONFIG_LITERALS = Set.of(
		"app.current_tenant_id",
		"statement_timeout",
		"lock_timeout",
		"idle_in_transaction_session_timeout",
		"app.allow_ux_retention_purge",
		"true",
		"false"
	);

	private static final Set<String> IMMUTABLE_AUDIT_TABLES = Set.of(
		"ledger_entries",
		"ledger_lines",
		"raw_delivery_events",
		"security_audit_logs",
		"order_refund_events",
		"order_cancellation_events",
		"accounting_periods",
		"external_reconciliation_diffs",
		"voucher_ledger_links",
		"tenant_settlement_rules",
		"reconciliation_runs"
	);

	private P6SpySqlNormalizer() {
	}

	public static String sanitizePreparedSql(String rawPreparedSql) {
		if (rawPreparedSql == null || rawPreparedSql.isBlank()) {
			return "";
		}
		String noBlockComments = BLOCK_COMMENT_PATTERN.matcher(rawPreparedSql).replaceAll(" ");
		String noComments = LINE_COMMENT_PATTERN.matcher(noBlockComments).replaceAll(" ");
		String collapsed = WHITESPACE_PATTERN.matcher(noComments).replaceAll(" ").trim();
		String redacted = redactStringLiterals(collapsed);
		String controlSafe = stripControlChars(redacted);
		if (controlSafe.length() > MAX_SQL_TEMPLATE_CHARS) {
			return controlSafe.substring(0, MAX_SQL_TEMPLATE_CHARS) + "...";
		}
		return controlSafe;
	}

	public static boolean isIgnorableHeartbeatSql(String normalizedSql) {
		if (normalizedSql.isBlank()) {
			return true;
		}
		String upper = normalizedSql.toUpperCase(Locale.ROOT);
		return "SELECT 1".equals(upper) || "SELECT 1;".equals(upper) || upper.startsWith("SHOW ");
	}

	public static String classifyQueryType(String normalizedSql) {
		String upper = normalizedSql.toUpperCase(Locale.ROOT);
		if (isRlsPlumbing(upper)) {
			return "RLS_PLUMBING";
		}
		if (upper.startsWith("CREATE ") || upper.startsWith("ALTER ") || upper.startsWith("DROP ") || upper.startsWith("TRUNCATE ")) {
			return "DDL";
		}
		if (CUD_VERB_PATTERN.matcher(upper).find()) {
			return "CUD";
		}
		return "SELECT";
	}

	public static List<String> extractTableNames(String normalizedSql) {
		Set<String> tables = new LinkedHashSet<>();
		Matcher matcher = TABLE_REFERENCE_PATTERN.matcher(normalizedSql);
		while (matcher.find() && tables.size() < MAX_EXTRACTED_TABLES) {
			String candidate = matcher.group(1).toLowerCase(Locale.ROOT);
			if (!candidate.equals("lateral") && !candidate.equals("unnest") && !candidate.equals("generate_series")) {
				tables.add(candidate);
			}
		}
		return List.copyOf(tables);
	}

	public static List<String> detectUnsafePatterns(String normalizedSql, String queryType, List<String> tables) {
		List<String> patterns = new ArrayList<>();
		if (OFFSET_PATTERN.matcher(normalizedSql).find()) {
			patterns.add("OFFSET_PAGINATION");
		}
		if (SELECT_STAR_PATTERN.matcher(normalizedSql).find()) {
			patterns.add("SELECT_STAR");
		}
		if ("CUD".equals(queryType) && targetsImmutableMutation(normalizedSql, tables)) {
			patterns.add("IMMUTABLE_TABLE_MUTATION");
		}
		return List.copyOf(patterns);
	}

	public static String sha256Short(String normalizedSql) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hashBytes = digest.digest(normalizedSql.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hashBytes).substring(0, 16);
		} catch (NoSuchAlgorithmException impossible) {
			throw new IllegalStateException("SHA-256 unavailable", impossible);
		}
	}

	public static String toJsonLine(P6SpySqlTelemetryRegistry.P6SpySqlRecord record) {
		StringBuilder builder = new StringBuilder(256);
		builder.append("{\"ts\":\"").append(escapeJson(record.timestampUtc())).append("\"");
		builder.append(",\"event\":\"").append(record.hasAnomalies() ? "p6spy_sql_anomaly" : "p6spy_sql_query").append("\"");
		builder.append(",\"traceId\":\"").append(escapeJson(record.traceId())).append("\"");
		builder.append(",\"tenantId\":\"").append(escapeJson(record.tenantId())).append("\"");
		builder.append(",\"type\":\"").append(escapeJson(record.queryType())).append("\"");
		builder.append(",\"sqlHash\":\"").append(escapeJson(record.sqlHash())).append("\"");
		builder.append(",\"ms\":").append(record.elapsedMillis());
		builder.append(",\"requestRepeatCount\":").append(record.requestRepeatCount());
		builder.append(",\"sqlState\":\"").append(escapeJson(record.sqlState())).append("\"");
		builder.append(",\"tables\":");
		appendJsonStringArray(builder, record.tables());
		builder.append(",\"anomalies\":");
		appendJsonStringArray(builder, record.anomalies());
		builder.append(",\"preparedSql\":\"").append(escapeJson(record.preparedSql())).append("\"}");
		return builder.toString();
	}

	private static boolean isRlsPlumbing(String upperSql) {
		return upperSql.contains("SET_CONFIG(")
			|| upperSql.contains("PG_ADVISORY_XACT_LOCK")
			|| upperSql.startsWith("SET LOCAL ")
			|| upperSql.startsWith("SET ROLE ")
			|| upperSql.startsWith("RESET ");
	}

	private static boolean targetsImmutableMutation(String normalizedSql, List<String> tables) {
		String upper = normalizedSql.toUpperCase(Locale.ROOT);
		boolean isUpdateOrDelete = upper.contains("UPDATE ") || upper.contains("DELETE ");
		if (!isUpdateOrDelete) {
			return false;
		}
		for (String table : tables) {
			if (isImmutableTable(table)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isImmutableTable(String tableName) {
		if (IMMUTABLE_AUDIT_TABLES.contains(tableName)) {
			return true;
		}
		return tableName.startsWith("ledger_entries_")
			|| tableName.startsWith("ledger_lines_")
			|| tableName.startsWith("raw_delivery_events_");
	}

	private static String redactStringLiterals(String sqlText) {
		Matcher matcher = SINGLE_QUOTED_LITERAL_PATTERN.matcher(sqlText);
		StringBuilder result = new StringBuilder(sqlText.length());
		while (matcher.find()) {
			String literal = matcher.group();
			String inner = literal.substring(1, literal.length() - 1).toLowerCase(Locale.ROOT);
			String replacement = SAFE_CONFIG_LITERALS.contains(inner) ? literal : "'[REDACTED]'";
			matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
		}
		matcher.appendTail(result);
		return result.toString();
	}

	private static String stripControlChars(String value) {
		StringBuilder builder = new StringBuilder(value.length());
		for (int index = 0; index < value.length(); index++) {
			char current = value.charAt(index);
			if (Character.isISOControl(current) || current == '\u0085' || current == '\u2028' || current == '\u2029') {
				builder.append(' ');
			} else {
				builder.append(current);
			}
		}
		return builder.toString();
	}

	private static void appendJsonStringArray(StringBuilder builder, List<String> items) {
		builder.append('[');
		for (int index = 0; index < items.size(); index++) {
			if (index > 0) {
				builder.append(',');
			}
			builder.append('"').append(escapeJson(items.get(index))).append('"');
		}
		builder.append(']');
	}

	private static String escapeJson(String rawValue) {
		if (rawValue == null) {
			return "";
		}
		StringBuilder escaped = new StringBuilder(rawValue.length() + 8);
		for (int index = 0; index < rawValue.length(); index++) {
			char current = rawValue.charAt(index);
			appendEscapedJsonChar(escaped, current);
		}
		return escaped.toString();
	}

	private static void appendEscapedJsonChar(StringBuilder escaped, char current) {
		if (current == '"') {
			escaped.append("\\\"");
		} else if (current == '\\') {
			escaped.append("\\\\");
		} else if (Character.isISOControl(current)) {
			escaped.append(' ');
		} else {
			escaped.append(current);
		}
	}
}
