// ---
// title: settlebook-api/test/VoucherDispatchSafeguardTest
// description: '외부 회계 전표 빈 200 응답 회로 차단기 실패 집계 및 OPEN 상태 일괄 재전송 사전 단락 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 외부 회계 시스템이 HTTP 200을 반환하면서 본문이나 externalVoucherNo를 누락하거나 128자를 초과할 때 회로 차단기가
//   성공으로 오인하지 않고 실패로 집계해야 하며, 이미 OPEN인 회로 차단기에서 일괄 재전송이 불필요한 DB 조회를 생략해야 한다.
// [동작] 준비: 실제 Resilience4j CircuitBreaker·모의 AccountingErpClient·VoucherRepository 구성 →
//   실행: 빈 응답·공백 번호·과대 번호 전송 및 OPEN 상태 일괄 재전송 → 단언: FAILED/DEAD_LETTER 전이·회로 차단기 실패 카운트 증가·사전 단락.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.voucher.VoucherDispatchSafeguardTest 실행으로 검증한다.
// [한계] 실제 외부 시뮬레이터 HTTP 네트워크 지연은 M3EndToEndPipelineIntegrationTest가 검증한다.

package com.settlebook.api.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class VoucherDispatchSafeguardTest {

	private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-17T06:00:00Z"), ZoneOffset.UTC);

	@Test
	void emptyOrOversizedExternalVoucherNoCountsAsCircuitBreakerFailureAndTransitionsVoucher() {
		VoucherRepository repo = mock(VoucherRepository.class);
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
		VoucherDispatchService service = new VoucherDispatchService(
			repo, tenantTx, erpClient, cb, new Semaphore(5, true), props, FIXED_CLOCK
		);

		UUID tenantId = UUID.randomUUID();
		UUID voucherId = UUID.randomUUID();
		OffsetDateTime now = OffsetDateTime.ofInstant(FIXED_CLOCK.instant(), ZoneOffset.UTC);

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<Optional<VoucherRepository.VoucherDispatchBundle>> action = inv.getArgument(1);
			return action.get();
		});
		doAnswer(inv -> {
			Runnable action = inv.getArgument(1);
			action.run();
			return null;
		}).when(tenantTx).runAsTenant(eq(tenantId), any());

		when(repo.findForDispatch(tenantId, voucherId)).thenAnswer(inv -> {
			AccountingVoucher voucher = AccountingVoucher.createPending(
				voucherId, tenantId, LocalDate.of(2026, 12, 17), UUID.randomUUID(), "VCH:1", "ERP_SIM", now
			);
			var req = new AccountingErpClient.ErpVoucherRequest(
				tenantId, "VCH:1", LocalDate.of(2026, 12, 17), "ORIGINAL", "desc", List.of()
			);
			return Optional.of(new VoucherRepository.VoucherDispatchBundle(voucher, req));
		});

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
		VoucherRepository repo = mock(VoucherRepository.class);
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

		VoucherDispatchService service = new VoucherDispatchService(
			repo, tenantTx, erpClient, cb, new Semaphore(5, true), props, FIXED_CLOCK
		);

		List<VoucherDispatchService.DispatchOutcome> outcomes = service.replayFailedAndDeadLetter(UUID.randomUUID());

		assertThat(outcomes).isEmpty();
		verifyNoInteractions(tenantTx, repo, erpClient);
	}
}
