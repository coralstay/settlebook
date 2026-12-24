// ---
// title: settlebook-api/analytics/application/UxAbReportCsvExporter
// description: 'UX A/B 실험 리포트를 UTF-8 BOM 및 수식 주입 방어 CSV 바이트로 직렬화하는 순수 헬퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] CSV 포맷팅 책임을 UxAnalyticsService에서 분리해 서비스 메서드 길이와 순환 복잡도를 낮춰야 한다.
// [동작] 변형별 메트릭, 통계 검정 결과, 상위 추적 요소, 경로별 참여도를 RFC 4180 + OWASP 수식 중화 CSV로 직렬화한다.
// [확인] UxAnalyticsIntegrationTest로 검증한다.
// [한계] 단일 실험 리포트 기준 동기 UTF-8 바이트 배열을 생성한다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.kernel.CsvCellSanitizer;
import java.nio.charset.StandardCharsets;

final class UxAbReportCsvExporter {

	private static final String CSV_HEADER =
		"section,key,variant_or_group,sessions,page_views,clicks,conversions,"
			+ "conversion_rate_pct,scroll_75_rate_pct,rage_clicks,p95_lcp_ms,p95_inp_ms,detail\r\n";

	private UxAbReportCsvExporter() {
	}

	static byte[] format(UxAnalyticsViews.UxAbReportView abReport) {
		StringBuilder csvBuilder = new StringBuilder(1024);
		csvBuilder.append(CsvCellSanitizer.UTF8_BOM).append(CSV_HEADER);
		appendVariantRows(csvBuilder, abReport);
		appendStatTestRow(csvBuilder, abReport);
		appendElementRows(csvBuilder, abReport);
		appendRouteRows(csvBuilder, abReport);
		return csvBuilder.toString().getBytes(StandardCharsets.UTF_8);
	}

	private static void appendVariantRows(StringBuilder csvBuilder, UxAnalyticsViews.UxAbReportView abReport) {
		for (UxAnalyticsViews.AbVariantMetricsView variantMetrics : abReport.variants()) {
			String detail = "assignedExposures=" + variantMetrics.assignedExposures()
				+ ",viewedExposures=" + variantMetrics.viewedExposures()
				+ ",scroll25=" + variantMetrics.scrollDepth25RatePct()
				+ "%,scroll50=" + variantMetrics.scrollDepth50RatePct()
				+ "%,scroll100=" + variantMetrics.scrollDepth100RatePct() + "%";
			appendCsvRow(
				csvBuilder,
				"VARIANT",
				abReport.experimentKey(),
				variantMetrics.variant(),
				String.valueOf(variantMetrics.uniqueSessions()),
				String.valueOf(variantMetrics.pageViews()),
				String.valueOf(variantMetrics.uiClicks()),
				String.valueOf(variantMetrics.ctaConversions()),
				String.valueOf(variantMetrics.conversionRatePct()),
				String.valueOf(variantMetrics.scrollDepth75RatePct()),
				String.valueOf(variantMetrics.rageClicks()),
				variantMetrics.p95LcpMs() == null ? "" : String.valueOf(variantMetrics.p95LcpMs()),
				variantMetrics.p95InpMs() == null ? "" : String.valueOf(variantMetrics.p95InpMs()),
				detail
			);
		}
	}

	private static void appendStatTestRow(StringBuilder csvBuilder, UxAnalyticsViews.UxAbReportView abReport) {
		UxAnalyticsViews.AbStatisticalComparisonView comparison = abReport.comparison();
		String detail = "verdict=" + comparison.verdict()
			+ ";z=" + comparison.zScore()
			+ ";p=" + comparison.pValue()
			+ ";ci95=[" + comparison.confidenceInterval95LowPct() + "%," + comparison.confidenceInterval95HighPct() + "%]"
			+ ";srmDetected=" + comparison.sampleRatioMismatchDetected()
			+ ";srmP=" + comparison.sampleRatioPValue();
		appendCsvRow(
			csvBuilder,
			"STAT_TEST",
			abReport.experimentKey(),
			comparison.controlVariant() + "_vs_" + comparison.treatmentVariant(),
			String.valueOf(abReport.totalSessions()),
			"", "", "",
			String.valueOf(comparison.absoluteLiftPct()),
			"", "", "", "",
			detail
		);
	}

	private static void appendElementRows(StringBuilder csvBuilder, UxAnalyticsViews.UxAbReportView abReport) {
		for (UxAnalyticsViews.TrackedElementSummaryView element : abReport.topElements()) {
			appendCsvRow(
				csvBuilder,
				"ELEMENT",
				element.trackId(),
				element.trackSection(),
				"", "",
				String.valueOf(element.clicks()),
				String.valueOf(element.conversions()),
				"", "",
				String.valueOf(element.rageClicks()),
				"", "", ""
			);
		}
	}

	private static void appendRouteRows(StringBuilder csvBuilder, UxAnalyticsViews.UxAbReportView abReport) {
		for (UxAnalyticsViews.RouteEngagementView route : abReport.routeBreakdown()) {
			appendCsvRow(
				csvBuilder,
				"ROUTE",
				route.routePath(),
				"all",
				String.valueOf(route.uniqueSessions()),
				String.valueOf(route.pageViews()),
				String.valueOf(route.clicks()),
				"", "",
				String.valueOf(route.scroll75RatePct()),
				String.valueOf(route.rageClicks()),
				"", "", ""
			);
		}
	}

	private static void appendCsvRow(StringBuilder csvBuilder, String... cells) {
		for (int columnIndex = 0; columnIndex < cells.length; columnIndex++) {
			if (columnIndex > 0) {
				csvBuilder.append(',');
			}
			csvBuilder.append(CsvCellSanitizer.escapeCell(cells[columnIndex]));
		}
		csvBuilder.append("\r\n");
	}
}
