// ---
// title: settlebook-api/ingestion/application/DeliveryEventIngestionService
// description: '배달 웹훅을 파싱 게이트·완료/취소 전용 핸들러·행 수준 보안 트랜잭션으로 조율하는 얇은 수집 오케스트레이터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 중복·지연 배달 웹훅이 유입되어도 원장 이중 기장과 회계 전표 누락 없이 고객사 격리 상태로 원자 반영하고,
//   마감된 회계 기간의 과거 정산을 변조하지 않으면서 지연 취소를 개방 영업일로 안전하게 역분개해야 한다.
// [동작] WebhookIntakeGuard로 정규화 후 행 수준 보안 트랜잭션에서 멱등 원시 이벤트 기록, 회계기간 공유 락·매장 잠금 획득,
//   완료(CompletedOrderIngestionHandler) 또는 취소(CancelledOrderIngestionHandler) 위임 후 커밋 뒤 아웃박스 플러시를 트리거한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest,
//   M3PubSubEmulatorIntegrationTest, M4ReconciliationAndQueryOptimizationTest, AccountingPeriodAndExternalReconIntegrationTest,
//   SettlementIntegrityRegressionTest, ServerlessInlineOutboxListenerTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 원 주문 도착 전 취소 웹훅이 선행 도착하는 역순 이벤트 보류 큐는 없으며 예외로 거부한다.

package com.settlebook.api.ingestion.application;

import com.settlebook.api.ingestion.domain.DeliveryPlatformNormalizerRegistry;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.infra.DeliveryEventIngestionRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.settlement.application.TenantRuleSpecLoader;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Thin application orchestrator coordinating webhook intake, lock ordering, and completed/cancelled handlers.
 */
@Service
@RequiredArgsConstructor
public class DeliveryEventIngestionService {

	public static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	public static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final WebhookIntakeGuard webhookIntakeGuard;
	private final TenantRuleSpecLoader ruleSpecLoader;
	private final DeliveryEventIngestionRepository ingestionRepository;
	private final CompletedOrderIngestionHandler completedOrderHandler;
	private final CancelledOrderIngestionHandler cancelledOrderHandler;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final IngestionPostCommitNotifier postCommitNotifier;

	public static DeliveryEventIngestionService forPreTransactionGuardTest(
		DeliveryPlatformNormalizerRegistry normalizerRegistry,
		TenantTransactionExecutor tenantTransactionExecutor,
		ObjectMapper objectMapper,
		Clock clock
	) {
		return new DeliveryEventIngestionService(
			new WebhookIntakeGuard(normalizerRegistry, null, objectMapper),
			null,
			null,
			null,
			null,
			tenantTransactionExecutor,
			new IngestionPostCommitNotifier(clock, event -> {}, null)
		);
	}

	public IngestionOutcome ingest(
		@NonNull UUID tenantId,
		@NonNull String platformCode,
		@Nullable String signatureHeader,
		@NonNull String rawPayloadJson
	) {
		NormalizedDeliveryCommand deliveryCommand = webhookIntakeGuard.parseAndNormalize(platformCode, rawPayloadJson);
		OffsetDateTime now = postCommitNotifier.nowUtc();

		IngestionOutcome outcome = tenantTransactionExecutor.executeAsTenant(
			tenantId,
			() -> executeWithinTenantTransaction(tenantId, deliveryCommand, signatureHeader, rawPayloadJson, now)
		);
		postCommitNotifier.notifyAfterCommit(tenantId, outcome);
		return outcome;
	}

	private IngestionOutcome executeWithinTenantTransaction(
		UUID tenantId,
		NormalizedDeliveryCommand deliveryCommand,
		@Nullable String signatureHeader,
		String rawPayloadJson,
		OffsetDateTime now
	) {
		UUID storeId = ingestionRepository.findStoreId(deliveryCommand.storeCode())
			.orElseThrow(() -> new NoSuchElementException(
				"Store not found for code " + deliveryCommand.storeCode() + " under tenant " + tenantId
			));
		TenantRuleSpecLoader.ResolvedTenantRule resolvedRule =
			ruleSpecLoader.loadEffectiveRule(tenantId, deliveryCommand.orderedAt());
		LocalDate businessDate = ruleSpecLoader.resolveBusinessDate(
			deliveryCommand.orderedAt(), resolvedRule.spec().businessDayCutoffHour()
		);
		ContractGuards.requireBusinessDateWindow(businessDate, "businessDate");

		boolean isCancellation = deliveryCommand.eventType() == NormalizedDeliveryCommand.EventType.ORDER_CANCELLED;
		if (isCancellation) {
			// Acquire accounting-period shared lock + store lock BEFORE resolving rawEventDate so a concurrent
			// closePeriod cannot split raw_delivery_events and reversal ledger across different date partitions.
			acquireIngestionLocks(tenantId, storeId, businessDate, deliveryCommand, resolvedRule.spec());
		}

		LocalDate rawEventDate = resolveRawEventBusinessDate(tenantId, deliveryCommand, businessDate);
		UUID rawEventId = UUID.randomUUID();
		boolean inserted = ingestionRepository.insertRawEventIdempotently(
			rawEventId, tenantId, rawEventDate, deliveryCommand, signatureHeader, rawPayloadJson, now
		);
		if (!inserted) {
			webhookIntakeGuard.verifyDuplicateMatchesStoredEvent(deliveryCommand, rawEventDate);
			return IngestionOutcome.duplicateIgnored(tenantId, deliveryCommand, rawEventDate);
		}

		if (!isCancellation) {
			acquireIngestionLocks(tenantId, storeId, businessDate, deliveryCommand, resolvedRule.spec());
		}
		return dispatchOrderEvent(tenantId, storeId, rawEventId, businessDate, deliveryCommand, resolvedRule, now);
	}

	private LocalDate resolveRawEventBusinessDate(
		UUID tenantId,
		NormalizedDeliveryCommand deliveryCommand,
		LocalDate businessDate
	) {
		if (deliveryCommand.eventType() == NormalizedDeliveryCommand.EventType.ORDER_CANCELLED) {
			return cancelledOrderHandler.resolveRawEventBusinessDate(tenantId, businessDate);
		}
		return businessDate;
	}

	private void acquireIngestionLocks(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		NormalizedDeliveryCommand deliveryCommand,
		SettlementRuleSpec ruleSpec
	) {
		tenantTransactionExecutor.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
		boolean needsStoreLock = deliveryCommand.eventType() == NormalizedDeliveryCommand.EventType.ORDER_CANCELLED
			|| ruleSpec.royaltyPolicy().type() == SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE
			|| ingestionRepository.hasTieredProgressiveRuleEffectiveInMonth(tenantId, businessDate);
		if (needsStoreLock) {
			ingestionRepository.lockStoreForNoKeyUpdate(storeId);
		}
	}

	private IngestionOutcome dispatchOrderEvent(
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		NormalizedDeliveryCommand deliveryCommand,
		TenantRuleSpecLoader.ResolvedTenantRule resolvedRule,
		OffsetDateTime now
	) {
		if (deliveryCommand.eventType() == NormalizedDeliveryCommand.EventType.ORDER_COMPLETED) {
			return completedOrderHandler.handle(new CompletedOrderIngestionHandler.CompletedOrderContext(
				tenantId, storeId, rawEventId, businessDate, deliveryCommand, resolvedRule.version(), resolvedRule.spec(), now
			));
		}
		return cancelledOrderHandler.handle(new CancelledOrderIngestionHandler.CancelledOrderContext(
			tenantId, storeId, businessDate, deliveryCommand, now
		));
	}

	public record IngestionOutcome(
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"PROCESSED", "REVERSED", "DUPLICATE_IGNORED", "BATCH_DEFERRED"}
		) String status,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String externalEventId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID ledgerEntryId,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID voucherId
	) {
		private static final Set<String> ALLOWED_STATUSES =
			Set.of("PROCESSED", "REVERSED", "DUPLICATE_IGNORED", "BATCH_DEFERRED");

		public IngestionOutcome {
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
			ContractGuards.requireNonBlank(platformCode, "platformCode");
			ContractGuards.requireNonBlank(externalEventId, "externalEventId");
			validateReferencePresence(status, ledgerEntryId, voucherId);
		}

		private static void validateReferencePresence(
			String status,
			@Nullable UUID ledgerEntryId,
			@Nullable UUID voucherId
		) {
			boolean requiresLedger = !"DUPLICATE_IGNORED".equals(status);
			boolean requiresVoucher = "PROCESSED".equals(status) || "REVERSED".equals(status);
			if ((ledgerEntryId != null) != requiresLedger || (voucherId != null) != requiresVoucher) {
				throw new IllegalArgumentException(
					"Invalid ledgerEntryId/voucherId combination for IngestionOutcome status " + status
				);
			}
		}

		static IngestionOutcome duplicateIgnored(UUID tenantId, NormalizedDeliveryCommand deliveryCommand, LocalDate businessDate) {
			return new IngestionOutcome(
				"DUPLICATE_IGNORED", tenantId, deliveryCommand.platformCode(),
				deliveryCommand.externalEventId(), businessDate, null, null
			);
		}

		static IngestionOutcome processed(
			UUID tenantId, NormalizedDeliveryCommand deliveryCommand, LocalDate businessDate, UUID ledgerEntryId, UUID voucherId
		) {
			return new IngestionOutcome(
				"PROCESSED", tenantId, deliveryCommand.platformCode(),
				deliveryCommand.externalEventId(), businessDate, ledgerEntryId, voucherId
			);
		}

		static IngestionOutcome batchDeferred(
			UUID tenantId, NormalizedDeliveryCommand deliveryCommand, LocalDate businessDate, UUID ledgerEntryId
		) {
			return new IngestionOutcome(
				"BATCH_DEFERRED", tenantId, deliveryCommand.platformCode(),
				deliveryCommand.externalEventId(), businessDate, ledgerEntryId, null
			);
		}

		static IngestionOutcome reversed(
			UUID tenantId, NormalizedDeliveryCommand deliveryCommand, LocalDate businessDate, UUID ledgerEntryId, UUID voucherId
		) {
			return new IngestionOutcome(
				"REVERSED", tenantId, deliveryCommand.platformCode(),
				deliveryCommand.externalEventId(), businessDate, ledgerEntryId, voucherId
			);
		}
	}
}
