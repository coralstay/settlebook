// ---
// title: external-simulator/erp/SimulatedErpVoucherStore
// description: '복식부기 균형·오버플로 검증과 5,000건 상한 FIFO 축출을 캡슐화한 시뮬레이터 전표 저장소 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] AccountingErpController가 HTTP 라우팅과 인메모리 저장소·차대변 합계·축출 정책을 함께 떠안던 책임을 표준 Spring MVC 관례에 맞게 분리한다.
// [동작] Math.addExact로 차변·대변 합계를 검증하고 tenantId:idempotencyKey 기준 멱등 저장, 5,000건 초과 시 선입선출 축출, 테넌트별 순집계 요약을 제공한다.
// [확인] AccountingErpSimulatorTests(멱등성·동시성 20스레드·오버플로 400·순금액 집계)로 검증한다.
// [한계] 인메모리 ConcurrentHashMap 저장소라 프로세스 재기동 시 초기화된다.

package com.settlebook.simulator.erp;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Service;

/**
 * Bounded in-memory idempotent voucher store with double-entry balance and 64-bit overflow verification.
 */
@Service
class SimulatedErpVoucherStore {

	static final int MAX_STORED_VOUCHERS = 5_000;
	private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.BASIC_ISO_DATE;

	private final ConcurrentHashMap<String, AccountingErpController.StoredVoucher> vouchersByIdempotencyKey =
		new ConcurrentHashMap<>();
	private final ConcurrentLinkedQueue<String> insertionOrder = new ConcurrentLinkedQueue<>();
	private final AtomicLong sequence = new AtomicLong(1);

	PostResult postIdempotently(AccountingErpController.ErpVoucherRequest request) {
		BalanceCheckResult balanceCheck = validateAndSumLines(request.lines());
		if (balanceCheck.rejection() != null) {
			return balanceCheck.rejection();
		}

		String compositeKey = request.tenantId() + ":" + request.idempotencyKey();
		long finalDebitSum = balanceCheck.debitSumKrw();
		boolean[] created = {false};
		AccountingErpController.StoredVoucher stored = vouchersByIdempotencyKey.computeIfAbsent(compositeKey, k -> {
			created[0] = true;
			long seq = sequence.getAndIncrement();
			String voucherNo = "ERP-" + request.businessDate().format(COMPACT_DATE) + "-" + String.format("%06d", seq);
			return new AccountingErpController.StoredVoucher(
				voucherNo,
				request.tenantId(),
				request.idempotencyKey(),
				request.businessDate(),
				request.entryType(),
				finalDebitSum,
				request.description(),
				request.lines(),
				Instant.now()
			);
		});
		if (created[0]) {
			insertionOrder.add(compositeKey);
			evictOldestIfOverCapacity();
		}
		return PostResult.accepted(stored);
	}

	private static BalanceCheckResult validateAndSumLines(List<AccountingErpController.ErpVoucherLine> lines) {
		long debitSum = 0L;
		long creditSum = 0L;
		try {
			for (AccountingErpController.ErpVoucherLine line : lines) {
				if ("DEBIT".equals(line.entrySide())) {
					debitSum = Math.addExact(debitSum, line.amountKrw());
				} else if ("CREDIT".equals(line.entrySide())) {
					creditSum = Math.addExact(creditSum, line.amountKrw());
				}
			}
		} catch (ArithmeticException overflow) {
			return BalanceCheckResult.rejected(
				PostResult.rejected("AMOUNT_OVERFLOW", "Voucher line sum exceeded 64-bit integer bounds")
			);
		}
		if (debitSum <= 0 || debitSum != creditSum) {
			return BalanceCheckResult.rejected(PostResult.rejected(
				"UNBALANCED_VOUCHER",
				"Double-entry imbalance: debit=" + debitSum + ", credit=" + creditSum
			));
		}
		return BalanceCheckResult.balanced(debitSum);
	}

	private record BalanceCheckResult(long debitSumKrw, PostResult rejection) {
		static BalanceCheckResult balanced(long debitSumKrw) {
			return new BalanceCheckResult(debitSumKrw, null);
		}

		static BalanceCheckResult rejected(PostResult rejection) {
			return new BalanceCheckResult(0L, rejection);
		}
	}

	AccountingErpController.ErpVoucherSummary summarize(UUID tenantId, LocalDate businessDate, String idempotencyKey) {
		List<AccountingErpController.StoredVoucher> matched = vouchersByIdempotencyKey.values().stream()
			.filter(v -> tenantId == null || tenantId.equals(v.tenantId()))
			.filter(v -> businessDate == null || businessDate.equals(v.businessDate()))
			.filter(v -> idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.equals(v.idempotencyKey()))
			.sorted(Comparator.comparing(AccountingErpController.StoredVoucher::postedAt))
			.toList();

		long totalOriginal = matched.stream()
			.filter(voucher -> !isDeductionVoucher(voucher))
			.mapToLong(AccountingErpController.StoredVoucher::totalAmountKrw)
			.sum();
		long totalReversal = matched.stream()
			.filter(SimulatedErpVoucherStore::isDeductionVoucher)
			.mapToLong(AccountingErpController.StoredVoucher::totalAmountKrw)
			.sum();
		return new AccountingErpController.ErpVoucherSummary(matched.size(), totalOriginal - totalReversal, matched);
	}

	private static boolean isDeductionVoucher(AccountingErpController.StoredVoucher voucher) {
		if ("REVERSAL".equals(voucher.entryType())) {
			return true;
		}
		return "ADJUSTMENT".equals(voucher.entryType())
			&& voucher.idempotencyKey() != null
			&& voucher.idempotencyKey().startsWith("VCH:PREF:");
	}

	boolean deleteByVoucherNo(String externalVoucherNo) {
		if (externalVoucherNo == null || externalVoucherNo.isBlank()) {
			return false;
		}
		return vouchersByIdempotencyKey.entrySet()
			.removeIf(entry -> externalVoucherNo.equals(entry.getValue().externalVoucherNo()));
	}

	void deleteByTenant(UUID tenantId) {
		if (tenantId == null) {
			return;
		}
		vouchersByIdempotencyKey.entrySet().removeIf(entry -> tenantId.equals(entry.getValue().tenantId()));
	}

	void clear() {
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

	record PostResult(AccountingErpController.StoredVoucher voucher, String errorCode, String errorMessage) {
		static PostResult accepted(AccountingErpController.StoredVoucher voucher) {
			return new PostResult(voucher, null, null);
		}

		static PostResult rejected(String errorCode, String errorMessage) {
			return new PostResult(null, errorCode, errorMessage);
		}

		boolean isRejected() {
			return errorCode != null;
		}
	}
}
