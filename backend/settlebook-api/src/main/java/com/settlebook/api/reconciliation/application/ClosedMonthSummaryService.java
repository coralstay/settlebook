// ---
// title: settlebook-api/reconciliation/application/ClosedMonthSummaryService
// description: '회계 기간 마감이 확정된 일별 정산 요약만 L4 캐시에 적재하고 미마감 구간은 L6 실시간 조회로 우회하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 열린 금액·미마감 정산은 L4 캐싱을 전면 금지(BYPASS_OPEN_FINANCIAL)하되, 회계 기간이 잠겨 불변이 된
//   마감 월 일별 정산 요약만 L4a/L4b 캐시로 0.1~2ms 응답을 제공하고 기간 재개방 시 즉시 무효화해야 한다.
// [동작] AccountingPeriodJpaRepository로 테넌트의 closedThroughDate를 확인해 from~to가 모두 마감일 이하일 때만
//   CLOSED_MONTH_SUMMARY 네임스페이스를 조회하며, AccountingPeriodChangedEvent 수신 시 afterCommit으로 전체 무효화한다.
// [확인] CachingStrategyIntegrationTest 및 ArchitectureBoundaryTest(규칙 44·45)로 검증한다.
// [한계] from 또는 to가 누락되거나 to > closedThroughDate인 모든 요청은 예외 없이 L6 DB를 직접 조회한다.

package com.settlebook.api.reconciliation.application;

import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.event.AccountingPeriodChangedEvent;
import com.settlebook.api.reconciliation.application.SettlementReportService.DailySettlementView;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.LocalDate;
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
 * Policy-enforcing cache decorator that caches ONLY accounting-closed daily settlement summaries
 * and unconditionally bypasses L4 caching for open financial date ranges.
 */
@Service
@RequiredArgsConstructor
public class ClosedMonthSummaryService {

	private static final String PERIOD_WATERMARK_KEY = "period-watermark";
	private static final TypeReference<List<DailySettlementView>> DAILY_LIST_TYPE = new TypeReference<>() {
	};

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
		if (from == null || to == null || !isClosedPeriodRange(tenantId, to)) {
			return bypassOpenFinancialLookup(tenantId, from, to, storeId, normalizedPlatform);
		}
		String summaryEntityKey = buildSummaryEntityKey(from, to, storeId, normalizedPlatform);
		if (!isSafeCacheEntityKey(summaryEntityKey)) {
			return bypassOpenFinancialLookup(tenantId, from, to, storeId, normalizedPlatform);
		}
		CacheLookupResult<List<DailySettlementView>> cachedResult = twoTierCacheService.getOrLoad(
			CacheNamespace.CLOSED_MONTH_SUMMARY,
			tenantId,
			summaryEntityKey,
			() -> Optional.of(settlementReportService.listDailyStoreSettlements(
				tenantId, from, to, storeId, normalizedPlatform
			)),
			objectMapper::writeValueAsString,
			rawJson -> objectMapper.readValue(rawJson, DAILY_LIST_TYPE)
		);
		List<DailySettlementView> rows = cachedResult.value() != null ? cachedResult.value() : List.of();
		return new CacheLookupResult<>(rows, cachedResult.hitLayer(), cachedResult.remainingTtlSeconds(), cachedResult.durationMicros());
	}

	@EventListener
	public void onAccountingPeriodChanged(AccountingPeriodChangedEvent periodChangedEvent) {
		twoTierCacheService.invalidateNamespaceAfterCommit(
			CacheNamespace.CLOSED_MONTH_SUMMARY,
			periodChangedEvent.tenantId()
		);
	}

	private boolean isClosedPeriodRange(UUID tenantId, LocalDate requestedToDate) {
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
		return !requestedToDate.isAfter(closedThroughDate);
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

	private static boolean isSafeCacheEntityKey(String entityKey) {
		return CacheKeyPolicy.isValidEntityKey(entityKey);
	}

	private static String buildSummaryEntityKey(
		LocalDate from,
		LocalDate to,
		@Nullable UUID storeId,
		@Nullable String normalizedPlatform
	) {
		String storeToken = storeId == null ? "all" : storeId.toString();
		String platformToken = normalizedPlatform == null ? "all" : normalizedPlatform;
		return "daily:" + from + ":" + to + ":" + storeToken + ":" + platformToken;
	}
}
