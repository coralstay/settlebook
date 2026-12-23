// ---
// title: settlebook-api/order/OrderService
// description: '주문 검색·1:1 원장/전표 드릴다운 조회와 회계 기간 마감 준수 부분 환불(ADJUSTMENT) 처리를 조율하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 운영자가 특정 배달 주문 번호로 주문-원장-회계 전표를 1:1 추적하고, 마감 기간을 침범하지 않으면서
//   정수 반올림 규칙·과세/면세 혼합 안분·누적 부가가치세 상한·배달비 분해를 지켜 부분 환불(PARTIALLY_CANCELLED)을 멱등 실행해야 한다.
// [동작] 행 수준 보안 트랜잭션에서 필터링된 주문 목록과 연관 원장·합산 포함 전표 일괄 드릴다운을 조회하고,
//   부분 환불 시 회계 기간 공유 자문 잠금·누진 매장 잠금·주문 비관적 잠금·교차 영업일 멱등 조회·마감 기준일 검증·
//   잔여 환불 가능액 검증·정수 부가세/배달비 분해 후 ADJUSTMENT 분개/전표/아웃박스를 원자 저장하고 OutboxFlushRequestedEvent를 발행한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 주문 목록은 최대 200건 제한을 따르며 부분 환불 시 플랫폼 중개수수료·로열티 자동 환급은 별도 정산 규칙 확장 대상이다.

package com.settlebook.api.order;

import com.settlebook.api.audit.AuditEventCommand;
import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.order.NormalizedOrderEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.kernel.OutboxFlushRequestedEvent;
import com.settlebook.api.settlement.rule.RoundingStrategy;
import com.settlebook.api.settlement.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Application service orchestrating delivery order search, 1:1 ledger/voucher drill-down,
 * and accounting-period-safe idempotent partial refunds.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

	private static final int MIN_LIST_LIMIT = 1;
	private static final int MAX_LIST_LIMIT = 200;
	static final int MAX_QUERY_RANGE_DAYS = 366;
	static final String SALES_ALLOWANCE_ACCOUNT_CODE = "4090";

	private final OrderRepository orderRepository;
	private final AccountingPeriodJpaRepository accountingPeriodJpaRepository;
	private final TenantSettlementRuleRepository ruleRepository;
	private final RoundingStrategyRegistry roundingRegistry;
	private final TenantTransactionExecutor tenantTx;
	private final SecurityAuditService securityAuditService;
	private final ApplicationEventPublisher eventPublisher;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public List<OrderSummaryView> listOrders(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		@Nullable UUID storeId,
		@Nullable String platformCode,
		@Nullable String status,
		@Nullable String query,
		int requestedLimit
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "orders");
		int limit = Math.clamp(requestedLimit, MIN_LIST_LIMIT, MAX_LIST_LIMIT);
		return tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> orderRepository.findOrders(from, to, storeId, platformCode, status, query, limit)
		);
	}

	public OrderDetailView getOrderDetail(@NonNull UUID tenantId, @NonNull UUID orderId) {
		return tenantTx.executeAsTenantReadOnly(tenantId, () -> orderRepository.findOrderDetail(orderId)
			.orElseThrow(() -> new NoSuchElementException("Order not found: " + orderId)));
	}

	public PartialRefundResultView createPartialRefund(
		@NonNull UUID tenantId,
		@NonNull String actorEmail,
		@NonNull UUID orderId,
		@NonNull CreatePartialRefundCommand cmd
	) {
		ContractGuards.requireBusinessDateWindow(cmd.businessDate(), "businessDate");
		ContractGuards.requireNonBlank(actorEmail, "actorEmail");
		Instant now = clock.instant();
		String ledgerIdemKey = "PREF:" + orderId + ":" + cmd.idempotencyKey().trim();
		String voucherIdemKey = "VCH:" + ledgerIdemKey;

		PartialRefundTxResult txResult = tenantTx.executeAsTenant(tenantId, () -> {
			NormalizedOrderEntity order = acquireLocksAndLoadOrder(tenantId, orderId, now);

			Optional<LedgerEntryEntity> existing = orderRepository.findExistingRefundLedger(tenantId, ledgerIdemKey);
			if (existing.isPresent()) {
				return buildIdempotentRefundResult(tenantId, orderId, order, existing.get(), voucherIdemKey, cmd);
			}

			ensureRefundAllowedInPeriodAndState(tenantId, orderId, order, cmd.businessDate());

			long alreadyRefunded = orderRepository.sumAlreadyRefundedKrw(orderId);
			OrderRepository.OriginalOrderLedgerMeta origMeta = orderRepository
				.findOriginalOrderLedgerMeta(orderId, order.getBusinessDate())
				.orElse(null);
			RefundRuleContext ruleContext = resolveRefundRuleContext(tenantId, origMeta);

			long originalVatKrw = origMeta != null
				? orderRepository.sumOriginalVatKrw(origMeta.entryId(), order.getBusinessDate(), ruleContext.accounts().vatPayable())
				: PartialRefundCalculator.estimateOriginalVatKrw(order.getGrossAmountKrw(), order.getVatExemptKrw(), ruleContext.rounding());
			long originalNetTaxableGrossKrw = origMeta != null
				? orderRepository.sumOriginalTaxableGrossKrw(
					origMeta.entryId(),
					order.getBusinessDate(),
					ruleContext.accounts().taxableSales(),
					ruleContext.accounts().vatPayable()
				)
				: Math.max(0L, order.getGrossAmountKrw() - order.getVatExemptKrw());
			long alreadyRefundedVatKrw = orderRepository.sumAlreadyRefundedVatKrw(orderId, ruleContext.accounts().vatPayable());
			long remainingPositiveReceivableKrw = orderRepository.sumRemainingPositiveReceivableKrw(
				orderId,
				ruleContext.accounts().platformReceivable()
			);

			PartialRefundCalculator.PartialRefundBreakdown breakdown = PartialRefundCalculator.calculate(
				new PartialRefundCalculator.PartialRefundInput(
					MoneyKrw.of(order.getGrossAmountKrw()),
					MoneyKrw.of(order.getDeliveryFeeKrw()),
					MoneyKrw.of(order.getVatExemptKrw()),
					MoneyKrw.of(order.getNetPaymentKrw()),
					MoneyKrw.of(alreadyRefunded),
					MoneyKrw.of(originalVatKrw),
					MoneyKrw.of(originalNetTaxableGrossKrw),
					MoneyKrw.of(alreadyRefundedVatKrw),
					MoneyKrw.of(cmd.refundAmountKrw()),
					ruleContext.rounding()
				)
			);

			String newStatus = breakdown.nextStatus().name();
			String boundedDesc = truncate("[PARTIAL_REFUND|" + order.getExternalOrderId() + "|" + actorEmail.trim() + "] " + cmd.reason().trim(), 500);
			String boundedMemo = truncate(cmd.reason().trim(), 300);

			OrderRepository.PersistedPartialRefund persisted = orderRepository.persistPartialRefundAtomically(
				new OrderRepository.PartialRefundPersistenceCommand(
					order,
					newStatus,
					cmd.businessDate(),
					ruleContext.ruleVersion(),
					origMeta != null ? origMeta.entryId() : null,
					ledgerIdemKey,
					cmd.refundAmountKrw(),
					breakdown.goodsRefundKrw(),
					breakdown.refundSupplyKrw(),
					breakdown.refundVatKrw(),
					breakdown.deliveryRefundKrw(),
					SALES_ALLOWANCE_ACCOUNT_CODE,
					ruleContext.accounts().vatPayable(),
					ruleContext.accounts().deliveryFeePayable(),
					ruleContext.accounts().platformReceivable(),
					remainingPositiveReceivableKrw,
					boundedDesc,
					boundedMemo,
					now
				)
			);
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
				null,
				actorEmail,
				null,
				SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
				"PARTIAL_REFUND_POSTED",
				"NORMALIZED_ORDER",
				orderId.toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"ledgerEntryId=" + persisted.ledgerEntryId() + ",refundKrw=" + cmd.refundAmountKrw() + ",status=" + newStatus
			));
			return new PartialRefundTxResult(
				new PartialRefundResultView(
					orderId,
					persisted.ledgerEntryId(),
					persisted.voucherId(),
					cmd.businessDate(),
					cmd.refundAmountKrw(),
					breakdown.remainingRefundableKrw(),
					newStatus,
					false,
					boundedDesc,
					OffsetDateTime.ofInstant(now, ZoneOffset.UTC)
				),
				true
			);
		});

		if (txResult.newlyCreated()) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
		return txResult.view();
	}

	private NormalizedOrderEntity acquireLocksAndLoadOrder(UUID tenantId, UUID orderId, Instant now) {
		// Match ingestion lock hierarchy: accounting-period shared -> store FOR NO KEY UPDATE -> order FOR NO KEY UPDATE.
		// Locking the store unconditionally prevents write skew across FLAT_RATE -> TIERED_PROGRESSIVE rule transitions (H6).
		tenantTx.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
		UUID storeIdForLock = orderRepository.findOrderStoreId(orderId)
			.orElseThrow(() -> new NoSuchElementException("Order not found: " + orderId));
		orderRepository.lockStoreForNoKeyUpdate(storeIdForLock);
		return orderRepository.findOrderForUpdate(orderId)
			.filter(o -> tenantId.equals(o.getTenantId()))
			.orElseThrow(() -> new NoSuchElementException("Order not found: " + orderId));
	}

	private PartialRefundTxResult buildIdempotentRefundResult(
		UUID tenantId,
		UUID orderId,
		NormalizedOrderEntity order,
		LedgerEntryEntity entry,
		String voucherIdemKey,
		CreatePartialRefundCommand incomingCommand
	) {
		if (entry.getTotalDebitKrw() != incomingCommand.refundAmountKrw()) {
			throw new IllegalStateException(
				"Conflicting partial refund amount (" + incomingCommand.refundAmountKrw()
					+ " vs " + entry.getTotalDebitKrw() + ") reused existing idempotencyKey: "
					+ incomingCommand.idempotencyKey()
			);
		}
		UUID existingVoucherId = orderRepository.findExistingVoucher(tenantId, voucherIdemKey)
			.map(v -> v.getId())
			.orElse(null);
		long alreadyRefunded = orderRepository.sumAlreadyRefundedKrw(orderId);
		long remaining = Math.max(0L, order.getNetPaymentKrw() - alreadyRefunded);
		return new PartialRefundTxResult(
			new PartialRefundResultView(
				orderId,
				entry.getId().getId(),
				existingVoucherId,
				entry.getId().getBusinessDate(),
				entry.getTotalDebitKrw(),
				remaining,
				order.getOrderStatus(),
				true,
				entry.getDescription(),
				OffsetDateTime.ofInstant(entry.getPostedAt(), ZoneOffset.UTC)
			),
			false
		);
	}

	private void ensureRefundAllowedInPeriodAndState(
		UUID tenantId,
		UUID orderId,
		NormalizedOrderEntity order,
		LocalDate refundBusinessDate
	) {
		if (refundBusinessDate.isBefore(order.getBusinessDate())) {
			throw new IllegalArgumentException(
				"Partial refund businessDate (" + refundBusinessDate
					+ ") cannot precede original order businessDate (" + order.getBusinessDate() + ")"
			);
		}
		LocalDate closedThrough = accountingPeriodJpaRepository
			.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)
			.map(AccountingPeriodEntity::getClosedThroughDate)
			.orElse(null);
		if (closedThrough != null && !refundBusinessDate.isAfter(closedThrough)) {
			throw new IllegalStateException(
				"Cannot post partial refund into closed accounting period through " + closedThrough
			);
		}
		if (OrderStatus.fromCode(order.getOrderStatus()) == OrderStatus.CANCELLED) {
			throw new IllegalStateException("Order is already fully cancelled: " + orderId);
		}
	}

	private RefundRuleContext resolveRefundRuleContext(
		UUID tenantId,
		OrderRepository.@Nullable OriginalOrderLedgerMeta origMeta
	) {
		int ruleVersion = origMeta != null
			? origMeta.ruleVersion()
			: ruleRepository.findTopByTenantIdOrderByVersionDesc(tenantId)
				.map(TenantSettlementRuleEntity::getVersion)
				.orElseThrow(() -> new IllegalStateException("No settlement rule found for tenant " + tenantId));
		SettlementRuleSpec orderRuleSpec = ruleRepository
			.findByTenantIdAndVersion(tenantId, ruleVersion)
			.map(r -> parseRuleSpec(tenantId, r))
			.orElseThrow(() -> new IllegalStateException(
				"Settlement rule v" + ruleVersion + " missing for tenant " + tenantId
			));
		return new RefundRuleContext(
			ruleVersion,
			orderRuleSpec.accounts(),
			roundingRegistry.resolve(orderRuleSpec.roundingMode())
		);
	}

	private static String truncate(String value, int maxLen) {
		return value.length() > maxLen ? value.substring(0, maxLen) : value;
	}

	private record RefundRuleContext(
		int ruleVersion,
		SettlementRuleSpec.AccountCodeMapping accounts,
		RoundingStrategy rounding
	) {
	}

	private SettlementRuleSpec parseRuleSpec(UUID tenantId, TenantSettlementRuleEntity entity) {
		try {
			return objectMapper.readValue(entity.getRuleSpec(), SettlementRuleSpec.class);
		} catch (JacksonException ex) {
			log.error("Corrupted settlement rule JSONB tenantId={} version={}", tenantId, entity.getVersion(), ex);
			throw new IllegalStateException(
				"Corrupted settlement rule specification for version " + entity.getVersion()
			);
		}
	}

	private record PartialRefundTxResult(PartialRefundResultView view, boolean newlyCreated) {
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
