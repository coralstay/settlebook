// ---
// title: settlebook-api/settlement/domain/engine/SettlementCalculationResult
// description: '정산 계산 결과와 차변·대변 균형·역분개 생성·계정별 집계를 스스로 캡슐화하는 풍부한 분개 모델'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 정산 엔진 출력과 복식부기 분개 초안이 불변이면서 대차 균형 검증, 역분개 생성, 계정별 합산 행위를 스스로 소유해야 한다.
// [동작] EntryType·EntrySide·MoneyKrw 기반의 LedgerDraft·LedgerLineDraft를 정의하고, balanced() 팩터리, reverse() 역분개 생성,
//   sumFor() 계정별 합산, netBalanceByAccount() 계정 순잔액 계산을 객체 내부에 캡슐화한다.
// [확인] DomainModelInvariantTest, SettlementCalculationEngineTest, SettlementCalculationEngineEdgeCaseTest,
//   M2SecurityAndRulesIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 차변·대변 외 단식 메모 행이나 원화 외 다중 통화 분개는 표현하지 않는다.

package com.settlebook.api.settlement.domain.engine;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.MoneyKrw;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.Builder;
import lombok.NonNull;
import lombok.With;
import org.jspecify.annotations.Nullable;

@Builder(toBuilder = true)
@With
public record SettlementCalculationResult(
	@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int ruleVersion,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long grossAmountKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long deliveryFeeKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformCouponKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long hqCouponKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long storeCouponKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long taxableSupplyKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long vatPayableKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long exemptSalesKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformFeeKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long royaltyFeeKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformReceivableKrw,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long netStoreSettlementKrw,
	@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LedgerDraft ledgerDraft
) {
	public SettlementCalculationResult {
		ContractGuards.requireNonNegative(ruleVersion, "ruleVersion");
	}

	public record LedgerDraft(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) EntryType entryType,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalDebitKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalCreditKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<LedgerLineDraft> lines
	) {
		public LedgerDraft {
			ContractGuards.requireNonBlank(description, "description");
			lines = ContractGuards.immutableList(lines, "lines");
			long debitSum = lines.stream()
				.filter(l -> l.entrySide() == EntrySide.DEBIT)
				.mapToLong(LedgerLineDraft::amountKrw)
				.sum();
			long creditSum = lines.stream()
				.filter(l -> l.entrySide() == EntrySide.CREDIT)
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

		public static LedgerDraft balanced(
			LocalDate businessDate,
			EntryType entryType,
			String description,
			List<LedgerLineDraft> lines
		) {
			long debitSum = lines.stream()
				.filter(l -> l.entrySide() == EntrySide.DEBIT)
				.mapToLong(LedgerLineDraft::amountKrw)
				.sum();
			long creditSum = lines.stream()
				.filter(l -> l.entrySide() == EntrySide.CREDIT)
				.mapToLong(LedgerLineDraft::amountKrw)
				.sum();
			return new LedgerDraft(businessDate, entryType, debitSum, creditSum, description, lines);
		}

		/**
		 * Rich domain behavior: produces an immutable, mathematically balanced reversal draft
		 * flipping every DEBIT <-> CREDIT line so original + reversal nets to 0 KRW per account.
		 */
		public LedgerDraft reverse(@NonNull LocalDate reversalBusinessDate, @NonNull String reason) {
			ContractGuards.requireNonBlank(reason, "reversal reason");
			List<LedgerLineDraft> reversedLines = lines.stream()
				.map(LedgerLineDraft::flipForReversal)
				.toList();
			return new LedgerDraft(
				reversalBusinessDate,
				EntryType.REVERSAL,
				totalCreditKrw,
				totalDebitKrw,
				"역분개 (" + reason + "): " + description,
				reversedLines
			);
		}

		public MoneyKrw sumFor(EntrySide side, String accountCode) {
			long sum = lines.stream()
				.filter(line -> line.matches(side, accountCode))
				.mapToLong(LedgerLineDraft::amountKrw)
				.sum();
			return MoneyKrw.of(sum);
		}

		public Map<String, Long> netBalanceByAccount() {
			Map<String, Long> balances = new LinkedHashMap<>();
			for (LedgerLineDraft line : lines) {
				balances.merge(line.accountCode(), line.signedAmount().amountKrw(), Long::sum);
			}
			return Map.copyOf(balances);
		}
	}

	public record LedgerLineDraft(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") short lineNo,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) EntrySide entrySide,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountName,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long amountKrw,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String memo
	) {
		public LedgerLineDraft {
			ContractGuards.requirePositive(lineNo, "lineNo");
			ContractGuards.requireNonBlank(accountCode, "accountCode");
			ContractGuards.requireNonBlank(accountName, "accountName");
			ContractGuards.requirePositive(amountKrw, "Ledger line amountKrw");
		}

		public MoneyKrw amount() {
			return MoneyKrw.of(amountKrw);
		}

		public MoneyKrw signedAmount() {
			return entrySide.signed(amount());
		}

		public boolean matches(EntrySide side, String code) {
			return this.entrySide == side && this.accountCode.equals(code);
		}

		public LedgerLineDraft flipForReversal() {
			return new LedgerLineDraft(
				lineNo,
				entrySide.flip(),
				accountCode,
				accountName,
				amountKrw,
				"역분개: " + (memo == null ? "" : memo)
			);
		}
	}
}
