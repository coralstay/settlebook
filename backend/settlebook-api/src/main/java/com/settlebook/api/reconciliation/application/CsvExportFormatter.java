// ---
// title: settlebook-api/reconciliation/application/CsvExportFormatter
// description: '일별 정산 집계 및 복식부기 원장 분개 행을 UTF-8 BOM·RFC 4180·OWASP 수식 주입 방어 CSV로 직렬화하는 순수 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 재무·세무 담당자가 정산 집계와 복식부기 원장을 Excel/회계 프로그램으로 내려받을 때 한글 깨짐(BOM 누락)과
//   악의적 매장명·적요 문자열(=, +, -, @ 시작)에 의한 CSV 수식 주입(DDE) 공격을 동시에 차단해야 한다.
// [동작] UTF-8 BOM(\uFEFF)을 선두에 붙이고 텍스트 셀은 수식 시작 문자(=, +, -, @, 탭, 개행)를 작은따옴표(')로
//   중화한 뒤 RFC 4180 규격으로 큰따옴표 이스케이프해 UTF-8 바이트 배열을 반환한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest로 한글 BOM·수식 주입 방어·행 수 일치를 검증한다.
// [한계] 메모리 내 문자열 조립 방식이므로 단일 호출 행 수는 서비스 측 상한(일별 정산 500행, 원장 2,000전표)으로 제한한다.

package com.settlebook.api.reconciliation.application;

import com.settlebook.api.kernel.CsvCellSanitizer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import lombok.experimental.UtilityClass;

/**
 * Pure zero-I/O RFC 4180 CSV serializer with UTF-8 BOM and OWASP CSV formula injection neutralization.
 */
@UtilityClass
public class CsvExportFormatter {

	private static final String CRLF = "\r\n";

	public static byte[] formatDailySettlements(List<SettlementReportService.DailySettlementView> rows) {
		StringBuilder csvBuilder = new StringBuilder(CsvCellSanitizer.UTF8_BOM);
		csvBuilder.append("businessDate,storeCode,storeName,platformCode,orderCount,cancelledCount,")
			.append("grossSalesKrw,platformFeeKrw,royaltyFeeKrw,deliveryFeeKrw,")
			.append("couponHqKrw,couponStoreKrw,vatAmountKrw,netSettlementKrw")
			.append(CRLF);
		for (SettlementReportService.DailySettlementView settlementRow : rows) {
			csvBuilder.append(settlementRow.businessDate()).append(',')
				.append(escapeText(settlementRow.storeCode())).append(',')
				.append(escapeText(settlementRow.storeName())).append(',')
				.append(escapeText(settlementRow.platformCode())).append(',')
				.append(settlementRow.orderCount()).append(',')
				.append(settlementRow.cancelledCount()).append(',')
				.append(settlementRow.grossSalesKrw()).append(',')
				.append(settlementRow.platformFeeKrw()).append(',')
				.append(settlementRow.royaltyFeeKrw()).append(',')
				.append(settlementRow.deliveryFeeKrw()).append(',')
				.append(settlementRow.couponHqKrw()).append(',')
				.append(settlementRow.couponStoreKrw()).append(',')
				.append(settlementRow.vatAmountKrw()).append(',')
				.append(settlementRow.netSettlementKrw())
				.append(CRLF);
		}
		return csvBuilder.toString().getBytes(StandardCharsets.UTF_8);
	}

	public static byte[] formatLedgerEntries(List<SettlementReportService.LedgerEntryView> entries) {
		StringBuilder csvBuilder = new StringBuilder(CsvCellSanitizer.UTF8_BOM);
		csvBuilder.append("businessDate,ledgerEntryId,storeId,entryType,ruleVersion,postedAt,")
			.append("lineNo,entrySide,accountCode,accountName,amountKrw,description,memo")
			.append(CRLF);
		for (SettlementReportService.LedgerEntryView entry : entries) {
			for (SettlementReportService.LedgerLineView line : entry.lines()) {
				csvBuilder.append(entry.businessDate()).append(',')
					.append(entry.id()).append(',')
					.append(entry.storeId()).append(',')
					.append(escapeText(entry.entryType())).append(',')
					.append(entry.ruleVersion()).append(',')
					.append(entry.postedAt()).append(',')
					.append(line.lineNo()).append(',')
					.append(escapeText(line.entrySide())).append(',')
					.append(escapeText(line.accountCode())).append(',')
					.append(escapeText(line.accountName())).append(',')
					.append(line.amountKrw()).append(',')
					.append(escapeText(entry.description())).append(',')
					.append(escapeText(line.memo()))
					.append(CRLF);
			}
		}
		return csvBuilder.toString().getBytes(StandardCharsets.UTF_8);
	}

	static String escapeText(String raw) {
		return CsvCellSanitizer.escapeCell(raw);
	}
}
