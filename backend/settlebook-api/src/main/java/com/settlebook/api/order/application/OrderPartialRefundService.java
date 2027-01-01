// ---
// title: settlebook-api/order/application/OrderPartialRefundService
// description: '회계 기간 마감 준수·잠금 계층·멱등성·부가세 안분을 조율해 부분 환불을 원자 실행하는 응용 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] 부분 환불의 잠금·마감 검증·규칙 조회·원장/전표/일별 정산 반영 조율을 OrderService 목록/상세 조회와 분리해
//   메서드 길이와 생성자 의존성 수를 낮춰야 한다.
// [동작] 회계 기간 공유 잠금 -> 매장 잠금 -> 주문 잠금 순으로 잠금을 획득하고, 교차 영업일 멱등 원장 확인·
//   마감일 검증·PartialRefundCalculator 계산 후 JPA 쓰기·jOOQ 프로젝션 차감·보안 감사 기록을 단일 트랜잭션으로 수행한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest, Slice1And2ConcurrencyStressIntegrationTest 및
//   SettlementIntegrityRegressionTest로 검증한다.
// [한계] 커밋 후 OutboxFlushRequestedEvent 발행은 상위 OrderService 퍼사드가 담당한다.

package com.settlebook.api.order.application;

import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.order.NormalizedOrderEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.order.domain.PartialRefundCalculator;
import com.settlebook.api.order.infra.OrderRefundCommandRepository;
import com.settlebook.api.order.infra.OrderRefundQueryRepository;
import com.settlebook.api.settlement.application.TenantRuleSpecLoader;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Focused application service executing accounting-period-safe, idempotent partial refunds inside tenant RLS transactions.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class OrderPartialRefundService {

	private static final String SALES_ALLOWANCE_ACCOUNT_CODE = "4090";

	private final OrderRefundQueryRepository refundQueryRepository;
	private final OrderRefundCommandRepository refundCommandRepository;
	private final AccountingPeriodJpaRepository accountingPeriodJpaRepository;
	private final TenantRuleSpecLoader ruleSpecLoader;
	private final RoundingStrategyRegistry roundingRegistry;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final SecurityAuditService securityAuditService;

	PartialRefundExecution executePartialRefund(
		UUID tenantId,
		String actorEmail,
		UUID orderId,
		OrderService.CreatePartialRefundCommand command,
		Instant now
	) {
		String ledgerIdemKey = "PREF:" + orderId + ":" + command.idempotencyKey().trim();
		String voucherIdemKey = "VCH:" + ledgerIdemKey;

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			NormalizedOrderEntity lockedOrder = acquireLocksAndLoadOrder(tenantId, orderId);
			Optional<LedgerEntryEntity> existingEntry = refundCommandRepository.findExistingRefundLedger(tenantId, ledgerIdemKey);
			if (existingEntry.isPresent()) {
				return buildIdempotentRefundResult(tenantId, orderId, lockedOrder, existingEntry.get(), voucherIdemKey, command);
			}
			return postNewPartialRefund(tenantId, actorEmail, lockedOrder, command, ledgerIdemKey, now);
		});
	}

	private PartialRefundExecution postNewPartialRefund(
		UUID tenantId,
		String actorEmail,
		NormalizedOrderEntity lockedOrder,
		OrderService.CreatePartialRefundCommand command,
		String ledgerIdemKey,
		Instant now
	) {
		UUID orderId = lockedOrder.getId();
		ensureRefundAllowedInPeriodAndState(tenantId, orderId, lockedOrder, command.businessDate());

		OrderRefundCommandRepository.OriginalOrderLedgerMeta originalMeta = refundCommandRepository
			.findOriginalOrderLedgerMeta(orderId, lockedOrder.getBusinessDate())
			.orElse(null);
		RefundRuleContext ruleContext = resolveRefundRuleContext(tenantId, originalMeta);
		RefundBasisSnapshot basis = loadRefundBasis(lockedOrder, originalMeta, ruleContext);
		PartialRefundCalculator.PartialRefundBreakdown breakdown = calculateRefundBreakdown(
			lockedOrder, ruleContext, basis, command.refundAmountKrw()
		);
		PartialRefundPersistenceCommand persistenceCommand = buildPersistenceCommand(
			new RefundPersistenceInputs(
				lockedOrder, originalMeta, ruleContext, basis, breakdown, command, actorEmail, ledgerIdemKey, now
			)
		);
		OrderRefundCommandRepository.PersistedPartialRefund persisted =
			refundCommandRepository.persistPartialRefundEntities(persistenceCommand);
		refundQueryRepository.upsertDailySettlementRefundDelta(tenantId, persistenceCommand);

		recordAuditEvent(
			tenantId, actorEmail, orderId, persisted.ledgerEntryId(), command.refundAmountKrw(), persistenceCommand.newOrderStatus()
		);
		return new PartialRefundExecution(
			new OrderService.PartialRefundResultView(
				orderId,
				persisted.ledgerEntryId(),
				persisted.voucherId(),
				command.businessDate(),
				command.refundAmountKrw(),
				breakdown.remainingRefundableKrw(),
				persistenceCommand.newOrderStatus(),
				false,
				persistenceCommand.description(),
				OffsetDateTime.ofInstant(now, ZoneOffset.UTC)
			),
			true
		);
	}

	private PartialRefundCalculator.PartialRefundBreakdown calculateRefundBreakdown(
		NormalizedOrderEntity lockedOrder,
		RefundRuleContext ruleContext,
		RefundBasisSnapshot basis,
		long refundAmountKrw
	) {
		return PartialRefundCalculator.calculate(
			new PartialRefundCalculator.PartialRefundInput(
				MoneyKrw.of(lockedOrder.getGrossAmountKrw()),
				MoneyKrw.of(lockedOrder.getDeliveryFeeKrw()),
				MoneyKrw.of(lockedOrder.getVatExemptKrw()),
				MoneyKrw.of(lockedOrder.getNetPaymentKrw()),
				MoneyKrw.of(basis.alreadyRefundedKrw()),
				MoneyKrw.of(basis.originalVatKrw()),
				MoneyKrw.of(basis.originalTaxableGrossKrw()),
				MoneyKrw.of(basis.alreadyRefundedVatKrw()),
				MoneyKrw.of(refundAmountKrw),
				ruleContext.rounding()
			)
		);
	}

	private PartialRefundPersistenceCommand buildPersistenceCommand(RefundPersistenceInputs inputs) {
		String boundedDescription = truncate(
			"[PARTIAL_REFUND|" + inputs.lockedOrder().getExternalOrderId() + "|" + inputs.actorEmail().trim() + "] "
				+ inputs.command().reason().trim(),
			500
		);
		return new PartialRefundPersistenceCommand(
			inputs.lockedOrder(),
			inputs.breakdown().nextStatus().name(),
			inputs.command().businessDate(),
			inputs.ruleContext().ruleVersion(),
			inputs.originalMeta() != null ? inputs.originalMeta().entryId() : null,
			inputs.ledgerIdemKey(),
			inputs.command().refundAmountKrw(),
			inputs.breakdown().goodsRefundKrw(),
			inputs.breakdown().refundSupplyKrw(),
			inputs.breakdown().refundVatKrw(),
			inputs.breakdown().deliveryRefundKrw(),
			SALES_ALLOWANCE_ACCOUNT_CODE,
			inputs.ruleContext().accounts().vatPayable(),
			inputs.ruleContext().accounts().deliveryFeePayable(),
			inputs.ruleContext().accounts().platformReceivable(),
			inputs.basis().remainingPositiveReceivableKrw(),
			boundedDescription,
			truncate(inputs.command().reason().trim(), 300),
			inputs.now()
		);
	}

	private record RefundPersistenceInputs(
		NormalizedOrderEntity lockedOrder,
		OrderRefundCommandRepository.OriginalOrderLedgerMeta originalMeta,
		RefundRuleContext ruleContext,
		RefundBasisSnapshot basis,
		PartialRefundCalculator.PartialRefundBreakdown breakdown,
		OrderService.CreatePartialRefundCommand command,
		String actorEmail,
		String ledgerIdemKey,
		Instant now
	) {
	}

	private RefundBasisSnapshot loadRefundBasis(
		NormalizedOrderEntity lockedOrder,
		OrderRefundCommandRepository.@Nullable OriginalOrderLedgerMeta originalMeta,
		RefundRuleContext ruleContext
	) {
		UUID orderId = lockedOrder.getId();
		long alreadyRefundedKrw = refundQueryRepository.sumAlreadyRefundedKrw(orderId);
		long originalVatKrw = originalMeta != null
			? refundQueryRepository.sumOriginalVatKrw(
				originalMeta.entryId(), lockedOrder.getBusinessDate(), ruleContext.accounts().vatPayable()
			)
			: PartialRefundCalculator.estimateOriginalVatKrw(
				lockedOrder.getGrossAmountKrw(), lockedOrder.getVatExemptKrw(), ruleContext.rounding()
			);
		long originalTaxableGrossKrw = originalMeta != null
			? refundQueryRepository.sumOriginalTaxableGrossKrw(
				originalMeta.entryId(),
				lockedOrder.getBusinessDate(),
				ruleContext.accounts().taxableSales(),
				ruleContext.accounts().vatPayable()
			)
			: Math.max(0L, lockedOrder.getGrossAmountKrw() - lockedOrder.getVatExemptKrw());
		long alreadyRefundedVatKrw = refundQueryRepository.sumAlreadyRefundedVatKrw(orderId, ruleContext.accounts().vatPayable());
		long remainingPositiveReceivableKrw = refundQueryRepository.sumRemainingPositiveReceivableKrw(
			orderId, ruleContext.accounts().platformReceivable()
		);
		return new RefundBasisSnapshot(
			alreadyRefundedKrw,
			originalVatKrw,
			originalTaxableGrossKrw,
			alreadyRefundedVatKrw,
			remainingPositiveReceivableKrw
		);
	}

	private NormalizedOrderEntity acquireLocksAndLoadOrder(UUID tenantId, UUID orderId) {
		// Match ingestion lock hierarchy: accounting-period shared -> store FOR NO KEY UPDATE -> order FOR NO KEY UPDATE.
		tenantTransactionExecutor.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
		UUID storeIdForLock = refundQueryRepository.findOrderStoreId(orderId)
			.orElseThrow(() -> new NoSuchElementException("Order not found: " + orderId));
		refundCommandRepository.lockStoreForNoKeyUpdate(storeIdForLock);
		return refundCommandRepository.findOrderForUpdate(orderId)
			.filter(order -> tenantId.equals(order.getTenantId()))
			.orElseThrow(() -> new NoSuchElementException("Order not found: " + orderId));
	}

	private PartialRefundExecution buildIdempotentRefundResult(
		UUID tenantId,
		UUID orderId,
		NormalizedOrderEntity order,
		LedgerEntryEntity entry,
		String voucherIdemKey,
		OrderService.CreatePartialRefundCommand incomingCommand
	) {
		if (entry.getTotalDebitKrw() != incomingCommand.refundAmountKrw()) {
			throw new IllegalStateException(
				"Conflicting partial refund amount (" + incomingCommand.refundAmountKrw()
					+ " vs " + entry.getTotalDebitKrw() + ") reused existing idempotencyKey: "
					+ incomingCommand.idempotencyKey()
			);
		}
		long businessDateDriftDays = Math.abs(
			ChronoUnit.DAYS.between(entry.getId().getBusinessDate(), incomingCommand.businessDate())
		);
		if (businessDateDriftDays > 1L) {
			throw new IllegalStateException(
				"Conflicting partial refund businessDate (" + incomingCommand.businessDate()
					+ " vs " + entry.getId().getBusinessDate() + ") reused existing idempotencyKey: "
					+ incomingCommand.idempotencyKey()
			);
		}
		UUID existingVoucherId = refundCommandRepository.findExistingVoucher(tenantId, voucherIdemKey)
			.map(voucher -> voucher.getId())
			.orElse(null);
		long alreadyRefunded = refundQueryRepository.sumAlreadyRefundedKrw(orderId);
		long remaining = Math.max(0L, order.getNetPaymentKrw() - alreadyRefunded);
		return new PartialRefundExecution(
			new OrderService.PartialRefundResultView(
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
		AccountingPeriodJpaRepository.requireOpenBusinessDate(
			accountingPeriodJpaRepository, tenantId, refundBusinessDate, "post partial refund"
		);
		if (OrderStatus.fromCode(order.getOrderStatus()) == OrderStatus.CANCELLED) {
			throw new IllegalStateException("Order is already fully cancelled: " + orderId);
		}
	}

	private RefundRuleContext resolveRefundRuleContext(
		UUID tenantId,
		OrderRefundCommandRepository.@Nullable OriginalOrderLedgerMeta originalMeta
	) {
		int ruleVersion;
		SettlementRuleSpec ruleSpec;
		if (originalMeta != null) {
			ruleVersion = originalMeta.ruleVersion();
			ruleSpec = ruleSpecLoader.findRuleSpecByVersion(tenantId, ruleVersion)
				.orElseThrow(() -> new IllegalStateException(
					"Settlement rule v" + ruleVersion + " missing for tenant " + tenantId
				));
		} else {
			TenantRuleSpecLoader.ResolvedTenantRule latest = ruleSpecLoader.loadLatestRule(tenantId);
			ruleVersion = latest.version();
			ruleSpec = latest.spec();
		}
		return new RefundRuleContext(
			ruleVersion,
			ruleSpec.accounts(),
			roundingRegistry.resolve(ruleSpec.roundingMode())
		);
	}

	private void recordAuditEvent(
		UUID tenantId,
		String actorEmail,
		UUID orderId,
		UUID ledgerEntryId,
		long refundAmountKrw,
		String newStatus
	) {
		securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
			AuditEventCommand.AuditActor.emailOnly(actorEmail),
			SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
			"PARTIAL_REFUND_POSTED",
			"NORMALIZED_ORDER",
			orderId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"ledgerEntryId=" + ledgerEntryId + ",refundKrw=" + refundAmountKrw + ",status=" + newStatus
		));
	}

	private static String truncate(String value, int maxLen) {
		return value.length() > maxLen ? value.substring(0, maxLen) : value;
	}

	record PartialRefundExecution(OrderService.PartialRefundResultView view, boolean newlyCreated) {
	}

	private record RefundRuleContext(
		int ruleVersion,
		SettlementRuleSpec.AccountCodeMapping accounts,
		RoundingStrategy rounding
	) {
	}

	private record RefundBasisSnapshot(
		long alreadyRefundedKrw,
		long originalVatKrw,
		long originalTaxableGrossKrw,
		long alreadyRefundedVatKrw,
		long remainingPositiveReceivableKrw
	) {
	}
}
