// ---
// title: external-simulator/erp/infra/SimulatedErpVoucherStore
// description: '복식부기 균형·오버플로 검증과 5,000건 상한 FIFO 축출을 캡슐화한 인메모리 ERP 전표 저장소 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 인메모리 전표 저장과 선입선출 축출 구현을 erp.infra 어댑터로 격리하고 erp.domain의 ErpVoucherRepository 포트를 구현한다.
// [동작] Math.addExact로 차변·대변 합계를 검증하고 tenantId:idempotencyKey 기준 멱등 저장, 5,000건 초과 시 선입선출 축출, 테넌트별 순집계 요약을 제공한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 인메모리 ConcurrentHashMap 저장소라 프로세스 재기동 시 초기화된다.

package com.settlebook.simulator.erp.infra;

import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherLine;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherPostCommand;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherRepository;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherSummary;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.PostResult;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.StoredVoucher;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Repository;

/**
 * Bounded in-memory idempotent voucher store with double-entry balance and 64-bit overflow verification.
 */
@Repository
public class SimulatedErpVoucherStore implements ErpVoucherRepository {

	static final int MAX_STORED_VOUCHERS = 5_000;
	private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.BASIC_ISO_DATE;

	private final ConcurrentHashMap<String, StoredVoucher> vouchersByIdempotencyKey = new ConcurrentHashMap<>();
	private final ConcurrentLinkedQueue<String> insertionOrder = new ConcurrentLinkedQueue<>();
	private final AtomicLong sequence = new AtomicLong(1);

	@Override
	public PostResult postIdempotently(ErpVoucherPostCommand postCommand) {
		BalanceCheckResult balanceCheck = validateAndSumLines(postCommand.lines());
		if (balanceCheck.rejection() != null) {
			return balanceCheck.rejection();
		}

		String compositeKey = postCommand.tenantId() + ":" + postCommand.idempotencyKey();
		long finalDebitSumKrw = balanceCheck.debitSumKrw();
		boolean[] created = {false};
		StoredVoucher storedVoucher = vouchersByIdempotencyKey.computeIfAbsent(compositeKey, voucherCompositeKey -> {
			created[0] = true;
			long nextSequence = sequence.getAndIncrement();
			String voucherNo = "ERP-" + postCommand.businessDate().format(COMPACT_DATE)
				+ "-" + String.format("%06d", nextSequence);
			return new StoredVoucher(
				voucherNo,
				postCommand.tenantId(),
				postCommand.idempotencyKey(),
				postCommand.businessDate(),
				postCommand.entryType(),
				finalDebitSumKrw,
				postCommand.description(),
				postCommand.lines(),
				Instant.now()
			);
		});
		if (created[0]) {
			insertionOrder.add(compositeKey);
			evictOldestIfOverCapacity();
		}
		return PostResult.accepted(storedVoucher);
	}

	private static BalanceCheckResult validateAndSumLines(List<ErpVoucherLine> lines) {
		long debitSumKrw = 0L;
		long creditSumKrw = 0L;
		try {
			for (ErpVoucherLine line : lines) {
				if ("DEBIT".equals(line.entrySide())) {
					debitSumKrw = Math.addExact(debitSumKrw, line.amountKrw());
				} else if ("CREDIT".equals(line.entrySide())) {
					creditSumKrw = Math.addExact(creditSumKrw, line.amountKrw());
				}
			}
		} catch (ArithmeticException overflowException) {
			return BalanceCheckResult.rejected(
				PostResult.rejected("AMOUNT_OVERFLOW", "Voucher line sum exceeded 64-bit integer bounds")
			);
		}
		if (debitSumKrw <= 0 || debitSumKrw != creditSumKrw) {
			return BalanceCheckResult.rejected(PostResult.rejected(
				"UNBALANCED_VOUCHER",
				"Double-entry imbalance: debit=" + debitSumKrw + ", credit=" + creditSumKrw
			));
		}
		return BalanceCheckResult.balanced(debitSumKrw);
	}

	private record BalanceCheckResult(long debitSumKrw, PostResult rejection) {
		static BalanceCheckResult balanced(long debitSumKrw) {
			return new BalanceCheckResult(debitSumKrw, null);
		}

		static BalanceCheckResult rejected(PostResult rejection) {
			return new BalanceCheckResult(0L, rejection);
		}
	}

	@Override
	public ErpVoucherSummary summarize(UUID tenantId, LocalDate businessDate, String idempotencyKey) {
		List<StoredVoucher> matchedVouchers = vouchersByIdempotencyKey.values().stream()
			.filter(storedVoucher -> tenantId == null || tenantId.equals(storedVoucher.tenantId()))
			.filter(storedVoucher -> businessDate == null || businessDate.equals(storedVoucher.businessDate()))
			.filter(storedVoucher -> idempotencyKey == null
				|| idempotencyKey.isBlank()
				|| idempotencyKey.equals(storedVoucher.idempotencyKey()))
			.sorted(Comparator.comparing(StoredVoucher::postedAt))
			.toList();

		long totalOriginalKrw = matchedVouchers.stream()
			.filter(voucher -> !isDeductionVoucher(voucher))
			.mapToLong(StoredVoucher::totalAmountKrw)
			.sum();
		long totalReversalKrw = matchedVouchers.stream()
			.filter(SimulatedErpVoucherStore::isDeductionVoucher)
			.mapToLong(StoredVoucher::totalAmountKrw)
			.sum();
		return new ErpVoucherSummary(matchedVouchers.size(), totalOriginalKrw - totalReversalKrw, matchedVouchers);
	}

	private static boolean isDeductionVoucher(StoredVoucher voucher) {
		if ("REVERSAL".equals(voucher.entryType())) {
			return true;
		}
		return "ADJUSTMENT".equals(voucher.entryType())
			&& voucher.idempotencyKey() != null
			&& voucher.idempotencyKey().startsWith("VCH:PREF:");
	}

	@Override
	public boolean deleteByVoucherNo(String externalVoucherNo) {
		if (externalVoucherNo == null || externalVoucherNo.isBlank()) {
			return false;
		}
		return vouchersByIdempotencyKey.entrySet()
			.removeIf(entry -> externalVoucherNo.equals(entry.getValue().externalVoucherNo()));
	}

	@Override
	public void deleteByTenant(UUID tenantId) {
		if (tenantId == null) {
			return;
		}
		vouchersByIdempotencyKey.entrySet().removeIf(entry -> tenantId.equals(entry.getValue().tenantId()));
	}

	@Override
	public void clear() {
		vouchersByIdempotencyKey.clear();
		insertionOrder.clear();
	}

	private void evictOldestIfOverCapacity() {
		while (vouchersByIdempotencyKey.size() > MAX_STORED_VOUCHERS) {
			String oldestKey = insertionOrder.poll();
			if (oldestKey == null) {
				break;
			}
			vouchersByIdempotencyKey.remove(oldestKey);
		}
	}
}
