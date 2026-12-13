// ---
// title: external-simulator/erp/AccountingErpController
// description: '멱등 전표 생성·복식부기 차대변 균형 검증·카오스 장애 주입을 모사하는 외부 회계 ERP 시뮬레이터 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] settlebook-api의 전표 발송기·서킷 브레이커·삼자 대사 파이프라인을 외부 회계 ERP 의존성 없이
//   실제 HTTP 계약(멱등성·차대변 검증·503/429/타임아웃 장애)으로 검증할 수신 서버가 필요했다.
// [동작] 입력: POST/GET/DELETE /erp/v1/vouchers 요청 → 처리: ChaosControlState 판정에 따라 지연 또는 503/429/504 반환,
//   정상 시 차변·대변 합계 일치(>0) 검증 후 "tenantId:idempotencyKey" 기준 ConcurrentHashMap.computeIfAbsent로 멱등 저장 →
//   출력: ErpVoucherResponse(전표번호·POSTED), 테넌트별 순전표 요약(ErpVoucherSummary), 또는 204 초기화 응답.
// [확인] AccountingErpSimulatorTests(전표 생성, 동일 멱등 키 중복 방지, 순금액 집계, 503·429 주입, ./gradlew check, 2026-12-13).
// [한계] 인메모리 ConcurrentHashMap 저장소라 프로세스 종료 시 유실되며, 불균형 전표 400 응답·역분개(REVERSAL) 차감 집계·
//   TIMEOUT 5초 지연(504) 분기는 AccountingErpSimulatorTests에서 직접 검증하지 않았다.

package com.settlebook.simulator.erp;

import com.settlebook.simulator.chaos.ChaosControlState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Simulated external Accounting ERP voucher receiver.
 *
 * Enforces idempotent voucher creation by idempotencyKey, validates double-entry balance
 * (SUM(DEBIT) == SUM(CREDIT)), and honors ChaosControlState for 503/429/timeout fault injection.
 */
@RestController
@RequestMapping("/erp/v1/vouchers")
public class AccountingErpController {

	private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.BASIC_ISO_DATE;
	static final int MAX_STORED_VOUCHERS = 5_000;

	private final ChaosControlState chaosState;
	private final ConcurrentHashMap<String, StoredVoucher> vouchersByIdempotencyKey = new ConcurrentHashMap<>();
	private final ConcurrentLinkedQueue<String> insertionOrder = new ConcurrentLinkedQueue<>();
	private final AtomicLong sequence = new AtomicLong(1);

	public AccountingErpController(ChaosControlState chaosState) {
		this.chaosState = chaosState;
	}

	@PostMapping
	public ResponseEntity<?> postVoucher(@Valid @RequestBody ErpVoucherRequest request) {
		ChaosControlState.FailureDecision decision = chaosState.evaluateErpCall();
		if (decision.latencyMs() > 0) {
			if (!sleepSafely(decision.latencyMs())) {
				return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
					.body(Map.of("error", "ERP_INTERRUPTED", "message", "Simulated external accounting ERP interrupted"));
			}
		}

		if (decision.mode() == ChaosControlState.FailureMode.HTTP_503) {
			return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(Map.of("error", "ERP_UNAVAILABLE", "message", "Simulated external accounting ERP 503 outage"));
		}
		if (decision.mode() == ChaosControlState.FailureMode.HTTP_429) {
			return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.header(HttpHeaders.RETRY_AFTER, "2")
				.body(Map.of("error", "ERP_RATE_LIMITED", "message", "Simulated external accounting ERP 429 rate limit"));
		}
		if (decision.mode() == ChaosControlState.FailureMode.TIMEOUT) {
			sleepSafely(5_000);
			return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
				.body(Map.of("error", "ERP_TIMEOUT", "message", "Simulated external accounting ERP timeout"));
		}

		long debitSum = 0L;
		long creditSum = 0L;
		try {
			for (ErpVoucherLine line : request.lines()) {
				if ("DEBIT".equals(line.entrySide())) {
					debitSum = Math.addExact(debitSum, line.amountKrw());
				} else if ("CREDIT".equals(line.entrySide())) {
					creditSum = Math.addExact(creditSum, line.amountKrw());
				}
			}
		} catch (ArithmeticException overflow) {
			return ResponseEntity.badRequest()
				.body(Map.of("error", "AMOUNT_OVERFLOW", "message", "Voucher line sum exceeded 64-bit integer bounds"));
		}
		if (debitSum <= 0 || debitSum != creditSum) {
			return ResponseEntity.badRequest()
				.body(Map.of(
					"error", "UNBALANCED_VOUCHER",
					"message", "Double-entry imbalance: debit=" + debitSum + ", credit=" + creditSum
				));
		}

		String compositeKey = request.tenantId() + ":" + request.idempotencyKey();
		long finalDebitSum = debitSum;
		boolean[] created = {false};
		StoredVoucher stored = vouchersByIdempotencyKey.computeIfAbsent(compositeKey, k -> {
			created[0] = true;
			long seq = sequence.getAndIncrement();
			String voucherNo = "ERP-" + request.businessDate().format(COMPACT_DATE) + "-" + String.format("%06d", seq);
			return new StoredVoucher(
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

		return ResponseEntity.ok(new ErpVoucherResponse(
			stored.externalVoucherNo(),
			"POSTED",
			stored.totalAmountKrw(),
			stored.postedAt()
		));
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

	private static boolean sleepSafely(long millis) {
		try {
			Thread.sleep(millis);
			return true;
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	@GetMapping
	public ErpVoucherSummary listVouchers(@RequestParam(name = "tenantId", required = false) UUID tenantId) {
		List<StoredVoucher> matched = vouchersByIdempotencyKey.values().stream()
			.filter(v -> tenantId == null || tenantId.equals(v.tenantId()))
			.sorted(Comparator.comparing(StoredVoucher::postedAt))
			.toList();

		long totalOriginal = matched.stream()
			.filter(v -> !"REVERSAL".equals(v.entryType()))
			.mapToLong(StoredVoucher::totalAmountKrw)
			.sum();
		long totalReversal = matched.stream()
			.filter(v -> "REVERSAL".equals(v.entryType()))
			.mapToLong(StoredVoucher::totalAmountKrw)
			.sum();

		return new ErpVoucherSummary(matched.size(), totalOriginal - totalReversal, matched);
	}

	@DeleteMapping
	public ResponseEntity<Void> clearVouchers() {
		vouchersByIdempotencyKey.clear();
		insertionOrder.clear();
		return ResponseEntity.noContent().build();
	}

	public record ErpVoucherRequest(
		@NotNull UUID tenantId,
		@NotBlank String idempotencyKey,
		@NotNull LocalDate businessDate,
		@NotBlank String entryType,
		@NotBlank String description,
		@NotEmpty List<@Valid ErpVoucherLine> lines
	) {
	}

	public record ErpVoucherLine(
		@NotBlank String entrySide,
		@NotBlank String accountCode,
		@NotBlank String accountName,
		@Min(1) long amountKrw,
		String memo
	) {
	}

	public record ErpVoucherResponse(
		String externalVoucherNo,
		String status,
		long totalAmountKrw,
		Instant postedAt
	) {
	}

	public record StoredVoucher(
		String externalVoucherNo,
		UUID tenantId,
		String idempotencyKey,
		LocalDate businessDate,
		String entryType,
		long totalAmountKrw,
		String description,
		List<ErpVoucherLine> lines,
		Instant postedAt
	) {
	}

	public record ErpVoucherSummary(
		int count,
		long netPostedAmountKrw,
		List<StoredVoucher> vouchers
	) {
	}
}
