package com.settlebook.api.voucher;

import com.settlebook.api.tenancy.TenantContext;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/vouchers")
public class VoucherController {

	private final VoucherDispatchService dispatchService;

	public VoucherController(VoucherDispatchService dispatchService) {
		this.dispatchService = dispatchService;
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public List<VoucherDispatchService.VoucherView> listVouchers(
		@RequestParam(name = "status", required = false) String status,
		@RequestParam(name = "businessDate", required = false) LocalDate businessDate,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return dispatchService.listVouchers(resolveTenantId(requestedTenantId), status, businessDate);
	}

	@PostMapping("/{voucherId}/replay")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public VoucherDispatchService.DispatchOutcome replayOne(
		@PathVariable("voucherId") UUID voucherId,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return dispatchService.dispatch(resolveTenantId(requestedTenantId), voucherId);
	}

	@PostMapping("/replay-failed")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public List<VoucherDispatchService.DispatchOutcome> replayFailed(
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return dispatchService.replayFailedAndDeadLetter(resolveTenantId(requestedTenantId));
	}

	@GetMapping("/circuit-breaker")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public VoucherDispatchService.CircuitBreakerStatus circuitBreakerStatus() {
		return dispatchService.circuitBreakerStatus();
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
