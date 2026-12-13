// ---
// title: settlebook-api/reconciliation/SettlementReportService
// description: 'SettlementReportRepository를 행 수준 보안 트랜잭션으로 조율해 매장·일별 정산·키셋 원장을 조회하는 읽기 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 읽기 전용 리포트 응용 계층에서 원시 jOOQ SQL을 분리해 모든 응용 서비스가 동일한 육각형 영속 어댑터 관례를 따르게 한다.
// [동작] TenantTransactionExecutor 행 수준 보안 경계 안에서 SettlementReportRepository로 매장 목록, 일별 정산, 1~100건 범위의 키셋 원장을 조회한다.
// [확인] M4ReconciliationAndQueryOptimizationTest(중복·누락·N+1 부재 및 24만 행 벤치마크)와 ArchitectureBoundaryTest로 검증했다.
// [한계] 페이지 크기는 1~100건으로 고정 제한되며 전체 건수(COUNT) 합계나 임의 페이지 번호 점프는 제공하지 않는다.

package com.settlebook.api.reconciliation;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Application service orchestrating tenant-isolated settlement and double-entry ledger queries.
 */
@Service
public class SettlementReportService {

	private static final int MIN_KEYSET_LIMIT = 1;
	private static final int MAX_KEYSET_LIMIT = 100;

	private final SettlementReportRepository repository;
	private final TenantTransactionExecutor tenantTx;

	public SettlementReportService(SettlementReportRepository repository, TenantTransactionExecutor tenantTx) {
		this.repository = repository;
		this.tenantTx = tenantTx;
	}

	public List<StoreView> listStores(UUID tenantId) {
		return tenantTx.executeAsTenant(tenantId, repository::findStores);
	}

	public List<DailySettlementView> listDailyStoreSettlements(
		UUID tenantId,
		LocalDate from,
		LocalDate to,
		UUID storeId,
		String platformCode
	) {
		return tenantTx.executeAsTenant(
			tenantId,
			() -> repository.findDailyStoreSettlements(from, to, storeId, platformCode)
		);
	}

	public KeysetLedgerPage listLedgersKeyset(
		UUID tenantId,
		LocalDate from,
		LocalDate to,
		LocalDate cursorBusinessDate,
		UUID cursorId,
		int requestedLimit
	) {
		int limit = Math.clamp(requestedLimit, MIN_KEYSET_LIMIT, MAX_KEYSET_LIMIT);
		return tenantTx.executeAsTenant(
			tenantId,
			() -> repository.findLedgersKeyset(from, to, cursorBusinessDate, cursorId, limit)
		);
	}

	public record StoreView(UUID id, String storeCode, String name, String businessRegistrationNo, String status) {
	}

	public record DailySettlementView(
		UUID id,
		UUID storeId,
		String storeCode,
		String storeName,
		LocalDate businessDate,
		String platformCode,
		int orderCount,
		int cancelledCount,
		long grossSalesKrw,
		long platformFeeKrw,
		long royaltyFeeKrw,
		long deliveryFeeKrw,
		long couponHqKrw,
		long couponStoreKrw,
		long vatAmountKrw,
		long netSettlementKrw
	) {
	}

	public record LedgerLineView(
		short lineNo,
		String entrySide,
		String accountCode,
		String accountName,
		long amountKrw,
		String memo
	) {
	}

	public record LedgerEntryView(
		UUID id,
		UUID storeId,
		LocalDate businessDate,
		int ruleVersion,
		String entryType,
		UUID reversedEntryId,
		long totalDebitKrw,
		long totalCreditKrw,
		String description,
		OffsetDateTime postedAt,
		List<LedgerLineView> lines
	) {
	}

	public record KeysetLedgerPage(
		List<LedgerEntryView> items,
		boolean hasNext,
		LocalDate nextCursorDate,
		UUID nextCursorId
	) {
	}
}
