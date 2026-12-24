// ---
// title: settlebook-api/ingestion/domain/DailySettlementDelta
// description: '주문 완료 및 취소 역분개에 따른 일별 매장 정산 집계 증감분을 캡슐화하는 순수 값 객체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 일별 정산 집계 업서트에 15개 원시 인자를 전달하고 취소 차감액을 서비스 내부 스트림으로 조립하던 가독성 저하를 제거한다.
// [동작] forCompletedOrder()와 forCancelledOrder() 팩터리가 원분개 LedgerDraft.sumFor()를 활용해 정확한 부호의 집계 증감분을 생성한다.
// [확인] DomainModelInvariantTest, M3EndToEndPipelineIntegrationTest, M4ReconciliationAndQueryOptimizationTest로 검증했다.
// [한계] 전액 완료와 전액 취소 증감만 표현하며 부분 환불 증감은 범위 밖이다.

package com.settlebook.api.ingestion.domain;

import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;

/**
 * Pure value object representing signed deltas applied to daily_store_settlements projections.
 */
public record DailySettlementDelta(
	int orderDelta,
	int cancelledDelta,
	MoneyKrw grossDelta,
	MoneyKrw platformFeeDelta,
	MoneyKrw royaltyDelta,
	MoneyKrw deliveryFeeDelta,
	MoneyKrw hqCouponDelta,
	MoneyKrw storeCouponDelta,
	MoneyKrw vatDelta,
	MoneyKrw netSettlementDelta
) {

	public static DailySettlementDelta forCompletedOrder(SettlementCalculationResult calc) {
		return new DailySettlementDelta(
			1,
			0,
			MoneyKrw.of(calc.grossAmountKrw()),
			MoneyKrw.of(calc.platformFeeKrw()),
			MoneyKrw.of(calc.royaltyFeeKrw()),
			MoneyKrw.of(calc.deliveryFeeKrw()),
			MoneyKrw.of(calc.hqCouponKrw()),
			MoneyKrw.of(calc.storeCouponKrw()),
			MoneyKrw.of(calc.vatPayableKrw()),
			MoneyKrw.of(calc.netStoreSettlementKrw())
		);
	}

	public static DailySettlementDelta forCancelledOrder(
		NormalizedOrder order,
		SettlementCalculationResult.LedgerDraft originalLedger,
		SettlementRuleSpec.AccountCodeMapping origAcc
	) {
		MoneyKrw origPlatformFee = originalLedger.sumFor(EntrySide.DEBIT, origAcc.platformCommissionExpense());
		MoneyKrw origRoyaltyFee = originalLedger.sumFor(EntrySide.DEBIT, origAcc.royaltyExpense());
		MoneyKrw origVatPayable = originalLedger.sumFor(EntrySide.CREDIT, origAcc.vatPayable());
		MoneyKrw origPlatformReceivable = originalLedger.sumFor(EntrySide.DEBIT, origAcc.platformReceivable())
			.minus(originalLedger.sumFor(EntrySide.CREDIT, SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE));
		MoneyKrw origNetStoreSettlement = origPlatformReceivable.minus(order.deliveryFee()).minus(origRoyaltyFee);

		return new DailySettlementDelta(
			0,
			1,
			order.grossAmount().negate(),
			origPlatformFee.negate(),
			origRoyaltyFee.negate(),
			order.deliveryFee().negate(),
			order.hqCoupon().negate(),
			order.storeCoupon().negate(),
			origVatPayable.negate(),
			origNetStoreSettlement.negate()
		);
	}
}
