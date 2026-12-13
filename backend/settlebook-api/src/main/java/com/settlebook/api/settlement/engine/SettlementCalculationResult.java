// ---
// title: settlebook-api/settlement/engine/SettlementCalculationResult
// description: '정산 계산 결과와 차변·대변 균형을 생성자에서 강제하는 복식부기 분개 초안 레코드 집합'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 정산 엔진의 출력이 불변이면서 대차 불균형이나 0원 이하 분개 행을 원천적으로 표현할 수 없도록 타입 수준에서 막아야 한다.
// [동작] 정산 요약 금액과 LedgerDraft, LedgerLineDraft 레코드를 정의하며, 생성자에서 최소 2행·양수 금액·차변 합계 == 대변 합계를 검증한다.
// [확인] SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest, M2SecurityAndRulesIntegrationTest,
//   ArchitectureBoundaryTest(순수 코어 무부동소수점·무입출력 규칙)로 검증했다.
// [한계] 차변·대변 문자열이 DEBIT·CREDIT 외 값일 때의 별도 열거형 제한은 두지 않으며 엔진 출력 계약에 의존한다.

package com.settlebook.api.settlement.engine;

import java.time.LocalDate;
import java.util.List;

public record SettlementCalculationResult(
	LocalDate businessDate,
	int ruleVersion,
	long grossAmountKrw,
	long deliveryFeeKrw,
	long platformCouponKrw,
	long hqCouponKrw,
	long storeCouponKrw,
	long taxableSupplyKrw,
	long vatPayableKrw,
	long exemptSalesKrw,
	long platformFeeKrw,
	long royaltyFeeKrw,
	long platformReceivableKrw,
	long netStoreSettlementKrw,
	LedgerDraft ledgerDraft
) {
	public record LedgerDraft(
		LocalDate businessDate,
		String entryType,
		long totalDebitKrw,
		long totalCreditKrw,
		String description,
		List<LedgerLineDraft> lines
	) {
		public LedgerDraft {
			lines = List.copyOf(lines);
			long debitSum = lines.stream()
				.filter(l -> "DEBIT".equals(l.entrySide()))
				.mapToLong(LedgerLineDraft::amountKrw)
				.sum();
			long creditSum = lines.stream()
				.filter(l -> "CREDIT".equals(l.entrySide()))
				.mapToLong(LedgerLineDraft::amountKrw)
				.sum();
			if (lines.size() < 2 || debitSum != creditSum || debitSum != totalDebitKrw || creditSum != totalCreditKrw) {
				throw new IllegalStateException(
					"Unbalanced LedgerDraft invariant violation: debitSum=" + debitSum
						+ ", creditSum=" + creditSum
						+ ", totalDebit=" + totalDebitKrw
						+ ", totalCredit=" + totalCreditKrw
				);
			}
		}
	}

	public record LedgerLineDraft(
		short lineNo,
		String entrySide,
		String accountCode,
		String accountName,
		long amountKrw,
		String memo
	) {
		public LedgerLineDraft {
			if (amountKrw <= 0) {
				throw new IllegalArgumentException("Ledger line amountKrw must be positive: " + amountKrw);
			}
		}
	}
}
