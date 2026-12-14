// ---
// title: settlebook-api/reconciliation/ReconciliationService
// description: 'ReconciliationRepository와 ReconciliationSnapshot 도메인 모델을 조율해 3자 차액 대사를 실행·기록하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 3자 대사 응용 계층이 SQL 세부 구현과 도메인 일치 판정식을 직접 섞지 않고 명확한 흐름으로 조율해야 한다.
// [동작] 행 수준 보안 트랜잭션에서 원천 집계를 로드해 ReconciliationSnapshot.evaluate()에 판정을 위임하고, 저장 후 Micrometer 카운터를 증가시킨다.
// [확인] M4ReconciliationAndQueryOptimizationTest, DomainModelInvariantTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 차액 자동 보정 분개는 생성하지 않으며, 판정 기준 불변식은 ReconciliationSnapshot이 단독으로 관리한다.

package com.settlebook.api.reconciliation;

import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Application service orchestrating 3-way financial reconciliation over ReconciliationSnapshot.
 */
@Service
public class ReconciliationService {

	private final ReconciliationRepository repository;
	private final TenantTransactionExecutor tenantTx;
	private final MeterRegistry meterRegistry;
	private final Clock clock;

	public ReconciliationService(
		ReconciliationRepository repository,
		TenantTransactionExecutor tenantTx,
		MeterRegistry meterRegistry,
		Clock clock
	) {
		this.repository = repository;
		this.tenantTx = tenantTx;
		this.meterRegistry = meterRegistry;
		this.clock = clock;
	}

	public ReconciliationRunView runReconciliation(UUID tenantId, LocalDate businessDate) {
		if (businessDate == null) {
			throw new IllegalArgumentException("businessDate must not be null");
		}
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		ReconciliationSnapshot snapshot = tenantTx.executeAsTenantRepeatableRead(tenantId, () -> {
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

	public List<ReconciliationRunView> listRuns(UUID tenantId, LocalDate from, LocalDate to) {
		return tenantTx.executeAsTenant(tenantId, () -> repository.findRuns(from, to));
	}

	public record ReconciliationRunView(
		UUID id,
		LocalDate businessDate,
		String status,
		long platformTotalKrw,
		long ledgerTotalKrw,
		long erpVoucherTotalKrw,
		long discrepancyKrw,
		Map<String, Object> details,
		OffsetDateTime executedAt
	) {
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
