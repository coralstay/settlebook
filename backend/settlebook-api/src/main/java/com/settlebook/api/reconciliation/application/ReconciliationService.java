// ---
// title: settlebook-api/reconciliation/application/ReconciliationService
// description: 'ReconciliationSnapshot 도메인 모델과 분리된 집계·추출·감사 어댑터를 조율해 1·2계층 3자 대사를 실행·기록하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 3자 대사 응용 계층이 SQL 세부 구현과 도메인 일치 판정식을 직접 섞지 않고 명확한 흐름으로 조율하며,
//   2계층 외부 정본 대사 결과도 불변 감사 원장으로 영속 저장·조회할 수 있어야 한다.
// [동작] 행 수준 보안 REPEATABLE READ 트랜잭션에서 (tenantId, businessDate) 비차단 자문 잠금(pg_try_advisory_xact_lock)을 확보한 뒤
//   원천 집계를 로드해 ReconciliationSnapshot.evaluate()에 판정을 위임하고, 2계층 외부 대사는 트랜잭션 밖에서 외부 ERP를 조회한 뒤
//   짧은 Phase 4 트랜잭션으로 external_reconciliation_diffs에 차집합 감사 기록을 영속 저장한다.
// [확인] M4ReconciliationAndQueryOptimizationTest, AccountingPeriodAndExternalReconIntegrationTest, DomainModelInvariantTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 차액 자동 보정 분개는 생성하지 않으며, 판정 기준 불변식은 ReconciliationSnapshot과 ExternalReconciliationEvaluator가 단독으로 관리한다.

package com.settlebook.api.reconciliation.application;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.reconciliation.domain.ReconciliationSnapshot;
import com.settlebook.api.reconciliation.infra.ExternalReconciliationSourceRepository;
import com.settlebook.api.reconciliation.infra.ReconciliationAggregationRepository;
import com.settlebook.api.reconciliation.infra.ReconciliationAuditRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Application service orchestrating Tier-1 and Tier-2 3-way financial reconciliation.
 */
@Service
@RequiredArgsConstructor
public class ReconciliationService {

	static final int MAX_QUERY_RANGE_DAYS = 366;
	static final long PENDING_GRACE_WINDOW_MINUTES = 5L;

	private final ReconciliationAggregationRepository aggregationRepository;
	private final ExternalReconciliationSourceRepository externalSourceRepository;
	private final ReconciliationAuditRepository auditRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final VoucherDispatchService voucherDispatchService;
	private final MeterRegistry meterRegistry;
	private final Clock clock;
	private final InFlightReadCoalescer openReadCoalescer;

	public ReconciliationRunView runReconciliation(@NonNull UUID tenantId, @NonNull LocalDate businessDate) {
		ContractGuards.requireBusinessDateWindow(businessDate, "businessDate");
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		ReconciliationSnapshot snapshot = tenantTransactionExecutor.executeAsTenantRepeatableRead(
			tenantId,
			() -> evaluateAndPersistInternalSnapshot(tenantId, businessDate, now)
		);

		meterRegistry.counter(
			"settlebook.reconciliations.total",
			"status", snapshot.status().name(),
			"reason", snapshot.reasonCode(),
			"alertable", String.valueOf(snapshot.alertable())
		).increment();
		return ReconciliationRunView.from(snapshot);
	}

	public ExternalReconciliationEvaluator.ExternalGroundTruthReport verifyExternalGroundTruth(
		@NonNull UUID tenantId,
		@NonNull LocalDate businessDate,
		@NonNull List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> externalPlatformOrders
	) {
		return verifyExternalGroundTruth(tenantId, businessDate, externalPlatformOrders, "system@settlebook.local");
	}

	public ExternalReconciliationEvaluator.ExternalGroundTruthReport verifyExternalGroundTruth(
		@NonNull UUID tenantId,
		@NonNull LocalDate businessDate,
		@NonNull List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> externalPlatformOrders,
		@NonNull String executedByEmail
	) {
		return verifyExternalGroundTruth(
			tenantId, businessDate, externalPlatformOrders, !externalPlatformOrders.isEmpty(), executedByEmail
		);
	}

	/**
	 * Executes 2-tier External Ground-Truth 3-Way Reconciliation:
	 * captures Tier-1 snapshot + internal order/voucher keys under one REPEATABLE READ transaction,
	 * queries external Accounting ERP OUTSIDE the DB transaction, evaluates key-level set differences,
	 * and persists the immutable audit diff record in a short Phase 4 tenant transaction.
	 */
	public ExternalReconciliationEvaluator.ExternalGroundTruthReport verifyExternalGroundTruth(
		@NonNull UUID tenantId,
		@NonNull LocalDate businessDate,
		@NonNull List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> externalPlatformOrders,
		boolean verifyPlatformStatement,
		@NonNull String executedByEmail
	) {
		ContractGuards.requireBusinessDateWindow(businessDate, "businessDate");
		ContractGuards.requireNonBlank(executedByEmail, "executedByEmail");
		List<ExternalReconciliationEvaluator.ExternalPlatformOrderItem> safePlatformOrders =
			ContractGuards.immutableList(externalPlatformOrders, "externalPlatformOrders");
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		InternalGroundTruthBundle bundle = tenantTransactionExecutor.executeAsTenantRepeatableRead(tenantId, () -> {
			ReconciliationSnapshot snapshot = evaluateAndPersistInternalSnapshot(tenantId, businessDate, now);
			List<ExternalReconciliationEvaluator.InternalOrderRecord> internalOrders =
				externalSourceRepository.findOrderKeysForDate(businessDate);
			List<ExternalReconciliationEvaluator.InternalSentVoucherRecord> internalSentVouchers =
				externalSourceRepository.findSentVoucherKeysForDate(businessDate);
			Map<String, Long> inFlightInternalVoucherAmounts =
				externalSourceRepository.findInFlightVoucherAmountsForDate(businessDate);
			return new InternalGroundTruthBundle(
				snapshot,
				internalOrders,
				internalSentVouchers,
				inFlightInternalVoucherAmounts
			);
		});

		List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers =
			voucherDispatchService.fetchExternalErpVouchers(tenantId, businessDate);

		Map<String, Long> effectiveInFlightVoucherAmounts = resolvePostSnapshotVoucherAmounts(
			tenantId,
			businessDate,
			bundle,
			externalErpVouchers
		);

		ExternalReconciliationEvaluator.ExternalGroundTruthReport report = ExternalReconciliationEvaluator.evaluate(
			new ExternalReconciliationEvaluator.ExternalReconciliationInput(
				businessDate,
				ReconciliationRunView.from(bundle.snapshot()),
				safePlatformOrders,
				verifyPlatformStatement,
				bundle.internalOrders(),
				bundle.internalSentVouchers(),
				externalErpVouchers,
				effectiveInFlightVoucherAmounts
			)
		);

		String actorEmailForPersist = normalizeActorEmail(executedByEmail);
		tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			auditRepository.saveExternalDiff(UUID.randomUUID(), tenantId, report, actorEmailForPersist, now);
			return null;
		});

		meterRegistry.counter(
			"settlebook.reconciliations.external.total",
			"status", report.status(),
			"alertable", String.valueOf(report.alertable())
		).increment();
		return report;
	}

	public List<ExternalReconciliationDiffView> listExternalDiffs(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "external-reconciliation");
		return openReadCoalescer.executeCoalesced(
			tenantId,
			"recon-diffs:" + from + ":" + to,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> auditRepository.findExternalDiffs(tenantId, from, to)
			)
		);
	}

	public List<ReconciliationRunView> listRuns(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "reconciliation");
		return openReadCoalescer.executeCoalesced(
			tenantId,
			"recon-runs:" + from + ":" + to,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> auditRepository.findRuns(from, to))
		);
	}

	private ReconciliationSnapshot evaluateAndPersistInternalSnapshot(
		UUID tenantId,
		LocalDate businessDate,
		OffsetDateTime now
	) {
		if (!tenantTransactionExecutor.tryAcquireAdvisoryXactLock("reconciliation:" + tenantId + ":" + businessDate)) {
			throw new IllegalStateException(
				"Reconciliation is already running for businessDate " + businessDate
			);
		}
		ReconciliationAggregationRepository.LedgerTotals ledger =
			aggregationRepository.aggregateLedgerTotals(businessDate);
		ReconciliationAggregationRepository.VoucherTotals vouchers =
			aggregationRepository.aggregateVoucherTotals(businessDate, now.minusMinutes(PENDING_GRACE_WINDOW_MINUTES));
		ReconciliationAggregationRepository.UnvoucheredOriginalSummary unvoucheredOriginal =
			aggregationRepository.summarizeUnvoucheredOriginalEntries(businessDate);
		int deadLetterOutboxCount = aggregationRepository.countDeadLetterOutboxEvents(businessDate);

		ReconciliationSnapshot evaluated = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(UUID.randomUUID(), tenantId, businessDate, now),
				new ReconciliationSnapshot.LedgerBookSummary(
					aggregationRepository.sumActiveOrderNetPayments(businessDate),
					aggregationRepository.sumLedgerPlatformMovement(businessDate),
					ledger.original(),
					ledger.manualAdjustment(),
					ledger.partialRefund(),
					ledger.reversal(),
					aggregationRepository.sumDailySettlementProjectionDiscrepancy(businessDate)
				),
				new ReconciliationSnapshot.VoucherDispatchSummary(
					vouchers.sentOriginal(),
					vouchers.sentManualAdjustment(),
					vouchers.sentPartialRefund(),
					vouchers.sentReversal(),
					vouchers.pendingOriginal(),
					vouchers.pendingManualAdjustment(),
					vouchers.pendingPartialRefund(),
					vouchers.pendingReversal(),
					unvoucheredOriginal.totalDebitKrw(),
					vouchers.pendingCount(),
					vouchers.stalePendingCount(),
					vouchers.failedCount(),
					vouchers.deadLetterCount(),
					deadLetterOutboxCount,
					unvoucheredOriginal.count()
				)
			)
		);
		auditRepository.saveSnapshot(evaluated);
		return evaluated;
	}

	private Map<String, Long> resolvePostSnapshotVoucherAmounts(
		UUID tenantId,
		LocalDate businessDate,
		InternalGroundTruthBundle bundle,
		List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers
	) {
		Set<String> knownKeys = new LinkedHashSet<>(bundle.inFlightInternalVoucherAmounts().keySet());
		bundle.internalSentVouchers().forEach(sent -> knownKeys.add(sent.idempotencyKey().trim()));
		Set<String> candidatePostSnapshotKeys = new LinkedHashSet<>();
		for (VoucherDispatchService.ExternalErpVoucherSnapshot externalVoucher : externalErpVouchers) {
			String key = externalVoucher.idempotencyKey().trim();
			if (!knownKeys.contains(key)) {
				candidatePostSnapshotKeys.add(key);
			}
		}
		if (candidatePostSnapshotKeys.isEmpty()) {
			return bundle.inFlightInternalVoucherAmounts();
		}
		Map<String, Long> postSnapshotMatches = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> externalSourceRepository.findVoucherAmountsByIdempotencyKeys(businessDate, candidatePostSnapshotKeys)
		);
		if (postSnapshotMatches.isEmpty()) {
			return bundle.inFlightInternalVoucherAmounts();
		}
		Map<String, Long> merged = new LinkedHashMap<>(bundle.inFlightInternalVoucherAmounts());
		merged.putAll(postSnapshotMatches);
		return Map.copyOf(merged);
	}

	private static String normalizeActorEmail(String executedByEmail) {
		String trimmed = executedByEmail.trim();
		return trimmed.length() > 160 ? trimmed.substring(0, 160) : trimmed;
	}

	private record InternalGroundTruthBundle(
		ReconciliationSnapshot snapshot,
		List<ExternalReconciliationEvaluator.InternalOrderRecord> internalOrders,
		List<ExternalReconciliationEvaluator.InternalSentVoucherRecord> internalSentVouchers,
		Map<String, Long> inFlightInternalVoucherAmounts
	) {
	}

	public record ReconciliationRunView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"MATCHED", "MISMATCHED"}
		) String status,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformTotalKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long ledgerTotalKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long erpVoucherTotalKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long discrepancyKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> details,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime executedAt
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("MATCHED", "MISMATCHED");

		public ReconciliationRunView {
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
			details = ContractGuards.immutableMap(details, "details", true);
		}

		static ReconciliationRunView from(ReconciliationSnapshot snapshot) {
			return new ReconciliationRunView(
				snapshot.id(),
				snapshot.businessDate(),
				snapshot.status().name(),
				snapshot.platformNetTotal().amountKrw(),
				snapshot.ledgerNetTotal().amountKrw(),
				snapshot.erpVoucherNetTotal().amountKrw(),
				snapshot.discrepancy().amountKrw(),
				snapshot.details(),
				snapshot.executedAt()
			);
		}
	}

	public record ExternalReconciliationDiffView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"MATCHED", "MISMATCHED"}
		) String status,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean alertable,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> reasonCodes,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID internalRunId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int externalPlatformOrderCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int internalOrderCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int externalErpVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int internalSentVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int missingInSettlebookCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int extraInSettlebookCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int platformAmountDriftCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int missingInErpCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int orphanInErpCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int erpAmountDriftCount,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> details,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String executedByEmail,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime executedAt
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("MATCHED", "MISMATCHED");

		public ExternalReconciliationDiffView {
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
			reasonCodes = ContractGuards.immutableList(reasonCodes, "reasonCodes");
			if (reasonCodes.isEmpty()) {
				throw new IllegalArgumentException("reasonCodes must not be empty");
			}
			ContractGuards.requireNonNegative(externalPlatformOrderCount, "externalPlatformOrderCount");
			ContractGuards.requireNonNegative(internalOrderCount, "internalOrderCount");
			ContractGuards.requireNonNegative(externalErpVoucherCount, "externalErpVoucherCount");
			ContractGuards.requireNonNegative(internalSentVoucherCount, "internalSentVoucherCount");
			ContractGuards.requireNonNegative(missingInSettlebookCount, "missingInSettlebookCount");
			ContractGuards.requireNonNegative(extraInSettlebookCount, "extraInSettlebookCount");
			ContractGuards.requireNonNegative(platformAmountDriftCount, "platformAmountDriftCount");
			ContractGuards.requireNonNegative(missingInErpCount, "missingInErpCount");
			ContractGuards.requireNonNegative(orphanInErpCount, "orphanInErpCount");
			ContractGuards.requireNonNegative(erpAmountDriftCount, "erpAmountDriftCount");
			details = ContractGuards.immutableMap(details, "details", true);
			ContractGuards.requireNonBlank(executedByEmail, "executedByEmail");
		}
	}
}
