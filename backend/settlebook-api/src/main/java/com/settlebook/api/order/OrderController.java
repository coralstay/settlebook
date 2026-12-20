// ---
// title: settlebook-api/order/OrderController
// description: '정규화 배달 주문 검색, 주문-원장-전표 1:1 상세 조회 및 부분 환불 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] 재무 담당자와 운영자가 개별 주문 번호 기준으로 정산·복식부기 원장·ERP 전표를 1:1 감사하고,
//   마감 규칙을 지키며 부분 환불을 멱등 실행할 안전한 REST API 진입점이 필요하다.
// [동작] GET /api/v1/orders, GET /api/v1/orders/{orderId}, POST /api/v1/orders/{orderId}/partial-refund를
//   @PreAuthorize로 인가하고 Cache-Control: no-store, private로 OrderService에 위임한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 주문 목록 조회는 서비스 상한 200건 제한을 따른다.

package com.settlebook.api.order;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

	private final OrderService orderService;

	@GetMapping
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<List<OrderService.OrderSummaryView>> listOrders(
		@RequestParam(name = "from", required = false) LocalDate from,
		@RequestParam(name = "to", required = false) LocalDate to,
		@RequestParam(name = "storeId", required = false) UUID storeId,
		@RequestParam(name = "platformCode", required = false) String platformCode,
		@RequestParam(name = "status", required = false) String status,
		@RequestParam(name = "query", required = false) String query,
		@RequestParam(name = "limit", defaultValue = "50") int limit,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(orderService.listOrders(
				resolveTenantId(requestedTenantId), from, to, storeId, platformCode, status, query, limit
			));
	}

	@GetMapping("/{orderId}")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ResponseEntity<OrderService.OrderDetailView> getOrderDetail(
		@PathVariable("orderId") UUID orderId,
		@RequestParam(name = "tenantId", required = false) UUID requestedTenantId
	) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(orderService.getOrderDetail(resolveTenantId(requestedTenantId), orderId));
	}

	@PostMapping("/{orderId}/partial-refund")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<OrderService.PartialRefundResultView> createPartialRefund(
		Authentication authentication,
		@PathVariable("orderId") UUID orderId,
		@Valid @RequestBody CreatePartialRefundRequest request
	) {
		UUID tenantId = resolveTenantId(request.tenantId());
		var cmd = new OrderService.CreatePartialRefundCommand(
			request.businessDate(),
			request.refundAmountKrw(),
			request.reason(),
			request.idempotencyKey()
		);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(orderService.createPartialRefund(tenantId, extractActorEmail(authentication), orderId, cmd));
	}

	private UUID resolveTenantId(UUID requestedTenantId) {
		return TenantContext.get().orElseGet(() -> {
			if (requestedTenantId == null) {
				throw new IllegalArgumentException("tenantId is required for SUPER_ADMIN requests");
			}
			return requestedTenantId;
		});
	}

	private String extractActorEmail(Authentication authentication) {
		if (authentication instanceof JwtAuthenticationToken jwtAuth) {
			String email = jwtAuth.getToken().getClaimAsString("email");
			if (email != null && !email.isBlank()) {
				return email;
			}
		}
		if (authentication != null && authentication.getName() != null && !authentication.getName().isBlank()) {
			return authentication.getName();
		}
		return "admin@settlebook.local";
	}

	public record CreatePartialRefundRequest(
		@Nullable @Schema(nullable = true) UUID tenantId,
		@NonNull @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@Min(1) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long refundAmountKrw,
		@NonNull @NotBlank @Size(max = 400) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason,
		@NonNull @NotBlank @Size(max = 64) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String idempotencyKey
	) {
		public CreatePartialRefundRequest {
			if (refundAmountKrw <= 0L) {
				throw new IllegalArgumentException("refundAmountKrw must be positive");
			}
			ContractGuards.requireNonBlank(reason, "reason");
			ContractGuards.requireMaxLength(reason, 400, "reason");
			ContractGuards.requireNonBlank(idempotencyKey, "idempotencyKey");
			ContractGuards.requireMaxLength(idempotencyKey, 64, "idempotencyKey");
		}
	}
}
