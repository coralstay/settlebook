// ---
// title: settlebook-api/ingestion/DeliveryEventIngestionService
// description: '배달 웹훅을 행 수준 보안 트랜잭션 안에서 멱등 적재·정산·복식부기 원장·전표·아웃박스로 원자 처리'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 중복·지연 배달 웹훅이 유입되어도 원장 이중 기장과 회계 전표 누락 없이 고객사 격리 상태로 원자 반영해야 한다.
// [동작] 플랫폼 전문을 정규화한 뒤 테넌트 행 수준 보안 트랜잭션 안에서 raw_delivery_events 멱등 삽입,
//   유효 정산 규칙 조회·계산, 복식부기 원장·역분개, 회계 전표·아웃박스, 일별 매장 정산 집계를 일괄 커밋한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest,
//   M3PubSubEmulatorIntegrationTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 원 주문 도착 전 취소 웹훅이 선행 도착하는 역순 이벤트 보류 큐는 없으며 예외로 거부한다.

package com.settlebook.api.ingestion;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static com.settlebook.api.jooq.Tables.RAW_DELIVERY_EVENTS;
import static com.settlebook.api.jooq.Tables.STORES;

import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.settlement.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.engine.SettlementOrderInput;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Atomic, idempotent delivery webhook ingestion pipeline executing under PostgreSQL Row-Level Security:
 * raw_delivery_events (ON CONFLICT DO NOTHING) -> normalized_orders -> SettlementCalculationEngine
 * -> double-entry ledger_entries/ledger_lines -> accounting_vouchers (PENDING) -> outbox_events -> daily_store_settlements.
 */
@Service
public class DeliveryEventIngestionService {

	public static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	public static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final DeliveryPlatformNormalizerRegistry normalizerRegistry;
	private final TenantSettlementRuleRepository ruleRepository;
	private final SettlementCalculationEngine calculationEngine;
	private final TenantTransactionExecutor tenantTx;
	private final DSLContext dsl;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public DeliveryEventIngestionService(
		DeliveryPlatformNormalizerRegistry normalizerRegistry,
		TenantSettlementRuleRepository ruleRepository,
		SettlementCalculationEngine calculationEngine,
		TenantTransactionExecutor tenantTx,
		DSLContext dsl,
		ObjectMapper objectMapper
	) {
		this.normalizerRegistry = normalizerRegistry;
		this.ruleRepository = ruleRepository;
		this.calculationEngine = calculationEngine;
		this.tenantTx = tenantTx;
		this.dsl = dsl;
		this.objectMapper = objectMapper;
		this.clock = Clock.systemUTC();
	}

	public IngestionOutcome ingest(
		UUID tenantId,
		String platformCode,
		String signatureHeader,
		String rawPayloadJson
	) {
		JsonNode payloadNode = objectMapper.readTree(rawPayloadJson);
		NormalizedDeliveryCommand cmd = normalizerRegistry.resolve(platformCode).normalize(payloadNode);
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

		return tenantTx.executeAsTenant(tenantId, () -> {
			UUID storeId = dsl.select(STORES.ID)
				.from(STORES)
				.where(STORES.STORE_CODE.eq(cmd.storeCode()))
				.fetchOptional(STORES.ID)
				.orElseThrow(() -> new NoSuchElementException(
					"Store not found for code " + cmd.storeCode() + " under tenant " + tenantId
				));

			TenantSettlementRuleEntity ruleEntity = ruleRepository.findEffectiveRule(tenantId, cmd.orderedAt())
				.orElseThrow(() -> new NoSuchElementException(
					"No active settlement rule effective at " + cmd.orderedAt()
				));
			SettlementRuleSpec ruleSpec = objectMapper.readValue(ruleEntity.getRuleSpec(), SettlementRuleSpec.class);
			LocalDate businessDate = calculationEngine.resolveBusinessDate(
				cmd.orderedAt(),
				ruleSpec.businessDayCutoffHour()
			);

			// 1. Idempotent append-only raw event insert (deduplicates retried platform callbacks)
			UUID rawEventId = UUID.randomUUID();
			int rawInserted = dsl.insertInto(RAW_DELIVERY_EVENTS)
				.set(RAW_DELIVERY_EVENTS.ID, rawEventId)
				.set(RAW_DELIVERY_EVENTS.TENANT_ID, tenantId)
				.set(RAW_DELIVERY_EVENTS.BUSINESS_DATE, businessDate)
				.set(RAW_DELIVERY_EVENTS.PLATFORM_CODE, cmd.platformCode())
				.set(RAW_DELIVERY_EVENTS.EXTERNAL_EVENT_ID, cmd.externalEventId())
				.set(RAW_DELIVERY_EVENTS.EVENT_TYPE, cmd.eventType().name())
				.set(RAW_DELIVERY_EVENTS.SIGNATURE_HEADER, signatureHeader)
				.set(RAW_DELIVERY_EVENTS.PAYLOAD, JSONB.jsonb(rawPayloadJson))
				.set(RAW_DELIVERY_EVENTS.RECEIVED_AT, now)
				.onConflict(
					RAW_DELIVERY_EVENTS.TENANT_ID,
					RAW_DELIVERY_EVENTS.PLATFORM_CODE,
					RAW_DELIVERY_EVENTS.EXTERNAL_EVENT_ID,
					RAW_DELIVERY_EVENTS.BUSINESS_DATE
				)
				.doNothing() // ---- 1
				.execute();

			if (rawInserted == 0) {
				return new IngestionOutcome(
					"DUPLICATE_IGNORED",
					tenantId,
					cmd.platformCode(),
					cmd.externalEventId(),
					businessDate,
					null,
					null
				);
			}

			if (cmd.eventType() == NormalizedDeliveryCommand.EventType.ORDER_COMPLETED) {
				return processCompletedOrder(tenantId, storeId, rawEventId, businessDate, cmd, ruleEntity.getVersion(), ruleSpec, now);
			}
			return processCancelledOrder(tenantId, storeId, businessDate, cmd, ruleEntity.getVersion(), now);
		});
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
		LocalDate monthStart = businessDate.withDayOfMonth(1);
		long monthToDateSales = dsl.select(DSL.coalesce(DSL.sum(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW), BigDecimal.ZERO))
			.from(DAILY_STORE_SETTLEMENTS)
			.where(DAILY_STORE_SETTLEMENTS.STORE_ID.eq(storeId))
			.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.ge(monthStart))
			.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.le(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();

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

		UUID orderId = UUID.randomUUID();
		long netPayment = cmd.grossAmountKrw() + cmd.deliveryFeeKrw() - calc.hqCouponKrw() - calc.storeCouponKrw();
		int orderInserted = dsl.insertInto(NORMALIZED_ORDERS)
			.set(NORMALIZED_ORDERS.ID, orderId)
			.set(NORMALIZED_ORDERS.TENANT_ID, tenantId)
			.set(NORMALIZED_ORDERS.STORE_ID, storeId)
			.set(NORMALIZED_ORDERS.RAW_EVENT_ID, rawEventId)
			.set(NORMALIZED_ORDERS.BUSINESS_DATE, businessDate)
			.set(NORMALIZED_ORDERS.PLATFORM_CODE, cmd.platformCode())
			.set(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID, cmd.externalOrderId())
			.set(NORMALIZED_ORDERS.ORDER_STATUS, "COMPLETED")
			.set(NORMALIZED_ORDERS.ORDERED_AT, OffsetDateTime.ofInstant(cmd.orderedAt(), ZoneOffset.UTC))
			.set(NORMALIZED_ORDERS.GROSS_AMOUNT_KRW, cmd.grossAmountKrw())
			.set(NORMALIZED_ORDERS.DELIVERY_FEE_KRW, cmd.deliveryFeeKrw())
			.set(NORMALIZED_ORDERS.PLATFORM_COUPON_KRW, calc.platformCouponKrw())
			.set(NORMALIZED_ORDERS.HQ_COUPON_KRW, calc.hqCouponKrw())
			.set(NORMALIZED_ORDERS.STORE_COUPON_KRW, calc.storeCouponKrw())
			.set(NORMALIZED_ORDERS.VAT_EXEMPT_KRW, cmd.vatExemptKrw())
			.set(NORMALIZED_ORDERS.NET_PAYMENT_KRW, netPayment)
			.set(NORMALIZED_ORDERS.CREATED_AT, now)
			.set(NORMALIZED_ORDERS.UPDATED_AT, now)
			.onConflict(
				NORMALIZED_ORDERS.TENANT_ID,
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID
			)
			.doNothing()
			.execute();

		if (orderInserted == 0) {
			return new IngestionOutcome(
				"DUPLICATE_IGNORED",
				tenantId,
				cmd.platformCode(),
				cmd.externalEventId(),
				businessDate,
				null,
				null
			);
		}

		String ledgerIdemKey = "ORIG:" + cmd.platformCode() + ":" + cmd.externalOrderId();
		UUID ledgerEntryId = persistLedgerDraft(
			tenantId, storeId, orderId, ruleVersion, null, ledgerIdemKey, calc.ledgerDraft(), now
		);
		UUID voucherId = persistVoucherAndOutbox(
			tenantId, businessDate, ledgerEntryId, "VCH:" + ledgerIdemKey, now
		);

		upsertDailySettlement(
			tenantId, storeId, businessDate, cmd.platformCode(),
			1, 0,
			calc.grossAmountKrw(), calc.platformFeeKrw(), calc.royaltyFeeKrw(),
			calc.deliveryFeeKrw(), calc.hqCouponKrw(), calc.storeCouponKrw(),
			calc.vatPayableKrw(), calc.netStoreSettlementKrw(), now
		);

		return new IngestionOutcome(
			"PROCESSED",
			tenantId,
			cmd.platformCode(),
			cmd.externalEventId(),
			businessDate,
			ledgerEntryId,
			voucherId
		);
	}

	private IngestionOutcome processCancelledOrder(
		UUID tenantId,
		UUID storeId,
		LocalDate reversalDate,
		NormalizedDeliveryCommand cmd,
		int ruleVersion,
		OffsetDateTime now
	) {
		var orderRecord = dsl.selectFrom(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.PLATFORM_CODE.eq(cmd.platformCode()))
			.and(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID.eq(cmd.externalOrderId()))
			.forUpdate() // ---- 2
			.fetchOptional()
			.orElseThrow(() -> new IllegalStateException(
				"Original order not found for cancellation: " + cmd.platformCode() + "/" + cmd.externalOrderId()
			));

		if ("CANCELLED".equals(orderRecord.getOrderStatus())) {
			return new IngestionOutcome(
				"DUPLICATE_IGNORED",
				tenantId,
				cmd.platformCode(),
				cmd.externalEventId(),
				reversalDate,
				null,
				null
			);
		}

		var origEntry = dsl.selectFrom(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderRecord.getId()))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq("ORIGINAL"))
			.fetchOptional()
			.orElseThrow(() -> new IllegalStateException("Original ledger entry missing for order " + orderRecord.getId()));

		List<SettlementCalculationResult.LedgerLineDraft> origLines = dsl.selectFrom(LEDGER_LINES)
			.where(LEDGER_LINES.LEDGER_ENTRY_ID.eq(origEntry.getId()))
			.and(LEDGER_LINES.BUSINESS_DATE.eq(origEntry.getBusinessDate()))
			.orderBy(LEDGER_LINES.LINE_NO.asc())
			.fetch(l -> new SettlementCalculationResult.LedgerLineDraft(
				l.getLineNo(),
				l.getEntrySide(),
				l.getAccountCode(),
				l.getAccountName(),
				l.getAmountKrw(),
				l.getMemo()
			));

		var origDraft = new SettlementCalculationResult.LedgerDraft(
			origEntry.getBusinessDate(),
			origEntry.getEntryType(),
			origEntry.getTotalDebitKrw(),
			origEntry.getTotalCreditKrw(),
			origEntry.getDescription(),
			origLines
		);
		var reversalDraft = calculationEngine.createReversalDraft(origDraft, reversalDate, "배달 주문 취소");

		dsl.update(NORMALIZED_ORDERS)
			.set(NORMALIZED_ORDERS.ORDER_STATUS, "CANCELLED")
			.set(NORMALIZED_ORDERS.UPDATED_AT, now)
			.where(NORMALIZED_ORDERS.ID.eq(orderRecord.getId()))
			.execute();

		String revIdemKey = "REV:" + cmd.platformCode() + ":" + cmd.externalOrderId();
		UUID reversalEntryId = persistLedgerDraft(
			tenantId, storeId, orderRecord.getId(), ruleVersion, origEntry.getId(), revIdemKey, reversalDraft, now
		);
		UUID voucherId = persistVoucherAndOutbox(
			tenantId, reversalDate, reversalEntryId, "VCH:" + revIdemKey, now
		);

		SettlementRuleSpec.AccountCodeMapping origAcc = ruleRepository
			.findByTenantIdAndVersion(tenantId, origEntry.getRuleVersion())
			.map(r -> objectMapper.readValue(r.getRuleSpec(), SettlementRuleSpec.class).accounts())
			.orElseGet(SettlementRuleSpec.AccountCodeMapping::koreanStandardDefault);

		long origPlatformFee = origLines.stream()
			.filter(l -> "DEBIT".equals(l.entrySide()) && origAcc.platformCommissionExpense().equals(l.accountCode()))
			.mapToLong(SettlementCalculationResult.LedgerLineDraft::amountKrw)
			.sum();
		long origRoyaltyFee = origLines.stream()
			.filter(l -> "DEBIT".equals(l.entrySide()) && origAcc.royaltyExpense().equals(l.accountCode()))
			.mapToLong(SettlementCalculationResult.LedgerLineDraft::amountKrw)
			.sum();
		long origVatPayable = origLines.stream()
			.filter(l -> "CREDIT".equals(l.entrySide()) && origAcc.vatPayable().equals(l.accountCode()))
			.mapToLong(SettlementCalculationResult.LedgerLineDraft::amountKrw)
			.sum();
		long origPlatformReceivable = origLines.stream()
			.filter(l -> "DEBIT".equals(l.entrySide()) && origAcc.platformReceivable().equals(l.accountCode()))
			.mapToLong(SettlementCalculationResult.LedgerLineDraft::amountKrw)
			.sum()
			- origLines.stream()
			.filter(l -> "CREDIT".equals(l.entrySide()) && "2590".equals(l.accountCode()))
			.mapToLong(SettlementCalculationResult.LedgerLineDraft::amountKrw)
			.sum();
		long origNetStoreSettlement = origPlatformReceivable - orderRecord.getDeliveryFeeKrw() - origRoyaltyFee;

		upsertDailySettlement(
			tenantId, storeId, reversalDate, cmd.platformCode(),
			0, 1,
			-orderRecord.getGrossAmountKrw(), -origPlatformFee, -origRoyaltyFee,
			-orderRecord.getDeliveryFeeKrw(), -orderRecord.getHqCouponKrw(), -orderRecord.getStoreCouponKrw(),
			-origVatPayable, -origNetStoreSettlement, now
		);

		return new IngestionOutcome(
			"REVERSED",
			tenantId,
			cmd.platformCode(),
			cmd.externalEventId(),
			reversalDate,
			reversalEntryId,
			voucherId
		);
	}

	private UUID persistLedgerDraft(
		UUID tenantId,
		UUID storeId,
		UUID orderId,
		int ruleVersion,
		UUID reversedEntryId,
		String idempotencyKey,
		SettlementCalculationResult.LedgerDraft draft,
		OffsetDateTime now
	) {
		UUID entryId = UUID.randomUUID();
		dsl.insertInto(LEDGER_ENTRIES)
			.set(LEDGER_ENTRIES.ID, entryId)
			.set(LEDGER_ENTRIES.TENANT_ID, tenantId)
			.set(LEDGER_ENTRIES.STORE_ID, storeId)
			.set(LEDGER_ENTRIES.BUSINESS_DATE, draft.businessDate())
			.set(LEDGER_ENTRIES.ORDER_ID, orderId)
			.set(LEDGER_ENTRIES.RULE_VERSION, ruleVersion)
			.set(LEDGER_ENTRIES.ENTRY_TYPE, draft.entryType())
			.set(LEDGER_ENTRIES.REVERSED_ENTRY_ID, reversedEntryId)
			.set(LEDGER_ENTRIES.IDEMPOTENCY_KEY, idempotencyKey)
			.set(LEDGER_ENTRIES.TOTAL_DEBIT_KRW, draft.totalDebitKrw())
			.set(LEDGER_ENTRIES.TOTAL_CREDIT_KRW, draft.totalCreditKrw())
			.set(LEDGER_ENTRIES.DESCRIPTION, draft.description())
			.set(LEDGER_ENTRIES.POSTED_AT, now)
			.execute();

		for (var line : draft.lines()) {
			dsl.insertInto(LEDGER_LINES)
				.set(LEDGER_LINES.ID, UUID.randomUUID())
				.set(LEDGER_LINES.TENANT_ID, tenantId)
				.set(LEDGER_LINES.LEDGER_ENTRY_ID, entryId)
				.set(LEDGER_LINES.BUSINESS_DATE, draft.businessDate())
				.set(LEDGER_LINES.LINE_NO, line.lineNo())
				.set(LEDGER_LINES.ENTRY_SIDE, line.entrySide())
				.set(LEDGER_LINES.ACCOUNT_CODE, line.accountCode())
				.set(LEDGER_LINES.ACCOUNT_NAME, line.accountName())
				.set(LEDGER_LINES.AMOUNT_KRW, line.amountKrw())
				.set(LEDGER_LINES.MEMO, line.memo())
				.set(LEDGER_LINES.CREATED_AT, now)
				.execute();
		}
		return entryId;
	}

	private UUID persistVoucherAndOutbox(
		UUID tenantId,
		LocalDate businessDate,
		UUID ledgerEntryId,
		String voucherIdemKey,
		OffsetDateTime now
	) {
		UUID voucherId = UUID.randomUUID();
		dsl.insertInto(ACCOUNTING_VOUCHERS)
			.set(ACCOUNTING_VOUCHERS.ID, voucherId)
			.set(ACCOUNTING_VOUCHERS.TENANT_ID, tenantId)
			.set(ACCOUNTING_VOUCHERS.BUSINESS_DATE, businessDate)
			.set(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID, ledgerEntryId)
			.set(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY, voucherIdemKey)
			.set(ACCOUNTING_VOUCHERS.ERP_PROVIDER, DEFAULT_ERP_PROVIDER)
			.set(ACCOUNTING_VOUCHERS.STATUS, "PENDING")
			.set(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT, 0)
			.set(ACCOUNTING_VOUCHERS.CREATED_AT, now)
			.set(ACCOUNTING_VOUCHERS.UPDATED_AT, now)
			.execute();

		String outboxPayload = objectMapper.writeValueAsString(Map.of(
			"voucherId", voucherId.toString(),
			"tenantId", tenantId.toString(),
			"ledgerEntryId", ledgerEntryId.toString(),
			"businessDate", businessDate.toString()
		));

		dsl.insertInto(OUTBOX_EVENTS) // ---- 3
			.set(OUTBOX_EVENTS.ID, UUID.randomUUID())
			.set(OUTBOX_EVENTS.TENANT_ID, tenantId)
			.set(OUTBOX_EVENTS.AGGREGATE_TYPE, "ACCOUNTING_VOUCHER")
			.set(OUTBOX_EVENTS.AGGREGATE_ID, voucherId)
			.set(OUTBOX_EVENTS.EVENT_TYPE, "VOUCHER_CREATED")
			.set(OUTBOX_EVENTS.TOPIC_NAME, VOUCHER_TOPIC)
			.set(OUTBOX_EVENTS.PAYLOAD, JSONB.jsonb(outboxPayload))
			.set(OUTBOX_EVENTS.STATUS, "PENDING")
			.set(OUTBOX_EVENTS.RETRY_COUNT, 0)
			.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, now)
			.set(OUTBOX_EVENTS.CREATED_AT, now)
			.execute();

		return voucherId;
	}

	private void upsertDailySettlement(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		String platformCode,
		int orderDelta,
		int cancelledDelta,
		long grossDelta,
		long platformFeeDelta,
		long royaltyDelta,
		long deliveryFeeDelta,
		long hqCouponDelta,
		long storeCouponDelta,
		long vatDelta,
		long netDelta,
		OffsetDateTime now
	) {
		dsl.insertInto(DAILY_STORE_SETTLEMENTS)
			.set(DAILY_STORE_SETTLEMENTS.ID, UUID.randomUUID())
			.set(DAILY_STORE_SETTLEMENTS.TENANT_ID, tenantId)
			.set(DAILY_STORE_SETTLEMENTS.STORE_ID, storeId)
			.set(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE, businessDate)
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE, platformCode)
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, orderDelta)
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, cancelledDelta)
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, grossDelta)
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, platformFeeDelta)
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, royaltyDelta)
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, deliveryFeeDelta)
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, hqCouponDelta)
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, storeCouponDelta)
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, vatDelta)
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, netDelta)
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, now)
			.onConflict(
				DAILY_STORE_SETTLEMENTS.TENANT_ID,
				DAILY_STORE_SETTLEMENTS.STORE_ID,
				DAILY_STORE_SETTLEMENTS.BUSINESS_DATE,
				DAILY_STORE_SETTLEMENTS.PLATFORM_CODE
			)
			.doUpdate()
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, DAILY_STORE_SETTLEMENTS.ORDER_COUNT.plus(orderDelta))
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT.plus(cancelledDelta))
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW.plus(grossDelta))
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW.plus(platformFeeDelta))
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW.plus(royaltyDelta))
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW.plus(deliveryFeeDelta))
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW.plus(hqCouponDelta))
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW.plus(storeCouponDelta))
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW.plus(vatDelta))
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW.plus(netDelta))
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, now)
			.execute();
	}

	public record IngestionOutcome(
		String status,
		UUID tenantId,
		String platformCode,
		String externalEventId,
		LocalDate businessDate,
		UUID ledgerEntryId,
		UUID voucherId
	) {
	}
}

// ======== 노트 ========
// 1 원본 웹훅 멱등 삽입
//   설명: 동일 고객사·플랫폼·외부 이벤트 식별자·영업일 조합의 중복 재전송을 충돌 무시로 흡수해 원장·집계 이중 계상을 원천 차단한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, M3EndToEndPipelineIntegrationTest.java
//   개념: 멱등성(Idempotency), PostgreSQL ON CONFLICT DO NOTHING
// 2 주문 취소 행 배타 잠금
//   설명: 취소 웹훅 처리 시 원본 주문 행에 FOR UPDATE 잠금을 걸어 동시 중복 취소 요청이 역분개를 두 번 생성하는 경합을 막는다.
//   관련: SettlementCalculationEngine.java, M3EndToEndPipelineIntegrationTest.java
//   개념: 비관적 행 잠금(Pessimistic Row Lock), 불변 역분개(Immutable Reversal)
// 3 동일 트랜잭션 아웃박스 기록
//   설명: 복식부기 원장 및 전표 생성과 같은 데이터베이스 트랜잭션에 아웃박스 이벤트를 저장해 외부 회계 시스템 통신 실패 시에도 전표 유실을 막는다.
//   관련: OutboxRelayWorker.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 트랜잭션 아웃박스 패턴(Transactional Outbox Pattern)
