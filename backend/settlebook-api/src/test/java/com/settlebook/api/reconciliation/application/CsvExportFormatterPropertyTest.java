// ---
// title: settlebook-api/test/reconciliation/application/CsvExportFormatterPropertyTest
// description: 'CsvExportFormatter의 UTF-8 BOM·RFC 4180 이스케이프·OWASP CSV 수식 주입 방어 QuickTheories 속성 기반 및 PIT 변이 사멸 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-24'
// ---
// [왜] CSV 내보내기 직렬화기가 임의의 한글·쉼표·큰따옴표·개행 및 수식 시작 문자(=, +, -, @, 탭, CR, LF, 선두 공백 뒤 수식) 조합에서도
//   RFC 4180 규격과 OWASP 수식 주입 중화 불변식을 항상 지키는지 속성 기반·변이 테스트로 검증해야 한다.
// [동작] QuickTheories 500회 무작위 문자열 생성 + 위험 접두어 전수 분할 테스트 + 일별 정산/원장 CSV 포맷 경계값 검증을 수행한다.
// [확인] ./gradlew :settlebook-api:test --tests CsvExportFormatterPropertyTest :settlebook-api:pitest
// [한계] 메모리 내 바이트 배열 직렬화 계층만 검증하며 HTTP Content-Disposition 헤더는 통합 테스트가 담당한다.

package com.settlebook.api.reconciliation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.quicktheories.QuickTheory.qt;
import static org.quicktheories.generators.SourceDSL.integers;
import static org.quicktheories.generators.SourceDSL.strings;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsvExportFormatterPropertyTest {

	private static final long FIXED_SEED = 20261220L;
	private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
	private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
	private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 20, 3, 0, 0, 0, ZoneOffset.UTC);

	@ParameterizedTest
	@ValueSource(strings = {"=1+1", "+CMD|' /C calc'", "-2+3", "@SUM(A1:A2)", "\t=1", "\r=1", "\n=1", " =1+1"})
	void neutralizesEveryOwaspFormulaInjectionPrefix(String dangerous) {
		String escaped = CsvExportFormatter.escapeText(dangerous);
		String unquoted = escaped.startsWith("\"") && escaped.endsWith("\"")
			? escaped.substring(1, escaped.length() - 1).replace("\"\"", "\"")
			: escaped;
		assertThat(unquoted).startsWith("'" + dangerous);
	}

	@Test
	void escapeTextHandlesNullEmptyAndRfc4180SpecialChars() {
		assertThat(CsvExportFormatter.escapeText(null)).isEmpty();
		assertThat(CsvExportFormatter.escapeText("")).isEmpty();
		assertThat(CsvExportFormatter.escapeText("강남점")).isEqualTo("강남점");
		assertThat(CsvExportFormatter.escapeText("강남,서초")).isEqualTo("\"강남,서초\"");
		assertThat(CsvExportFormatter.escapeText("강남\"본점\"")).isEqualTo("\"강남\"\"본점\"\"\"");
		assertThat(CsvExportFormatter.escapeText("line1\nline2")).isEqualTo("\"line1\nline2\"");
		assertThat(CsvExportFormatter.escapeText("line1\rline2")).isEqualTo("\"line1\rline2\"");
	}

	@Test
	void quickTheoriesVerifiesNoDangerousFormulaPrefixSurvivesUnescaped() {
		String prefixes = "=+ -@\t\rABC가나다,\"\n";
		qt()
			.withFixedSeed(FIXED_SEED)
			.withExamples(500)
			.forAll(
				integers().between(0, prefixes.length() - 1),
				strings().basicLatinAlphabet().ofLengthBetween(0, 32)
			)
			.checkAssert((prefixIdx, suffix) -> {
				char first = prefixes.charAt(prefixIdx);
				String input = first + suffix;
				String escaped = CsvExportFormatter.escapeText(input);
				String afterLeadingSpaces = input.replaceFirst("^ +", "");
				char effectiveFirst = afterLeadingSpaces.isEmpty() ? '\0' : afterLeadingSpaces.charAt(0);
				boolean dangerous = effectiveFirst == '=' || effectiveFirst == '+' || effectiveFirst == '-'
					|| effectiveFirst == '@' || effectiveFirst == '\t' || effectiveFirst == '\r' || effectiveFirst == '\n';
				String unquoted = escaped.startsWith("\"") && escaped.endsWith("\"")
					? escaped.substring(1, escaped.length() - 1).replace("\"\"", "\"")
					: escaped;
				if (dangerous) {
					assertThat(unquoted).startsWith("'");
				} else {
					assertThat(unquoted).isEqualTo(input);
				}
				if (input.contains(",") || input.contains("\"") || input.contains("\n") || input.contains("\r")) {
					assertThat(escaped).startsWith("\"").endsWith("\"");
				}
			});
	}

	@Test
	void formatsDailySettlementsAndLedgersWithBomCrlfAndExactColumns() {
		var row = new SettlementReportService.DailySettlementView(
			ID, ID, "CK-1", "=HYPERLINK(\"x\",\"강남,1호점\")", DAY, "BAEMIN_SIM",
			10, 1, 100_000L, 6_800L, 3_000L, 3_000L, 500L, 200L, 9_091L, 80_000L
		);
		String dailyCsv = new String(CsvExportFormatter.formatDailySettlements(List.of(row)), StandardCharsets.UTF_8);
		assertThat(dailyCsv).startsWith("\uFEFFbusinessDate,storeCode,storeName,platformCode,orderCount,cancelledCount,"
			+ "grossSalesKrw,platformFeeKrw,royaltyFeeKrw,deliveryFeeKrw,couponHqKrw,couponStoreKrw,vatAmountKrw,netSettlementKrw\r\n");
		assertThat(dailyCsv).contains("2026-12-20,CK-1,\"'=HYPERLINK(\"\"x\"\",\"\"강남,1호점\"\")\",BAEMIN_SIM,10,1,"
			+ "100000,6800,3000,3000,500,200,9091,80000\r\n");

		var l1 = new SettlementReportService.LedgerLineView((short) 1, "DEBIT", "1080", "미수금", 10_000L, "+메모");
		var l2 = new SettlementReportService.LedgerLineView((short) 2, "CREDIT", "4010", "매출", 10_000L, null);
		var entry = new SettlementReportService.LedgerEntryView(
			ID, ID, DAY, 2, "ADJUSTMENT", null, 10_000L, 10_000L, "@보정,적요", NOW, List.of(l1, l2)
		);
		String ledgerCsv = new String(CsvExportFormatter.formatLedgerEntries(List.of(entry)), StandardCharsets.UTF_8);
		assertThat(ledgerCsv).startsWith("\uFEFFbusinessDate,ledgerEntryId,storeId,entryType,ruleVersion,postedAt,"
			+ "lineNo,entrySide,accountCode,accountName,amountKrw,description,memo\r\n");
		assertThat(ledgerCsv).contains(",1,DEBIT,1080,미수금,10000,\"'@보정,적요\",'+메모\r\n");
		assertThat(ledgerCsv).contains(",2,CREDIT,4010,매출,10000,\"'@보정,적요\",\r\n");
	}
}
