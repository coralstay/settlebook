// ---
// title: settlebook-api/reconciliation/ReconciliationSnapshot
// description: '배달 주문·복식부기 원장·회계 전송 전표의 3자 대사 일치 불변식과 감사 상세를 캡슐화하는 풍부한 도메인 모델'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] 3자 대사의 순합계 산식, 차액 판정, 미완료 전표 0건 일치 불변식을 데이터베이스 조회 서비스에서 분리해 순수 도메인 규칙으로 검증해야 한다.
// [동작] 원장·전표의 원분개·조정·역분개 금액과 미완료 전표 건수(신선 대기·장기 체류 대기 구분)를 받아
//   차액(discrepancy), MATCHED/MISMATCHED 판정, 원인 코드(reasonCode), 경보 필요 여부(alertable)를 불변으로 생성한다.
// [확인] DomainModelInvariantTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 대사 결과 판정과 감사 스냅샷 생성만 담당하며 자동 차액 보정 분개는 생성하지 않는다.

package com.settlebook.api.reconciliation;

import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.ReconciliationStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Pure Rich Domain Model encapsulating 3-way financial reconciliation invariants and audit snapshots.
 */
@Getter
@Accessors(fluent = true)
public final class ReconciliationSnapshot {

	private final UUID id;
	private final UUID tenantId;
	private final LocalDate businessDate;
	private final ReconciliationStatus status;
	private final MoneyKrw platformNetTotal;
	private final MoneyKrw ledgerNetTotal;
	private final MoneyKrw erpVoucherNetTotal;
	private final MoneyKrw discrepancy;
	private final Map<String, Object> details;
	private final OffsetDateTime executedAt;

	private ReconciliationSnapshot(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		ReconciliationStatus status,
		MoneyKrw platformNetTotal,
		MoneyKrw ledgerNetTotal,
		MoneyKrw erpVoucherNetTotal,
		MoneyKrw discrepancy,
		Map<String, Object> details,
		OffsetDateTime executedAt
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.businessDate = Objects.requireNonNull(businessDate, "businessDate must not be null");
		this.status = Objects.requireNonNull(status, "status must not be null");
		this.platformNetTotal = Objects.requireNonNull(platformNetTotal, "platformNetTotal must not be null");
		this.ledgerNetTotal = Objects.requireNonNull(ledgerNetTotal, "ledgerNetTotal must not be null");
		this.erpVoucherNetTotal = Objects.requireNonNull(erpVoucherNetTotal, "erpVoucherNetTotal must not be null");
		this.discrepancy = Objects.requireNonNull(discrepancy, "discrepancy must not be null");
		this.details = Collections.unmodifiableMap(new LinkedHashMap<>(details));
		this.executedAt = Objects.requireNonNull(executedAt, "executedAt must not be null");
	}

	public static ReconciliationSnapshot evaluate(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		MoneyKrw platformNetTotal,
		MoneyKrw ledgerPlatformNetTotal,
		MoneyKrw ledgerOriginal,
		MoneyKrw ledgerAdjustment,
		MoneyKrw ledgerReversal,
		MoneyKrw erpSentOriginal,
		MoneyKrw erpSentAdjustment,
		MoneyKrw erpSentReversal,
		int pendingVoucherCount,
		int failedVoucherCount,
		int deadLetterVoucherCount,
		OffsetDateTime executedAt
	) {
		return evaluate(
			id, tenantId, businessDate, platformNetTotal, ledgerPlatformNetTotal,
			ledgerOriginal, ledgerAdjustment, ledgerReversal,
			erpSentOriginal, erpSentAdjustment, erpSentReversal,
			pendingVoucherCount, pendingVoucherCount, failedVoucherCount, deadLetterVoucherCount,
			executedAt
		);
	}

	public static ReconciliationSnapshot evaluate(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		MoneyKrw platformNetTotal,
		MoneyKrw ledgerPlatformNetTotal,
		MoneyKrw ledgerOriginal,
		MoneyKrw ledgerAdjustment,
		MoneyKrw ledgerReversal,
		MoneyKrw erpSentOriginal,
		MoneyKrw erpSentAdjustment,
		MoneyKrw erpSentReversal,
		int pendingVoucherCount,
		int stalePendingVoucherCount,
		int failedVoucherCount,
		int deadLetterVoucherCount,
		OffsetDateTime executedAt
	) {
		return evaluate(
			id, tenantId, businessDate, platformNetTotal, ledgerPlatformNetTotal,
			ledgerOriginal, ledgerAdjustment, MoneyKrw.ZERO, ledgerReversal,
			erpSentOriginal, erpSentAdjustment, MoneyKrw.ZERO, erpSentReversal,
			pendingVoucherCount, stalePendingVoucherCount, failedVoucherCount, deadLetterVoucherCount,
			executedAt
		);
	}

	public static ReconciliationSnapshot evaluate(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		MoneyKrw platformNetTotal,
		MoneyKrw ledgerPlatformNetTotal,
		MoneyKrw ledgerOriginal,
		MoneyKrw ledgerManualAdjustment,
		MoneyKrw ledgerPartialRefund,
		MoneyKrw ledgerReversal,
		MoneyKrw erpSentOriginal,
		MoneyKrw erpSentManualAdjustment,
		MoneyKrw erpSentPartialRefund,
		MoneyKrw erpSentReversal,
		int pendingVoucherCount,
		int stalePendingVoucherCount,
		int failedVoucherCount,
		int deadLetterVoucherCount,
		OffsetDateTime executedAt
	) {
		return evaluate(
			id, tenantId, businessDate, platformNetTotal, ledgerPlatformNetTotal,
			ledgerOriginal, ledgerManualAdjustment, ledgerPartialRefund, ledgerReversal,
			erpSentOriginal, erpSentManualAdjustment, erpSentPartialRefund, erpSentReversal,
			pendingVoucherCount, stalePendingVoucherCount, failedVoucherCount, deadLetterVoucherCount,
			MoneyKrw.ZERO, 0, executedAt
		);
	}

	public static ReconciliationSnapshot evaluate(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		MoneyKrw platformNetTotal,
		MoneyKrw ledgerPlatformNetTotal,
		MoneyKrw ledgerOriginal,
		MoneyKrw ledgerManualAdjustment,
		MoneyKrw ledgerPartialRefund,
		MoneyKrw ledgerReversal,
		MoneyKrw erpSentOriginal,
		MoneyKrw erpSentManualAdjustment,
		MoneyKrw erpSentPartialRefund,
		MoneyKrw erpSentReversal,
		int pendingVoucherCount,
		int stalePendingVoucherCount,
		int failedVoucherCount,
		int deadLetterVoucherCount,
		MoneyKrw dailySettlementProjectionDiscrepancy,
		int unvoucheredOriginalCount,
		OffsetDateTime executedAt
	) {
		Objects.requireNonNull(platformNetTotal, "platformNetTotal must not be null");
		Objects.requireNonNull(ledgerPlatformNetTotal, "ledgerPlatformNetTotal must not be null");
		Objects.requireNonNull(ledgerOriginal, "ledgerOriginal must not be null");
		Objects.requireNonNull(ledgerManualAdjustment, "ledgerManualAdjustment must not be null");
		Objects.requireNonNull(ledgerPartialRefund, "ledgerPartialRefund must not be null");
		Objects.requireNonNull(ledgerReversal, "ledgerReversal must not be null");
		Objects.requireNonNull(erpSentOriginal, "erpSentOriginal must not be null");
		Objects.requireNonNull(erpSentManualAdjustment, "erpSentManualAdjustment must not be null");
		Objects.requireNonNull(erpSentPartialRefund, "erpSentPartialRefund must not be null");
		Objects.requireNonNull(erpSentReversal, "erpSentReversal must not be null");
		Objects.requireNonNull(dailySettlementProjectionDiscrepancy, "dailySettlementProjectionDiscrepancy must not be null");
		validateNonNegativeVoucherCounts(
			pendingVoucherCount,
			stalePendingVoucherCount,
			failedVoucherCount,
			deadLetterVoucherCount,
			unvoucheredOriginalCount
		);
		int freshPendingVoucherCount = pendingVoucherCount - stalePendingVoucherCount;
		MoneyKrw ledgerAdjustmentTotal = ledgerManualAdjustment.plus(ledgerPartialRefund);
		MoneyKrw erpSentAdjustmentTotal = erpSentManualAdjustment.plus(erpSentPartialRefund);
		MoneyKrw ledgerNetTotal = ledgerOriginal.plus(ledgerManualAdjustment)
			.minus(ledgerReversal)
			.minus(ledgerPartialRefund); // ---- 1
		MoneyKrw erpVoucherNetTotal = erpSentOriginal.plus(erpSentManualAdjustment)
			.minus(erpSentReversal)
			.minus(erpSentPartialRefund);
		MoneyKrw platformVsLedgerDiscrepancy = platformNetTotal.minus(ledgerPlatformNetTotal);
		MoneyKrw ledgerVsErpNetDiff = ledgerNetTotal.minus(erpVoucherNetTotal);
		MoneyKrw ledgerVsErpGrossDrift = ledgerOriginal.minus(erpSentOriginal).abs()
			.plus(ledgerManualAdjustment.minus(erpSentManualAdjustment).abs())
			.plus(ledgerPartialRefund.minus(erpSentPartialRefund).abs())
			.plus(ledgerReversal.minus(erpSentReversal).abs());
		MoneyKrw discrepancy = platformVsLedgerDiscrepancy.abs()
			.plus(dailySettlementProjectionDiscrepancy.abs())
			.plus(ledgerVsErpGrossDrift);

		int unresolvedCount = Math.addExact(
			Math.addExact(pendingVoucherCount, failedVoucherCount),
			deadLetterVoucherCount
		);
		EvaluationOutcome outcome = classifyEvaluationOutcome(
			platformVsLedgerDiscrepancy,
			dailySettlementProjectionDiscrepancy,
			ledgerVsErpGrossDrift,
			unresolvedCount,
			freshPendingVoucherCount,
			stalePendingVoucherCount,
			failedVoucherCount,
			deadLetterVoucherCount,
			unvoucheredOriginalCount
		); // ---- 2

		Map<String, Object> details = buildAuditDetails(
			ledgerPlatformNetTotal,
			platformVsLedgerDiscrepancy,
			dailySettlementProjectionDiscrepancy,
			ledgerVsErpNetDiff,
			ledgerVsErpGrossDrift,
			ledgerOriginal,
			ledgerAdjustmentTotal,
			ledgerManualAdjustment,
			ledgerPartialRefund,
			ledgerReversal,
			erpSentOriginal,
			erpSentAdjustmentTotal,
			erpSentManualAdjustment,
			erpSentPartialRefund,
			erpSentReversal,
			pendingVoucherCount,
			freshPendingVoucherCount,
			stalePendingVoucherCount,
			failedVoucherCount,
			deadLetterVoucherCount,
			unvoucheredOriginalCount,
			outcome
		);

		return new ReconciliationSnapshot(
			id, tenantId, businessDate, outcome.status(),
			platformNetTotal, ledgerNetTotal, erpVoucherNetTotal, discrepancy,
			details, executedAt
		);
	}

	private record EvaluationOutcome(
		ReconciliationStatus status,
		String reasonCode,
		boolean alertable
	) {
	}

	private static void validateNonNegativeVoucherCounts(
		int pendingVoucherCount,
		int stalePendingVoucherCount,
		int failedVoucherCount,
		int deadLetterVoucherCount,
		int unvoucheredOriginalCount
	) {
		boolean invalidCount = pendingVoucherCount < 0
			|| stalePendingVoucherCount < 0
			|| stalePendingVoucherCount > pendingVoucherCount
			|| failedVoucherCount < 0
			|| deadLetterVoucherCount < 0
			|| unvoucheredOriginalCount < 0;
		if (invalidCount) {
			throw new IllegalArgumentException("Voucher counts must be non-negative and stalePending <= pending");
		}
	}

	private static EvaluationOutcome classifyEvaluationOutcome(
		MoneyKrw platformVsLedgerDiscrepancy,
		MoneyKrw dailySettlementProjectionDiscrepancy,
		MoneyKrw ledgerVsErpGrossDrift,
		int unresolvedCount,
		int freshPendingVoucherCount,
		int stalePendingVoucherCount,
		int failedVoucherCount,
		int deadLetterVoucherCount,
		int unvoucheredOriginalCount
	) {
		if (!platformVsLedgerDiscrepancy.isZero()) {
			return new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "PLATFORM_LEDGER_MISMATCH", true);
		}
		if (!dailySettlementProjectionDiscrepancy.isZero()) {
			return new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "PROJECTION_LEDGER_MISMATCH", true);
		}
		if (failedVoucherCount > 0 || deadLetterVoucherCount > 0 || stalePendingVoucherCount > 0) {
			return new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "ERP_DISPATCH_FAILED", true);
		}
		if (freshPendingVoucherCount > 0) {
			return new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "PIPELINE_IN_FLIGHT", false);
		}
		if (unvoucheredOriginalCount > 0) {
			return new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "BATCH_PENDING_CONSOLIDATION", false);
		}
		if (!ledgerVsErpGrossDrift.isZero() || unresolvedCount != 0) {
			return new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "LEDGER_ERP_AMOUNT_DRIFT", true);
		}
		return new EvaluationOutcome(ReconciliationStatus.MATCHED, "MATCHED", false);
	}

	private static Map<String, Object> buildAuditDetails(
		MoneyKrw ledgerPlatformNetTotal,
		MoneyKrw platformVsLedgerDiscrepancy,
		MoneyKrw dailySettlementProjectionDiscrepancy,
		MoneyKrw ledgerVsErpNetDiff,
		MoneyKrw ledgerVsErpGrossDrift,
		MoneyKrw ledgerOriginal,
		MoneyKrw ledgerAdjustmentTotal,
		MoneyKrw ledgerManualAdjustment,
		MoneyKrw ledgerPartialRefund,
		MoneyKrw ledgerReversal,
		MoneyKrw erpSentOriginal,
		MoneyKrw erpSentAdjustmentTotal,
		MoneyKrw erpSentManualAdjustment,
		MoneyKrw erpSentPartialRefund,
		MoneyKrw erpSentReversal,
		int pendingVoucherCount,
		int freshPendingVoucherCount,
		int stalePendingVoucherCount,
		int failedVoucherCount,
		int deadLetterVoucherCount,
		int unvoucheredOriginalCount,
		EvaluationOutcome outcome
	) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("ledgerPlatformNetTotalKrw", ledgerPlatformNetTotal.amountKrw());
		details.put("platformVsLedgerDiscrepancyKrw", platformVsLedgerDiscrepancy.amountKrw());
		details.put("dailySettlementProjectionDiscrepancyKrw", dailySettlementProjectionDiscrepancy.amountKrw());
		details.put("ledgerVsErpDiscrepancyKrw", ledgerVsErpNetDiff.amountKrw());
		details.put("ledgerVsErpGrossDriftKrw", ledgerVsErpGrossDrift.amountKrw());
		details.put("ledgerOriginalKrw", ledgerOriginal.amountKrw());
		details.put("ledgerAdjustmentKrw", ledgerAdjustmentTotal.amountKrw());
		details.put("ledgerManualAdjustmentKrw", ledgerManualAdjustment.amountKrw());
		details.put("ledgerPartialRefundKrw", ledgerPartialRefund.amountKrw());
		details.put("ledgerReversalKrw", ledgerReversal.amountKrw());
		details.put("erpSentOriginalKrw", erpSentOriginal.amountKrw());
		details.put("erpSentAdjustmentKrw", erpSentAdjustmentTotal.amountKrw());
		details.put("erpSentManualAdjustmentKrw", erpSentManualAdjustment.amountKrw());
		details.put("erpSentPartialRefundKrw", erpSentPartialRefund.amountKrw());
		details.put("erpSentReversalKrw", erpSentReversal.amountKrw());
		details.put("pendingVoucherCount", pendingVoucherCount);
		details.put("freshPendingVoucherCount", freshPendingVoucherCount);
		details.put("stalePendingVoucherCount", stalePendingVoucherCount);
		details.put("failedVoucherCount", failedVoucherCount);
		details.put("deadLetterVoucherCount", deadLetterVoucherCount);
		details.put("unvoucheredOriginalCount", unvoucheredOriginalCount);
		details.put("reasonCode", outcome.reasonCode());
		details.put("alertable", outcome.alertable());
		return details;
	}

	public String reasonCode() {
		return String.valueOf(details.getOrDefault("reasonCode", status.name()));
	}

	public boolean alertable() {
		return Boolean.TRUE.equals(details.get("alertable"));
	}

	public boolean isMismatched() {
		return status.isMismatched();
	}
}

// ======== 노트 ========
// 1 불변 원장 순합계 산식
//   설명: 원장은 덮어쓰기 없이 추가 전용으로 쌓이므로 당일 순합계는 원본(ORIGINAL)과 조정(ADJUSTMENT) 합에서 역분개(REVERSAL)를 차감해 계산한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, ReconciliationService.java
//   개념: 불변 복식부기 원장(Immutable Double-Entry Ledger), 역분개 차감
// 2 무차액·무미완료 일치 불변식
//   설명: 금액 차액이 0원이어도 대기(PENDING)·실패(FAILED)·사서함(DEAD_LETTER) 전표가 남아 있으면 상쇄 착시가 가능하므로 전표 건수 0건까지 함께 요구한다.
//   관련: M4ReconciliationAndQueryOptimizationTest.java, AccountingVoucher.java
//   개념: 3자 대사 일치 조건(Three-Way Reconciliation Invariant)
