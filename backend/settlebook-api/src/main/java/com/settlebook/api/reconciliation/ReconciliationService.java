// ---
// title: settlebook-api/reconciliation/ReconciliationService
// description: 'ReconciliationRepository와 ReconciliationSnapshot 도메인 모델을 조율해 3자 차액 대사를 실행·기록하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] 3자 대사 응용 계층이 SQL 세부 구현과 도메인 일치 판정식을 직접 섞지 않고 명확한 흐름으로 조율해야 한다.
// [동작] 행 수준 보안 REPEATABLE READ 트랜잭션에서 (tenantId, businessDate) 비차단 자문 잠금(pg_try_advisory_xact_lock)을 확보한 뒤
//   원천 집계를 로드해 ReconciliationSnapshot.evaluate()에 판정을 위임하고, 저장 후 Micrometer 카운터를 증가시킨다.
// [확인] M4ReconciliationAndQueryOptimizationTest, DomainModelInvariantTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 차액 자동 보정 분개는 생성하지 않으며, 판정 기준 불변식은 ReconciliationSnapshot이 단독으로 관리한다.

package com.settlebook.api.reconciliation;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Application service orchestrating 3-way financial reconciliation over ReconciliationSnapshot.
 */
@Service
@RequiredArgsConstructor
public class ReconciliationService {

	static final int MAX_QUERY_RANGE_DAYS = 366;

	private final ReconciliationRepository repository;
	private final TenantTransactionExecutor tenantTx;
	private final MeterRegistry meterRegistry;
	private final Clock clock;

	public ReconciliationRunView runReconciliation(@NonNull UUID tenantId, @NonNull LocalDate businessDate) {
		ContractGuards.requireBusinessDateWindow(businessDate, "businessDate");
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		ReconciliationSnapshot snapshot = tenantTx.executeAsTenantRepeatableRead(tenantId, () -> {
			if (!repository.tryAcquireReconciliationLock(tenantId, businessDate)) {
				throw new IllegalStateException(
					"Reconciliation is already running for businessDate " + businessDate
				);
			}
			ReconciliationSnapshot evaluated = ReconciliationSnapshot.evaluate(
				UUID.randomUUID(),
				tenantId,
				businessDate,
				repository.sumActiveOrderNetPayments(businessDate),
				repository.sumLedgerPlatformMovement(businessDate),
				repository.sumLedgerEntries(businessDate, EntryType.ORIGINAL),
				repository.sumLedgerEntries(businessDate, EntryType.ADJUSTMENT),
				repository.sumLedgerEntries(businessDate, EntryType.REVERSAL),
				repository.sumErpVouchersByStatusAndType(businessDate, VoucherStatus.SENT, EntryType.ORIGINAL),
				repository.sumErpVouchersByStatusAndType(businessDate, VoucherStatus.SENT, EntryType.ADJUSTMENT),
				repository.sumErpVouchersByStatusAndType(businessDate, VoucherStatus.SENT, EntryType.REVERSAL),
				repository.countVouchersByStatus(businessDate, VoucherStatus.PENDING),
				repository.countVouchersByStatus(businessDate, VoucherStatus.FAILED),
				repository.countVouchersByStatus(businessDate, VoucherStatus.DEAD_LETTER),
				now
			);
			repository.saveSnapshot(evaluated);
			return evaluated;
		});

		meterRegistry.counter("settlebook.reconciliations.total", "status", snapshot.status().name()).increment();
		return ReconciliationRunView.from(snapshot);
	}

	public List<ReconciliationRunView> listRuns(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "reconciliation");
		return tenantTx.executeAsTenant(tenantId, () -> repository.findRuns(from, to));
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
}
