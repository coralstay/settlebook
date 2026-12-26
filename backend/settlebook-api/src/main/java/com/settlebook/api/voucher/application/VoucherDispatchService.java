// ---
// title: settlebook-api/voucher/application/VoucherDispatchService
// description: 'AccountingVoucher 도메인 집합 루트와 ErpVoucherGateway를 조율해 데이터베이스 트랜잭션 밖에서 회계 전표를 전송하는 응용 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 외부 회계 전사적 자원 관리 시스템의 지연·장애가 데이터베이스 커넥션 풀 고갈로 전파되지 않게 트랜잭션 경계를 격리하고,
//   상태 전이 규칙은 AccountingVoucher 도메인 객체에, 외부 ERP HTTP 호출은 ErpVoucherGateway에,
//   일별 합산 전표 생성은 DailyStoreBatchVoucherService에 위임해야 한다.
// [동작] 짧은 행 수준 보안 트랜잭션으로 전표를 조회한 뒤 트랜잭션 밖에서 ErpVoucherGateway로 전송하고,
//   3단계 저장 트랜잭션에서 FOR UPDATE 행 잠금으로 최신 전표에 상태 전이를 반영해 동시 갱신 손실과 사서함 역행을 방지한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ConcurrencyStressIntegrationTest, DailyBatchVoucherAndYogiyoIntegrationTest, VoucherDispatchSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 일괄 재전송 중복 차단은 단일 JVM 프로세스 내 테넌트 단위 상호 배제이며, 다중 파드 간 동시 일괄 재전송 직렬화는 외부 회계 시스템 멱등 키와 단건 FOR UPDATE 전이에 의존한다.

package com.settlebook.api.voucher.application;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.InFlightReadCoalescer;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import com.settlebook.api.voucher.infra.ErpVoucherGateway;
import com.settlebook.api.voucher.infra.VoucherCommandRepository;
import com.settlebook.api.voucher.infra.VoucherQueryRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lombok.Builder;
import lombok.NonNull;
import lombok.With;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Application service orchestrating AccountingVoucher state transitions, single-flight coalescing,
 * out-of-transaction ERP dispatch via ErpVoucherGateway, and daily batch consolidation delegation.
 */
@Slf4j
@Service
public class VoucherDispatchService {

	static final int MAX_REPLAY_BATCH = 50;
	static final long STALE_PENDING_REPLAY_MINUTES = 5L;

	private final VoucherCommandRepository voucherCommandRepository;
	private final VoucherQueryRepository voucherQueryRepository;
	private final DailyStoreBatchVoucherService dailyStoreBatchVoucherService;
	private final ErpVoucherGateway erpVoucherGateway;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final Clock clock;
	private final @Nullable MeterRegistry meterRegistry;
	private final InFlightReadCoalescer openReadCoalescer;

	private final Set<UUID> activeBatchReplays = ConcurrentHashMap.newKeySet();
	private final ConcurrentHashMap<DispatchKey, CompletableFuture<DispatchOutcome>> inFlightDispatches = new ConcurrentHashMap<>();

	@Autowired
	public VoucherDispatchService(
		VoucherCommandRepository voucherCommandRepository,
		VoucherQueryRepository voucherQueryRepository,
		DailyStoreBatchVoucherService dailyStoreBatchVoucherService,
		ErpVoucherGateway erpVoucherGateway,
		TenantTransactionExecutor tenantTransactionExecutor,
		Clock clock,
		@Nullable MeterRegistry meterRegistry,
		InFlightReadCoalescer openReadCoalescer
	) {
		this.voucherCommandRepository = voucherCommandRepository;
		this.voucherQueryRepository = voucherQueryRepository;
		this.dailyStoreBatchVoucherService = dailyStoreBatchVoucherService;
		this.erpVoucherGateway = erpVoucherGateway;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.clock = clock;
		this.meterRegistry = meterRegistry;
		this.openReadCoalescer = openReadCoalescer;
	}

	public DispatchOutcome dispatch(@NonNull UUID tenantId, @NonNull UUID voucherId) {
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

	public List<ExternalErpVoucherSnapshot> fetchExternalErpVouchers(
		@NonNull UUID tenantId,
		@NonNull LocalDate businessDate
	) {
		return erpVoucherGateway.fetchExternalErpVouchers(tenantId, businessDate);
	}

	public List<DispatchOutcome> replayFailedAndDeadLetter(@NonNull UUID tenantId) {
		return executeGuardedReplay(tenantId, true, true);
	}

	public List<DispatchOutcome> replayDeferredVouchers(@NonNull UUID tenantId) {
		LocalDate probeDate = LocalDate.now(clock.withZone(ZoneOffset.UTC));
		if (!erpVoucherGateway.ensureCircuitHealthyForBackgroundReplay(tenantId, probeDate)) {
			return List.of();
		}
		return executeGuardedReplay(tenantId, false, false);
	}

	public static boolean isTransientBackpressureDeferral(@Nullable DispatchOutcome outcome) {
		if (outcome == null || !VoucherStatus.FAILED.name().equals(outcome.status()) || outcome.error() == null) {
			return false;
		}
		String errorMessage = outcome.error();
		return errorMessage.startsWith("CIRCUIT_BREAKER_OPEN:")
			|| errorMessage.startsWith("ERP_BULKHEAD_SATURATED:")
			|| "DISPATCH_INTERRUPTED".equals(errorMessage);
	}

	public boolean isCircuitOpen() {
		return erpVoucherGateway.isCircuitOpen();
	}

	public DailyBatchGenerationResult generateDailyStoreBatchVouchers(
		@NonNull UUID tenantId,
		@NonNull LocalDate businessDate
	) {
		return dailyStoreBatchVoucherService.generateDailyStoreBatchVouchers(tenantId, businessDate);
	}

	public List<VoucherView> listVouchers(
		@NonNull UUID tenantId, @Nullable String status, @Nullable LocalDate businessDate
	) {
		VoucherStatus statusFilter = (status != null && !status.isBlank()) ? VoucherStatus.fromCode(status) : null;
		String queryKey = "vouchers:" + (statusFilter == null ? "<ALL>" : statusFilter.name()) + ":" + businessDate;
		return openReadCoalescer.executeCoalesced(
			tenantId, queryKey,
			() -> tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId, () -> voucherQueryRepository.listViews(statusFilter, businessDate)
			)
		);
	}

	public CircuitBreakerStatus circuitBreakerStatus() {
		return erpVoucherGateway.circuitBreakerStatus();
	}

	private List<DispatchOutcome> executeGuardedReplay(
		UUID tenantId, boolean includeDeadLetter, boolean throwIfAlreadyRunning
	) {
		if (erpVoucherGateway.isCircuitOpen()) {
			log.warn("Skipping voucher replay batch for tenantId={} because ERP circuit breaker is OPEN", tenantId);
			return List.of();
		}
		if (!activeBatchReplays.add(tenantId)) {
			if (throwIfAlreadyRunning) {
				throw new IllegalStateException("Batch voucher replay is already in progress for this tenant");
			}
			return List.of();
		}
		try {
			return executeReplayBatch(tenantId, includeDeadLetter);
		} finally {
			activeBatchReplays.remove(tenantId);
		}
	}

	private List<DispatchOutcome> executeReplayBatch(UUID tenantId, boolean includeDeadLetter) {
		OffsetDateTime stalePendingCutoff = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
			.minusMinutes(STALE_PENDING_REPLAY_MINUTES);
		List<UUID> voucherIds = tenantTransactionExecutor.executeAsTenant(
			tenantId, () -> includeDeadLetter
				? voucherQueryRepository.findReplayableVoucherIds(MAX_REPLAY_BATCH, stalePendingCutoff)
				: voucherQueryRepository.findAutoRecoverableVoucherIds(MAX_REPLAY_BATCH, stalePendingCutoff)
		);
		List<DispatchOutcome> outcomes = new ArrayList<>();
		for (UUID voucherId : voucherIds) {
			outcomes.add(dispatch(tenantId, voucherId));
			if (erpVoucherGateway.isCircuitOpen()) {
				log.warn("Stopping voucher replay batch early because circuit breaker opened after {} items", outcomes.size());
				break;
			}
		}
		return outcomes;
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
		VoucherCommandRepository.VoucherDispatchBundle dispatchBundle = tenantTransactionExecutor.executeAsTenant(
			tenantId,
			() -> voucherCommandRepository.findForDispatch(tenantId, voucherId)
		).orElseThrow(() -> new NoSuchElementException("Accounting voucher not found: " + voucherId));
		AccountingVoucher voucher = dispatchBundle.voucher();
		if (voucher.isAlreadySent()) { // ---- 1
			return DispatchOutcome.from(voucher);
		}

		// Step 2: Invoke external Accounting ERP OUTSIDE database transaction via bulkhead + CircuitBreaker
		ErpVoucherGateway.ErpDispatchAttemptResult attemptResult =
			erpVoucherGateway.dispatchUnderBulkhead(tenantId, dispatchBundle); // ---- 2

		// Step 3: Persist resulting state under FOR UPDATE outside the ERP bulkhead
		return persistDispatchOutcome(tenantId, voucherId, voucher, attemptResult);
	}

	private DispatchOutcome persistDispatchOutcome(
		UUID tenantId,
		UUID voucherId,
		AccountingVoucher voucher,
		ErpVoucherGateway.ErpDispatchAttemptResult attemptResult
	) {
		OffsetDateTime currentUtcTime = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		return switch (attemptResult) {
			case ErpVoucherGateway.ErpRecovered recovered -> handleRecoveredVoucher(tenantId, voucherId, recovered, currentUtcTime);
			case ErpVoucherGateway.ErpPosted posted -> handlePostedVoucher(tenantId, voucherId, posted, currentUtcTime);
			case ErpVoucherGateway.ErpDeferred deferred -> handleDeferredVoucher(tenantId, voucherId, deferred, currentUtcTime);
			case ErpVoucherGateway.ErpFailed failed -> handleFailedVoucher(tenantId, voucherId, voucher, failed, currentUtcTime);
		};
	}

	private DispatchOutcome handleRecoveredVoucher(
		UUID tenantId, UUID voucherId, ErpVoucherGateway.ErpRecovered recovered, OffsetDateTime currentUtcTime
	) {
		log.info("Read-before-retry recovered already-posted ERP voucherId={} externalVoucherNo={}",
			voucherId, recovered.externalVoucherNo());
		recordDispatchMetric("RECOVERED_SENT");
		return applyLockedTransition(tenantId, voucherId,
			freshVoucher -> freshVoucher.markSent(recovered.externalVoucherNo(), currentUtcTime));
	}

	private DispatchOutcome handlePostedVoucher(
		UUID tenantId, UUID voucherId, ErpVoucherGateway.ErpPosted posted, OffsetDateTime currentUtcTime
	) {
		recordDispatchMetric("SENT");
		return applyLockedTransition(tenantId, voucherId,
			freshVoucher -> freshVoucher.markSent(posted.externalVoucherNo(), currentUtcTime));
	}

	private DispatchOutcome handleDeferredVoucher(
		UUID tenantId, UUID voucherId, ErpVoucherGateway.ErpDeferred deferred, OffsetDateTime currentUtcTime
	) {
		if (deferred.warningMessage() != null) {
			log.warn("{}", deferred.warningMessage());
		}
		if (deferred.metricOutcome() != null) {
			recordDispatchMetric(deferred.metricOutcome());
		}
		return applyLockedTransition(tenantId, voucherId,
			freshVoucher -> freshVoucher.recordTransientDeferral(deferred.deferralReason(), currentUtcTime));
	}

	private DispatchOutcome handleFailedVoucher(
		UUID tenantId,
		UUID voucherId,
		AccountingVoucher voucher,
		ErpVoucherGateway.ErpFailed failed,
		OffsetDateTime currentUtcTime
	) {
		DispatchOutcome failedOutcome = applyLockedTransition(
			tenantId,
			voucherId,
			freshVoucher -> freshVoucher.recordDispatchFailure(
				failed.errorReason(), erpVoucherGateway.maxVoucherAttempts(), currentUtcTime // ---- 3
			)
		);
		recordDispatchMetric(failedOutcome.status());
		log.warn(
			"ERP voucher dispatch failed voucherId={} status={} cbState={} reason={}",
			voucher.id(),
			failedOutcome.status(),
			erpVoucherGateway.circuitBreakerState(),
			failedOutcome.error()
		);
		return failedOutcome;
	}

	private DispatchOutcome applyLockedTransition(UUID tenantId, UUID voucherId, Consumer<AccountingVoucher> mutator) {
		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			AccountingVoucher fresh = voucherCommandRepository.findByIdForUpdate(voucherId)
				.orElseThrow(() -> new NoSuchElementException("Accounting voucher not found: " + voucherId));
			if (fresh.isAlreadySent()) {
				return DispatchOutcome.from(fresh);
			}
			mutator.accept(fresh);
			voucherCommandRepository.saveState(fresh);
			return DispatchOutcome.from(fresh);
		});
	}

	private void recordDispatchMetric(String outcome) {
		if (meterRegistry != null) {
			meterRegistry.counter("settlebook.voucher.dispatch.total", "outcome", outcome).increment();
		}
	}

	private record DispatchKey(UUID tenantId, UUID voucherId) {
	}

	public record ExternalErpVoucherSnapshot(
		@NonNull String externalVoucherNo,
		@NonNull String idempotencyKey,
		@NonNull LocalDate businessDate,
		@NonNull String entryType,
		long totalAmountKrw
	) {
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
//   설명: 데이터베이스 트랜잭션을 종료한 뒤 ErpVoucherGateway의 Resilience4j CircuitBreaker 안에서 외부 회계 시스템에 POST 요청을 보내 커넥션 점유와 연쇄 장애를 차단한다.
//   관련: ErpVoucherGateway.java, ErpClientConfig.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 회로 차단기(Circuit Breaker), 데이터베이스·네트워크 입출력 분리
// 3 도메인 객체 내부 사서함 격리 전이
//   설명: 시도 횟수 증가와 최대 시도 초과 시 DEAD_LETTER 전환 규칙을 서비스 SQL이 아닌 AccountingVoucher.recordDispatchFailure() 내부에 캡슐화한다.
//   관련: AccountingVoucher.java, ErpClientProperties.java, ReconciliationService.java
//   개념: 풍부한 도메인 모델(Rich Domain Model), 사서함 격리(Dead-Letter Quarantine)
