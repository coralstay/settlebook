package com.settlebook.api.reconciliation;

import com.settlebook.api.tenancy.TenantContext;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
public class SettlementReportController {

	private final SettlementReportService reportService;

	public SettlementReportController(SettlementReportService reportService) {
		this.reportService = reportService;
	}

	@GetMapping("/stores")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public List<SettlementReportService.StoreView> listStores(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return reportService.listStores(resolveTenantId(requestedTenantId));
	}

	@GetMapping("/daily-settlements")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public List<SettlementReportService.DailySettlementView> listDailySettlements(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "storeId", required = false) UUID storeId,
		@RequestParam(name = "platformCode", required = false) String platformCode,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return reportService.listDailyStoreSettlements(
			resolveTenantId(requestedTenantId), from, to, storeId, platformCode
		);
	}

	@GetMapping("/ledgers")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public SettlementReportService.KeysetLedgerPage listLedgersKeyset(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "cursorDate", required = false) LocalDate cursorDate,
		@RequestParam(name = "cursorId", required = false) UUID cursorId,
		@RequestParam(name = "limit", defaultValue = "20") int limit,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return reportService.listLedgersKeyset(
			resolveTenantId(requestedTenantId), from, to, cursorDate, cursorId, limit
		);
	}

	private UUID resolveTenantId(UUID requestedTenantId) {
		return TenantContext.get().orElseGet(() -> {
			if (requestedTenantId == null) {
				throw new IllegalArgumentException("tenantId is required for SUPER_ADMIN requests");
			}
			return requestedTenantId;
		});
	}
}
