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

	private final ChaosControlState chaosState;
	private final ConcurrentHashMap<String, StoredVoucher> vouchersByIdempotencyKey = new ConcurrentHashMap<>();
	private final AtomicLong sequence = new AtomicLong(1);

	public AccountingErpController(ChaosControlState chaosState) {
		this.chaosState = chaosState;
	}

	@PostMapping
	public ResponseEntity<?> postVoucher(@Valid @RequestBody ErpVoucherRequest request) throws InterruptedException {
		ChaosControlState.FailureDecision decision = chaosState.evaluateErpCall();
		if (decision.latencyMs() > 0) {
			Thread.sleep(decision.latencyMs());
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
			Thread.sleep(5_000);
			return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
				.body(Map.of("error", "ERP_TIMEOUT", "message", "Simulated external accounting ERP timeout"));
		}

		long debitSum = request.lines().stream()
			.filter(l -> "DEBIT".equals(l.entrySide()))
			.mapToLong(ErpVoucherLine::amountKrw)
			.sum();
		long creditSum = request.lines().stream()
			.filter(l -> "CREDIT".equals(l.entrySide()))
			.mapToLong(ErpVoucherLine::amountKrw)
			.sum();
		if (debitSum <= 0 || debitSum != creditSum) {
			return ResponseEntity.badRequest()
				.body(Map.of(
					"error", "UNBALANCED_VOUCHER",
					"message", "Double-entry imbalance: debit=" + debitSum + ", credit=" + creditSum
				));
		}

		String compositeKey = request.tenantId() + ":" + request.idempotencyKey();
		StoredVoucher stored = vouchersByIdempotencyKey.computeIfAbsent(compositeKey, k -> {
			long seq = sequence.getAndIncrement();
			String voucherNo = "ERP-" + request.businessDate().format(COMPACT_DATE) + "-" + String.format("%06d", seq);
			return new StoredVoucher(
				voucherNo,
				request.tenantId(),
				request.idempotencyKey(),
				request.businessDate(),
				request.entryType(),
				debitSum,
				request.description(),
				request.lines(),
				Instant.now()
			);
		});

		return ResponseEntity.ok(new ErpVoucherResponse(
			stored.externalVoucherNo(),
			"POSTED",
			stored.totalAmountKrw(),
			stored.postedAt()
		));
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
