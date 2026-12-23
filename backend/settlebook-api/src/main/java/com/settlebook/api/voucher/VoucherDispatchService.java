// ---
// title: settlebook-api/voucher/VoucherDispatchService
// description: 'AccountingVoucher 도메인 집합 루트와 회로 차단기를 조율해 데이터베이스 트랜잭션 밖에서 회계 전표를 전송하는 응용 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-23'
// ---
// [왜] 외부 회계 전사적 자원 관리 시스템의 지연·장애가 데이터베이스 커넥션 풀 고갈로 전파되지 않게 트랜잭션 경계를 격리하고,
//   상태 전이 규칙은 AccountingVoucher 도메인 객체에 위임하며, DAILY_STORE_BATCH 정책에서는 영업일·매장별 합산 전표를 원자 생성해야 한다.
// [동작] 짧은 행 수준 보안 트랜잭션으로 전표를 조회한 뒤 트랜잭션 밖에서 회로 차단기로 전송하고,
//   3단계 저장 트랜잭션에서 FOR UPDATE 행 잠금으로 최신 전표에 상태 전이를 반영해 동시 갱신 손실과 사서함 역행을 방지한다.
//   일별 합산 전표 생성(generateDailyStoreBatchVouchers)은 (tenantId, businessDate) 자문 잠금 아래 미전표 ORIGINAL 분개를
//   매장별로 묶어 계정·차대변 기준 합산한 단일 전표와 voucher_ledger_links 연결을 원자 저장하고 커밋 직후 아웃박스 플러시를 요청한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ConcurrencyStressIntegrationTest, DailyBatchVoucherAndYogiyoIntegrationTest, VoucherDispatchSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 일괄 재전송 중복 차단은 단일 JVM 프로세스 내 테넌트 단위 상호 배제이며, 다중 파드 간 동시 일괄 재전송 직렬화는 외부 회계 시스템 멱등 키와 단건 FOR UPDATE 전이에 의존한다.

package com.settlebook.api.voucher;

import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.OutboxFlushRequestedEvent;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import lombok.Builder;
import lombok.NonNull;
import lombok.With;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Application service orchestrating AccountingVoucher domain state transitions, VoucherRepository persistence,
 * and out-of-transaction AccountingErpClient HTTP calls protected by Resilience4j CircuitBreaker.
 */
@Slf4j
@Service
public class VoucherDispatchService {

	static final int MAX_REPLAY_BATCH = 50;
	static final int MAX_EXTERNAL_VOUCHER_NO_LENGTH = 128;
	static final long STALE_PENDING_REPLAY_MINUTES = 5L;

	private final VoucherRepository voucherRepository;
	private final TenantTransactionExecutor tenantTx;
	private final AccountingErpClient erpClient;
	private final CircuitBreaker erpCircuitBreaker;
	private final Semaphore erpBulkhead;
	private final ErpClientProperties properties;
	private final Clock clock;
	private final @Nullable ApplicationEventPublisher eventPublisher;
	private final @Nullable MeterRegistry meterRegistry;
	private final @Nullable AccountingPeriodJpaRepository accountingPeriodRepository;
	private record DispatchKey(UUID tenantId, UUID voucherId) {
	}

	private record AccountSideKey(String entrySide, String accountCode) {
	}

	private record ConsolidatedStoreBatch(
		List<UUID> entryIds,
		long totalDebitKrw,
		List<AccountingErpClient.ErpVoucherLine> aggregatedLines
	) {
	}

	private sealed interface ErpDispatchAttemptResult
		permits ErpPosted, ErpRecovered, ErpDeferred, ErpFailed {
	}

	private record ErpPosted(String externalVoucherNo) implements ErpDispatchAttemptResult {
	}

	private record ErpRecovered(String externalVoucherNo) implements ErpDispatchAttemptResult {
	}

	private record ErpDeferred(
		@Nullable String metricOutcome,
		String deferralReason,
		@Nullable String warningMessage
	) implements ErpDispatchAttemptResult {
	}

	private record ErpFailed(String errorReason) implements ErpDispatchAttemptResult {
	}

	private final Set<UUID> activeBatchReplays = ConcurrentHashMap.newKeySet();
	private final ConcurrentHashMap<DispatchKey, CompletableFuture<DispatchOutcome>> inFlightDispatches = new ConcurrentHashMap<>();

	public VoucherDispatchService(
		VoucherRepository voucherRepository,
		TenantTransactionExecutor tenantTx,
		AccountingErpClient erpClient,
		CircuitBreaker accountingErpCircuitBreaker,
		Semaphore accountingErpBulkhead,
		ErpClientProperties properties,
		Clock clock
	) {
		this(
			voucherRepository,
			tenantTx,
			erpClient,
			accountingErpCircuitBreaker,
			accountingErpBulkhead,
			properties,
			clock,
			null,
			null
		);
	}

	public VoucherDispatchService(
		VoucherRepository voucherRepository,
		TenantTransactionExecutor tenantTx,
		AccountingErpClient erpClient,
		CircuitBreaker accountingErpCircuitBreaker,
		Semaphore accountingErpBulkhead,
		ErpClientProperties properties,
		Clock clock,
		@Nullable ApplicationEventPublisher eventPublisher
	) {
		this(
			voucherRepository,
			tenantTx,
			erpClient,
			accountingErpCircuitBreaker,
			accountingErpBulkhead,
			properties,
			clock,
			eventPublisher,
			null
		);
	}

	public VoucherDispatchService(
		VoucherRepository voucherRepository,
		TenantTransactionExecutor tenantTx,
		AccountingErpClient erpClient,
		CircuitBreaker accountingErpCircuitBreaker,
		Semaphore accountingErpBulkhead,
		ErpClientProperties properties,
		Clock clock,
		@Nullable ApplicationEventPublisher eventPublisher,
		@Nullable MeterRegistry meterRegistry
	) {
		this(
			voucherRepository,
			tenantTx,
			erpClient,
			accountingErpCircuitBreaker,
			accountingErpBulkhead,
			properties,
			clock,
			eventPublisher,
			meterRegistry,
			null
		);
	}

	@Autowired
	public VoucherDispatchService(
		VoucherRepository voucherRepository,
		TenantTransactionExecutor tenantTx,
		AccountingErpClient erpClient,
		CircuitBreaker accountingErpCircuitBreaker,
		Semaphore accountingErpBulkhead,
		ErpClientProperties properties,
		Clock clock,
		@Nullable ApplicationEventPublisher eventPublisher,
		@Nullable MeterRegistry meterRegistry,
		@Nullable AccountingPeriodJpaRepository accountingPeriodRepository
	) {
		this.voucherRepository = voucherRepository;
		this.tenantTx = tenantTx;
		this.erpClient = erpClient;
		this.erpCircuitBreaker = accountingErpCircuitBreaker;
		this.erpBulkhead = accountingErpBulkhead;
		this.properties = properties;
		this.clock = clock;
		this.eventPublisher = eventPublisher;
		this.meterRegistry = meterRegistry;
		this.accountingPeriodRepository = accountingPeriodRepository;
	}

	public DispatchOutcome dispatch(@NonNull UUID tenantId, @NonNull UUID voucherId) {
		// Single-flight coalescing scoped by (tenantId, voucherId) so a cross-tenant caller can never
		// attach to or poison another tenant's in-flight RLS dispatch.
		DispatchKey key = new DispatchKey(tenantId, voucherId);
		CompletableFuture<DispatchOutcome> created = new CompletableFuture<>();
		CompletableFuture<DispatchOutcome> existing = inFlightDispatches.putIfAbsent(key, created);
		if (existing != null) {
			return awaitCoalescedDispatch(existing);
		}
		try {
			DispatchOutcome outcome = executeDispatch(tenantId, voucherId);
			created.complete(outcome);
			return outcome;
		} catch (Throwable dispatchThrowable) {
			created.completeExceptionally(dispatchThrowable);
			throw dispatchThrowable;
		} finally {
			inFlightDispatches.remove(key, created);
		}
	}

	private DispatchOutcome awaitCoalescedDispatch(CompletableFuture<DispatchOutcome> inFlight) {
		try {
			return inFlight.join();
		} catch (CompletionException completionException) {
			if (completionException.getCause() instanceof RuntimeException runtimeException) {
				throw runtimeException;
			}
			throw new IllegalStateException("Coalesced voucher dispatch failed", completionException.getCause());
		}
	}

	private DispatchOutcome executeDispatch(UUID tenantId, UUID voucherId) {
		// Step 1: Reconstitute rich AccountingVoucher + balanced ERP payload inside a short RLS transaction
		VoucherRepository.VoucherDispatchBundle dispatchBundle = tenantTx.executeAsTenant(
			tenantId,
			() -> voucherRepository.findForDispatch(tenantId, voucherId)
		).orElseThrow(() -> new NoSuchElementException("Accounting voucher not found: " + voucherId));
		AccountingVoucher voucher = dispatchBundle.voucher();
		if (voucher.isAlreadySent()) { // ---- 1
			return DispatchOutcome.from(voucher);
		}

		// Step 2: Invoke external Accounting ERP OUTSIDE database transaction via bulkhead + Resilience4j CircuitBreaker
		ErpDispatchAttemptResult attemptResult = invokeExternalErpUnderBulkhead(tenantId, dispatchBundle);

		// Step 3: Persist resulting state under FOR UPDATE outside the ERP bulkhead so concurrent workers
		// never hold ERP permits during DB commit, lose attemptCount increments, or regress DEAD_LETTER/SENT rows.
		return persistDispatchOutcome(tenantId, voucherId, voucher, attemptResult);
	}

	private ErpDispatchAttemptResult invokeExternalErpUnderBulkhead(
		UUID tenantId,
		VoucherRepository.VoucherDispatchBundle dispatchBundle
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
			Optional<String> recoveredExternalVoucherNo = tryRecoverAlreadyPostedVoucher(tenantId, voucher);
			if (recoveredExternalVoucherNo.isPresent()) {
				return new ErpRecovered(recoveredExternalVoucherNo.get());
			}
			AccountingErpClient.ErpVoucherResponse erpResponse = postVoucherThroughCircuitBreaker(dispatchBundle.erpRequest());
			return new ErpPosted(erpResponse.externalVoucherNo());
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

	private Optional<String> tryRecoverAlreadyPostedVoucher(UUID tenantId, AccountingVoucher voucher) {
		// Guarded by the ERP bulkhead and skipped while CircuitBreaker is OPEN/FORCED_OPEN
		// so a degraded ERP is never hammered by unthrottled GET probes.
		CircuitBreaker.State circuitBreakerState = erpCircuitBreaker.getState();
		boolean isRetryAttempt = voucher.attemptCount() > 0 || voucher.status() != VoucherStatus.PENDING;
		boolean isCircuitOpen = circuitBreakerState == CircuitBreaker.State.OPEN
			|| circuitBreakerState == CircuitBreaker.State.FORCED_OPEN;
		if (!isRetryAttempt || isCircuitOpen) {
			return Optional.empty();
		}
		return probeExistingVoucherOnErp(tenantId, voucher);
	}

	private AccountingErpClient.ErpVoucherResponse postVoucherThroughCircuitBreaker(
		AccountingErpClient.ErpVoucherRequest erpRequest
	) {
		return erpCircuitBreaker.executeSupplier(() -> { // ---- 2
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

	private DispatchOutcome persistDispatchOutcome(
		UUID tenantId,
		UUID voucherId,
		AccountingVoucher voucher,
		ErpDispatchAttemptResult attemptResult
	) {
		OffsetDateTime currentUtcTime = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		return switch (attemptResult) {
			case ErpRecovered recovered -> {
				log.info(
					"Read-before-retry recovered already-posted ERP voucherId={} externalVoucherNo={}",
					voucher.id(),
					recovered.externalVoucherNo()
				);
				recordDispatchMetric("RECOVERED_SENT");
				yield applyLockedTransition(
					tenantId,
					voucherId,
					freshVoucher -> freshVoucher.markSent(recovered.externalVoucherNo(), currentUtcTime)
				);
			}
			case ErpPosted posted -> {
				recordDispatchMetric("SENT");
				yield applyLockedTransition(
					tenantId,
					voucherId,
					freshVoucher -> freshVoucher.markSent(posted.externalVoucherNo(), currentUtcTime)
				);
			}
			case ErpDeferred deferred -> {
				if (deferred.warningMessage() != null) {
					log.warn("{}", deferred.warningMessage());
				}
				if (deferred.metricOutcome() != null) {
					recordDispatchMetric(deferred.metricOutcome());
				}
				yield applyLockedTransition(
					tenantId,
					voucherId,
					freshVoucher -> freshVoucher.recordTransientDeferral(deferred.deferralReason(), currentUtcTime)
				);
			}
			case ErpFailed failed -> {
				DispatchOutcome failedOutcome = applyLockedTransition(
					tenantId,
					voucherId,
					freshVoucher -> freshVoucher.recordDispatchFailure(failed.errorReason(), properties.maxVoucherAttempts(), currentUtcTime) // ---- 3
				);
				recordDispatchMetric(failedOutcome.status());
				log.warn(
					"ERP voucher dispatch failed voucherId={} status={} cbState={} reason={}",
					voucher.id(),
					failedOutcome.status(),
					erpCircuitBreaker.getState(),
					failedOutcome.error()
				);
				yield failedOutcome;
			}
		};
	}

	private void recordDispatchMetric(String outcome) {
		if (meterRegistry != null) {
			meterRegistry.counter("settlebook.voucher.dispatch.total", "outcome", outcome).increment();
		}
	}

	private Optional<String> probeExistingVoucherOnErp(UUID tenantId, AccountingVoucher voucher) {
		try {
			AccountingErpClient.ErpVoucherLookupResponse lookup = erpClient.listVouchers(
				tenantId,
				voucher.businessDate().toString(),
				voucher.idempotencyKey()
			);
			if (lookup == null || lookup.vouchers() == null) {
				return Optional.empty();
			}
			return lookup.vouchers().stream()
				.filter(storedVoucher -> voucher.idempotencyKey().equals(storedVoucher.idempotencyKey()))
				.map(AccountingErpClient.ErpStoredVoucher::externalVoucherNo)
				.filter(externalVoucherNumber -> externalVoucherNumber != null
					&& !externalVoucherNumber.isBlank()
					&& externalVoucherNumber.length() <= MAX_EXTERNAL_VOUCHER_NO_LENGTH)
				.findFirst();
		} catch (Exception probeException) {
			// Best-effort probe: if external ERP lacks GET lookup or is temporarily unreachable, fall through to guarded POST
			log.debug("Read-before-retry ERP lookup skipped for voucherId={}: {}", voucher.id(), probeException.getMessage());
			return Optional.empty();
		}
	}

	/**
	 * Queries external Accounting ERP posted vouchers for a tenant and businessDate behind the voucher module boundary
	 * so 2-tier external ground-truth reconciliation never touches AccountingErpClient directly.
	 */
	public List<ExternalErpVoucherSnapshot> fetchExternalErpVouchers(
		@NonNull UUID tenantId,
		@NonNull LocalDate businessDate
	) {
		AccountingErpClient.ErpVoucherLookupResponse lookup = erpClient.listVouchers(
			tenantId,
			businessDate.toString(),
			null
		);
		if (lookup == null || lookup.vouchers() == null) {
			return List.of();
		}
		return lookup.vouchers().stream()
			.filter(storedVoucher -> storedVoucher.idempotencyKey() != null && !storedVoucher.idempotencyKey().isBlank())
			.map(storedVoucher -> new ExternalErpVoucherSnapshot(
				storedVoucher.externalVoucherNo() != null ? storedVoucher.externalVoucherNo() : "",
				storedVoucher.idempotencyKey(),
				storedVoucher.businessDate() != null ? storedVoucher.businessDate() : businessDate,
				storedVoucher.entryType() != null ? storedVoucher.entryType() : "ORIGINAL",
				storedVoucher.totalAmountKrw()
			))
			.toList();
	}

	public record ExternalErpVoucherSnapshot(
		@NonNull String externalVoucherNo,
		@NonNull String idempotencyKey,
		@NonNull LocalDate businessDate,
		@NonNull String entryType,
		long totalAmountKrw
	) {
	}

	private DispatchOutcome applyLockedTransition(UUID tenantId, UUID voucherId, Consumer<AccountingVoucher> mutator) {
		return tenantTx.executeAsTenant(tenantId, () -> {
			AccountingVoucher fresh = voucherRepository.findByIdForUpdate(voucherId)
				.orElseThrow(() -> new NoSuchElementException("Accounting voucher not found: " + voucherId));
			if (fresh.isAlreadySent()) {
				return DispatchOutcome.from(fresh);
			}
			mutator.accept(fresh);
			voucherRepository.saveState(fresh);
			return DispatchOutcome.from(fresh);
		});
	}

	public List<DispatchOutcome> replayFailedAndDeadLetter(@NonNull UUID tenantId) {
		if (erpCircuitBreaker.getState() == CircuitBreaker.State.OPEN) {
			log.warn("Skipping voucher replay batch for tenantId={} because ERP circuit breaker is OPEN", tenantId);
			return List.of();
		}
		if (!activeBatchReplays.add(tenantId)) {
			throw new IllegalStateException("Batch voucher replay is already in progress for this tenant");
		}
		try {
			OffsetDateTime stalePendingCutoff = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
				.minusMinutes(STALE_PENDING_REPLAY_MINUTES);
			List<UUID> voucherIds = tenantTx.executeAsTenant(
				tenantId,
				() -> voucherRepository.findReplayableVoucherIds(MAX_REPLAY_BATCH, stalePendingCutoff)
			);
			List<DispatchOutcome> outcomes = new ArrayList<>();
			for (UUID voucherId : voucherIds) {
				DispatchOutcome outcome = dispatch(tenantId, voucherId);
				outcomes.add(outcome);
				if (erpCircuitBreaker.getState() == CircuitBreaker.State.OPEN) {
					log.warn("Stopping voucher replay batch early because circuit breaker opened after {} items", outcomes.size());
					break;
				}
			}
			return outcomes;
		} finally {
			activeBatchReplays.remove(tenantId);
		}
	}

	public DailyBatchGenerationResult generateDailyStoreBatchVouchers(
		@NonNull UUID tenantId,
		@NonNull LocalDate businessDate
	) {
		ContractGuards.requireBusinessDateWindow(businessDate, "businessDate");
		Instant now = clock.instant();
		DailyBatchGenerationResult result = tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
			tenantTx.acquireAdvisoryXactLock("daily-batch:" + tenantId + ":" + businessDate);
			if (accountingPeriodRepository != null) {
				LocalDate closedThrough = accountingPeriodRepository
					.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)
					.map(AccountingPeriodEntity::getClosedThroughDate)
					.orElse(null);
				if (closedThrough != null && !businessDate.isAfter(closedThrough)) {
					throw new IllegalStateException(
						"Cannot generate DAILY_STORE_BATCH vouchers into closed accounting period through " + closedThrough
					);
				}
			}
			List<VoucherRepository.UnvoucheredEntryRecord> unvouchered =
				voucherRepository.findUnvoucheredOriginalEntries(businessDate);
			if (unvouchered.isEmpty()) {
				return new DailyBatchGenerationResult(businessDate, 0, 0, List.of());
			}
			Map<UUID, List<VoucherRepository.UnvoucheredEntryRecord>> byStore = new LinkedHashMap<>();
			List<UUID> allEntryIds = new ArrayList<>(unvouchered.size());
			for (VoucherRepository.UnvoucheredEntryRecord entry : unvouchered) {
				byStore.computeIfAbsent(entry.storeId(), ignored -> new ArrayList<>()).add(entry);
				allEntryIds.add(entry.entryId());
			}
			Map<UUID, List<VoucherRepository.RawLedgerLineRecord>> linesByEntry = new LinkedHashMap<>();
			for (VoucherRepository.RawLedgerLineRecord line : voucherRepository.loadLinesForEntries(businessDate, allEntryIds)) {
				linesByEntry.computeIfAbsent(line.entryId(), ignored -> new ArrayList<>()).add(line);
			}
			List<UUID> createdIds = new ArrayList<>(byStore.size());
			for (Map.Entry<UUID, List<VoucherRepository.UnvoucheredEntryRecord>> storeGroup : byStore.entrySet()) {
				ConsolidatedStoreBatch batch = consolidateStoreEntries(storeGroup.getValue(), linesByEntry);
				UUID voucherId = voucherRepository.persistDailyStoreBatchVoucher(
					tenantId,
					storeGroup.getKey(),
					businessDate,
					batch.entryIds(),
					batch.totalDebitKrw(),
					batch.aggregatedLines(),
					now
				);
				createdIds.add(voucherId);
			}
			return new DailyBatchGenerationResult(businessDate, createdIds.size(), unvouchered.size(), createdIds);
		});
		if (!result.createdVoucherIds().isEmpty() && eventPublisher != null) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
		return result;
	}

	private ConsolidatedStoreBatch consolidateStoreEntries(
		List<VoucherRepository.UnvoucheredEntryRecord> entries,
		Map<UUID, List<VoucherRepository.RawLedgerLineRecord>> linesByEntry
	) {
		List<UUID> entryIds = new ArrayList<>(entries.size());
		long totalDebitKrw = 0L;
		Map<AccountSideKey, Long> summedAmounts = new LinkedHashMap<>();
		Map<AccountSideKey, String> accountNames = new LinkedHashMap<>();
		for (VoucherRepository.UnvoucheredEntryRecord entry : entries) {
			entryIds.add(entry.entryId());
			totalDebitKrw = Math.addExact(totalDebitKrw, entry.totalDebitKrw());
			for (VoucherRepository.RawLedgerLineRecord line : linesByEntry.getOrDefault(entry.entryId(), List.of())) {
				AccountSideKey key = new AccountSideKey(line.entrySide(), line.accountCode());
				summedAmounts.merge(key, line.amountKrw(), Math::addExact);
				accountNames.putIfAbsent(key, line.accountName());
			}
		}
		String memo = "DAILY_BATCH(" + entries.size() + "건)";
		List<AccountingErpClient.ErpVoucherLine> aggregatedLines = summedAmounts.entrySet().stream()
			.sorted((leftEntry, rightEntry) -> {
				int sideComparison = leftEntry.getKey().entrySide().compareTo(rightEntry.getKey().entrySide());
				return sideComparison != 0
					? sideComparison
					: leftEntry.getKey().accountCode().compareTo(rightEntry.getKey().accountCode());
			})
			.map(aggregatedEntry -> new AccountingErpClient.ErpVoucherLine(
				aggregatedEntry.getKey().entrySide(),
				aggregatedEntry.getKey().accountCode(),
				accountNames.get(aggregatedEntry.getKey()),
				aggregatedEntry.getValue(),
				memo
			))
			.toList();
		return new ConsolidatedStoreBatch(entryIds, totalDebitKrw, aggregatedLines);
	}

	public List<VoucherView> listVouchers(
		@NonNull UUID tenantId,
		@Nullable String status,
		@Nullable LocalDate businessDate
	) {
		VoucherStatus statusFilter = (status != null && !status.isBlank()) ? VoucherStatus.fromCode(status) : null;
		return tenantTx.executeAsTenantReadOnly(tenantId, () -> voucherRepository.listViews(statusFilter, businessDate));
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

	public record DispatchOutcome(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID voucherId,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"PENDING", "SENT", "FAILED", "DEAD_LETTER"}
		) String status,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String externalVoucherNo,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String error
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("PENDING", "SENT", "FAILED", "DEAD_LETTER");

		public DispatchOutcome {
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
		}

		static DispatchOutcome from(AccountingVoucher voucher) {
			return new DispatchOutcome(
				voucher.id(),
				voucher.status().name(),
				voucher.externalVoucherNo(),
				voucher.lastError()
			);
		}
	}

	@Builder(toBuilder = true)
	@With
	public record VoucherView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID ledgerEntryId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String idempotencyKey,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String erpProvider,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"PENDING", "SENT", "FAILED", "DEAD_LETTER"}
		) String status,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String externalVoucherNo,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int attemptCount,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String lastError,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) OffsetDateTime sentAt,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"ORIGINAL", "REVERSAL", "ADJUSTMENT"}
		) String entryType,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalAmountKrw
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("PENDING", "SENT", "FAILED", "DEAD_LETTER");
		private static final Set<String> ALLOWED_ENTRY_TYPES = Set.of("ORIGINAL", "REVERSAL", "ADJUSTMENT");

		public VoucherView {
			ContractGuards.requireNonBlank(idempotencyKey, "idempotencyKey");
			ContractGuards.requireNonBlank(erpProvider, "erpProvider");
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
			ContractGuards.requireNonNegative(attemptCount, "attemptCount");
			ContractGuards.requireAllowed(entryType, ALLOWED_ENTRY_TYPES, "entryType");
			ContractGuards.requireNonNegative(totalAmountKrw, "totalAmountKrw");
		}
	}

	public record DailyBatchGenerationResult(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int batchesCreated,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int entriesConsolidated,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UUID> createdVoucherIds
	) {
		public DailyBatchGenerationResult {
			ContractGuards.requireNonNegative(batchesCreated, "batchesCreated");
			ContractGuards.requireNonNegative(entriesConsolidated, "entriesConsolidated");
			createdVoucherIds = ContractGuards.immutableList(createdVoucherIds, "createdVoucherIds");
			if (batchesCreated != createdVoucherIds.size()) {
				throw new IllegalArgumentException("batchesCreated must equal createdVoucherIds.size()");
			}
			if (batchesCreated == 0 && entriesConsolidated != 0) {
				throw new IllegalArgumentException("entriesConsolidated must be 0 when batchesCreated is 0");
			}
			if (batchesCreated > 0 && entriesConsolidated < batchesCreated) {
				throw new IllegalArgumentException("entriesConsolidated must be >= batchesCreated");
			}
		}
	}

	public record CircuitBreakerStatus(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"CLOSED", "OPEN", "HALF_OPEN", "DISABLED", "FORCED_OPEN", "METRICS_ONLY"}
		) String state,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) float failureRate,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int failedCalls,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int successfulCalls,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long notPermittedCalls
	) {
		private static final Set<String> ALLOWED_STATES =
			Set.of("CLOSED", "OPEN", "HALF_OPEN", "DISABLED", "FORCED_OPEN", "METRICS_ONLY");

		public CircuitBreakerStatus {
			ContractGuards.requireNonBlank(name, "name");
			ContractGuards.requireAllowed(state, ALLOWED_STATES, "state");
			if (Float.isNaN(failureRate) || Float.isInfinite(failureRate)) {
				throw new IllegalArgumentException("failureRate must be finite: " + failureRate);
			}
			ContractGuards.requireNonNegative(failedCalls, "failedCalls");
			ContractGuards.requireNonNegative(successfulCalls, "successfulCalls");
			ContractGuards.requireNonNegative(notPermittedCalls, "notPermittedCalls");
		}
	}
}

// ======== 노트 ========
// 1 전송 완료 전표 멱등 단락
//   설명: 아웃박스 최소 1회 전달이나 운영자 중복 재전송 요청이 들어와도 AccountingVoucher.isAlreadySent()가 참이면 외부 HTTP 호출 없이 즉시 반환한다.
//   관련: AccountingVoucher.java, OutboxRelayWorker.java, M3EndToEndPipelineIntegrationTest.java
//   개념: 소비자 멱등성(Consumer Idempotency), 풍부한 도메인 상태 판별
// 2 트랜잭션 외부 회로 차단기 보호 호출
//   설명: 데이터베이스 트랜잭션을 종료한 뒤 Resilience4j CircuitBreaker 안에서 외부 회계 시스템에 POST 요청을 보내 커넥션 점유와 연쇄 장애를 차단한다.
//   관련: ErpClientConfig.java, docs/adr/0001-architecture-and-tech-stack.md, M3EndToEndPipelineIntegrationTest.java
//   개념: 회로 차단기(Circuit Breaker), 데이터베이스·네트워크 입출력 분리
// 3 도메인 객체 내부 사서함 격리 전이
//   설명: 시도 횟수 증가와 최대 시도 초과 시 DEAD_LETTER 전환 규칙을 서비스 SQL이 아닌 AccountingVoucher.recordDispatchFailure() 내부에 캡슐화한다.
//   관련: AccountingVoucher.java, ErpClientProperties.java, ReconciliationService.java
//   개념: 풍부한 도메인 모델(Rich Domain Model), 사서함 격리(Dead-Letter Quarantine)
