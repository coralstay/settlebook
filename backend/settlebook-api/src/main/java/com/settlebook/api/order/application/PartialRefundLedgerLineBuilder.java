// ---
// title: settlebook-api/order/application/PartialRefundLedgerLineBuilder
// description: '부분 환불 금액 분해 결과를 복식부기 차변·대변 분개 라인 목록으로 조립하는 순수 헬퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 부분 환불의 매출환입·부가세예수금·배달비·외상매출금/미지급금 초과 분개 조립 로직을 영속 어댑터에서 분리해
//   단일 책임과 순환 복잡도 상한을 유지해야 한다.
// [동작] 부분 환불 분해 금액과 잔여 양수 외상매출금 한도를 받아 차변 1~3줄, 대변 1~2줄의 분개 라인 초안 목록을 생성한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest 및 SettlementIntegrityRegressionTest로 검증한다.
// [한계] 차변·대변 합계 균형 불변식은 호출자의 LedgerDraft.balanced()에서 최종 검증한다.

package com.settlebook.api.order.application;

import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure zero-I/O builder constructing double-entry adjustment ledger lines for partial refunds.
 */
public final class PartialRefundLedgerLineBuilder {

	private PartialRefundLedgerLineBuilder() {
	}

	public static List<SettlementCalculationResult.LedgerLineDraft> buildLines(PartialRefundPersistenceCommand command) {
		List<SettlementCalculationResult.LedgerLineDraft> lines = new ArrayList<>();
		short nextLineNo = 1;
		String lineMemo = command.lineMemo();

		nextLineNo = addIfPositive(
			lines, nextLineNo, EntrySide.DEBIT, command.allowanceAccountCode(), "매출환입(부분환불)",
			command.refundSupplyKrw(), lineMemo
		);
		nextLineNo = addIfPositive(
			lines, nextLineNo, EntrySide.DEBIT, command.vatPayableAccountCode(), "부가세예수금(부분환불)",
			command.refundVatKrw(), lineMemo
		);
		nextLineNo = addIfPositive(
			lines, nextLineNo, EntrySide.DEBIT, command.deliveryFeePayableAccountCode(), "미지급금(배달대행비환불)",
			command.deliveryRefundKrw(), lineMemo
		);

		long creditReceivableKrw = Math.min(command.refundAmountKrw(), Math.max(0L, command.remainingPositiveReceivableKrw()));
		long creditPayableOverflowKrw = Math.subtractExact(command.refundAmountKrw(), creditReceivableKrw);
		nextLineNo = addIfPositive(
			lines, nextLineNo, EntrySide.CREDIT, command.receivableAccountCode(), "외상매출금(플랫폼)",
			creditReceivableKrw, lineMemo
		);
		addIfPositive(
			lines, nextLineNo, EntrySide.CREDIT, SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE,
			"배달플랫폼 정산 미지급금(환불초과)", creditPayableOverflowKrw, lineMemo
		);
		return List.copyOf(lines);
	}

	private static short addIfPositive(
		List<SettlementCalculationResult.LedgerLineDraft> lines,
		short lineNo,
		EntrySide side,
		String accountCode,
		String accountName,
		long amountKrw,
		String lineMemo
	) {
		if (amountKrw <= 0L) {
			return lineNo;
		}
		lines.add(new SettlementCalculationResult.LedgerLineDraft(
			lineNo, side, accountCode, accountName, amountKrw, lineMemo
		));
		return (short) (lineNo + 1);
	}
}
