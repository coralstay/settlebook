// ---
// title: settlebook-api/reconciliation/application/SettlementReportService
// description: 'SettlementReportRepository를 행 수준 보안 트랜잭션으로 조율해 매장·일별 정산·키셋 원장을 조회하는 읽기 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 읽기 전용 리포트 응용 계층에서 원시 jOOQ SQL을 분리해 모든 응용 서비스가 동일한 육각형 영속 어댑터 관례를
//   따르게 하고, CSV 대량 출력·다운로드(개인정보 안전성 확보조치 기준 제8조·제12조)를 불변 감사 로그에 남겨야 한다.
// [동작] TenantTransactionExecutor 행 수준 보안 경계 안에서 SettlementReportRepository로 매장 목록, 일별 정산,
//   1~100건 범위의 키셋 원장을 조회하고, CSV 내보내기 수행 시 행 수·조회 기간과 함께 DATA_EXPORT 감사 로그를 기록한다.
// [확인] M4ReconciliationAndQueryOptimizationTest, ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 페이지 크기는 1~100건으로 고정 제한되며 전체 건수(COUNT) 합계나 임의 페이지 번호 점프는 제공하지 않는다.

package com.settlebook.api.reconciliation.application;

import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.reconciliation.infra.SettlementReportRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import lombok.Builder;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.With;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Application service orchestrating tenant-isolated settlement and double-entry ledger queries.
 */
@Service
@RequiredArgsConstructor
public class SettlementReportService {

	private static final int MIN_KEYSET_LIMIT = 1;
	private static final int MAX_KEYSET_LIMIT = 100;
	private static final int MAX_CSV_EXPORT_ENTRIES = 2_000;
	static final int MAX_QUERY_RANGE_DAYS = 366;

	private final SettlementReportRepository repository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final SecurityAuditService securityAuditService;
	private final InFlightReadCoalescer openReadCoalescer;

	public List<StoreView> listStores(@NonNull UUID tenantId) {
		return openReadCoalescer.executeCoalesced(
			tenantId,
			"stores",
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, repository::findStores)
		);
	}

	public List<DailySettlementView> listDailyStoreSettlements(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		@Nullable UUID storeId,
		@Nullable String platformCode
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "daily settlement");
		String normalizedPlatform = normalizePlatformCode(platformCode);
		String platformToken = normalizedPlatform == null ? "<ALL>" : "P:" + normalizedPlatform;
		String queryKey = "daily:" + from + ":" + to + ":" + storeId + ":" + platformToken;
		return openReadCoalescer.executeCoalesced(
			tenantId,
			queryKey,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> repository.findDailyStoreSettlements(from, to, storeId, normalizedPlatform)
			)
		);
	}

	List<DailySettlementView> findDailyStoreSettlementsInsideCurrentTransaction(
		LocalDate from,
		LocalDate to,
		int maxRows
	) {
		return repository.findDailyStoreSettlementsWithLimit(from, to, null, null, maxRows);
	}

	public KeysetLedgerPage listLedgersKeyset(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		@Nullable LocalDate cursorBusinessDate,
		@Nullable UUID cursorId,
		int requestedLimit
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "ledger");
		if ((cursorBusinessDate == null) != (cursorId == null)) {
			throw new IllegalArgumentException("cursorDate and cursorId must both be provided or both omitted");
		}
		if (cursorBusinessDate != null) {
			ContractGuards.requireBusinessDateWindow(cursorBusinessDate, "cursorDate");
		}
		int limit = Math.clamp(requestedLimit, MIN_KEYSET_LIMIT, MAX_KEYSET_LIMIT);
		String queryKey = "ledgers:" + from + ":" + to + ":" + cursorBusinessDate + ":" + cursorId + ":" + limit;
		return openReadCoalescer.executeCoalesced(
			tenantId,
			queryKey,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> repository.findLedgersKeyset(from, to, cursorBusinessDate, cursorId, limit)
			)
		);
	}

	private static @Nullable String normalizePlatformCode(@Nullable String rawPlatformCode) {
		if (rawPlatformCode == null || rawPlatformCode.isBlank()) {
			return null;
		}
		return rawPlatformCode.trim().toUpperCase(Locale.ROOT);
	}

	public long coalescedOpenReadCount() {
		return openReadCoalescer.coalescedCount();
	}

	public int activeInFlightReadCount() {
		return openReadCoalescer.activeFlightCount();
	}

	public byte[] exportDailySettlementsCsv(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		@Nullable UUID storeId,
		@Nullable String platformCode
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "daily settlement");
		List<DailySettlementView> rows = tenantTransactionExecutor.executeAsTenantStreamingReadOnly(
			tenantId,
			() -> repository.findDailyStoreSettlements(from, to, storeId, platformCode)
		);
		byte[] csv = CsvExportFormatter.formatDailySettlements(rows);
		securityAuditService.recordCommitted(tenantId, AuditEventCommand.of(
			SecurityAuditService.CATEGORY_DATA_EXPORT,
			"CSV_DAILY_SETTLEMENTS_EXPORT",
			"DAILY_STORE_SETTLEMENTS",
			"rows=" + rows.size(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"from=" + from + ",to=" + to + ",storeId=" + storeId + ",platform=" + platformCode + ",bytes=" + csv.length
		));
		return csv;
	}

	public byte[] exportLedgersCsv(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		int requestedLimit
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "ledger-export");
		int limit = Math.clamp(requestedLimit, MIN_KEYSET_LIMIT, MAX_CSV_EXPORT_ENTRIES);
		List<LedgerEntryView> entries = tenantTransactionExecutor.executeAsTenantStreamingReadOnly(
			tenantId,
			() -> repository.findLedgersForExport(from, to, limit)
		);
		byte[] csv = CsvExportFormatter.formatLedgerEntries(entries);
		securityAuditService.recordCommitted(tenantId, AuditEventCommand.of(
			SecurityAuditService.CATEGORY_DATA_EXPORT,
			"CSV_LEDGERS_EXPORT",
			"LEDGER_ENTRIES",
			"entries=" + entries.size(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"from=" + from + ",to=" + to + ",limit=" + limit + ",bytes=" + csv.length
		));
		return csv;
	}

	public record StoreView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String businessRegistrationNo,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"ACTIVE", "INACTIVE", "CLOSED"}
		) String status
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("ACTIVE", "INACTIVE", "CLOSED");

		public StoreView {
			ContractGuards.requireNonBlank(storeCode, "storeCode");
			ContractGuards.requireNonBlank(name, "name");
			ContractGuards.requireNonBlank(businessRegistrationNo, "businessRegistrationNo");
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
		}
	}

	@Builder(toBuilder = true)
	@With
	public record DailySettlementView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID storeId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String storeName,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCode,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int orderCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int cancelledCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long grossSalesKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long platformFeeKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long royaltyFeeKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long deliveryFeeKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long couponHqKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long couponStoreKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long vatAmountKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long netSettlementKrw
	) {
		public DailySettlementView {
			ContractGuards.requireNonBlank(storeCode, "storeCode");
			ContractGuards.requireNonBlank(storeName, "storeName");
			ContractGuards.requireNonBlank(platformCode, "platformCode");
			ContractGuards.requireNonNegative(orderCount, "orderCount");
			ContractGuards.requireNonNegative(cancelledCount, "cancelledCount");
		}
	}

	public record LedgerLineView(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") short lineNo,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"DEBIT", "CREDIT"}
		) String entrySide,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String accountName,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long amountKrw,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String memo
	) {
		private static final Set<String> ALLOWED_SIDES = Set.of("DEBIT", "CREDIT");

		public LedgerLineView {
			ContractGuards.requirePositive(lineNo, "lineNo");
			ContractGuards.requireAllowed(entrySide, ALLOWED_SIDES, "entrySide");
			ContractGuards.requireNonBlank(accountCode, "accountCode");
			ContractGuards.requireNonBlank(accountName, "accountName");
			ContractGuards.requirePositive(amountKrw, "amountKrw");
		}
	}

	public record LedgerEntryView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID storeId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int ruleVersion,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"ORIGINAL", "REVERSAL", "ADJUSTMENT"}
		) String entryType,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID reversedEntryId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalDebitKrw,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalCreditKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime postedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<LedgerLineView> lines
	) {
		private static final Set<String> ALLOWED_ENTRY_TYPES = Set.of("ORIGINAL", "REVERSAL", "ADJUSTMENT");

		public LedgerEntryView {
			ContractGuards.requirePositive(ruleVersion, "ruleVersion");
			ContractGuards.requireAllowed(entryType, ALLOWED_ENTRY_TYPES, "entryType");
			ContractGuards.requireNonNegative(totalDebitKrw, "totalDebitKrw");
			ContractGuards.requireNonNegative(totalCreditKrw, "totalCreditKrw");
			if (totalDebitKrw != totalCreditKrw) {
				throw new IllegalArgumentException(
					"LedgerEntryView debit/credit mismatch: totalDebitKrw=" + totalDebitKrw + ", totalCreditKrw=" + totalCreditKrw
				);
			}
			ContractGuards.requireNonBlank(description, "description");
			lines = ContractGuards.immutableList(lines, "lines");
		}
	}

	public record KeysetLedgerPage(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<LedgerEntryView> items,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasNext,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) LocalDate nextCursorDate,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID nextCursorId
	) {
		public KeysetLedgerPage {
			items = ContractGuards.immutableList(items, "items");
			if (hasNext && (nextCursorDate == null || nextCursorId == null)) {
				throw new IllegalArgumentException("nextCursorDate and nextCursorId are required when hasNext is true");
			}
			if (!hasNext && (nextCursorDate != null || nextCursorId != null)) {
				throw new IllegalArgumentException("nextCursorDate and nextCursorId must be null when hasNext is false");
			}
		}
	}
}
