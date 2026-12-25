// ---
// title: external-simulator/erp/api/AccountingErpController
// description: '외부 회계 ERP 시뮬레이터 HTTP 요청을 검증하고 AccountingErpApplicationService에 위임하는 얇은 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] HTTP 직렬화·상태 코드 변환만 컨트롤러에 두고 카오스 판정·저장소 조율·텔레메트리는 erp.application으로 분리한다.
// [동작] POST/GET/DELETE /erp/v1/vouchers 요청을 AccountingErpApplicationService에 위임하고 결과를 HTTP 응답으로 매핑한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 시뮬레이터 전용 컨트롤러이므로 상용 회계 전사적 자원 관리 시스템의 인증·서명 규격은 구현하지 않는다.

package com.settlebook.simulator.erp.api;

import com.settlebook.simulator.erp.application.AccountingErpApplicationService;
import com.settlebook.simulator.erp.application.AccountingErpApplicationService.PostExecutionOutcome;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpTelemetry;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherLine;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherPostCommand;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherSummary;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.StoredVoucher;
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
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/erp/v1/vouchers")
public class AccountingErpController {

	private final AccountingErpApplicationService applicationService;

	@PostMapping
	public ResponseEntity<?> postVoucher(@Valid @RequestBody ErpVoucherRequest request) {
		PostExecutionOutcome outcome = applicationService.postVoucher(toCommand(request));
		return mapPostOutcome(outcome);
	}

	@GetMapping
	public ErpVoucherSummary listVouchers(
		@RequestParam(name = "tenantId", required = false) UUID tenantId,
		@RequestParam(name = "businessDate", required = false) LocalDate businessDate,
		@RequestParam(name = "idempotencyKey", required = false) String idempotencyKey
	) {
		return applicationService.summarizeVouchers(tenantId, businessDate, idempotencyKey);
	}

	@GetMapping("/telemetry")
	public ErpTelemetry telemetry() {
		return applicationService.telemetry();
	}

	@DeleteMapping("/{externalVoucherNo}")
	public ResponseEntity<Void> deleteOneVoucher(@PathVariable("externalVoucherNo") String externalVoucherNo) {
		return applicationService.deleteVoucher(externalVoucherNo)
			? ResponseEntity.noContent().build()
			: ResponseEntity.notFound().build();
	}

	@DeleteMapping
	public ResponseEntity<Void> clearVouchers(@RequestParam(name = "tenantId", required = false) UUID tenantId) {
		applicationService.clearVouchers(tenantId);
		return ResponseEntity.noContent().build();
	}

	private static ErpVoucherPostCommand toCommand(ErpVoucherRequest request) {
		List<ErpVoucherLine> domainLines = request.lines().stream()
			.map(line -> new ErpVoucherLine(
				line.entrySide(),
				line.accountCode(),
				line.accountName(),
				line.amountKrw(),
				line.memo()
			))
			.toList();
		return new ErpVoucherPostCommand(
			request.tenantId(),
			request.idempotencyKey(),
			request.businessDate(),
			request.entryType(),
			request.description(),
			domainLines
		);
	}

	private static ResponseEntity<?> mapPostOutcome(PostExecutionOutcome outcome) {
		return switch (outcome.outcomeType()) {
			case POSTED -> {
				StoredVoucher stored = outcome.storedVoucher();
				yield ResponseEntity.ok(new ErpVoucherResponse(
					stored.externalVoucherNo(),
					"POSTED",
					stored.totalAmountKrw(),
					stored.postedAt()
				));
			}
			case REJECTED -> ResponseEntity.badRequest()
				.body(Map.of("error", outcome.errorCode(), "message", outcome.errorMessage()));
			case INTERRUPTED, HTTP_503 -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(Map.of("error", outcome.errorCode(), "message", outcome.errorMessage()));
			case HTTP_429 -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.header(HttpHeaders.RETRY_AFTER, "2")
				.body(Map.of("error", outcome.errorCode(), "message", outcome.errorMessage()));
			case TIMEOUT, COMMIT_THEN_TIMEOUT -> ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
				.body(Map.of("error", outcome.errorCode(), "message", outcome.errorMessage()));
		};
	}

	public record ErpVoucherRequest(
		@NotNull UUID tenantId,
		@NotBlank String idempotencyKey,
		@NotNull LocalDate businessDate,
		@NotBlank String entryType,
		@NotBlank String description,
		@NotEmpty List<@Valid ErpVoucherLineRequest> lines
	) {
	}

	public record ErpVoucherLineRequest(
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
}
