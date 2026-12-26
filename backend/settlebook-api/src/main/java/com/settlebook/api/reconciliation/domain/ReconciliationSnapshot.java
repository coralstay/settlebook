// ---
// title: settlebook-api/reconciliation/domain/ReconciliationSnapshot
// description: '배달 주문·복식부기 원장·회계 전송 전표의 3자 대사 일치 불변식과 감사 상세를 캡슐화하는 풍부한 도메인 모델'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-26'
// ---
// [왜] 3자 대사의 순합계 산식, 차액 판정, 미완료 전표 0건 일치 불변식을 데이터베이스 조회 서비스에서 분리해 순수 도메인 규칙으로 검증해야 한다.
// [동작] 불변 평가 커맨드(ReconciliationEvaluationCommand)로 범위·원장 장부 요약·전표 전송 요약을 받아
//   차액(discrepancy), MATCHED/MISMATCHED 판정, 원인 코드(reasonCode), 경보 필요 여부(alertable)를 불변으로 생성한다.
// [확인] DomainModelInvariantTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 대사 결과 판정과 감사 스냅샷 생성만 담당하며 자동 차액 보정 분개는 생성하지 않는다.

package com.settlebook.api.reconciliation.domain;

import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.ReconciliationStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Pure Rich Domain Model encapsulating 3-way financial reconciliation invariants and audit snapshots.
 */
@Getter
@Accessors(fluent = true)
public final class ReconciliationSnapshot {

	private static final EvaluationOutcome MATCHED_OUTCOME =
		new EvaluationOutcome(ReconciliationStatus.MATCHED, "MATCHED", false);

	private static final List<ClassificationRule> CLASSIFICATION_RULES = List.of(
		new ClassificationRule(
			snapshotContext -> !snapshotContext.metrics().platformVsLedgerDiscrepancy().isZero(),
			new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "PLATFORM_LEDGER_MISMATCH", true)
		),
		new ClassificationRule(
			snapshotContext -> !snapshotContext.ledgerBook().dailySettlementProjectionDiscrepancy().isZero(),
			new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "PROJECTION_LEDGER_MISMATCH", true)
		),
		new ClassificationRule(
			snapshotContext -> snapshotContext.vouchers().hasDispatchFailureOrStalePending(),
			new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "ERP_DISPATCH_FAILED", true)
		),
		new ClassificationRule(
			snapshotContext -> !snapshotContext.metrics().unexplainedLedgerVsErpDrift().isZero(),
			new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "LEDGER_ERP_AMOUNT_DRIFT", true)
		),
		new ClassificationRule(
			snapshotContext -> snapshotContext.freshPendingVoucherCount() > 0,
			new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "PIPELINE_IN_FLIGHT", false)
		),
		new ClassificationRule(
			snapshotContext -> snapshotContext.vouchers().unvoucheredOriginalCount() > 0,
			new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "BATCH_PENDING_CONSOLIDATION", false)
		),
		new ClassificationRule(
			snapshotContext -> !snapshotContext.metrics().ledgerVsErpGrossDrift().isZero()
				|| snapshotContext.unresolvedCount() != 0,
			new EvaluationOutcome(ReconciliationStatus.MISMATCHED, "LEDGER_ERP_AMOUNT_DRIFT", true)
		)
	);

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
		ReconciliationScope scope,
		ReconciliationStatus status,
		DiscrepancyMetrics metrics,
		Map<String, Object> details
	) {
		this.id = scope.id();
		this.tenantId = scope.tenantId();
		this.businessDate = scope.businessDate();
		this.status = Objects.requireNonNull(status, "status must not be null");
		this.platformNetTotal = metrics.platformNetTotal();
		this.ledgerNetTotal = metrics.ledgerNetTotal();
		this.erpVoucherNetTotal = metrics.erpVoucherNetTotal();
		this.discrepancy = metrics.discrepancy();
		this.details = Collections.unmodifiableMap(new LinkedHashMap<>(details));
		this.executedAt = scope.executedAt();
	}

	public static ReconciliationSnapshot evaluate(ReconciliationEvaluationCommand command) {
		Objects.requireNonNull(command, "command must not be null");
		ReconciliationScope scope = command.scope();
		LedgerBookSummary ledgerBook = command.ledgerBook();
		VoucherDispatchSummary vouchers = command.voucherDispatch();

		int freshPendingVoucherCount = vouchers.pendingCount() - vouchers.stalePendingCount();
		int unresolvedCount = Math.addExact(
			Math.addExact(vouchers.pendingCount(), vouchers.failedCount()),
			vouchers.deadLetterCount()
		);
		DiscrepancyMetrics metrics = computeDiscrepancyMetrics(ledgerBook, vouchers);
		EvaluationContext evaluationContext = new EvaluationContext(
			ledgerBook,
			vouchers,
			metrics,
			freshPendingVoucherCount,
			unresolvedCount
		);
		EvaluationOutcome outcome = classifyEvaluationOutcome(evaluationContext); // ---- 1
		Map<String, Object> details = buildAuditDetails(ledgerBook, vouchers, metrics, freshPendingVoucherCount, outcome);

		return new ReconciliationSnapshot(scope, outcome.status(), metrics, details);
	}

	private static DiscrepancyMetrics computeDiscrepancyMetrics(
		LedgerBookSummary ledgerBook,
		VoucherDispatchSummary vouchers
	) {
		MoneyKrw ledgerAdjustmentTotal = ledgerBook.ledgerManualAdjustment().plus(ledgerBook.ledgerPartialRefund());
		MoneyKrw erpSentAdjustmentTotal = vouchers.erpSentManualAdjustment().plus(vouchers.erpSentPartialRefund());
		MoneyKrw ledgerNetTotal = ledgerBook.ledgerOriginal()
			.plus(ledgerBook.ledgerManualAdjustment())
			.minus(ledgerBook.ledgerReversal())
			.minus(ledgerBook.ledgerPartialRefund()); // ---- 2
		MoneyKrw erpVoucherNetTotal = vouchers.erpSentOriginal()
			.plus(vouchers.erpSentManualAdjustment())
			.minus(vouchers.erpSentReversal())
			.minus(vouchers.erpSentPartialRefund());
		MoneyKrw platformVsLedgerDiscrepancy = ledgerBook.platformNetTotal().minus(ledgerBook.ledgerPlatformNetTotal());
		MoneyKrw ledgerVsErpNetDiff = ledgerNetTotal.minus(erpVoucherNetTotal);
		MoneyKrw ledgerVsErpGrossDrift = ledgerBook.ledgerOriginal().minus(vouchers.erpSentOriginal()).abs()
			.plus(ledgerBook.ledgerManualAdjustment().minus(vouchers.erpSentManualAdjustment()).abs())
			.plus(ledgerBook.ledgerPartialRefund().minus(vouchers.erpSentPartialRefund()).abs())
			.plus(ledgerBook.ledgerReversal().minus(vouchers.erpSentReversal()).abs());
		MoneyKrw unexplainedLedgerVsErpDrift = computeUnexplainedLedgerVsErpDrift(ledgerBook, vouchers);
		MoneyKrw discrepancy = platformVsLedgerDiscrepancy.abs()
			.plus(ledgerBook.dailySettlementProjectionDiscrepancy().abs())
			.plus(ledgerVsErpGrossDrift);
		return new DiscrepancyMetrics(
			ledgerBook.platformNetTotal(),
			ledgerNetTotal,
			erpVoucherNetTotal,
			ledgerAdjustmentTotal,
			erpSentAdjustmentTotal,
			platformVsLedgerDiscrepancy,
			ledgerVsErpNetDiff,
			ledgerVsErpGrossDrift,
			unexplainedLedgerVsErpDrift,
			discrepancy
		);
	}

	private static MoneyKrw computeUnexplainedLedgerVsErpDrift(
		LedgerBookSummary ledgerBook,
		VoucherDispatchSummary vouchers
	) {
		MoneyKrw expectedOriginalAccounted = vouchers.erpSentOriginal()
			.plus(vouchers.pendingOriginal())
			.plus(vouchers.unvoucheredOriginalAmount());
		MoneyKrw expectedManualAdjustmentAccounted = vouchers.erpSentManualAdjustment()
			.plus(vouchers.pendingManualAdjustment());
		MoneyKrw expectedPartialRefundAccounted = vouchers.erpSentPartialRefund()
			.plus(vouchers.pendingPartialRefund());
		MoneyKrw expectedReversalAccounted = vouchers.erpSentReversal()
			.plus(vouchers.pendingReversal());
		return ledgerBook.ledgerOriginal().minus(expectedOriginalAccounted).abs()
			.plus(ledgerBook.ledgerManualAdjustment().minus(expectedManualAdjustmentAccounted).abs())
			.plus(ledgerBook.ledgerPartialRefund().minus(expectedPartialRefundAccounted).abs())
			.plus(ledgerBook.ledgerReversal().minus(expectedReversalAccounted).abs());
	}

	private static EvaluationOutcome classifyEvaluationOutcome(EvaluationContext context) {
		return CLASSIFICATION_RULES.stream()
			.filter(rule -> rule.condition().test(context))
			.map(ClassificationRule::outcome)
			.findFirst()
			.orElse(MATCHED_OUTCOME);
	}

	private static Map<String, Object> buildAuditDetails(
		LedgerBookSummary ledgerBook,
		VoucherDispatchSummary vouchers,
		DiscrepancyMetrics metrics,
		int freshPendingVoucherCount,
		EvaluationOutcome outcome
	) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("ledgerPlatformNetTotalKrw", ledgerBook.ledgerPlatformNetTotal().amountKrw());
		details.put("platformVsLedgerDiscrepancyKrw", metrics.platformVsLedgerDiscrepancy().amountKrw());
		details.put("dailySettlementProjectionDiscrepancyKrw", ledgerBook.dailySettlementProjectionDiscrepancy().amountKrw());
		details.put("ledgerVsErpDiscrepancyKrw", metrics.ledgerVsErpNetDiff().amountKrw());
		details.put("ledgerVsErpGrossDriftKrw", metrics.ledgerVsErpGrossDrift().amountKrw());
		details.put("unexplainedLedgerVsErpDriftKrw", metrics.unexplainedLedgerVsErpDrift().amountKrw());
		details.put("ledgerOriginalKrw", ledgerBook.ledgerOriginal().amountKrw());
		details.put("ledgerAdjustmentKrw", metrics.ledgerAdjustmentTotal().amountKrw());
		details.put("ledgerManualAdjustmentKrw", ledgerBook.ledgerManualAdjustment().amountKrw());
		details.put("ledgerPartialRefundKrw", ledgerBook.ledgerPartialRefund().amountKrw());
		details.put("ledgerReversalKrw", ledgerBook.ledgerReversal().amountKrw());
		details.put("erpSentOriginalKrw", vouchers.erpSentOriginal().amountKrw());
		details.put("erpSentAdjustmentKrw", metrics.erpSentAdjustmentTotal().amountKrw());
		details.put("erpSentManualAdjustmentKrw", vouchers.erpSentManualAdjustment().amountKrw());
		details.put("erpSentPartialRefundKrw", vouchers.erpSentPartialRefund().amountKrw());
		details.put("erpSentReversalKrw", vouchers.erpSentReversal().amountKrw());
		details.put("pendingVoucherCount", vouchers.pendingCount());
		details.put("freshPendingVoucherCount", freshPendingVoucherCount);
		details.put("stalePendingVoucherCount", vouchers.stalePendingCount());
		details.put("failedVoucherCount", vouchers.failedCount());
		details.put("deadLetterVoucherCount", vouchers.deadLetterCount());
		details.put("deadLetterOutboxCount", vouchers.deadLetterOutboxCount());
		details.put("unvoucheredOriginalCount", vouchers.unvoucheredOriginalCount());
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

	public record ReconciliationScope(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		OffsetDateTime executedAt
	) {
		public ReconciliationScope {
			Objects.requireNonNull(id, "id must not be null");
			Objects.requireNonNull(tenantId, "tenantId must not be null");
			Objects.requireNonNull(businessDate, "businessDate must not be null");
			Objects.requireNonNull(executedAt, "executedAt must not be null");
		}
	}

	public record LedgerBookSummary(
		MoneyKrw platformNetTotal,
		MoneyKrw ledgerPlatformNetTotal,
		MoneyKrw ledgerOriginal,
		MoneyKrw ledgerManualAdjustment,
		MoneyKrw ledgerPartialRefund,
		MoneyKrw ledgerReversal,
		MoneyKrw dailySettlementProjectionDiscrepancy
	) {
		public LedgerBookSummary {
			Objects.requireNonNull(platformNetTotal, "platformNetTotal must not be null");
			Objects.requireNonNull(ledgerPlatformNetTotal, "ledgerPlatformNetTotal must not be null");
			Objects.requireNonNull(ledgerOriginal, "ledgerOriginal must not be null");
			Objects.requireNonNull(ledgerManualAdjustment, "ledgerManualAdjustment must not be null");
			Objects.requireNonNull(ledgerPartialRefund, "ledgerPartialRefund must not be null");
			Objects.requireNonNull(ledgerReversal, "ledgerReversal must not be null");
			Objects.requireNonNull(
				dailySettlementProjectionDiscrepancy,
				"dailySettlementProjectionDiscrepancy must not be null"
			);
		}
	}

	public record VoucherDispatchSummary(
		MoneyKrw erpSentOriginal,
		MoneyKrw erpSentManualAdjustment,
		MoneyKrw erpSentPartialRefund,
		MoneyKrw erpSentReversal,
		MoneyKrw pendingOriginal,
		MoneyKrw pendingManualAdjustment,
		MoneyKrw pendingPartialRefund,
		MoneyKrw pendingReversal,
		MoneyKrw unvoucheredOriginalAmount,
		int pendingCount,
		int stalePendingCount,
		int failedCount,
		int deadLetterCount,
		int deadLetterOutboxCount,
		int unvoucheredOriginalCount
	) {
		public VoucherDispatchSummary(
			MoneyKrw erpSentOriginal,
			MoneyKrw erpSentManualAdjustment,
			MoneyKrw erpSentPartialRefund,
			MoneyKrw erpSentReversal,
			int pendingCount,
			int stalePendingCount,
			int failedCount,
			int deadLetterCount,
			int unvoucheredOriginalCount
		) {
			this(
				erpSentOriginal,
				erpSentManualAdjustment,
				erpSentPartialRefund,
				erpSentReversal,
				MoneyKrw.ZERO,
				MoneyKrw.ZERO,
				MoneyKrw.ZERO,
				MoneyKrw.ZERO,
				MoneyKrw.ZERO,
				pendingCount,
				stalePendingCount,
				failedCount,
				deadLetterCount,
				0,
				unvoucheredOriginalCount
			);
		}

		public VoucherDispatchSummary {
			Objects.requireNonNull(erpSentOriginal, "erpSentOriginal must not be null");
			Objects.requireNonNull(erpSentManualAdjustment, "erpSentManualAdjustment must not be null");
			Objects.requireNonNull(erpSentPartialRefund, "erpSentPartialRefund must not be null");
			Objects.requireNonNull(erpSentReversal, "erpSentReversal must not be null");
			Objects.requireNonNull(pendingOriginal, "pendingOriginal must not be null");
			Objects.requireNonNull(pendingManualAdjustment, "pendingManualAdjustment must not be null");
			Objects.requireNonNull(pendingPartialRefund, "pendingPartialRefund must not be null");
			Objects.requireNonNull(pendingReversal, "pendingReversal must not be null");
			Objects.requireNonNull(unvoucheredOriginalAmount, "unvoucheredOriginalAmount must not be null");
			validateVoucherCounts(
				pendingCount,
				stalePendingCount,
				failedCount,
				deadLetterCount,
				deadLetterOutboxCount,
				unvoucheredOriginalCount
			);
		}

		boolean hasDispatchFailureOrStalePending() {
			return failedCount > 0 || deadLetterCount > 0 || stalePendingCount > 0 || deadLetterOutboxCount > 0;
		}

		private static void validateVoucherCounts(
			int pendingCount,
			int stalePendingCount,
			int failedCount,
			int deadLetterCount,
			int deadLetterOutboxCount,
			int unvoucheredOriginalCount
		) {
			int minimumCount = Math.min(
				Math.min(Math.min(pendingCount, stalePendingCount), Math.min(failedCount, deadLetterCount)),
				Math.min(deadLetterOutboxCount, unvoucheredOriginalCount)
			);
			if (minimumCount < 0 || stalePendingCount > pendingCount) {
				throw new IllegalArgumentException(
					"Voucher counts must be non-negative and stalePending <= pending"
				);
			}
		}
	}

	public record ReconciliationEvaluationCommand(
		ReconciliationScope scope,
		LedgerBookSummary ledgerBook,
		VoucherDispatchSummary voucherDispatch
	) {
		public ReconciliationEvaluationCommand {
			Objects.requireNonNull(scope, "scope must not be null");
			Objects.requireNonNull(ledgerBook, "ledgerBook must not be null");
			Objects.requireNonNull(voucherDispatch, "voucherDispatch must not be null");
		}
	}

	private record DiscrepancyMetrics(
		MoneyKrw platformNetTotal,
		MoneyKrw ledgerNetTotal,
		MoneyKrw erpVoucherNetTotal,
		MoneyKrw ledgerAdjustmentTotal,
		MoneyKrw erpSentAdjustmentTotal,
		MoneyKrw platformVsLedgerDiscrepancy,
		MoneyKrw ledgerVsErpNetDiff,
		MoneyKrw ledgerVsErpGrossDrift,
		MoneyKrw unexplainedLedgerVsErpDrift,
		MoneyKrw discrepancy
	) {
	}

	private record EvaluationContext(
		LedgerBookSummary ledgerBook,
		VoucherDispatchSummary vouchers,
		DiscrepancyMetrics metrics,
		int freshPendingVoucherCount,
		int unresolvedCount
	) {
	}

	private record EvaluationOutcome(
		ReconciliationStatus status,
		String reasonCode,
		boolean alertable
	) {
	}

	private record ClassificationRule(
		Predicate<EvaluationContext> condition,
		EvaluationOutcome outcome
	) {
	}
}

// ======== 노트 ========
// 1 무차액·무미완료 일치 불변식
//   설명: 금액 차액이 0원이어도 대기(PENDING)·실패(FAILED)·사서함(DEAD_LETTER) 전표가 남아 있으면 상쇄 착시가 가능하므로 전표 건수 0건까지 함께 요구한다.
//   관련: M4ReconciliationAndQueryOptimizationTest.java, AccountingVoucher.java
//   개념: 3자 대사 일치 조건(Three-Way Reconciliation Invariant)
// 2 불변 원장 순합계 산식
//   설명: 원장은 덮어쓰기 없이 추가 전용으로 쌓이므로 당일 순합계는 원본(ORIGINAL)과 조정(ADJUSTMENT) 합에서 역분개(REVERSAL)를 차감해 계산한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, ReconciliationService.java
//   개념: 불변 복식부기 원장(Immutable Double-Entry Ledger), 역분개 차감
