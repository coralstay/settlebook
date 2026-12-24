// ---
// title: settlebook-api/ingestion/application/CancelledOrderIngestionHandler
// description: '배달 취소 웹훅(ORDER_CANCELLED)의 선행 조건 검증·마감 후 개방일 이월·역분개 및 취소 이벤트 영속화 전용 핸들러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 주문 취소 역분개의 복잡한 선행 검증(매장 일치·기취소·부분환불 차단·시각 선후·마감 후 익일 이월)을
//   DeliveryEventIngestionService에서 분리해 순환 복잡도를 낮추고 취소 불변식을 명확히 격리한다.
// [동작] 원 주문 비관적 잠금 후 취소 가능성을 검증하고, 마감일 경과 시 개방 익일로 이월된 역분개·취소 이벤트·전표·일별 델타를 기록한다.
// [확인] SettlementIntegrityRegressionTest, AccountingPeriodAndExternalReconIntegrationTest, M3EndToEndPipelineIntegrationTest로 검증한다.
// [한계] 반드시 DeliveryEventIngestionService의 행 수준 보안·잠금 트랜잭션 내부에서만 호출해야 한다.

package com.settlebook.api.ingestion.application;

import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.ingestion.domain.DailySettlementDelta;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.domain.NormalizedOrder;
import com.settlebook.api.ingestion.infra.DeliveryEventIngestionRepository;
import com.settlebook.api.ingestion.infra.LedgerPostingRepository;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.settlement.application.TenantRuleSpecLoader;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Transactional handler executing ORDER_CANCELLED validation, open-day routing, and immutable ledger reversal.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class CancelledOrderIngestionHandler {

	private final DeliveryEventIngestionRepository ingestionRepository;
	private final LedgerPostingRepository ledgerPostingRepository;
	private final AccountingPeriodJpaRepository accountingPeriodRepository;
	private final TenantRuleSpecLoader ruleSpecLoader;

	LocalDate resolveRawEventBusinessDate(UUID tenantId, LocalDate businessDate) {
		return accountingPeriodRepository.findCurrentClosedThroughDate(tenantId)
			.filter(closedThrough -> !businessDate.isAfter(closedThrough))
			.map(closedThrough -> closedThrough.plusDays(1))
			.orElse(businessDate);
	}

	DeliveryEventIngestionService.IngestionOutcome handle(CancelledOrderContext context) {
		NormalizedDeliveryCommand cmd = context.command();
		NormalizedOrder order = ingestionRepository.findOrderForUpdate(cmd.platformCode(), cmd.externalOrderId())
			.orElseThrow(() -> new IllegalStateException(
				"Original order not found for cancellation: " + cmd.platformCode() + "/" + cmd.externalOrderId()
			));
		if (order.isAlreadyCancelled()) {
			return DeliveryEventIngestionService.IngestionOutcome.duplicateIgnored(
				context.tenantId(), cmd, context.reversalDate()
			);
		}
		validateCancellableOrder(order, context.storeId(), context.reversalDate(), cmd);
		return persistReversalAndProjection(context, order);
	}

	private static void validateCancellableOrder(
		NormalizedOrder order,
		UUID storeId,
		LocalDate reversalDate,
		NormalizedDeliveryCommand cmd
	) {
		if (!order.storeId().equals(storeId)) {
			throw new IllegalArgumentException(
				"Cancellation storeCode does not match original order store for " + cmd.externalOrderId()
			);
		}
		if (order.status() == OrderStatus.PARTIALLY_CANCELLED) {
			throw new IllegalStateException(
				"Order has already been partially refunded; complete refund via partial-refund API: " + order.id()
			);
		}
		if (cmd.orderedAt().isBefore(order.orderedAt())) {
			throw new IllegalArgumentException(
				"Cancellation businessDate (" + reversalDate
					+ ") cannot precede original order businessDate (" + order.businessDate() + ")"
			);
		}
	}

	private DeliveryEventIngestionService.IngestionOutcome persistReversalAndProjection(
		CancelledOrderContext context,
		NormalizedOrder order
	) {
		NormalizedDeliveryCommand cmd = context.command();
		LocalDate normalizedDate = context.reversalDate().isBefore(order.businessDate())
			? order.businessDate()
			: context.reversalDate();
		LocalDate effectiveDate = resolveRawEventBusinessDate(context.tenantId(), normalizedDate);
		String reversalDescription = effectiveDate.equals(normalizedDate)
			? "배달 주문 취소"
			: "[LATE_CANCEL orig=" + order.businessDate() + "] 배달 주문 취소";

		LedgerPostingRepository.OriginalLedgerRecord original = ledgerPostingRepository
			.findOriginalLedgerForOrder(order.id(), order.businessDate())
			.orElseThrow(() -> new IllegalStateException("Original ledger entry missing for order " + order.id()));
		SettlementCalculationResult.LedgerDraft reversalDraft =
			original.draft().reverse(effectiveDate, reversalDescription);

		order.cancel(context.now());
		ingestionRepository.saveOrderStatus(order);

		String revIdemKey = "REV:" + cmd.platformCode() + ":" + cmd.externalOrderId();
		ingestionRepository.recordOrderCancellationEvent(context.tenantId(), order, effectiveDate, revIdemKey, context.now());
		UUID reversalEntryId = ledgerPostingRepository.persistLedgerDraft(new LedgerPostingRepository.LedgerDraftPostCommand(
			context.tenantId(), order.storeId(), order.id(), original.ruleVersion(),
			original.entryId(), revIdemKey, reversalDraft, context.now()
		));
		UUID voucherId = ledgerPostingRepository.persistPendingVoucherAndOutbox(
			context.tenantId(), effectiveDate, reversalEntryId, "VCH:" + revIdemKey,
			DeliveryEventIngestionService.DEFAULT_ERP_PROVIDER, DeliveryEventIngestionService.VOUCHER_TOPIC, context.now()
		);

		SettlementRuleSpec.AccountCodeMapping origAccounts = ruleSpecLoader
			.findRuleSpecByVersion(context.tenantId(), original.ruleVersion())
			.map(SettlementRuleSpec::accounts)
			.orElseThrow(() -> new IllegalStateException(
				"Original settlement rule v" + original.ruleVersion()
					+ " missing for tenantId=" + context.tenantId() + " orderId=" + order.id()
			));
		DailySettlementDelta reversalDelta = DailySettlementDelta.forCancelledOrder(order, original.draft(), origAccounts);
		ingestionRepository.applyDailySettlementDelta(
			context.tenantId(), order.storeId(), effectiveDate, cmd.platformCode(), reversalDelta, context.now()
		);
		return DeliveryEventIngestionService.IngestionOutcome.reversed(
			context.tenantId(), cmd, effectiveDate, reversalEntryId, voucherId
		);
	}

	record CancelledOrderContext(
		UUID tenantId,
		UUID storeId,
		LocalDate reversalDate,
		NormalizedDeliveryCommand command,
		OffsetDateTime now
	) {
	}
}
