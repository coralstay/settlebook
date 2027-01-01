// ---
// title: settlebook-api/ingestion/application/CompletedOrderIngestionHandler
// description: '배달 완료 웹훅(ORDER_COMPLETED)의 마감 검증·정산 계산·정규화 주문·원장·일별집계·전표 기장을 수행하는 전용 핸들러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] 완료 주문 정산 파이프라인을 DeliveryEventIngestionService에서 분리해 완료 처리와 취소 역분개 책임을
//   독립 단위로 유지하고 각 메서드의 순환 복잡도와 매개변수 개수를 낮춘다.
// [동작] 호출자의 행 수준 보안 트랜잭션 안에서 마감 기간 차단, 누진 로열티 월 누적 매출 산출, 정산 엔진 계산,
//   멱등 주문 삽입, 원장·일별집계·전표/아웃박스 영속화를 순서대로 실행한다.
// [확인] M3EndToEndPipelineIntegrationTest, DailyBatchVoucherAndYogiyoIntegrationTest, SettlementIntegrityRegressionTest로 검증한다.
// [한계] 반드시 DeliveryEventIngestionService의 행 수준 보안·잠금 트랜잭션 내부에서만 호출해야 한다.

package com.settlebook.api.ingestion.application;

import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.ingestion.domain.DailySettlementDelta;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.domain.NormalizedOrder;
import com.settlebook.api.ingestion.infra.DeliveryEventIngestionRepository;
import com.settlebook.api.ingestion.infra.LedgerPostingRepository;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Transactional handler executing ORDER_COMPLETED settlement calculation, ledger posting, and voucher creation.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class CompletedOrderIngestionHandler {

	private final SettlementCalculationEngine calculationEngine;
	private final DeliveryEventIngestionRepository ingestionRepository;
	private final LedgerPostingRepository ledgerPostingRepository;
	private final AccountingPeriodJpaRepository accountingPeriodRepository;
	private final WebhookIntakeGuard webhookIntakeGuard;

	DeliveryEventIngestionService.IngestionOutcome handle(CompletedOrderContext context) {
		AccountingPeriodJpaRepository.requireOpenBusinessDate(
			accountingPeriodRepository, context.tenantId(), context.businessDate(), "post completed order"
		);
		SettlementCalculationResult calc = calculateSettlement(context);
		NormalizedOrder order = NormalizedOrder.createCompleted(
			new NormalizedOrder.OrderCreationContext(
				UUID.randomUUID(),
				context.tenantId(),
				context.storeId(),
				context.rawEventId(),
				context.businessDate(),
				context.now()
			),
			context.command(),
			calc
		);
		if (!ingestionRepository.insertNormalizedOrderIdempotently(order)) {
			verifyDuplicateOrderMatchesStoredOrder(context.command(), order);
			return DeliveryEventIngestionService.IngestionOutcome.duplicateIgnored(
				context.tenantId(), context.command(), context.businessDate()
			);
		}
		return persistOrderLedgerAndVoucher(context, order, calc);
	}

	private void verifyDuplicateOrderMatchesStoredOrder(
		NormalizedDeliveryCommand incomingCommand,
		NormalizedOrder incomingOrder
	) {
		ingestionRepository.findOrderForUpdate(incomingCommand.platformCode(), incomingCommand.externalOrderId())
			.ifPresent(existingOrder -> {
				if (webhookIntakeGuard.verifyDuplicateOrderMatchesStoredRawEvent(
					incomingCommand, existingOrder.rawEventId(), existingOrder.businessDate()
				)) {
					return;
				}
				long storedTotalCouponsKrw = existingOrder.platformCoupon().amountKrw()
					+ existingOrder.hqCoupon().amountKrw()
					+ existingOrder.storeCoupon().amountKrw();
				long incomingTotalCouponsKrw = incomingCommand.platformCouponKrw()
					+ incomingCommand.hqCouponKrw()
					+ incomingCommand.storeCouponKrw()
					+ incomingCommand.sharedPromoCouponKrw();
				boolean rawInputsMatch = existingOrder.storeId().equals(incomingOrder.storeId())
					&& existingOrder.grossAmount().amountKrw() == incomingCommand.grossAmountKrw()
					&& existingOrder.deliveryFee().amountKrw() == incomingCommand.deliveryFeeKrw()
					&& existingOrder.vatExempt().amountKrw() == incomingCommand.vatExemptKrw()
					&& storedTotalCouponsKrw == incomingTotalCouponsKrw;
				if (!rawInputsMatch) {
					throw new IllegalStateException(
						"Conflicting payload for already-ingested order " + incomingCommand.externalOrderId()
					);
				}
			});
	}

	private SettlementCalculationResult calculateSettlement(CompletedOrderContext context) {
		SettlementRuleSpec ruleSpec = context.ruleSpec();
		long monthToDateSales = resolveMonthToDateSales(context.storeId(), context.businessDate(), ruleSpec);
		NormalizedDeliveryCommand cmd = context.command();
		SettlementOrderInput input = new SettlementOrderInput(
			cmd.platformCode(),
			cmd.externalOrderId(),
			cmd.orderedAt(),
			cmd.grossAmountKrw(),
			cmd.deliveryFeeKrw(),
			cmd.platformCouponKrw(),
			cmd.hqCouponKrw(),
			cmd.storeCouponKrw(),
			cmd.sharedPromoCouponKrw(),
			cmd.vatExemptKrw(),
			monthToDateSales
		);
		return calculationEngine.calculate(input, ruleSpec, context.ruleVersion());
	}

	private long resolveMonthToDateSales(UUID storeId, LocalDate businessDate, SettlementRuleSpec ruleSpec) {
		if (ruleSpec.royaltyPolicy().type() != SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE) {
			return 0L;
		}
		return Math.max(0L, ingestionRepository.findMonthToDateRoyaltySalesKrw(
			storeId, businessDate, ruleSpec.royaltyPolicy().excludeDeliveryFee()
		));
	}

	private DeliveryEventIngestionService.IngestionOutcome persistOrderLedgerAndVoucher(
		CompletedOrderContext context,
		NormalizedOrder order,
		SettlementCalculationResult calc
	) {
		NormalizedDeliveryCommand cmd = context.command();
		String ledgerIdemKey = "ORIG:" + cmd.platformCode() + ":" + cmd.externalOrderId();
		UUID ledgerEntryId = ledgerPostingRepository.persistLedgerDraft(new LedgerPostingRepository.LedgerDraftPostCommand(
			context.tenantId(),
			context.storeId(),
			order.id(),
			context.ruleVersion(),
			null,
			ledgerIdemKey,
			calc.ledgerDraft(),
			context.now()
		));
		ingestionRepository.applyDailySettlementDelta(
			context.tenantId(), context.storeId(), context.businessDate(), cmd.platformCode(),
			DailySettlementDelta.forCompletedOrder(calc), context.now()
		);
		if (context.ruleSpec().voucherGrouping() == SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH) {
			return DeliveryEventIngestionService.IngestionOutcome.batchDeferred(
				context.tenantId(), cmd, context.businessDate(), ledgerEntryId
			);
		}
		UUID voucherId = ledgerPostingRepository.persistPendingVoucherAndOutbox(
			context.tenantId(),
			context.businessDate(),
			ledgerEntryId,
			"VCH:" + ledgerIdemKey,
			DeliveryEventIngestionService.DEFAULT_ERP_PROVIDER,
			DeliveryEventIngestionService.VOUCHER_TOPIC,
			context.now()
		);
		return DeliveryEventIngestionService.IngestionOutcome.processed(
			context.tenantId(), cmd, context.businessDate(), ledgerEntryId, voucherId
		);
	}

	record CompletedOrderContext(
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		NormalizedDeliveryCommand command,
		int ruleVersion,
		SettlementRuleSpec ruleSpec,
		OffsetDateTime now
	) {
	}
}
