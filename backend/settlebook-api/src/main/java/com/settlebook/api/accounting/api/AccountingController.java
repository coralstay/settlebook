// ---
// title: settlebook-api/accounting/api/AccountingController
// description: '회계 기간 마감 잠금·해제 조회/실행 및 단독 운영자 수동 보정 전표(ADJUSTMENT) 발행 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-26'
// ---
// [왜] 운영자가 회계 기간 마감 기준일을 잠그거나 사유와 함께 해제하고, 개방 영업일에 수동 보정 분개(ADJUSTMENT)를
//   불변 감사 로그와 함께 발행할 수 있는 역할 기반 REST API 진입점이 필요하다.
// [동작] GET /api/v1/accounting/periods, POST /api/v1/accounting/periods/{close,reopen}, POST /api/v1/accounting/adjustments를
//   @PreAuthorize로 인가하고 JWT 주체(userId·email·role)와 테넌트를 추출해 AccountingPeriodService에 위임한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest, DtoContractGuardTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 2인 승인(DUAL_APPROVED) 모드는 현재 단독 운영자 기본값(SOLO_SELF_APPROVED)으로 비활성화되어 있으며 플래그 전환 시 활성화된다.

package com.settlebook.api.accounting.api;

import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.tenancy.domain.AuthenticatedActor;
import com.settlebook.api.tenancy.application.AuthenticatedActorResolver;
import com.settlebook.api.tenancy.domain.TenantContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounting")
@RequiredArgsConstructor
public class AccountingController {

	private final AccountingPeriodService accountingPeriodService;
	private final FeatureFlagService featureFlagService;

	@GetMapping("/periods")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<AccountingPeriodService.AccountingPeriodStatusView> getPeriodStatus(
		Authentication authentication,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		UUID tenantId = TenantContext.resolveRequired(requestedTenantId);
		String role = featureFlagService.extractRole(authentication);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(accountingPeriodService.getPeriodStatus(tenantId, role));
	}

	@PostMapping("/periods/close")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AccountingPeriodService.AccountingPeriodEventView> closePeriod(
		Authentication authentication,
		@Valid @RequestBody CloseAccountingPeriodRequest request
	) {
		UUID tenantId = TenantContext.resolveRequired(request.tenantId());
		AuthenticatedActor actor = resolveActor(authentication);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(accountingPeriodService.closePeriod(
				tenantId, actor.userId(), actor.label(), actor.role(), request.closedThroughDate(), request.reason()
			));
	}

	@PostMapping("/periods/reopen")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AccountingPeriodService.AccountingPeriodEventView> reopenPeriod(
		Authentication authentication,
		@Valid @RequestBody ReopenAccountingPeriodRequest request
	) {
		UUID tenantId = TenantContext.resolveRequired(request.tenantId());
		AuthenticatedActor actor = resolveActor(authentication);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(accountingPeriodService.reopenPeriod(
				tenantId,
				actor.userId(),
				actor.label(),
				actor.role(),
				request.newClosedThroughDate(),
				request.reason(),
				request.approverUserId()
			));
	}

	@PostMapping("/adjustments")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<AccountingPeriodService.ManualAdjustmentResultView> createManualAdjustment(
		Authentication authentication,
		@Valid @RequestBody CreateManualAdjustmentRequest request
	) {
		UUID tenantId = TenantContext.resolveRequired(request.tenantId());
		AuthenticatedActor actor = resolveActor(authentication);
		var cmd = new AccountingPeriodService.CreateManualAdjustmentCommand(
			request.storeId(),
			request.businessDate(),
			request.debitAccountCode(),
			request.debitAccountName(),
			request.creditAccountCode(),
			request.creditAccountName(),
			request.amountKrw(),
			request.reason(),
			request.idempotencyKey(),
			request.approverUserId()
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(accountingPeriodService.createManualAdjustment(
				tenantId, actor.userId(), actor.label(), actor.role(), cmd
			));
	}

	private AuthenticatedActor resolveActor(Authentication authentication) {
		String role = featureFlagService.extractRole(authentication);
		return AuthenticatedActorResolver.resolve(authentication, "admin@settlebook.local", role);
	}

	public record CloseAccountingPeriodRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate closedThroughDate,
		@NonNull @NotBlank @Size(max = 500) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason
	) {
		public CloseAccountingPeriodRequest {
			ContractGuards.requireNonBlank(reason, "reason");
			ContractGuards.requireMaxLength(reason, 500, "reason");
		}
	}

	public record ReopenAccountingPeriodRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@Nullable @Schema(nullable = true) LocalDate newClosedThroughDate,
		@NonNull @NotBlank @Size(max = 500) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason,
		@Nullable @Schema(nullable = true) UUID approverUserId
	) {
		public ReopenAccountingPeriodRequest {
			ContractGuards.requireNonBlank(reason, "reason");
			ContractGuards.requireMaxLength(reason, 500, "reason");
		}
	}

	public record CreateManualAdjustmentRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID storeId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @NotBlank @Size(max = 32) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String debitAccountCode,
		@NonNull @NotBlank @Size(max = 120) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String debitAccountName,
		@NonNull @NotBlank @Size(max = 32) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String creditAccountCode,
		@NonNull @NotBlank @Size(max = 120) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String creditAccountName,
		@Min(1) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long amountKrw,
		@NonNull @NotBlank @Size(max = 400) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason,
		@NonNull @NotBlank @Size(max = 96) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String idempotencyKey,
		@Nullable @Schema(nullable = true) UUID approverUserId
	) {
		public CreateManualAdjustmentRequest {
			ContractGuards.requireNonBlank(debitAccountCode, "debitAccountCode");
			ContractGuards.requireMaxLength(debitAccountCode, 32, "debitAccountCode");
			ContractGuards.requireNonBlank(debitAccountName, "debitAccountName");
			ContractGuards.requireMaxLength(debitAccountName, 120, "debitAccountName");
			ContractGuards.requireNonBlank(creditAccountCode, "creditAccountCode");
			ContractGuards.requireMaxLength(creditAccountCode, 32, "creditAccountCode");
			ContractGuards.requireNonBlank(creditAccountName, "creditAccountName");
			ContractGuards.requireMaxLength(creditAccountName, 120, "creditAccountName");
			if (debitAccountCode.trim().equalsIgnoreCase(creditAccountCode.trim())) {
				throw new IllegalArgumentException("debitAccountCode and creditAccountCode must be different");
			}
			if (amountKrw <= 0L || amountKrw > AccountingPeriodService.MAX_SINGLE_ADJUSTMENT_KRW) {
				throw new IllegalArgumentException(
					"amountKrw must be between 1 and " + AccountingPeriodService.MAX_SINGLE_ADJUSTMENT_KRW
				);
			}
			ContractGuards.requireNonBlank(reason, "reason");
			ContractGuards.requireMaxLength(reason, 400, "reason");
			ContractGuards.requireNonBlank(idempotencyKey, "idempotencyKey");
			ContractGuards.requireMaxLength(idempotencyKey, 96, "idempotencyKey");
		}
	}
}
