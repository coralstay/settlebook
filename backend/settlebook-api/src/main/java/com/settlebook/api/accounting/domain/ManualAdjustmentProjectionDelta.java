// ---
// title: settlebook-api/accounting/domain/ManualAdjustmentProjectionDelta
// description: '수동 보정 분개(ADJUSTMENT)의 차변·대변 계정과목으로부터 정산 리포트 증감분을 산출하는 순수 도메인 값 객체'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 수동 보정 전표가 가맹점 순정산액·매출·수수료·로열티·배달비·쿠폰·부가세에 미치는 회계 부호 규칙을
//   jOOQ 영속 어댑터에서 분리해 accounting.domain 순수 도메인 모델로 격리한다.
// [동작] 차변·대변 계정코드와 보정 금액, 고객사 계정과목 매핑을 받아 8개 정산 항목 증감분을 결정론적으로 계산한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest, SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 차변 1행·대변 1행 단일 보정 분개 기준의 원화 정수 증감만 산출한다.

package com.settlebook.api.accounting.domain;

import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import java.util.stream.LongStream;

/**
 * Pure domain value object computing daily settlement projection deltas from a manual ADJUSTMENT entry.
 */
public record ManualAdjustmentProjectionDelta(
	long netSettlementDeltaKrw,
	long grossSalesDeltaKrw,
	long platformFeeDeltaKrw,
	long royaltyFeeDeltaKrw,
	long deliveryFeeDeltaKrw,
	long hqCouponDeltaKrw,
	long storeCouponDeltaKrw,
	long vatAmountDeltaKrw
) {

	public static ManualAdjustmentProjectionDelta fromManualAdjustment(
		String debitAccountCode,
		String creditAccountCode,
		long amountKrw,
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		return new ManualAdjustmentProjectionDelta(
			computeNetSettlementDelta(debitAccountCode, creditAccountCode, amountKrw, accounts),
			computeGrossSalesDelta(debitAccountCode, creditAccountCode, amountKrw, accounts),
			signedDelta(debitAccountCode, creditAccountCode, accounts.platformCommissionExpense(), amountKrw),
			signedDelta(debitAccountCode, creditAccountCode, accounts.royaltyExpense(), amountKrw),
			-signedDelta(debitAccountCode, creditAccountCode, accounts.deliveryFeePayable(), amountKrw),
			signedDelta(debitAccountCode, creditAccountCode, accounts.hqCouponExpense(), amountKrw),
			signedDelta(debitAccountCode, creditAccountCode, accounts.storeCouponExpense(), amountKrw),
			-signedDelta(debitAccountCode, creditAccountCode, accounts.vatPayable(), amountKrw)
		);
	}

	public boolean hasAnySettlementImpact() {
		return LongStream.of(
			netSettlementDeltaKrw,
			grossSalesDeltaKrw,
			platformFeeDeltaKrw,
			royaltyFeeDeltaKrw,
			deliveryFeeDeltaKrw,
			hqCouponDeltaKrw,
			storeCouponDeltaKrw,
			vatAmountDeltaKrw
		).anyMatch(delta -> delta != 0L);
	}

	private static long computeNetSettlementDelta(
		String debitAccountCode,
		String creditAccountCode,
		long amountKrw,
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		long deltaKrw = 0L;
		if (isNetSettlementAccount(debitAccountCode, accounts)) {
			deltaKrw = Math.addExact(deltaKrw, amountKrw);
		}
		if (isNetSettlementAccount(creditAccountCode, accounts)) {
			deltaKrw = Math.subtractExact(deltaKrw, amountKrw);
		}
		return deltaKrw;
	}

	private static boolean isNetSettlementAccount(
		String accountCode,
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		return accounts.platformReceivable().equals(accountCode)
			|| SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE.equals(accountCode)
			|| accounts.deliveryFeePayable().equals(accountCode)
			|| accounts.royaltyPayable().equals(accountCode);
	}

	private static long computeGrossSalesDelta(
		String debitAccountCode,
		String creditAccountCode,
		long amountKrw,
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		long deltaKrw = 0L;
		if (isSalesAccount(creditAccountCode, accounts)) {
			deltaKrw = Math.addExact(deltaKrw, amountKrw);
		}
		if (isSalesOrAllowanceAccount(debitAccountCode, accounts)) {
			deltaKrw = Math.subtractExact(deltaKrw, amountKrw);
		}
		return deltaKrw;
	}

	private static boolean isSalesAccount(String accountCode, SettlementRuleSpec.AccountCodeMapping accounts) {
		return accounts.taxableSales().equals(accountCode) || accounts.exemptSales().equals(accountCode);
	}

	private static boolean isSalesOrAllowanceAccount(
		String accountCode,
		SettlementRuleSpec.AccountCodeMapping accounts
	) {
		return isSalesAccount(accountCode, accounts)
			|| SettlementCalculationEngine.SALES_ALLOWANCE_ACCOUNT_CODE.equals(accountCode);
	}

	private static long signedDelta(
		String debitAccountCode,
		String creditAccountCode,
		String targetAccountCode,
		long amountKrw
	) {
		long deltaKrw = 0L;
		if (targetAccountCode.equals(debitAccountCode)) {
			deltaKrw = Math.addExact(deltaKrw, amountKrw);
		}
		if (targetAccountCode.equals(creditAccountCode)) {
			deltaKrw = Math.subtractExact(deltaKrw, amountKrw);
		}
		return deltaKrw;
	}
}
