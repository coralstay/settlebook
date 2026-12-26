// ---
// title: settlebook-api/test/VoucherDispatchSafeguardTest
// description: '외부 회계 전표 빈 200 응답 회로 차단기 실패 집계 및 OPEN 상태 일괄 재전송 사전 단락 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-26'
// ---
// [왜] 외부 회계 시스템이 HTTP 200을 반환하면서 본문이나 externalVoucherNo를 누락하거나 128자를 초과할 때 회로 차단기가
//   성공으로 오인하지 않고 실패로 집계해야 하며, 이미 OPEN인 회로 차단기에서 일괄 재전송이 불필요한 DB 조회를 생략해야 한다.
// [동작] 준비: 실제 Resilience4j CircuitBreaker·ErpVoucherGateway·모의 AccountingErpClient·VoucherCommandRepository 구성 →
//   실행: 빈 응답·공백 번호·과대 번호 전송 및 OPEN 상태 일괄 재전송 → 단언: FAILED/DEAD_LETTER 전이·회로 차단기 실패 카운트 증가·사전 단락.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.voucher.application.VoucherDispatchSafeguardTest 실행으로 검증한다.
// [한계] 실제 외부 시뮬레이터 HTTP 네트워크 지연은 M3EndToEndPipelineIntegrationTest가 검증한다.

package com.settlebook.api.voucher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import com.settlebook.api.voucher.infra.AccountingErpClient;
import com.settlebook.api.voucher.infra.ErpClientConfig;
import com.settlebook.api.voucher.infra.ErpClientProperties;
import com.settlebook.api.voucher.infra.ErpVoucherGateway;
import com.settlebook.api.voucher.infra.VoucherCommandRepository;
import com.settlebook.api.voucher.infra.VoucherQueryRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class VoucherDispatchSafeguardTest {

	private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-17T06:00:00Z"), ZoneOffset.UTC);

	private static VoucherDispatchService buildService(
		VoucherCommandRepository commandRepo,
		VoucherQueryRepository queryRepo,
		TenantTransactionExecutor tenantTx,
		AccountingErpClient erpClient,
		CircuitBreaker circuitBreaker,
		ErpClientProperties props
	) {
		ErpVoucherGateway gateway = new ErpVoucherGateway(erpClient, circuitBreaker, new Semaphore(5, true), props);
		DailyStoreBatchVoucherService batchService = mock(DailyStoreBatchVoucherService.class);
		return new VoucherDispatchService(
			commandRepo, queryRepo, batchService, gateway, tenantTx, FIXED_CLOCK, null, new InFlightReadCoalescer()
		);
	}

	@Test
	void emptyOrOversizedExternalVoucherNoCountsAsCircuitBreakerFailureAndTransitionsVoucher() {
		VoucherCommandRepository commandRepo = mock(VoucherCommandRepository.class);
		VoucherQueryRepository queryRepo = mock(VoucherQueryRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		AccountingErpClient erpClient = mock(AccountingErpClient.class);
		ErpClientProperties props = new ErpClientProperties(
			"http://localhost:8081",
			Duration.ofSeconds(3),
			Duration.ofSeconds(5),
			3,
			5,
			Duration.ofSeconds(1),
			new ErpClientProperties.CircuitBreakerSettings(2, 50.0f, Duration.ofSeconds(30), 1)
		);
		CircuitBreaker cb = new ErpClientConfig().accountingErpCircuitBreaker(props, new SimpleMeterRegistry());
		VoucherDispatchService service = buildService(commandRepo, queryRepo, tenantTx, erpClient, cb, props);

		UUID tenantId = UUID.randomUUID();
		UUID voucherId = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<Object> action = inv.getArgument(1);
			return action.get();
		});

		AccountingVoucher liveVoucher = AccountingVoucher.createPending(
			voucherId, tenantId, LocalDate.of(2026, 12, 17), UUID.randomUUID(), "VCH:1", "ERP_SIM", now
		);
		when(commandRepo.findForDispatch(tenantId, voucherId)).thenAnswer(inv -> {
			var req = new AccountingErpClient.ErpVoucherRequest(
				tenantId, "VCH:1", LocalDate.of(2026, 12, 17), "ORIGINAL", "desc", List.of()
			);
			return Optional.of(new VoucherCommandRepository.VoucherDispatchBundle(liveVoucher, req));
		});
		when(commandRepo.findByIdForUpdate(voucherId)).thenAnswer(inv -> Optional.of(liveVoucher));

		// Call 1: HTTP 200 with blank externalVoucherNo -> FAILED + CB failure #1
		when(erpClient.postVoucher(any()))
			.thenReturn(new AccountingErpClient.ErpVoucherResponse("   ", "POSTED", 10_000L, Instant.now()))
			.thenReturn(new AccountingErpClient.ErpVoucherResponse("X".repeat(129), "POSTED", 10_000L, Instant.now()));

		VoucherDispatchService.DispatchOutcome first = service.dispatch(tenantId, voucherId);
		assertThat(first.status()).isEqualTo("FAILED");
		assertThat(first.error()).contains("empty externalVoucherNo");
		assertThat(cb.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
		assertThat(cb.getMetrics().getNumberOfSuccessfulCalls()).isZero();

		// Call 2: HTTP 200 with >128 char externalVoucherNo -> FAILED + CB failure #2 -> opens CB (window=2)
		VoucherDispatchService.DispatchOutcome second = service.dispatch(tenantId, voucherId);
		assertThat(second.status()).isEqualTo("FAILED");
		assertThat(second.error()).contains("oversized externalVoucherNo");
		assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
	}

	@Test
	void batchReplayShortCircuitsImmediatelyWhenCircuitBreakerIsAlreadyOpen() {
		VoucherCommandRepository commandRepo = mock(VoucherCommandRepository.class);
		VoucherQueryRepository queryRepo = mock(VoucherQueryRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		AccountingErpClient erpClient = mock(AccountingErpClient.class);
		ErpClientProperties props = new ErpClientProperties(
			"http://localhost:8081",
			Duration.ofSeconds(3),
			Duration.ofSeconds(5),
			3,
			5,
			Duration.ofSeconds(1),
			new ErpClientProperties.CircuitBreakerSettings(2, 50.0f, Duration.ofSeconds(30), 1)
		);
		CircuitBreaker cb = new ErpClientConfig().accountingErpCircuitBreaker(props, new SimpleMeterRegistry());
		cb.transitionToOpenState();

		VoucherDispatchService service = buildService(commandRepo, queryRepo, tenantTx, erpClient, cb, props);

		List<VoucherDispatchService.DispatchOutcome> outcomes = service.replayFailedAndDeadLetter(UUID.randomUUID());

		assertThat(outcomes).isEmpty();
		verifyNoInteractions(tenantTx, commandRepo, queryRepo, erpClient);
	}

	@Test
	void singleFlightCoalescingIsScopedByTenantAndPreventsCrossTenantRlsBypass() throws Exception {
		VoucherCommandRepository commandRepo = mock(VoucherCommandRepository.class);
		VoucherQueryRepository queryRepo = mock(VoucherQueryRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		AccountingErpClient erpClient = mock(AccountingErpClient.class);
		ErpClientProperties props = new ErpClientProperties(
			"http://localhost:8081",
			Duration.ofSeconds(3),
			Duration.ofSeconds(5),
			3,
			5,
			Duration.ofSeconds(1),
			new ErpClientProperties.CircuitBreakerSettings(4, 50.0f, Duration.ofSeconds(30), 1)
		);
		CircuitBreaker cb = new ErpClientConfig().accountingErpCircuitBreaker(props, new SimpleMeterRegistry());
		VoucherDispatchService service = buildService(commandRepo, queryRepo, tenantTx, erpClient, cb, props);

		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		UUID voucherA = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);

		when(tenantTx.executeAsTenant(any(), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<Object> action = inv.getArgument(1);
			return action.get();
		});

		AccountingVoucher voucher = AccountingVoucher.createPending(
			voucherA, tenantA, LocalDate.of(2026, 12, 19), UUID.randomUUID(), "VCH:TENANT-A", "ERP_SIM", now
		);
		when(commandRepo.findForDispatch(tenantA, voucherA)).thenAnswer(inv -> {
			var req = new AccountingErpClient.ErpVoucherRequest(
				tenantA, "VCH:TENANT-A", LocalDate.of(2026, 12, 19), "ORIGINAL", "desc", List.of()
			);
			return Optional.of(new VoucherCommandRepository.VoucherDispatchBundle(voucher, req));
		});
		when(commandRepo.findForDispatch(tenantB, voucherA)).thenReturn(Optional.empty());
		when(commandRepo.findByIdForUpdate(voucherA)).thenAnswer(inv -> Optional.of(voucher));

		CountDownLatch tenantAInErp = new CountDownLatch(1);
		CountDownLatch releaseTenantA = new CountDownLatch(1);
		when(erpClient.postVoucher(any())).thenAnswer(inv -> {
			tenantAInErp.countDown();
			assertThat(releaseTenantA.await(5, TimeUnit.SECONDS)).isTrue();
			return new AccountingErpClient.ErpVoucherResponse("ERP-SECRET-A", "POSTED", 10_000L, Instant.now());
		});

		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			Future<VoucherDispatchService.DispatchOutcome> futureA = pool.submit(() -> service.dispatch(tenantA, voucherA));
			assertThat(tenantAInErp.await(5, TimeUnit.SECONDS)).isTrue();

			// While tenant A is in-flight, tenant B MUST NOT coalesce onto tenant A's future or observe ERP-SECRET-A
			assertThatThrownBy(() -> service.dispatch(tenantB, voucherA))
				.isInstanceOf(NoSuchElementException.class);

			releaseTenantA.countDown();
			VoucherDispatchService.DispatchOutcome outcomeA = futureA.get(5, TimeUnit.SECONDS);
			assertThat(outcomeA.status()).isEqualTo("SENT");
			assertThat(outcomeA.externalVoucherNo()).isEqualTo("ERP-SECRET-A");
		}
	}

	@Test
	void readBeforeRetryProbeIsSkippedWhenCircuitBreakerIsOpen() {
		VoucherCommandRepository commandRepo = mock(VoucherCommandRepository.class);
		VoucherQueryRepository queryRepo = mock(VoucherQueryRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		AccountingErpClient erpClient = mock(AccountingErpClient.class);
		ErpClientProperties props = new ErpClientProperties(
			"http://localhost:8081",
			Duration.ofSeconds(3),
			Duration.ofSeconds(5),
			3,
			5,
			Duration.ofSeconds(1),
			new ErpClientProperties.CircuitBreakerSettings(2, 50.0f, Duration.ofSeconds(30), 1)
		);
		CircuitBreaker cb = new ErpClientConfig().accountingErpCircuitBreaker(props, new SimpleMeterRegistry());
		cb.transitionToOpenState();
		VoucherDispatchService service = buildService(commandRepo, queryRepo, tenantTx, erpClient, cb, props);

		UUID tenantId = UUID.randomUUID();
		UUID voucherId = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);
		AccountingVoucher failedVoucher = AccountingVoucher.createPending(
			voucherId, tenantId, LocalDate.of(2026, 12, 19), UUID.randomUUID(), "VCH:OPEN", "ERP_SIM", now
		);
		failedVoucher.recordDispatchFailure("previous 503", 3, now);

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<Object> action = inv.getArgument(1);
			return action.get();
		});
		when(commandRepo.findForDispatch(tenantId, voucherId)).thenReturn(
			Optional.of(new VoucherCommandRepository.VoucherDispatchBundle(
				failedVoucher,
				new AccountingErpClient.ErpVoucherRequest(
					tenantId, "VCH:OPEN", LocalDate.of(2026, 12, 19), "ORIGINAL", "desc", List.of()
				)
			))
		);
		when(commandRepo.findByIdForUpdate(voucherId)).thenReturn(Optional.of(failedVoucher));

		VoucherDispatchService.DispatchOutcome outcome = service.dispatch(tenantId, voucherId);

		assertThat(outcome.status()).isEqualTo("FAILED");
		assertThat(outcome.error()).contains("CIRCUIT_BREAKER_OPEN");
		verify(erpClient, never()).listVouchers(any(), any(), any());
		verify(erpClient, never()).postVoucher(any());
	}

	@Test
	void fetchExternalErpVouchersPreservesMissingIdempotencyKeyAndHalfOpenReplayProbesReadOnly() {
		VoucherCommandRepository commandRepo = mock(VoucherCommandRepository.class);
		VoucherQueryRepository queryRepo = mock(VoucherQueryRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		AccountingErpClient erpClient = mock(AccountingErpClient.class);
		ErpClientProperties props = new ErpClientProperties(
			"http://localhost:8081",
			Duration.ofSeconds(3),
			Duration.ofSeconds(5),
			3,
			5,
			Duration.ofSeconds(1),
			new ErpClientProperties.CircuitBreakerSettings(2, 50.0f, Duration.ofSeconds(30), 1)
		);
		CircuitBreaker cb = new ErpClientConfig().accountingErpCircuitBreaker(props, new SimpleMeterRegistry());
		VoucherDispatchService service = buildService(commandRepo, queryRepo, tenantTx, erpClient, cb, props);

		UUID tenantId = UUID.randomUUID();
		LocalDate bizDate = LocalDate.of(2026, 12, 20);

		// 1. Rogue/manual external ERP voucher without idempotencyKey MUST NOT be silently dropped
		when(erpClient.listVouchers(eq(tenantId), eq("2026-12-20"), eq(null))).thenReturn(
			new AccountingErpClient.ErpVoucherLookupResponse(
				2,
				List.of(
					new AccountingErpClient.ErpStoredVoucher(
						"ERP-001", tenantId, "VCH:ORIG:1", bizDate, "ORIGINAL", 10_000L, Instant.now()
					),
					new AccountingErpClient.ErpStoredVoucher(
						"ERP-MANUAL-999", tenantId, null, bizDate, "ORIGINAL", 50_000_000L, Instant.now()
					)
				)
			)
		);
		List<VoucherDispatchService.ExternalErpVoucherSnapshot> snapshots =
			service.fetchExternalErpVouchers(tenantId, bizDate);
		assertThat(snapshots).hasSize(2);
		assertThat(snapshots.get(1).idempotencyKey()).isEqualTo("MISSING_IDEMPOTENCY_KEY:ERP-MANUAL-999");
		assertThat(snapshots.get(1).totalAmountKrw()).isEqualTo(50_000_000L);

		// 2. HALF_OPEN background replay probes read-only GET first -> when ERP is down, CB re-opens with 0 voucher dispatches
		cb.transitionToOpenState();
		cb.transitionToHalfOpenState();
		when(erpClient.listVouchers(eq(tenantId), eq("2026-12-17"), eq(null)))
			.thenThrow(new IllegalStateException("ERP still down"));

		List<VoucherDispatchService.DispatchOutcome> downOutcomes = service.replayDeferredVouchers(tenantId);
		assertThat(downOutcomes).isEmpty();
		assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
		verify(queryRepo, never()).findAutoRecoverableVoucherIds(any(Integer.class), any());
		verify(erpClient, never()).postVoucher(any());
	}
}
