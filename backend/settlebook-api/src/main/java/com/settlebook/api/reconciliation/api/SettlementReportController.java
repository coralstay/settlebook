// ---
// title: settlebook-api/reconciliation/api/SettlementReportController
// description: '매장 목록, 일별 매장 정산 집계, 키셋 페이지네이션 원장 조회를 제공하는 리포트 REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 프랜차이즈 관리자와 재무 열람자가 테넌트 격리 범위 안에서 매장·정산·복식부기 원장을 조회하고 CSV 파일로 내보낼 읽기 API가 필요하다.
// [동작] GET /api/v1/reports 아래 stores, daily-settlements, ledgers 및 CSV 내보내기 2종 엔드포인트를 @PreAuthorize로 보호하고
//   SettlementReportService에 위임한다.
// [확인] M4ReconciliationAndQueryOptimizationTest, OrderSearchPartialRefundAndCsvIntegrationTest와 ArchitectureBoundaryTest로 검증했다.
// [한계] 키셋 커서 기반 이전/다음 탐색에 최적화되어 임의 페이지 번호 직접 점프 파라미터는 지원하지 않는다.

package com.settlebook.api.reconciliation.api;

import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.reconciliation.application.ClosedMonthSummaryService;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.tenancy.domain.TenantContext;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/reports")
public class SettlementReportController {

	private static final String OPEN_FINANCIAL_BYPASS_STATUS =
		"settlebook-policy; fwd=bypass; detail=\"open-financial-no-cache\"";

	private final SettlementReportService reportService;
	private final @Nullable ClosedMonthSummaryService closedMonthSummaryService;

	public SettlementReportController(SettlementReportService reportService) {
		this(reportService, null);
	}

	@Autowired
	public SettlementReportController(
		SettlementReportService reportService,
		@Nullable ClosedMonthSummaryService closedMonthSummaryService
	) {
		this.reportService = reportService;
		this.closedMonthSummaryService = closedMonthSummaryService;
	}

	@GetMapping("/stores")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public List<SettlementReportService.StoreView> listStores(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return reportService.listStores(TenantContext.resolveRequired(requestedTenantId));
	}

	@GetMapping("/daily-settlements")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<List<SettlementReportService.DailySettlementView>> listDailySettlements(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "storeId", required = false) UUID storeId,
		@RequestParam(name = "platformCode", required = false) String platformCode,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		CacheLookupResult<List<SettlementReportService.DailySettlementView>> lookupResult =
			resolveDailySettlements(tenantId, from, to, storeId, platformCode);
		List<SettlementReportService.DailySettlementView> rows =
			lookupResult.value() != null ? lookupResult.value() : List.of();
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header("CDN-Cache-Control", "no-store")
			.header("Cache-Status", lookupResult.toRfc9211CacheStatusHeader())
			.header("Server-Timing", lookupResult.toServerTimingHeader())
			.body(rows);
	}

	private CacheLookupResult<List<SettlementReportService.DailySettlementView>> resolveDailySettlements(
		UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		@Nullable UUID storeId,
		@Nullable String platformCode
	) {
		if (closedMonthSummaryService != null) {
			return closedMonthSummaryService.listDailySettlementsWithCaching(tenantId, from, to, storeId, platformCode);
		}
		long startNanos = System.nanoTime();
		List<SettlementReportService.DailySettlementView> rows =
			reportService.listDailyStoreSettlements(tenantId, from, to, storeId, platformCode);
		long durationMicros = Math.max(1L, TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNanos));
		return CacheLookupResult.bypassOpenFinancial(rows, durationMicros);
	}

	@GetMapping("/ledgers")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<SettlementReportService.KeysetLedgerPage> listLedgersKeyset(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "cursorDate", required = false) LocalDate cursorDate,
		@RequestParam(name = "cursorId", required = false) UUID cursorId,
		@RequestParam(name = "limit", defaultValue = "20") int limit,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		SettlementReportService.KeysetLedgerPage page = reportService.listLedgersKeyset(
			TenantContext.resolveRequired(requestedTenantId), from, to, cursorDate, cursorId, limit
		);
		ResponseEntity.BodyBuilder response = ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header("CDN-Cache-Control", "no-store")
			.header("Cache-Status", OPEN_FINANCIAL_BYPASS_STATUS);
		if (page.hasNext() && page.nextCursorDate() != null && page.nextCursorId() != null) {
			UriComponentsBuilder nextUri = UriComponentsBuilder.fromPath("/api/v1/reports/ledgers")
				.queryParam("limit", Math.max(1, Math.min(limit, 100)))
				.queryParam("cursorDate", page.nextCursorDate())
				.queryParam("cursorId", page.nextCursorId());
			if (from != null) {
				nextUri.queryParam("from", from);
			}
			if (to != null) {
				nextUri.queryParam("to", to);
			}
			response.header(HttpHeaders.LINK, "<" + nextUri.build().toUriString() + ">; rel=\"next\"");
		}
		return response.body(page);
	}

	@GetMapping(value = "/daily-settlements/export.csv", produces = "text/csv;charset=UTF-8")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<byte[]> exportDailySettlementsCsv(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "storeId", required = false) UUID storeId,
		@RequestParam(name = "platformCode", required = false) String platformCode,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		byte[] csv = reportService.exportDailySettlementsCsv(
			TenantContext.resolveRequired(requestedTenantId), from, to, storeId, platformCode
		);
		return csvResponse("daily-settlements.csv", csv);
	}

	@GetMapping(value = "/ledgers/export.csv", produces = "text/csv;charset=UTF-8")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<byte[]> exportLedgersCsv(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "limit", defaultValue = "500") int limit,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		byte[] csv = reportService.exportLedgersCsv(
			TenantContext.resolveRequired(requestedTenantId), from, to, limit
		);
		return csvResponse("ledgers.csv", csv);
	}

	private static ResponseEntity<byte[]> csvResponse(String filename, byte[] body) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
			.contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
			.body(body);
	}
}
