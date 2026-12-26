// ---
// title: settlebook-api/voucher/infra/ErpVoucherGateway
// description: '벌크헤드·재시도 전 조회·Resilience4j 회로 차단기로 외부 회계 ERP 전표 전송과 조회를 격리하는 게이트웨이'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-26'
// ---
// [왜] 외부 회계 ERP HTTP 호출·벌크헤드·회로 차단기·재시도 전 조회를 데이터베이스 트랜잭션 조율 서비스에서 분리해
//   단일 책임과 파일 길이 상한을 유지해야 한다.
// [동작] 세마포어 벌크헤드 안에서 재시도 전 GET 조회와 회로 차단기 보호 POST 전송을 실행해
//   ErpPosted/ErpRecovered/ErpDeferred/ErpFailed 결과를 반환하며, 외부 ERP 전표 목록 조회와 회로 차단기 상태를 제공한다.
// [확인] VoucherDispatchSafeguardTest, M3EndToEndPipelineIntegrationTest 및 ProductionResilienceIntegrationTest로 검증한다.
// [한계] 데이터베이스 트랜잭션 경계 밖에서만 호출해야 하며 상태 영속화는 VoucherDispatchService가 담당한다.

package com.settlebook.api.voucher.infra;

import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;

/**
 * Resilience-guarded external Accounting ERP gateway owning bulkhead, read-before-retry probe, and CircuitBreaker.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ErpVoucherGateway {

	static final int MAX_EXTERNAL_VOUCHER_NO_LENGTH = 128;

	private final AccountingErpClient erpClient;
	private final CircuitBreaker erpCircuitBreaker;
	private final Semaphore erpBulkhead;
	private final ErpClientProperties properties;

	public ErpDispatchAttemptResult dispatchUnderBulkhead(
		UUID tenantId,
		VoucherCommandRepository.VoucherDispatchBundle dispatchBundle
	) {
		AccountingVoucher voucher = dispatchBundle.voucher();
		boolean permitAcquired = false;
		try {
			permitAcquired = erpBulkhead.tryAcquire(properties.bulkheadMaxWait().toMillis(), TimeUnit.MILLISECONDS);
			if (!permitAcquired) {
				return new ErpDeferred(
					"DEFERRED_BULKHEAD",
					"ERP_BULKHEAD_SATURATED: max concurrent ERP calls reached",
					"ERP bulkhead saturated; deferring voucherId=" + voucher.id() + " without consuming attemptCount"
				);
			}
			Optional<String> recoveredVoucherNo = tryRecoverAlreadyPostedVoucher(tenantId, voucher);
			if (recoveredVoucherNo.isPresent()) {
				return new ErpRecovered(recoveredVoucherNo.get());
			}
			AccountingErpClient.ErpVoucherResponse response = postVoucherThroughCircuitBreaker(dispatchBundle.erpRequest());
			return new ErpPosted(response.externalVoucherNo());
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			return new ErpDeferred(null, "DISPATCH_INTERRUPTED", null);
		} catch (CallNotPermittedException circuitBreakerException) {
			return new ErpDeferred(
				"DEFERRED_CIRCUIT_OPEN",
				"CIRCUIT_BREAKER_OPEN: " + circuitBreakerException.getMessage(),
				"ERP circuit breaker OPEN; deferring voucherId=" + voucher.id()
					+ " without consuming attemptCount=" + voucher.attemptCount()
					+ " cbState=" + erpCircuitBreaker.getState()
			);
		} catch (Exception dispatchException) {
			String errorReason = dispatchException.getClass().getSimpleName() + ": " + dispatchException.getMessage();
			return new ErpFailed(errorReason);
		} finally {
			if (permitAcquired) {
				erpBulkhead.release();
			}
		}
	}

	public List<VoucherDispatchService.ExternalErpVoucherSnapshot> fetchExternalErpVouchers(
		UUID tenantId,
		LocalDate businessDate
	) {
		boolean permitAcquired = false;
		try {
			permitAcquired = erpBulkhead.tryAcquire(properties.bulkheadMaxWait().toMillis(), TimeUnit.MILLISECONDS);
			if (!permitAcquired) {
				throw new IllegalStateException("ERP bulkhead saturated while fetching external ERP vouchers");
			}
			AccountingErpClient.ErpVoucherLookupResponse lookup = erpCircuitBreaker.executeSupplier(() ->
				erpClient.listVouchers(tenantId, businessDate.toString(), null)
			);
			if (lookup == null || lookup.vouchers() == null) {
				return List.of();
			}
			List<VoucherDispatchService.ExternalErpVoucherSnapshot> snapshots =
				new ArrayList<>(lookup.vouchers().size());
			for (int rowIndex = 0; rowIndex < lookup.vouchers().size(); rowIndex++) {
				snapshots.add(toExternalSnapshot(lookup.vouchers().get(rowIndex), businessDate, rowIndex));
			}
			return List.copyOf(snapshots);
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while fetching external ERP vouchers", interruptedException);
		} finally {
			if (permitAcquired) {
				erpBulkhead.release();
			}
		}
	}

	/**
	 * When the ERP circuit breaker is HALF_OPEN, performs read-only GET probes through the circuit breaker
	 * before background recovery dispatches any deferred voucher so healthy vouchers are never sacrificed
	 * to DEAD_LETTER during prolonged ERP outages.
	 */
	public boolean ensureCircuitHealthyForBackgroundReplay(UUID tenantId, LocalDate businessDate) {
		CircuitBreaker.State currentState = erpCircuitBreaker.getState();
		if (currentState == CircuitBreaker.State.CLOSED) {
			return true;
		}
		if (isCircuitOpen()) {
			return false;
		}
		if (currentState != CircuitBreaker.State.HALF_OPEN) {
			return true;
		}
		return probeHalfOpenHealthReadOnly(tenantId, businessDate);
	}

	private boolean probeHalfOpenHealthReadOnly(UUID tenantId, LocalDate businessDate) {
		int maxProbes = Math.max(1, erpCircuitBreaker.getCircuitBreakerConfig().getPermittedNumberOfCallsInHalfOpenState());
		for (int probeAttempt = 0; probeAttempt < maxProbes; probeAttempt++) {
			if (erpCircuitBreaker.getState() != CircuitBreaker.State.HALF_OPEN) {
				break;
			}
			if (!executeSingleReadOnlyHealthProbe(tenantId, businessDate)) {
				return false;
			}
		}
		return erpCircuitBreaker.getState() == CircuitBreaker.State.CLOSED;
	}

	private boolean executeSingleReadOnlyHealthProbe(UUID tenantId, LocalDate businessDate) {
		boolean permitAcquired = false;
		try {
			permitAcquired = erpBulkhead.tryAcquire(properties.bulkheadMaxWait().toMillis(), TimeUnit.MILLISECONDS);
			if (!permitAcquired) {
				return false;
			}
			erpCircuitBreaker.executeSupplier(() -> erpClient.listVouchers(tenantId, businessDate.toString(), null));
			return true;
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			return false;
		} catch (RuntimeException probeFailure) {
			log.warn("Read-only ERP HALF_OPEN health probe failed: {}", probeFailure.getMessage());
			return false;
		} finally {
			if (permitAcquired) {
				erpBulkhead.release();
			}
		}
	}

	public boolean isCircuitOpen() {
		CircuitBreaker.State currentState = erpCircuitBreaker.getState();
		return currentState == CircuitBreaker.State.OPEN
			|| currentState == CircuitBreaker.State.FORCED_OPEN;
	}

	public CircuitBreaker.State circuitBreakerState() {
		return erpCircuitBreaker.getState();
	}

	public int maxVoucherAttempts() {
		return properties.maxVoucherAttempts();
	}

	public VoucherDispatchService.CircuitBreakerStatus circuitBreakerStatus() {
		var metrics = erpCircuitBreaker.getMetrics();
		return new VoucherDispatchService.CircuitBreakerStatus(
			erpCircuitBreaker.getName(),
			erpCircuitBreaker.getState().name(),
			metrics.getFailureRate(),
			metrics.getNumberOfFailedCalls(),
			metrics.getNumberOfSuccessfulCalls(),
			metrics.getNumberOfNotPermittedCalls()
		);
	}

	private Optional<String> tryRecoverAlreadyPostedVoucher(UUID tenantId, AccountingVoucher voucher) {
		CircuitBreaker.State circuitBreakerState = erpCircuitBreaker.getState();
		boolean isRetryAttempt = voucher.attemptCount() > 0 || voucher.status() != VoucherStatus.PENDING;
		boolean isCircuitOpen = circuitBreakerState == CircuitBreaker.State.OPEN
			|| circuitBreakerState == CircuitBreaker.State.FORCED_OPEN;
		if (!isRetryAttempt || isCircuitOpen) {
			return Optional.empty();
		}
		if (circuitBreakerState == CircuitBreaker.State.HALF_OPEN) {
			return probeExistingVoucherThroughCircuitBreaker(tenantId, voucher);
		}
		return probeExistingVoucherWhenClosed(tenantId, voucher);
	}

	private AccountingErpClient.ErpVoucherResponse postVoucherThroughCircuitBreaker(
		AccountingErpClient.ErpVoucherRequest erpRequest
	) {
		return erpCircuitBreaker.executeSupplier(() -> {
			AccountingErpClient.ErpVoucherResponse rawResponse = erpClient.postVoucher(erpRequest);
			if (rawResponse == null || rawResponse.externalVoucherNo() == null || rawResponse.externalVoucherNo().isBlank()) {
				throw new IllegalStateException("ERP returned empty externalVoucherNo");
			}
			if (rawResponse.externalVoucherNo().length() > MAX_EXTERNAL_VOUCHER_NO_LENGTH) {
				throw new IllegalStateException(
					"ERP returned oversized externalVoucherNo length=" + rawResponse.externalVoucherNo().length()
				);
			}
			return rawResponse;
		});
	}

	private Optional<String> probeExistingVoucherThroughCircuitBreaker(UUID tenantId, AccountingVoucher voucher) {
		AccountingErpClient.ErpVoucherLookupResponse lookup = erpCircuitBreaker.executeSupplier(() -> {
			try {
				return erpClient.listVouchers(tenantId, voucher.businessDate().toString(), voucher.idempotencyKey());
			} catch (RuntimeException probeException) {
				if (isLookupEndpointUnsupported(probeException)) {
					log.debug(
						"Read-before-retry lookup unsupported by ERP for voucherId={}: {}",
						voucher.id(), probeException.getMessage()
					);
					return null;
				}
				throw probeException;
			}
		});
		return extractRecoveredExternalVoucherNo(lookup, voucher.idempotencyKey());
	}

	private Optional<String> probeExistingVoucherWhenClosed(UUID tenantId, AccountingVoucher voucher) {
		long startedNanos = System.nanoTime();
		try {
			AccountingErpClient.ErpVoucherLookupResponse lookup = erpClient.listVouchers(
				tenantId,
				voucher.businessDate().toString(),
				voucher.idempotencyKey()
			);
			return extractRecoveredExternalVoucherNo(lookup, voucher.idempotencyKey());
		} catch (RuntimeException probeException) {
			if (isLookupEndpointUnsupported(probeException)) {
				log.debug(
					"Read-before-retry lookup unsupported by ERP for voucherId={}: {}",
					voucher.id(), probeException.getMessage()
				);
				return Optional.empty();
			}
			long elapsedNanos = Math.max(0L, System.nanoTime() - startedNanos);
			erpCircuitBreaker.onError(elapsedNanos, TimeUnit.NANOSECONDS, probeException);
			throw probeException;
		}
	}

	private static boolean isLookupEndpointUnsupported(RuntimeException probeException) {
		if (!(probeException instanceof HttpStatusCodeException statusCodeException)) {
			return false;
		}
		int statusCode = statusCodeException.getStatusCode().value();
		return statusCode == 404 || statusCode == 405 || statusCode == 501;
	}

	private static Optional<String> extractRecoveredExternalVoucherNo(
		AccountingErpClient.@Nullable ErpVoucherLookupResponse lookup,
		String expectedIdempotencyKey
	) {
		if (lookup == null || lookup.vouchers() == null) {
			return Optional.empty();
		}
		return lookup.vouchers().stream()
			.filter(storedVoucher -> expectedIdempotencyKey.equals(storedVoucher.idempotencyKey()))
			.map(AccountingErpClient.ErpStoredVoucher::externalVoucherNo)
			.filter(ErpVoucherGateway::isValidExternalVoucherNo)
			.findFirst();
	}

	private static boolean isValidExternalVoucherNo(String externalVoucherNo) {
		return externalVoucherNo != null
			&& !externalVoucherNo.isBlank()
			&& externalVoucherNo.length() <= MAX_EXTERNAL_VOUCHER_NO_LENGTH;
	}

	private static VoucherDispatchService.ExternalErpVoucherSnapshot toExternalSnapshot(
		AccountingErpClient.ErpStoredVoucher storedVoucher,
		LocalDate fallbackDate,
		int rowIndex
	) {
		String voucherNo = storedVoucher.externalVoucherNo() != null ? storedVoucher.externalVoucherNo().trim() : "";
		String rawKey = storedVoucher.idempotencyKey();
		String resolvedIdempotencyKey = (rawKey != null && !rawKey.isBlank())
			? rawKey.trim()
			: "MISSING_IDEMPOTENCY_KEY:" + (voucherNo.isEmpty() ? "ROW_" + rowIndex : voucherNo);
		LocalDate date = storedVoucher.businessDate() != null ? storedVoucher.businessDate() : fallbackDate;
		String entryType = storedVoucher.entryType() != null ? storedVoucher.entryType() : "ORIGINAL";
		return new VoucherDispatchService.ExternalErpVoucherSnapshot(
			voucherNo,
			resolvedIdempotencyKey,
			date,
			entryType,
			storedVoucher.totalAmountKrw()
		);
	}

	public sealed interface ErpDispatchAttemptResult
		permits ErpPosted, ErpRecovered, ErpDeferred, ErpFailed {
	}

	public record ErpPosted(String externalVoucherNo) implements ErpDispatchAttemptResult {
	}

	public record ErpRecovered(String externalVoucherNo) implements ErpDispatchAttemptResult {
	}

	public record ErpDeferred(
		@Nullable String metricOutcome,
		String deferralReason,
		@Nullable String warningMessage
	) implements ErpDispatchAttemptResult {
	}

	public record ErpFailed(String errorReason) implements ErpDispatchAttemptResult {
	}
}
