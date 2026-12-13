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
