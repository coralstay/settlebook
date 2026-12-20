// ---
// title: settlebook-api/voucher/VoucherController
// description: '회계 전표 목록 조회, 단건·실패 일괄 재전송, 회로 차단기 상태 조회를 제공하는 REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-20'
// ---
// [왜] 운영자가 실패·사서함 회계 전표를 점검하고 장애 복구 후 단건 또는 일괄 재전송을 트리거할 인가 API가 필요하다.
// [동작] /api/v1/vouchers 아래 목록·단건 재전송·실패 일괄 재전송·회로 차단기 상태 엔드포인트를 @PreAuthorize로 보호하고
//   테넌트 컨텍스트를 해석해 VoucherDispatchService에 위임한다.
// [확인] M3EndToEndPipelineIntegrationTest(회로 차단기 상태 및 일괄 재전송 복구),
//   M3HardeningAndEdgeCaseTest(타 고객사 전표 재전송 행 수준 보안 차단), ArchitectureBoundaryTest로 검증했다.
// [한계] 일괄 재전송은 요청 스레드에서 순차 동기 실행되므로 대량 사서함 전표 복구 시 HTTP 타임아웃을 고려해야 한다.

package com.settlebook.api.voucher;

import com.settlebook.api.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/vouchers")
@RequiredArgsConstructor
public class VoucherController {

	private final VoucherDispatchService dispatchService;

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

	@PostMapping("/generate-daily-batch")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public VoucherDispatchService.DailyBatchGenerationResult generateDailyBatch(
		@Valid @RequestBody GenerateDailyBatchRequest request
	) {
		return dispatchService.generateDailyStoreBatchVouchers(
			resolveTenantId(request.tenantId()),
			request.businessDate()
		);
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

	public record GenerateDailyBatchRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate
	) {
	}
}
