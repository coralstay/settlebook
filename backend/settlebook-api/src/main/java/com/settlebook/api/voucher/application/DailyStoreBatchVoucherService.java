// ---
// title: settlebook-api/voucher/application/DailyStoreBatchVoucherService
// description: '영업일·매장별 미전표 ORIGINAL 분개를 계정·차대변 기준으로 합산해 DAILY_STORE_BATCH 전표를 원자 생성하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 일별 매장 합산 전표(DAILY_STORE_BATCH) 생성과 마감 기간 검증을 단건 ERP 전송 조율(VoucherDispatchService)에서
//   분리해 각 서비스의 책임과 파일 크기를 적정 수준으로 유지해야 한다.
// [동작] (tenantId, businessDate) 자문 잠금과 마감 기간 검증 아래 미전표 ORIGINAL 분개를 매장별로 합산·저장하고
//   커밋 직후 OutboxFlushRequestedEvent를 발행한다.
// [확인] DailyBatchVoucherAndYogiyoIntegrationTest 및 AccountingPeriodAndExternalReconIntegrationTest로 검증한다.
// [한계] ORIGINAL 원분개만 합산 대상이며 REVERSAL/ADJUSTMENT는 개별 전표 경로를 따른다.

package com.settlebook.api.voucher.application;

import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.event.OutboxFlushRequestedEvent;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.infra.AccountingErpClient;
import com.settlebook.api.voucher.infra.VoucherCommandRepository;
import com.settlebook.api.voucher.infra.VoucherQueryRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Application service consolidating unvouchered daily ORIGINAL ledger entries into per-store batch vouchers.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class DailyStoreBatchVoucherService {

	private final VoucherQueryRepository voucherQueryRepository;
	private final VoucherCommandRepository voucherCommandRepository;
	private final AccountingPeriodJpaRepository accountingPeriodRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;

	VoucherDispatchService.DailyBatchGenerationResult generateDailyStoreBatchVouchers(
		UUID tenantId,
		LocalDate businessDate
	) {
		ContractGuards.requireBusinessDateWindow(businessDate, "businessDate");
		Instant now = clock.instant();
		VoucherDispatchService.DailyBatchGenerationResult result = tenantTransactionExecutor.executeAsTenant(
			tenantId,
			() -> executeConsolidationWithinTenantTx(tenantId, businessDate, now)
		);
		if (!result.createdVoucherIds().isEmpty()) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
		return result;
	}

	private VoucherDispatchService.DailyBatchGenerationResult executeConsolidationWithinTenantTx(
		UUID tenantId,
		LocalDate businessDate,
		Instant now
	) {
		tenantTransactionExecutor.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
		tenantTransactionExecutor.acquireAdvisoryXactLock("daily-batch:" + tenantId + ":" + businessDate);
		AccountingPeriodJpaRepository.requireOpenBusinessDate(
			accountingPeriodRepository, tenantId, businessDate, "generate DAILY_STORE_BATCH vouchers"
		);

		List<VoucherQueryRepository.UnvoucheredEntryRecord> unvouchered =
			voucherQueryRepository.findUnvoucheredOriginalEntries(businessDate);
		if (unvouchered.isEmpty()) {
			return new VoucherDispatchService.DailyBatchGenerationResult(businessDate, 0, 0, List.of());
		}

		Map<UUID, List<VoucherQueryRepository.UnvoucheredEntryRecord>> byStore = groupEntriesByStore(unvouchered);
		List<UUID> allEntryIds = unvouchered.stream().map(VoucherQueryRepository.UnvoucheredEntryRecord::entryId).toList();
		Map<UUID, List<VoucherQueryRepository.RawLedgerLineRecord>> linesByEntry = groupLinesByEntry(
			voucherQueryRepository.loadLinesForEntries(businessDate, allEntryIds)
		);

		List<UUID> createdIds = new ArrayList<>(byStore.size());
		for (Map.Entry<UUID, List<VoucherQueryRepository.UnvoucheredEntryRecord>> storeGroup : byStore.entrySet()) {
			ConsolidatedStoreBatch batch = consolidateStoreEntries(storeGroup.getValue(), linesByEntry);
			UUID voucherId = voucherCommandRepository.persistDailyStoreBatchVoucher(
				new VoucherCommandRepository.DailyBatchVoucherDraft(
					tenantId,
					storeGroup.getKey(),
					businessDate,
					batch.entryIds(),
					batch.totalDebitKrw(),
					batch.aggregatedLines(),
					now
				)
			);
			createdIds.add(voucherId);
		}
		return new VoucherDispatchService.DailyBatchGenerationResult(
			businessDate, createdIds.size(), unvouchered.size(), createdIds
		);
	}

	private static Map<UUID, List<VoucherQueryRepository.UnvoucheredEntryRecord>> groupEntriesByStore(
		List<VoucherQueryRepository.UnvoucheredEntryRecord> entries
	) {
		Map<UUID, List<VoucherQueryRepository.UnvoucheredEntryRecord>> byStore = new LinkedHashMap<>();
		for (VoucherQueryRepository.UnvoucheredEntryRecord entry : entries) {
			byStore.computeIfAbsent(entry.storeId(), ignored -> new ArrayList<>()).add(entry);
		}
		return byStore;
	}

	private static Map<UUID, List<VoucherQueryRepository.RawLedgerLineRecord>> groupLinesByEntry(
		List<VoucherQueryRepository.RawLedgerLineRecord> lines
	) {
		Map<UUID, List<VoucherQueryRepository.RawLedgerLineRecord>> linesByEntry = new LinkedHashMap<>();
		for (VoucherQueryRepository.RawLedgerLineRecord line : lines) {
			linesByEntry.computeIfAbsent(line.entryId(), ignored -> new ArrayList<>()).add(line);
		}
		return linesByEntry;
	}

	private static ConsolidatedStoreBatch consolidateStoreEntries(
		List<VoucherQueryRepository.UnvoucheredEntryRecord> entries,
		Map<UUID, List<VoucherQueryRepository.RawLedgerLineRecord>> linesByEntry
	) {
		List<UUID> entryIds = new ArrayList<>(entries.size());
		long totalDebitKrw = 0L;
		Map<AccountSideKey, Long> summedAmounts = new LinkedHashMap<>();
		Map<AccountSideKey, String> accountNames = new LinkedHashMap<>();
		for (VoucherQueryRepository.UnvoucheredEntryRecord entry : entries) {
			entryIds.add(entry.entryId());
			totalDebitKrw = Math.addExact(totalDebitKrw, entry.totalDebitKrw());
			accumulateEntryLines(linesByEntry.getOrDefault(entry.entryId(), List.of()), summedAmounts, accountNames);
		}
		String memo = "DAILY_BATCH(" + entries.size() + "건)";
		List<AccountingErpClient.ErpVoucherLine> aggregatedLines = summedAmounts.entrySet().stream()
			.sorted((leftEntry, rightEntry) -> compareAccountSideKey(leftEntry.getKey(), rightEntry.getKey()))
			.map(aggregatedEntry -> new AccountingErpClient.ErpVoucherLine(
				aggregatedEntry.getKey().entrySide(),
				aggregatedEntry.getKey().accountCode(),
				accountNames.get(aggregatedEntry.getKey()),
				aggregatedEntry.getValue(),
				memo
			))
			.toList();
		return new ConsolidatedStoreBatch(entryIds, totalDebitKrw, aggregatedLines);
	}

	private static void accumulateEntryLines(
		List<VoucherQueryRepository.RawLedgerLineRecord> lines,
		Map<AccountSideKey, Long> summedAmounts,
		Map<AccountSideKey, String> accountNames
	) {
		for (VoucherQueryRepository.RawLedgerLineRecord line : lines) {
			AccountSideKey key = new AccountSideKey(line.entrySide(), line.accountCode());
			summedAmounts.merge(key, line.amountKrw(), Math::addExact);
			accountNames.putIfAbsent(key, line.accountName());
		}
	}

	private static int compareAccountSideKey(AccountSideKey left, AccountSideKey right) {
		int sideComparison = left.entrySide().compareTo(right.entrySide());
		return sideComparison != 0 ? sideComparison : left.accountCode().compareTo(right.accountCode());
	}

	private record AccountSideKey(String entrySide, String accountCode) {
	}

	private record ConsolidatedStoreBatch(
		List<UUID> entryIds,
		long totalDebitKrw,
		List<AccountingErpClient.ErpVoucherLine> aggregatedLines
	) {
	}
}
