// ---
// title: settlebook-api/order/application/OrderService
// description: '주문 검색·1:1 원장/전표 드릴다운 조회와 부분 환불 오케스트레이션을 제공하는 응용 서비스 퍼사드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 주문 조회·상세 드릴다운과 부분 환불의 공개 API 계약을 단일 퍼사드로 유지하면서
//   읽기 어댑터(OrderQueryRepository)와 부분 환불 트랜잭션 조율(OrderPartialRefundService)로 책임을 분리해야 한다.
// [동작] 행 수준 보안 읽기 트랜잭션에서 주문 목록·상세 드릴다운을 조회하고, 부분 환불 요청은
//   OrderPartialRefundService에 위임한 뒤 신규 생성 건에 한해 커밋 후 OutboxFlushRequestedEvent를 발행한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 주문 목록은 최대 200건 제한을 따르며 부분 환불 시 플랫폼 중개수수료·로열티 자동 환급은 별도 정산 규칙 확장 대상이다.

package com.settlebook.api.order.application;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.kernel.event.OutboxFlushRequestedEvent;
import com.settlebook.api.order.infra.OrderQueryRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Application service facade exposing delivery order search, 1:1 ledger/voucher drill-down,
 * and accounting-period-safe idempotent partial refunds.
 */
@Service
@RequiredArgsConstructor
public class OrderService {

	static final int MAX_QUERY_RANGE_DAYS = 366;

	private final OrderQueryRepository orderQueryRepository;
	private final OrderPartialRefundService orderPartialRefundService;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;
	private final InFlightReadCoalescer openReadCoalescer;

	public List<OrderSummaryView> listOrders(@NonNull UUID tenantId, @NonNull OrderSearchCriteria criteria) {
		String queryKey = buildOrderListFlightKey(criteria);
		return openReadCoalescer.executeCoalesced(
			tenantId,
			queryKey,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> orderQueryRepository.findOrders(criteria))
		);
	}

	public OrderDetailView getOrderDetail(@NonNull UUID tenantId, @NonNull UUID orderId) {
		return openReadCoalescer.executeCoalesced(
			tenantId,
			"order-detail:" + orderId,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> orderQueryRepository.findOrderDetail(orderId)
					.orElseThrow(() -> new NoSuchElementException("Order not found: " + orderId))
			)
		);
	}

	private static String buildOrderListFlightKey(OrderSearchCriteria criteria) {
		return "orders:"
			+ criteria.from() + ":"
			+ criteria.to() + ":"
			+ criteria.storeId() + ":"
			+ normalizeQueryToken(criteria.platformCode()) + ":"
			+ normalizeQueryToken(criteria.status()) + ":"
			+ normalizeQueryToken(criteria.externalOrderIdQuery()) + ":"
			+ criteria.limit();
	}

	private static String normalizeQueryToken(@Nullable String rawToken) {
		if (rawToken == null || rawToken.isBlank()) {
			return "<ALL>";
		}
		return "V:" + rawToken.trim().toUpperCase(Locale.ROOT);
	}

	public PartialRefundResultView createPartialRefund(
		@NonNull UUID tenantId,
		@NonNull String actorEmail,
		@NonNull UUID orderId,
		@NonNull CreatePartialRefundCommand command
	) {
		ContractGuards.requireBusinessDateWindow(command.businessDate(), "businessDate");
		ContractGuards.requireNonBlank(actorEmail, "actorEmail");
		Instant now = clock.instant();
		OrderPartialRefundService.PartialRefundExecution execution = orderPartialRefundService.executePartialRefund(
			tenantId, actorEmail, orderId, command, now
		);
		if (execution.newlyCreated()) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
		return execution.view();
	}

	public record CreatePartialRefundCommand(
		@NonNull LocalDate businessDate,
		long refundAmountKrw,
		@NonNull String reason,
		@NonNull String idempotencyKey
	) {
		public CreatePartialRefundCommand {
			if (refundAmountKrw <= 0L) {
				throw new IllegalArgumentException("refundAmountKrw must be positive");
			}
			ContractGuards.requireNonBlank(reason, "reason");
			ContractGuards.requireMaxLength(reason, 400, "reason");
			ContractGuards.requireNonBlank(idempotencyKey, "idempotencyKey");
			ContractGuards.requireMaxLength(idempotencyKey, 64, "idempotencyKey");
		}
	}

	public record OrderSummaryView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID storeId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeName,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String externalOrderId,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"COMPLETED", "PARTIALLY_CANCELLED", "CANCELLED", "ADJUSTED"}
		) String orderStatus,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime orderedAt,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long grossAmountKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long deliveryFeeKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long platformCouponKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long hqCouponKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long storeCouponKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long vatExemptKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long netPaymentKrw
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("COMPLETED", "PARTIALLY_CANCELLED", "CANCELLED", "ADJUSTED");

		public OrderSummaryView {
			ContractGuards.requireNonBlank(storeCode, "storeCode");
			ContractGuards.requireNonBlank(storeName, "storeName");
			ContractGuards.requireNonBlank(platformCode, "platformCode");
			ContractGuards.requireNonBlank(externalOrderId, "externalOrderId");
			ContractGuards.requireAllowed(orderStatus, ALLOWED_STATUSES, "orderStatus");
			ContractGuards.requireNonNegative(grossAmountKrw, "grossAmountKrw");
			ContractGuards.requireNonNegative(deliveryFeeKrw, "deliveryFeeKrw");
			ContractGuards.requireNonNegative(platformCouponKrw, "platformCouponKrw");
			ContractGuards.requireNonNegative(hqCouponKrw, "hqCouponKrw");
			ContractGuards.requireNonNegative(storeCouponKrw, "storeCouponKrw");
			ContractGuards.requireNonNegative(vatExemptKrw, "vatExemptKrw");
		}
	}

	public record OrderLedgerLineView(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") short lineNo,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"DEBIT", "CREDIT"}) String entrySide,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountName,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long amountKrw,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String memo
	) {
		private static final Set<String> ALLOWED_SIDES = Set.of("DEBIT", "CREDIT");

		public OrderLedgerLineView {
			ContractGuards.requirePositive(lineNo, "lineNo");
			ContractGuards.requireAllowed(entrySide, ALLOWED_SIDES, "entrySide");
			ContractGuards.requireNonBlank(accountCode, "accountCode");
			ContractGuards.requireNonBlank(accountName, "accountName");
			ContractGuards.requirePositive(amountKrw, "amountKrw");
		}
	}

	public record OrderLedgerView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int ruleVersion,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ORIGINAL", "REVERSAL", "ADJUSTMENT"}) String entryType,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID reversedEntryId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalDebitKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalCreditKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime postedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderLedgerLineView> lines
	) {
		private static final Set<String> ALLOWED_ENTRY_TYPES = Set.of("ORIGINAL", "REVERSAL", "ADJUSTMENT");

		public OrderLedgerView {
			ContractGuards.requirePositive(ruleVersion, "ruleVersion");
			ContractGuards.requireAllowed(entryType, ALLOWED_ENTRY_TYPES, "entryType");
			ContractGuards.requireNonNegative(totalDebitKrw, "totalDebitKrw");
			ContractGuards.requireNonNegative(totalCreditKrw, "totalCreditKrw");
			if (totalDebitKrw != totalCreditKrw) {
				throw new IllegalArgumentException("OrderLedgerView debit/credit mismatch");
			}
			ContractGuards.requireNonBlank(description, "description");
			lines = ContractGuards.immutableList(lines, "lines");
		}
	}

	public record OrderVoucherView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID ledgerEntryId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String idempotencyKey,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String erpProvider,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"PENDING", "SENT", "FAILED", "DEAD_LETTER"}) String status,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String externalVoucherNo,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int attemptCount,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String lastError,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) OffsetDateTime sentAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ORIGINAL", "REVERSAL", "ADJUSTMENT"}) String entryType,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalAmountKrw
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("PENDING", "SENT", "FAILED", "DEAD_LETTER");
		private static final Set<String> ALLOWED_ENTRY_TYPES = Set.of("ORIGINAL", "REVERSAL", "ADJUSTMENT");

		public OrderVoucherView {
			ContractGuards.requireNonBlank(idempotencyKey, "idempotencyKey");
			ContractGuards.requireNonBlank(erpProvider, "erpProvider");
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
			ContractGuards.requireNonNegative(attemptCount, "attemptCount");
			ContractGuards.requireAllowed(entryType, ALLOWED_ENTRY_TYPES, "entryType");
			ContractGuards.requireNonNegative(totalAmountKrw, "totalAmountKrw");
		}
	}

	public record OrderDetailView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OrderSummaryView order,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalRefundedKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long remainingRefundableKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderLedgerView> ledgerEntries,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderVoucherView> vouchers
	) {
		public OrderDetailView {
			ContractGuards.requireNonNegative(totalRefundedKrw, "totalRefundedKrw");
			ContractGuards.requireNonNegative(remainingRefundableKrw, "remainingRefundableKrw");
			ledgerEntries = ContractGuards.immutableList(ledgerEntries, "ledgerEntries");
			vouchers = ContractGuards.immutableList(vouchers, "vouchers");
		}
	}

	public record PartialRefundResultView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID orderId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID ledgerEntryId,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID voucherId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long refundAmountKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long remainingRefundableKrw,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"COMPLETED", "PARTIALLY_CANCELLED", "CANCELLED", "ADJUSTED"}
		) String orderStatus,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean duplicateIgnored,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime postedAt
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("COMPLETED", "PARTIALLY_CANCELLED", "CANCELLED", "ADJUSTED");

		public PartialRefundResultView {
			if (refundAmountKrw <= 0L) {
				throw new IllegalArgumentException("refundAmountKrw must be positive");
			}
			ContractGuards.requireNonNegative(remainingRefundableKrw, "remainingRefundableKrw");
			ContractGuards.requireAllowed(orderStatus, ALLOWED_STATUSES, "orderStatus");
			ContractGuards.requireNonBlank(description, "description");
		}
	}
}
