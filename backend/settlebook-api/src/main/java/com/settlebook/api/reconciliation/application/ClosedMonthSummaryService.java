// ---
// title: settlebook-api/reconciliation/application/ClosedMonthSummaryService
// description: '완전 마감된 달력 월(month:YYYY-MM) 고정 키로만 일별 정산 요약을 캐싱하고 미마감 구간은 L6로 우회하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] 임의 날짜·매장·플랫폼 조합 키(daily:from:to:store:platform)는 카디널리티 폭발로 캐시 축출과 적중률 저하를 유발하고,
//   미마감 일자·동시 재개방(TOCTOU)·500건 초과 월의 무음 절단은 금융 무결성을 훼손하므로 완전 마감 월만 원자 검증 후 캐싱해야 한다.
// [동작] 단일 읽기 전용 트랜잭션 안에서 closedThroughDate 재검증과 월 요약(상한 5,000건 초과 시 캐시 우회)을 함께 수행해
//   동시 재개방이나 대용량 절단 데이터가 캐시에 오염되지 않도록 차단한 뒤 메모리에서 날짜·매장·플랫폼 조건으로 필터링한다.
// [확인] CachingStrategyIntegrationTest, RuntimeResilienceAndValkeyHardeningIntegrationTest 및 ArchitectureBoundaryTest(규칙 44·45)로 검증한다.
// [한계] from 또는 to 누락, 미마감 월 포함, 동시 재개방 감지, 또는 월 5,000건 초과 요청은 예외 없이 L6 DB를 직접 조회한다.

package com.settlebook.api.reconciliation.application;

import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheLookupResult.CacheHitLayer;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.event.AccountingPeriodChangedEvent;
import com.settlebook.api.reconciliation.application.SettlementReportService.DailySettlementView;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Policy-enforcing cache decorator that caches ONLY fully closed calendar months (month:YYYY-MM, <= 12 keys/year/tenant)
 * and unconditionally bypasses L4 caching for open or partially closed months.
 */
@Service
@RequiredArgsConstructor
public class ClosedMonthSummaryService {

	private static final String PERIOD_WATERMARK_KEY = "period-watermark";
	private static final int MAX_CLOSED_MONTH_CACHE_ROWS = 5_000;
	private static final TypeReference<List<DailySettlementView>> DAILY_LIST_TYPE = new TypeReference<>() {
	};

	private static final class BypassClosedMonthCacheException extends RuntimeException {
		private BypassClosedMonthCacheException(String reason) {
			super(reason, null, false, false);
		}
	}

	private final SettlementReportService settlementReportService;
	private final AccountingPeriodJpaRepository accountingPeriodJpaRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final TwoTierCacheService twoTierCacheService;
	private final ObjectMapper objectMapper;

	public CacheLookupResult<List<DailySettlementView>> listDailySettlementsWithCaching(
		@NonNull UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		@Nullable UUID storeId,
		@Nullable String platformCode
	) {
		ContractGuards.requireDateRangeBounded(from, to, SettlementReportService.MAX_QUERY_RANGE_DAYS, "daily settlement");
		String normalizedPlatform = normalizePlatformCode(platformCode);
		if (from == null || to == null || !isEntireSpannedCalendarRangeClosed(tenantId, to)) {
			return bypassOpenFinancialLookup(tenantId, from, to, storeId, normalizedPlatform);
		}
		try {
			return loadAndFilterClosedMonths(tenantId, from, to, storeId, normalizedPlatform);
		} catch (BypassClosedMonthCacheException bypassException) {
			return bypassOpenFinancialLookup(tenantId, from, to, storeId, normalizedPlatform);
		}
	}

	private CacheLookupResult<List<DailySettlementView>> loadAndFilterClosedMonths(
		UUID tenantId,
		LocalDate from,
		LocalDate to,
		@Nullable UUID storeId,
		@Nullable String normalizedPlatform
	) {
		long startNanos = System.nanoTime();
		List<YearMonth> spannedMonths = enumerateSpannedMonths(from, to);
		List<DailySettlementView> filteredRows = new ArrayList<>();
		CacheHitLayer aggregateLayer = null;
		long minRemainingTtlSeconds = Long.MAX_VALUE;

		for (YearMonth closedMonth : spannedMonths) {
			CacheLookupResult<List<DailySettlementView>> monthLookup = loadWholeClosedMonth(tenantId, closedMonth);
			aggregateLayer = combineHitLayers(aggregateLayer, monthLookup.hitLayer());
			minRemainingTtlSeconds = Math.min(minRemainingTtlSeconds, monthLookup.remainingTtlSeconds());
			appendMatchingRows(filteredRows, monthLookup.value(), from, to, storeId, normalizedPlatform);
		}
		long durationMicros = Math.max(1L, TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNanos));
		long resolvedTtlSeconds = minRemainingTtlSeconds == Long.MAX_VALUE ? 0L : minRemainingTtlSeconds;
		return new CacheLookupResult<>(
			List.copyOf(filteredRows),
			aggregateLayer == null ? CacheHitLayer.L6_DATABASE : aggregateLayer,
			resolvedTtlSeconds,
			durationMicros
		);
	}

	@EventListener
	public void onAccountingPeriodChanged(AccountingPeriodChangedEvent periodChangedEvent) {
		twoTierCacheService.invalidateNamespaceAfterCommit(
			CacheNamespace.CLOSED_MONTH_SUMMARY,
			periodChangedEvent.tenantId()
		);
	}

	private CacheLookupResult<List<DailySettlementView>> loadWholeClosedMonth(UUID tenantId, YearMonth closedMonth) {
		String monthlyEntityKey = "month:" + closedMonth;
		LocalDate monthStart = closedMonth.atDay(1);
		LocalDate monthEnd = closedMonth.atEndOfMonth();
		return twoTierCacheService.getOrLoad(
			CacheNamespace.CLOSED_MONTH_SUMMARY,
			tenantId,
			monthlyEntityKey,
			() -> Optional.of(loadVerifiedClosedMonthRows(tenantId, monthStart, monthEnd)),
			objectMapper::writeValueAsString,
			rawJson -> objectMapper.readValue(rawJson, DAILY_LIST_TYPE)
		);
	}

	private List<DailySettlementView> loadVerifiedClosedMonthRows(
		UUID tenantId,
		LocalDate monthStart,
		LocalDate monthEnd
	) {
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			LocalDate currentClosedThroughDate = accountingPeriodJpaRepository
				.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)
				.map(AccountingPeriodEntity::getClosedThroughDate)
				.orElse(null);
			if (currentClosedThroughDate == null || monthEnd.isAfter(currentClosedThroughDate)) {
				throw new BypassClosedMonthCacheException("Accounting period reopened concurrently");
			}
			List<DailySettlementView> fetchedRows = settlementReportService
				.findDailyStoreSettlementsInsideCurrentTransaction(
					monthStart, monthEnd, MAX_CLOSED_MONTH_CACHE_ROWS + 1
				);
			if (fetchedRows.size() > MAX_CLOSED_MONTH_CACHE_ROWS) {
				throw new BypassClosedMonthCacheException("Closed month row count exceeds cache cap");
			}
			return fetchedRows;
		});
	}

	private boolean isEntireSpannedCalendarRangeClosed(UUID tenantId, LocalDate requestedToDate) {
		CacheLookupResult<String> watermarkResult = twoTierCacheService.getOrLoad(
			CacheNamespace.CLOSED_MONTH_SUMMARY,
			tenantId,
			PERIOD_WATERMARK_KEY,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> accountingPeriodJpaRepository
					.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)
					.map(AccountingPeriodEntity::getClosedThroughDate)
					.map(LocalDate::toString)
			),
			value -> value,
			rawValue -> rawValue
		);
		String rawClosedDate = watermarkResult.value();
		if (rawClosedDate == null || rawClosedDate.isBlank()) {
			return false;
		}
		LocalDate closedThroughDate = LocalDate.parse(rawClosedDate);
		LocalDate endOfRequestedMonth = YearMonth.from(requestedToDate).atEndOfMonth();
		return !endOfRequestedMonth.isAfter(closedThroughDate);
	}

	private static List<YearMonth> enumerateSpannedMonths(LocalDate from, LocalDate to) {
		List<YearMonth> months = new ArrayList<>();
		YearMonth cursor = YearMonth.from(from);
		YearMonth endMonth = YearMonth.from(to);
		while (!cursor.isAfter(endMonth)) {
			months.add(cursor);
			cursor = cursor.plusMonths(1);
		}
		return months;
	}

	private static void appendMatchingRows(
		List<DailySettlementView> destination,
		@Nullable List<DailySettlementView> monthRows,
		LocalDate from,
		LocalDate to,
		@Nullable UUID storeId,
		@Nullable String normalizedPlatform
	) {
		if (monthRows == null || monthRows.isEmpty()) {
			return;
		}
		for (DailySettlementView row : monthRows) {
			if (matchesFilter(row, from, to, storeId, normalizedPlatform)) {
				destination.add(row);
			}
		}
	}

	private static boolean matchesFilter(
		DailySettlementView row,
		LocalDate from,
		LocalDate to,
		@Nullable UUID storeId,
		@Nullable String normalizedPlatform
	) {
		if (row.businessDate().isBefore(from) || row.businessDate().isAfter(to)) {
			return false;
		}
		if (storeId != null && !storeId.equals(row.storeId())) {
			return false;
		}
		return normalizedPlatform == null || normalizedPlatform.equalsIgnoreCase(row.platformCode());
	}

	private static CacheHitLayer combineHitLayers(@Nullable CacheHitLayer current, CacheHitLayer incoming) {
		if (current == null) {
			return incoming;
		}
		return hitLayerPriority(incoming) > hitLayerPriority(current) ? incoming : current;
	}

	private static int hitLayerPriority(CacheHitLayer hitLayer) {
		return switch (hitLayer) {
			case L4A_CAFFEINE -> 1;
			case L4B_VALKEY -> 2;
			case L6_DATABASE -> 3;
			case L4B_FALLBACK_L6 -> 4;
			case BYPASS_OPEN_FINANCIAL -> 5;
		};
	}

	private CacheLookupResult<List<DailySettlementView>> bypassOpenFinancialLookup(
		UUID tenantId,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		@Nullable UUID storeId,
		@Nullable String platformCode
	) {
		long startNanos = System.nanoTime();
		List<DailySettlementView> rows = settlementReportService.listDailyStoreSettlements(
			tenantId, from, to, storeId, platformCode
		);
		long durationMicros = Math.max(1L, TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNanos));
		return CacheLookupResult.bypassOpenFinancial(rows, durationMicros);
	}

	private static @Nullable String normalizePlatformCode(@Nullable String rawPlatformCode) {
		if (rawPlatformCode == null || rawPlatformCode.isBlank()) {
			return null;
		}
		return rawPlatformCode.trim().toUpperCase(Locale.ROOT);
	}
}
