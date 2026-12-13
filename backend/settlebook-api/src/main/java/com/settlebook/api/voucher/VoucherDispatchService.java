// ---
// title: settlebook-api/voucher/VoucherDispatchService
// description: '데이터베이스 트랜잭션과 외부 HTTP 호출을 분리하고 회로 차단기로 보호하며 회계 전표를 전송하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 외부 회계 전사적 자원 관리 시스템의 지연·장애가 데이터베이스 커넥션 풀 고갈로 전파되지 않게 전표 전송 경계를 격리해야 한다.
// [동작] 짧은 행 수준 보안 트랜잭션으로 전표·원장·분개 행을 적재하고, 트랜잭션 밖에서 Resilience4j 회로 차단기를 거쳐
//   AccountingErpClient로 전송한 뒤 별도 짧은 트랜잭션으로 SENT·FAILED·DEAD_LETTER 상태를 갱신한다.
// [확인] M3EndToEndPipelineIntegrationTest(장애 회로 개방 및 재전송 0원 복구), M3HardeningAndEdgeCaseTest(교차 테넌트 차단),
//   M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 1단계 조회와 2단계 전송 사이 낙관적 잠금이 없어 동일 전표의 동시 수동 재전송 시 외부 회계 시스템의 멱등 키 중복 처리에 의존한다.

package com.settlebook.api.voucher;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Dispatches balanced double-entry accounting vouchers to the external Accounting ERP system.
 *
 * Strictly separates database reads/writes from external HTTP I/O so HikariCP connections are
 * never held across remote network calls, and protects the ERP boundary with a Resilience4j CircuitBreaker.
 */
@Service
public class VoucherDispatchService {

	private static final Logger log = LoggerFactory.getLogger(VoucherDispatchService.class);

	private final DSLContext dsl;
	private final TenantTransactionExecutor tenantTx;
	private final AccountingErpClient erpClient;
	private final CircuitBreaker erpCircuitBreaker;
	private final ErpClientProperties properties;
	private final Clock clock;

	public VoucherDispatchService(
		DSLContext dsl,
		TenantTransactionExecutor tenantTx,
		AccountingErpClient erpClient,
		CircuitBreaker accountingErpCircuitBreaker,
		ErpClientProperties properties
	) {
		this.dsl = dsl;
		this.tenantTx = tenantTx;
		this.erpClient = erpClient;
		this.erpCircuitBreaker = accountingErpCircuitBreaker;
		this.properties = properties;
		this.clock = Clock.systemUTC();
	}

	public DispatchOutcome dispatch(UUID tenantId, UUID voucherId) {
		// Step 1: Load voucher + ledger entry + lines inside a short RLS transaction
		VoucherPayload loaded = tenantTx.executeAsTenant(tenantId, () -> loadVoucherPayload(tenantId, voucherId));
		if ("SENT".equals(loaded.status())) { // ---- 1
			return new DispatchOutcome(voucherId, "SENT", loaded.externalVoucherNo(), null);
		}

		// Step 2: Invoke external Accounting ERP OUTSIDE database transaction via Resilience4j CircuitBreaker
		try {
			AccountingErpClient.ErpVoucherResponse response = erpCircuitBreaker.executeSupplier( // ---- 2
				() -> erpClient.postVoucher(loaded.request())
			);

			OffsetDateTime sentAt = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
			tenantTx.runAsTenant(tenantId, () -> dsl.update(ACCOUNTING_VOUCHERS)
				.set(ACCOUNTING_VOUCHERS.STATUS, "SENT")
				.set(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO, response.externalVoucherNo())
				.set(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT, ACCOUNTING_VOUCHERS.ATTEMPT_COUNT.plus(1))
				.setNull(ACCOUNTING_VOUCHERS.LAST_ERROR)
				.set(ACCOUNTING_VOUCHERS.SENT_AT, sentAt)
				.set(ACCOUNTING_VOUCHERS.UPDATED_AT, sentAt)
				.where(ACCOUNTING_VOUCHERS.ID.eq(voucherId))
				.execute());

			return new DispatchOutcome(voucherId, "SENT", response.externalVoucherNo(), null);
		} catch (Exception ex) {
			String errorReason = ex instanceof CallNotPermittedException
				? "CIRCUIT_BREAKER_OPEN: " + ex.getMessage()
				: ex.getClass().getSimpleName() + ": " + ex.getMessage();
			if (errorReason.length() > 1000) {
				errorReason = errorReason.substring(0, 1000);
			}
			String finalError = errorReason;
			int nextAttempts = loaded.attemptCount() + 1;
			String nextStatus = nextAttempts >= properties.maxVoucherAttempts() ? "DEAD_LETTER" : "FAILED"; // ---- 3
			OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

			log.warn("ERP voucher dispatch failed voucherId={} status={} attempt={} cbState={} reason={}",
				voucherId, nextStatus, nextAttempts, erpCircuitBreaker.getState(), finalError);

			tenantTx.runAsTenant(tenantId, () -> dsl.update(ACCOUNTING_VOUCHERS)
				.set(ACCOUNTING_VOUCHERS.STATUS, nextStatus)
				.set(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT, nextAttempts)
				.set(ACCOUNTING_VOUCHERS.LAST_ERROR, finalError)
				.set(ACCOUNTING_VOUCHERS.UPDATED_AT, now)
				.where(ACCOUNTING_VOUCHERS.ID.eq(voucherId))
				.execute());

			return new DispatchOutcome(voucherId, nextStatus, null, finalError);
		}
	}

	public List<DispatchOutcome> replayFailedAndDeadLetter(UUID tenantId) {
		List<UUID> voucherIds = tenantTx.executeAsTenant(tenantId, () ->
			dsl.select(ACCOUNTING_VOUCHERS.ID)
				.from(ACCOUNTING_VOUCHERS)
				.where(ACCOUNTING_VOUCHERS.STATUS.in("FAILED", "DEAD_LETTER", "PENDING"))
				.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.asc())
				.fetch(ACCOUNTING_VOUCHERS.ID)
		);

		List<DispatchOutcome> outcomes = new ArrayList<>();
		for (UUID voucherId : voucherIds) {
			outcomes.add(dispatch(tenantId, voucherId));
		}
		return outcomes;
	}

	public List<VoucherView> listVouchers(UUID tenantId, String status, LocalDate businessDate) {
		return tenantTx.executeAsTenant(tenantId, () -> {
			var query = dsl.select(
					ACCOUNTING_VOUCHERS.ID,
					ACCOUNTING_VOUCHERS.BUSINESS_DATE,
					ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID,
					ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY,
					ACCOUNTING_VOUCHERS.ERP_PROVIDER,
					ACCOUNTING_VOUCHERS.STATUS,
					ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO,
					ACCOUNTING_VOUCHERS.ATTEMPT_COUNT,
					ACCOUNTING_VOUCHERS.LAST_ERROR,
					ACCOUNTING_VOUCHERS.SENT_AT,
					LEDGER_ENTRIES.ENTRY_TYPE,
					LEDGER_ENTRIES.TOTAL_DEBIT_KRW
				)
				.from(ACCOUNTING_VOUCHERS)
				.join(LEDGER_ENTRIES)
				.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
					.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
				.where(org.jooq.impl.DSL.trueCondition());

			if (status != null && !status.isBlank()) {
				query = query.and(ACCOUNTING_VOUCHERS.STATUS.eq(status.toUpperCase()));
			}
			if (businessDate != null) {
				query = query.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate));
			}

			return query.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.desc())
				.limit(200)
				.fetch(r -> new VoucherView(
					r.get(ACCOUNTING_VOUCHERS.ID),
					r.get(ACCOUNTING_VOUCHERS.BUSINESS_DATE),
					r.get(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID),
					r.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
					r.get(ACCOUNTING_VOUCHERS.ERP_PROVIDER),
					r.get(ACCOUNTING_VOUCHERS.STATUS),
					r.get(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO),
					r.get(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT),
					r.get(ACCOUNTING_VOUCHERS.LAST_ERROR),
					r.get(ACCOUNTING_VOUCHERS.SENT_AT),
					r.get(LEDGER_ENTRIES.ENTRY_TYPE),
					r.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW)
				));
		});
	}

	public CircuitBreakerStatus circuitBreakerStatus() {
		var metrics = erpCircuitBreaker.getMetrics();
		return new CircuitBreakerStatus(
			erpCircuitBreaker.getName(),
			erpCircuitBreaker.getState().name(),
			metrics.getFailureRate(),
			metrics.getNumberOfFailedCalls(),
			metrics.getNumberOfSuccessfulCalls(),
			metrics.getNumberOfNotPermittedCalls()
		);
	}

	private VoucherPayload loadVoucherPayload(UUID tenantId, UUID voucherId) {
		var voucher = dsl.selectFrom(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.ID.eq(voucherId))
			.fetchOptional()
			.orElseThrow(() -> new NoSuchElementException("Accounting voucher not found: " + voucherId));

		var entry = dsl.selectFrom(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.ID.eq(voucher.getLedgerEntryId()))
			.and(LEDGER_ENTRIES.BUSINESS_DATE.eq(voucher.getBusinessDate()))
			.fetchOptional()
			.orElseThrow(() -> new NoSuchElementException("Ledger entry not found: " + voucher.getLedgerEntryId()));

		List<AccountingErpClient.ErpVoucherLine> lines = dsl.selectFrom(LEDGER_LINES)
			.where(LEDGER_LINES.LEDGER_ENTRY_ID.eq(entry.getId()))
			.and(LEDGER_LINES.BUSINESS_DATE.eq(entry.getBusinessDate()))
			.orderBy(LEDGER_LINES.LINE_NO.asc())
			.fetch(l -> new AccountingErpClient.ErpVoucherLine(
				l.getEntrySide(),
				l.getAccountCode(),
				l.getAccountName(),
				l.getAmountKrw(),
				l.getMemo()
			));

		var request = new AccountingErpClient.ErpVoucherRequest(
			tenantId,
			voucher.getIdempotencyKey(),
			voucher.getBusinessDate(),
			entry.getEntryType(),
			entry.getDescription(),
			lines
		);
		return new VoucherPayload(voucher.getStatus(), voucher.getExternalVoucherNo(), voucher.getAttemptCount(), request);
	}

	private record VoucherPayload(
		String status,
		String externalVoucherNo,
		int attemptCount,
		AccountingErpClient.ErpVoucherRequest request
	) {
	}

	public record DispatchOutcome(
		UUID voucherId,
		String status,
		String externalVoucherNo,
		String error
	) {
	}

	public record VoucherView(
		UUID id,
		LocalDate businessDate,
		UUID ledgerEntryId,
		String idempotencyKey,
		String erpProvider,
		String status,
		String externalVoucherNo,
		int attemptCount,
		String lastError,
		OffsetDateTime sentAt,
		String entryType,
		long totalAmountKrw
	) {
	}

	public record CircuitBreakerStatus(
		String name,
		String state,
		float failureRate,
		int failedCalls,
		int successfulCalls,
		long notPermittedCalls
	) {
	}
}

// ======== 노트 ========
// 1 전송 완료 전표 멱등 단락
//   설명: 아웃박스 최소 1회 전달이나 운영자 중복 재전송 요청이 들어와도 이미 SENT 상태인 전표는 외부 HTTP 호출 없이 기존 전표 번호를 즉시 반환한다.
//   관련: OutboxRelayWorker.java, M3EndToEndPipelineIntegrationTest.java
//   개념: 소비자 멱등성(Consumer Idempotency), 상태 전이 단락
// 2 트랜잭션 외부 회로 차단기 보호 호출
//   설명: 데이터베이스 트랜잭션을 종료한 뒤 Resilience4j CircuitBreaker 안에서 외부 회계 시스템에 POST 요청을 보내 커넥션 점유와 연쇄 장애를 차단한다.
//   관련: ErpClientConfig.java, docs/adr/0001-architecture-and-tech-stack.md, M3EndToEndPipelineIntegrationTest.java
//   개념: 회로 차단기(Circuit Breaker), 데이터베이스·네트워크 입출력 분리
// 3 최대 시도 초과 사서함 격리
//   설명: 시도 횟수가 maxVoucherAttempts에 도달하면 FAILED 대신 DEAD_LETTER 상태로 전환해 반복 실패 전표를 격리하고 운영자 수동 복구 대상으로 식별한다.
//   관련: ErpClientProperties.java, ReconciliationService.java
//   개념: 사서함 격리(Dead-Letter Quarantine), 장애 격리 임계치
