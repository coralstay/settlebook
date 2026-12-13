// ---
// title: external-simulator/erp/AccountingErpController
// description: '카오스 장애 주입 평가와 SimulatedErpVoucherStore 위임을 담당하는 외부 회계 시뮬레이터 HTTP 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 컨트롤러는 HTTP 요청 검증·카오스 장애 응답·저장소 위임에만 집중하고, 전표 균형 계산·멱등 저장·축출 책임은 SimulatedErpVoucherStore로 분리해 가독성을 높인다.
// [동작] POST/GET/DELETE /erp/v1/vouchers 요청을 받아 ChaosControlState 판정 후 정상 요청은 SimulatedErpVoucherStore에 위임한다.
// [확인] AccountingErpSimulatorTests(멱등 생성, 503·429, 20스레드 CAS 동시성, 오버플로 400)로 검증한다.
// [한계] 시뮬레이터 전용 컨트롤러이므로 운영 회계 전사적 자원 관리 시스템의 인증·서명 규격은 구현하지 않는다.

package com.settlebook.simulator.erp;

import com.settlebook.simulator.chaos.ChaosControlState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * Thin REST controller for the simulated external Accounting ERP receiver.
 */
@RestController
@RequestMapping("/erp/v1/vouchers")
public class AccountingErpController {

	private final ChaosControlState chaosState;
	private final SimulatedErpVoucherStore voucherStore;

	public AccountingErpController(ChaosControlState chaosState, SimulatedErpVoucherStore voucherStore) {
		this.chaosState = chaosState;
		this.voucherStore = voucherStore;
	}

	@PostMapping
	public ResponseEntity<?> postVoucher(@Valid @RequestBody ErpVoucherRequest request) {
		ResponseEntity<?> chaosResponse = applyChaosIfConfigured();
		if (chaosResponse != null) {
			return chaosResponse;
		}

		SimulatedErpVoucherStore.PostResult result = voucherStore.postIdempotently(request);
		if (result.isRejected()) {
			return ResponseEntity.badRequest()
				.body(Map.of("error", result.errorCode(), "message", result.errorMessage()));
		}

		StoredVoucher stored = result.voucher();
		return ResponseEntity.ok(new ErpVoucherResponse(
			stored.externalVoucherNo(),
			"POSTED",
			stored.totalAmountKrw(),
			stored.postedAt()
		));
	}

	@GetMapping
	public ErpVoucherSummary listVouchers(@RequestParam(name = "tenantId", required = false) UUID tenantId) {
		return voucherStore.summarize(tenantId);
	}

	@DeleteMapping
	public ResponseEntity<Void> clearVouchers() {
		voucherStore.clear();
		return ResponseEntity.noContent().build();
	}

	private ResponseEntity<?> applyChaosIfConfigured() {
		ChaosControlState.FailureDecision decision = chaosState.evaluateErpCall();
		if (decision.latencyMs() > 0 && !sleepSafely(decision.latencyMs())) {
			return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(Map.of("error", "ERP_INTERRUPTED", "message", "Simulated external accounting ERP interrupted"));
		}
		return switch (decision.mode()) {
			case NONE -> null;
			case HTTP_503 -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(Map.of("error", "ERP_UNAVAILABLE", "message", "Simulated external accounting ERP 503 outage"));
			case HTTP_429 -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.header(HttpHeaders.RETRY_AFTER, "2")
				.body(Map.of("error", "ERP_RATE_LIMITED", "message", "Simulated external accounting ERP 429 rate limit"));
			case TIMEOUT -> {
				sleepSafely(5_000);
				yield ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
					.body(Map.of("error", "ERP_TIMEOUT", "message", "Simulated external accounting ERP timeout"));
			}
		};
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
