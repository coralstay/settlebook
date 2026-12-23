// ---
// title: settlebook-api/ingestion/DeliveryEventIngestionService
// description: '배달 웹훅을 풍부한 도메인 모델과 영속 어댑터로 조율해 멱등 정산·복식부기 기장·전표·아웃박스를 원자 처리하는 응용 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-23'
// ---
// [왜] 중복·지연 배달 웹훅이 유입되어도 원장 이중 기장과 회계 전표 누락 없이 고객사 격리 상태로 원자 반영하고,
//   마감된 회계 기간의 과거 정산을 변조하지 않으면서 지연 취소를 개방 영업일로 안전하게 역분개해야 한다.
// [동작] 플랫폼 전문 정규화 후 행 수준 보안 트랜잭션에서 마감 기준일(AccountingPeriodJpaRepository)을 조회해
//   마감 기간 내 완료 주문은 차단(409)하고 지연 취소는 마감 다음 개방일(closedThroughDate + 1일)로 역분개 기장하며,
//   신규 전표가 생성되면 커밋 직후 OutboxFlushRequestedEvent를 발행해 서버리스 인라인 아웃박스 중계를 트리거한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest,
//   M3PubSubEmulatorIntegrationTest, M4ReconciliationAndQueryOptimizationTest, AccountingPeriodAndExternalReconIntegrationTest,
//   ServerlessInlineOutboxListenerTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 원 주문 도착 전 취소 웹훅이 선행 도착하는 역순 이벤트 보류 큐는 없으며 예외로 거부한다.

package com.settlebook.api.ingestion;

import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.kernel.OutboxFlushRequestedEvent;
import com.settlebook.api.settlement.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.engine.SettlementOrderInput;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Application service orchestrating idempotent delivery webhook ingestion over rich domain models
 * and hexagonal persistence adapters under PostgreSQL Row-Level Security.
 */
@Slf4j
@Service
public class DeliveryEventIngestionService {

	public static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	public static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final DeliveryPlatformNormalizerRegistry normalizerRegistry;
	private final TenantSettlementRuleRepository ruleRepository;
	private final SettlementCalculationEngine calculationEngine;
	private final DeliveryEventIngestionRepository ingestionRepository;
	private final LedgerPostingRepository ledgerPostingRepository;
	private final AccountingPeriodJpaRepository accountingPeriodRepository;
	private final TenantTransactionExecutor tenantTx;
	private final ObjectMapper objectMapper;
	private final Clock clock;
	private final ApplicationEventPublisher eventPublisher;
	private final MeterRegistry meterRegistry;

	public DeliveryEventIngestionService(
		DeliveryPlatformNormalizerRegistry normalizerRegistry,
		TenantSettlementRuleRepository ruleRepository,
		SettlementCalculationEngine calculationEngine,
		DeliveryEventIngestionRepository ingestionRepository,
		LedgerPostingRepository ledgerPostingRepository,
		AccountingPeriodJpaRepository accountingPeriodRepository,
		TenantTransactionExecutor tenantTx,
		ObjectMapper objectMapper,
		Clock clock,
		ApplicationEventPublisher eventPublisher
	) {
		this(
			normalizerRegistry,
			ruleRepository,
			calculationEngine,
			ingestionRepository,
			ledgerPostingRepository,
			accountingPeriodRepository,
			tenantTx,
			objectMapper,
			clock,
			eventPublisher,
			new SimpleMeterRegistry()
		);
	}

	@Autowired
	public DeliveryEventIngestionService(
		DeliveryPlatformNormalizerRegistry normalizerRegistry,
		TenantSettlementRuleRepository ruleRepository,
		SettlementCalculationEngine calculationEngine,
		DeliveryEventIngestionRepository ingestionRepository,
		LedgerPostingRepository ledgerPostingRepository,
		AccountingPeriodJpaRepository accountingPeriodRepository,
		TenantTransactionExecutor tenantTx,
		ObjectMapper objectMapper,
		Clock clock,
		ApplicationEventPublisher eventPublisher,
		MeterRegistry meterRegistry
	) {
		this.normalizerRegistry = normalizerRegistry;
		this.ruleRepository = ruleRepository;
		this.calculationEngine = calculationEngine;
		this.ingestionRepository = ingestionRepository;
		this.ledgerPostingRepository = ledgerPostingRepository;
		this.accountingPeriodRepository = accountingPeriodRepository;
		this.tenantTx = tenantTx;
		this.objectMapper = objectMapper;
		this.clock = clock;
		this.eventPublisher = eventPublisher;
		this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
	}

	public IngestionOutcome ingest(
		@NonNull UUID tenantId,
		@NonNull String platformCode,
		@Nullable String signatureHeader,
		@NonNull String rawPayloadJson
	) {
		ContractGuards.requireNonBlank(platformCode, "platformCode");
		if (rawPayloadJson.isBlank()) {
			throw new IllegalArgumentException("Malformed JSON request payload");
		}
		JsonNode payloadNode;
		try {
			payloadNode = objectMapper.readTree(rawPayloadJson);
		} catch (JacksonException ex) {
			throw new IllegalArgumentException("Malformed JSON request payload");
		}
		if (payloadNode == null || !payloadNode.isObject()) {
			throw new IllegalArgumentException("Malformed JSON request payload: expected JSON object");
		}
		NormalizedDeliveryCommand cmd = normalizerRegistry.resolve(platformCode).normalize(payloadNode);
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		IngestionOutcome outcome = tenantTx.executeAsTenant(tenantId, () -> {
			UUID storeId = ingestionRepository.findStoreId(cmd.storeCode())
				.orElseThrow(() -> new NoSuchElementException(
					"Store not found for code " + cmd.storeCode() + " under tenant " + tenantId
				));
			TenantSettlementRuleEntity ruleEntity = ruleRepository.findEffectiveRule(tenantId, cmd.orderedAt())
				.orElseThrow(() -> new NoSuchElementException(
					"No active settlement rule effective at " + cmd.orderedAt()
				));
			SettlementRuleSpec ruleSpec = parseRuleSpec(tenantId, ruleEntity);
			LocalDate businessDate = calculationEngine.resolveBusinessDate(
				cmd.orderedAt(),
				ruleSpec.businessDayCutoffHour()
			);
			ContractGuards.requireBusinessDateWindow(businessDate, "businessDate");

			// For late cancellations targeting an already-closed accounting period, route raw_delivery_events into
			// the next open day's partition so closed partitions remain untouched.
			LocalDate rawEventBusinessDate = businessDate;
			if (cmd.eventType() == NormalizedDeliveryCommand.EventType.ORDER_CANCELLED) {
				LocalDate closedThroughForRaw = resolveClosedThroughDate(tenantId);
				if (closedThroughForRaw != null && !rawEventBusinessDate.isAfter(closedThroughForRaw)) {
					rawEventBusinessDate = closedThroughForRaw.plusDays(1);
				}
			}

			// Deduplicate raw event BEFORE acquiring store row lock so duplicate webhook storms never block healthy orders
			UUID rawEventId = UUID.randomUUID();
			boolean inserted = ingestionRepository.insertRawEventIdempotently(
				rawEventId, tenantId, rawEventBusinessDate, cmd, signatureHeader, rawPayloadJson, now
			);
			if (!inserted) {
				verifyDuplicateWebhookMatchesStoredEvent(cmd, rawEventBusinessDate);
				return IngestionOutcome.duplicateIgnored(tenantId, cmd, rawEventBusinessDate);
			}

			// Serialize against concurrent accounting period close/reopen without blocking parallel order ingestion
			tenantTx.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);

			if (cmd.eventType() == NormalizedDeliveryCommand.EventType.ORDER_CANCELLED
				|| ruleSpec.royaltyPolicy().type() == SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE
				|| ingestionRepository.hasAnyTieredProgressiveRule(tenantId)) {
				ingestionRepository.lockStoreForNoKeyUpdate(storeId);
			}

			if (cmd.eventType() == NormalizedDeliveryCommand.EventType.ORDER_COMPLETED) {
				return processCompletedOrder(tenantId, storeId, rawEventId, businessDate, cmd, ruleEntity.getVersion(), ruleSpec, now);
			}
			return processCancelledOrder(tenantId, storeId, businessDate, cmd, now);
		});

		meterRegistry.counter(
			"settlebook.ingestion.events.total",
			"platform", outcome.platformCode(),
			"status", outcome.status()
		).increment();

		if (outcome.voucherId() != null) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
		return outcome;
	}

	private IngestionOutcome processCompletedOrder(
		UUID tenantId,
		UUID storeId,
		UUID rawEventId,
		LocalDate businessDate,
		NormalizedDeliveryCommand cmd,
		int ruleVersion,
		SettlementRuleSpec ruleSpec,
		OffsetDateTime now
	) {
		LocalDate closedThroughDate = resolveClosedThroughDate(tenantId);
		if (closedThroughDate != null && !businessDate.isAfter(closedThroughDate)) {
			throw new IllegalStateException(
				"Accounting period is closed through " + closedThroughDate + "; completed order cannot post on " + businessDate
			);
		}
		long monthToDateSales = ruleSpec.royaltyPolicy().type() == SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE
			? Math.max(0L, ingestionRepository.findMonthToDateRoyaltySalesKrw(
				storeId, businessDate, ruleSpec.royaltyPolicy().excludeDeliveryFee()
			))
			: 0L;
		SettlementOrderInput input = new SettlementOrderInput(
			cmd.platformCode(),
			cmd.externalOrderId(),
			cmd.orderedAt(),
			cmd.grossAmountKrw(),
			cmd.deliveryFeeKrw(),
			cmd.platformCouponKrw(),
			cmd.hqCouponKrw(),
			cmd.storeCouponKrw(),
			cmd.sharedPromoCouponKrw(),
			cmd.vatExemptKrw(),
			monthToDateSales
		);
		SettlementCalculationResult calc = calculationEngine.calculate(input, ruleSpec, ruleVersion);

		NormalizedOrder order = NormalizedOrder.createCompleted(
			UUID.randomUUID(), tenantId, storeId, rawEventId, businessDate, cmd, calc, now
		);
		if (!ingestionRepository.insertNormalizedOrderIdempotently(order)) {
			return IngestionOutcome.duplicateIgnored(tenantId, cmd, businessDate);
		}

		String ledgerIdemKey = "ORIG:" + cmd.platformCode() + ":" + cmd.externalOrderId();
		UUID ledgerEntryId = ledgerPostingRepository.persistLedgerDraft(
			tenantId, storeId, order.id(), ruleVersion, null, ledgerIdemKey, calc.ledgerDraft(), now
		);
		ingestionRepository.applyDailySettlementDelta(
			tenantId, storeId, businessDate, cmd.platformCode(),
			DailySettlementDelta.forCompletedOrder(calc), now
		);
		if (ruleSpec.voucherGrouping() == SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH) {
			return IngestionOutcome.batchDeferred(tenantId, cmd, businessDate, ledgerEntryId);
		}
		UUID voucherId = ledgerPostingRepository.persistPendingVoucherAndOutbox(
			tenantId, businessDate, ledgerEntryId, "VCH:" + ledgerIdemKey, DEFAULT_ERP_PROVIDER, VOUCHER_TOPIC, now
		);
		return IngestionOutcome.processed(tenantId, cmd, businessDate, ledgerEntryId, voucherId);
	}

	private IngestionOutcome processCancelledOrder(
		UUID tenantId,
		UUID storeId,
		LocalDate reversalDate,
		NormalizedDeliveryCommand cmd,
		OffsetDateTime now
	) {
		NormalizedOrder order = ingestionRepository.findOrderForUpdate(cmd.platformCode(), cmd.externalOrderId())
			.orElseThrow(() -> new IllegalStateException(
				"Original order not found for cancellation: " + cmd.platformCode() + "/" + cmd.externalOrderId()
			));
		if (!order.storeId().equals(storeId)) {
			throw new IllegalArgumentException(
				"Cancellation storeCode does not match original order store for " + cmd.externalOrderId()
			);
		}
		if (order.isAlreadyCancelled()) {
			return IngestionOutcome.duplicateIgnored(tenantId, cmd, reversalDate);
		}
		if (order.status() == OrderStatus.PARTIALLY_CANCELLED) {
			throw new IllegalStateException(
				"Order has already been partially refunded; complete refund via partial-refund API: " + order.id()
			);
		}
		if (cmd.orderedAt().isBefore(order.orderedAt())) {
			throw new IllegalArgumentException(
				"Cancellation businessDate (" + reversalDate + ") cannot precede original order businessDate (" + order.businessDate() + ")"
			);
		}
		// When businessDayCutoffHour increased between order completion and same-night cancellation,
		// cmd.orderedAt() is chronologically after order.orderedAt() even if resolved date shifts earlier by 1 day.
		LocalDate normalizedReversalDate = reversalDate.isBefore(order.businessDate())
			? order.businessDate()
			: reversalDate;

		LocalDate closedThroughDate = resolveClosedThroughDate(tenantId);
		LocalDate effectiveReversalDate = (closedThroughDate != null && !normalizedReversalDate.isAfter(closedThroughDate))
			? closedThroughDate.plusDays(1)
			: normalizedReversalDate;
		String reversalDescription = effectiveReversalDate.equals(normalizedReversalDate)
			? "배달 주문 취소"
			: "[LATE_CANCEL orig=" + order.businessDate() + "] 배달 주문 취소";

		LedgerPostingRepository.OriginalLedgerRecord original = ledgerPostingRepository
			.findOriginalLedgerForOrder(order.id(), order.businessDate())
			.orElseThrow(() -> new IllegalStateException("Original ledger entry missing for order " + order.id()));
		SettlementCalculationResult.LedgerDraft reversalDraft =
			original.draft().reverse(effectiveReversalDate, reversalDescription);

		order.cancel(now);
		ingestionRepository.saveOrderStatus(order);

		String revIdemKey = "REV:" + cmd.platformCode() + ":" + cmd.externalOrderId();
		ingestionRepository.recordOrderCancellationEvent(tenantId, order, effectiveReversalDate, revIdemKey, now);
		UUID reversalEntryId = ledgerPostingRepository.persistLedgerDraft(
			tenantId, order.storeId(), order.id(), original.ruleVersion(), original.entryId(), revIdemKey, reversalDraft, now
		);
		UUID voucherId = ledgerPostingRepository.persistPendingVoucherAndOutbox(
			tenantId, effectiveReversalDate, reversalEntryId, "VCH:" + revIdemKey, DEFAULT_ERP_PROVIDER, VOUCHER_TOPIC, now
		);

		SettlementRuleSpec.AccountCodeMapping origAcc = ruleRepository
			.findByTenantIdAndVersion(tenantId, original.ruleVersion())
			.map(r -> parseRuleSpec(tenantId, r).accounts())
			.orElseThrow(() -> new IllegalStateException(
				"Original settlement rule v" + original.ruleVersion() + " missing for tenantId=" + tenantId + " orderId=" + order.id()
			));

		DailySettlementDelta reversalDelta = DailySettlementDelta.forCancelledOrder(order, original.draft(), origAcc);
		ingestionRepository.applyDailySettlementDelta(
			tenantId, order.storeId(), effectiveReversalDate, cmd.platformCode(), reversalDelta, now
		);
		return IngestionOutcome.reversed(tenantId, cmd, effectiveReversalDate, reversalEntryId, voucherId);
	}

	private void verifyDuplicateWebhookMatchesStoredEvent(NormalizedDeliveryCommand incoming, LocalDate businessDate) {
		ingestionRepository.findExistingRawEvent(incoming.platformCode(), incoming.externalEventId(), businessDate)
			.ifPresent(existing -> {
				if (!incoming.eventType().name().equals(existing.eventType())) {
					throw new IllegalStateException(
						"Conflicting eventType reused existing externalEventId: " + incoming.externalEventId()
					);
				}
				try {
					JsonNode existingNode = objectMapper.readTree(existing.payloadJson());
					NormalizedDeliveryCommand stored = normalizerRegistry.resolve(incoming.platformCode()).normalize(existingNode);
					boolean sameCoreFields = stored.storeCode().equals(incoming.storeCode())
						&& stored.externalOrderId().equals(incoming.externalOrderId())
						&& stored.grossAmountKrw() == incoming.grossAmountKrw()
						&& stored.deliveryFeeKrw() == incoming.deliveryFeeKrw()
						&& stored.platformCouponKrw() == incoming.platformCouponKrw()
						&& stored.hqCouponKrw() == incoming.hqCouponKrw()
						&& stored.storeCouponKrw() == incoming.storeCouponKrw()
						&& stored.sharedPromoCouponKrw() == incoming.sharedPromoCouponKrw()
						&& stored.vatExemptKrw() == incoming.vatExemptKrw();
					if (!sameCoreFields) {
						throw new IllegalStateException(
							"Conflicting webhook payload reused existing externalEventId: " + incoming.externalEventId()
						);
					}
				} catch (IllegalStateException ex) {
					throw ex;
				} catch (Exception ex) {
					throw new IllegalStateException(
						"Stored raw webhook payload corrupted for externalEventId: " + incoming.externalEventId()
					);
				}
			});
	}

	private @Nullable LocalDate resolveClosedThroughDate(UUID tenantId) {
		return accountingPeriodRepository.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)
			.map(AccountingPeriodEntity::getClosedThroughDate)
			.orElse(null);
	}

	private SettlementRuleSpec parseRuleSpec(UUID tenantId, TenantSettlementRuleEntity entity) {
		try {
			return objectMapper.readValue(entity.getRuleSpec(), SettlementRuleSpec.class);
		} catch (JacksonException ex) {
			log.error("Corrupted settlement rule JSONB tenantId={} version={}", tenantId, entity.getVersion(), ex);
			throw new IllegalStateException(
				"Corrupted settlement rule specification for version " + entity.getVersion()
			);
		}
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
		private static final Set<String> ALLOWED_STATUSES = Set.of("PROCESSED", "REVERSED", "DUPLICATE_IGNORED", "BATCH_DEFERRED");

		public IngestionOutcome {
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
			ContractGuards.requireNonBlank(platformCode, "platformCode");
			ContractGuards.requireNonBlank(externalEventId, "externalEventId");
			if ("DUPLICATE_IGNORED".equals(status) && (ledgerEntryId != null || voucherId != null)) {
				throw new IllegalArgumentException("ledgerEntryId and voucherId must be null when DUPLICATE_IGNORED");
			}
			if ("BATCH_DEFERRED".equals(status) && (ledgerEntryId == null || voucherId != null)) {
				throw new IllegalArgumentException("ledgerEntryId must be non-null and voucherId must be null when BATCH_DEFERRED");
			}
			if (("PROCESSED".equals(status) || "REVERSED".equals(status)) && (ledgerEntryId == null || voucherId == null)) {
				throw new IllegalArgumentException("ledgerEntryId and voucherId are required when status is " + status);
			}
		}
		static IngestionOutcome duplicateIgnored(UUID tenantId, NormalizedDeliveryCommand cmd, LocalDate businessDate) {
			return new IngestionOutcome("DUPLICATE_IGNORED", tenantId, cmd.platformCode(), cmd.externalEventId(), businessDate, null, null);
		}

		static IngestionOutcome processed(UUID tenantId, NormalizedDeliveryCommand cmd, LocalDate businessDate, UUID ledgerEntryId, UUID voucherId) {
			return new IngestionOutcome("PROCESSED", tenantId, cmd.platformCode(), cmd.externalEventId(), businessDate, ledgerEntryId, voucherId);
		}

		static IngestionOutcome batchDeferred(UUID tenantId, NormalizedDeliveryCommand cmd, LocalDate businessDate, UUID ledgerEntryId) {
			return new IngestionOutcome("BATCH_DEFERRED", tenantId, cmd.platformCode(), cmd.externalEventId(), businessDate, ledgerEntryId, null);
		}

		static IngestionOutcome reversed(UUID tenantId, NormalizedDeliveryCommand cmd, LocalDate businessDate, UUID ledgerEntryId, UUID voucherId) {
			return new IngestionOutcome("REVERSED", tenantId, cmd.platformCode(), cmd.externalEventId(), businessDate, ledgerEntryId, voucherId);
		}
	}
}
