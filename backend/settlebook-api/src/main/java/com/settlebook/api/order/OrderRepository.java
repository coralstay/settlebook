// ---
// title: settlebook-api/order/OrderRepository
// description: '주문 검색·1:1 상세 조회(jOOQ)와 부분 환불 단건 잠금·보정 분개·전표·아웃박스 원자 저장(JPA)을 담당하는 영속 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 주문 단위 검색과 주문-원장-전표 1:1 드릴다운 조회는 복합 조인·일괄 로딩이 필요하고,
//   부분 환불 쓰기는 주문 비관적 잠금과 불변 ADJUSTMENT 원장·전표·아웃박스를 단일 트랜잭션에 원자 반영해야 한다.
// [동작] jOOQ로 필터링된 주문 목록·연관 원장/전표 일괄 조회·일별 정산 차감 업서트를 수행하고,
//   Spring Data JPA로 주문 배타 잠금·상태 전이(PARTIALLY_CANCELLED/CANCELLED)·원장·전표·아웃박스를 저장한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.order;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.STORES;
import static com.settlebook.api.jooq.Tables.VOUCHER_LEDGER_LINKS;

import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerEntryId;
import com.settlebook.api.domain.ledger.LedgerEntryRepository;
import com.settlebook.api.domain.ledger.LedgerLineEntity;
import com.settlebook.api.domain.ledger.LedgerLineId;
import com.settlebook.api.domain.ledger.LedgerLineRepository;
import com.settlebook.api.domain.order.NormalizedOrderEntity;
import com.settlebook.api.domain.order.NormalizedOrderJpaRepository;
import com.settlebook.api.domain.order.OrderRefundEventEntity;
import com.settlebook.api.domain.order.OrderRefundEventJpaRepository;
import com.settlebook.api.domain.outbox.OutboxEventEntity;
import com.settlebook.api.domain.outbox.OutboxEventJpaRepository;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.voucher.AccountingVoucherEntity;
import com.settlebook.api.domain.voucher.AccountingVoucherJpaRepository;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * Hexagonal persistence adapter splitting filtered order search / 1:1 drill-down queries (jOOQ)
 * from pessimistic-locked partial refund ledger/voucher/outbox posting (Spring Data JPA).
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class OrderRepository {

	static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final StoreRepository storeRepository;
	private final NormalizedOrderJpaRepository orderJpaRepository;
	private final OrderRefundEventJpaRepository orderRefundEventJpaRepository;
	private final LedgerEntryRepository ledgerEntryRepository;
	private final LedgerLineRepository ledgerLineRepository;
	private final AccountingVoucherJpaRepository voucherJpaRepository;
	private final OutboxEventJpaRepository outboxEventJpaRepository;
	private final DSLContext dsl;
	private final ObjectMapper objectMapper;

	List<OrderService.OrderSummaryView> findOrders(
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		@Nullable UUID storeId,
		@Nullable String platformCode,
		@Nullable String status,
		@Nullable String externalOrderIdQuery,
		int limit
	) {
		var query = dsl.select(
				NORMALIZED_ORDERS.ID,
				NORMALIZED_ORDERS.STORE_ID,
				STORES.STORE_CODE,
				STORES.NAME,
				NORMALIZED_ORDERS.BUSINESS_DATE,
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				NORMALIZED_ORDERS.ORDER_STATUS,
				NORMALIZED_ORDERS.ORDERED_AT,
				NORMALIZED_ORDERS.GROSS_AMOUNT_KRW,
				NORMALIZED_ORDERS.DELIVERY_FEE_KRW,
				NORMALIZED_ORDERS.PLATFORM_COUPON_KRW,
				NORMALIZED_ORDERS.HQ_COUPON_KRW,
				NORMALIZED_ORDERS.STORE_COUPON_KRW,
				NORMALIZED_ORDERS.VAT_EXEMPT_KRW,
				NORMALIZED_ORDERS.NET_PAYMENT_KRW
			)
			.from(NORMALIZED_ORDERS)
			.join(STORES).on(NORMALIZED_ORDERS.STORE_ID.eq(STORES.ID))
			.where(DSL.trueCondition());

		if (from != null) {
			query = query.and(NORMALIZED_ORDERS.BUSINESS_DATE.ge(from));
		}
		if (to != null) {
			query = query.and(NORMALIZED_ORDERS.BUSINESS_DATE.le(to));
		}
		if (storeId != null) {
			query = query.and(NORMALIZED_ORDERS.STORE_ID.eq(storeId));
		}
		if (platformCode != null && !platformCode.isBlank()) {
			query = query.and(NORMALIZED_ORDERS.PLATFORM_CODE.eq(platformCode.trim().toUpperCase(Locale.ROOT)));
		}
		if (status != null && !status.isBlank()) {
			query = query.and(NORMALIZED_ORDERS.ORDER_STATUS.eq(status.trim().toUpperCase(Locale.ROOT)));
		}
		if (externalOrderIdQuery != null && !externalOrderIdQuery.isBlank()) {
			String escaped = externalOrderIdQuery.trim()
				.replace("\\", "\\\\")
				.replace("%", "\\%")
				.replace("_", "\\_");
			query = query.and(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID.likeIgnoreCase("%" + escaped + "%", '\\'));
		}

		return query.orderBy(NORMALIZED_ORDERS.BUSINESS_DATE.desc(), NORMALIZED_ORDERS.ORDERED_AT.desc(), NORMALIZED_ORDERS.ID.desc())
			.limit(limit)
			.fetch(r -> new OrderService.OrderSummaryView(
				r.get(NORMALIZED_ORDERS.ID),
				r.get(NORMALIZED_ORDERS.STORE_ID),
				r.get(STORES.STORE_CODE),
				r.get(STORES.NAME),
				r.get(NORMALIZED_ORDERS.BUSINESS_DATE),
				r.get(NORMALIZED_ORDERS.PLATFORM_CODE),
				r.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID),
				r.get(NORMALIZED_ORDERS.ORDER_STATUS),
				r.get(NORMALIZED_ORDERS.ORDERED_AT),
				r.get(NORMALIZED_ORDERS.GROSS_AMOUNT_KRW),
				r.get(NORMALIZED_ORDERS.DELIVERY_FEE_KRW),
				r.get(NORMALIZED_ORDERS.PLATFORM_COUPON_KRW),
				r.get(NORMALIZED_ORDERS.HQ_COUPON_KRW),
				r.get(NORMALIZED_ORDERS.STORE_COUPON_KRW),
				r.get(NORMALIZED_ORDERS.VAT_EXEMPT_KRW),
				r.get(NORMALIZED_ORDERS.NET_PAYMENT_KRW)
			));
	}

	Optional<OrderService.OrderDetailView> findOrderDetail(UUID orderId) {
		var orderRecord = dsl.select(
				NORMALIZED_ORDERS.ID,
				NORMALIZED_ORDERS.STORE_ID,
				STORES.STORE_CODE,
				STORES.NAME,
				NORMALIZED_ORDERS.BUSINESS_DATE,
				NORMALIZED_ORDERS.PLATFORM_CODE,
				NORMALIZED_ORDERS.EXTERNAL_ORDER_ID,
				NORMALIZED_ORDERS.ORDER_STATUS,
				NORMALIZED_ORDERS.ORDERED_AT,
				NORMALIZED_ORDERS.GROSS_AMOUNT_KRW,
				NORMALIZED_ORDERS.DELIVERY_FEE_KRW,
				NORMALIZED_ORDERS.PLATFORM_COUPON_KRW,
				NORMALIZED_ORDERS.HQ_COUPON_KRW,
				NORMALIZED_ORDERS.STORE_COUPON_KRW,
				NORMALIZED_ORDERS.VAT_EXEMPT_KRW,
				NORMALIZED_ORDERS.NET_PAYMENT_KRW
			)
			.from(NORMALIZED_ORDERS)
			.join(STORES).on(NORMALIZED_ORDERS.STORE_ID.eq(STORES.ID))
			.where(NORMALIZED_ORDERS.ID.eq(orderId))
			.fetchOptional();

		if (orderRecord.isEmpty()) {
			return Optional.empty();
		}
		var o = orderRecord.get();
		OrderService.OrderSummaryView summary = new OrderService.OrderSummaryView(
			o.get(NORMALIZED_ORDERS.ID),
			o.get(NORMALIZED_ORDERS.STORE_ID),
			o.get(STORES.STORE_CODE),
			o.get(STORES.NAME),
			o.get(NORMALIZED_ORDERS.BUSINESS_DATE),
			o.get(NORMALIZED_ORDERS.PLATFORM_CODE),
			o.get(NORMALIZED_ORDERS.EXTERNAL_ORDER_ID),
			o.get(NORMALIZED_ORDERS.ORDER_STATUS),
			o.get(NORMALIZED_ORDERS.ORDERED_AT),
			o.get(NORMALIZED_ORDERS.GROSS_AMOUNT_KRW),
			o.get(NORMALIZED_ORDERS.DELIVERY_FEE_KRW),
			o.get(NORMALIZED_ORDERS.PLATFORM_COUPON_KRW),
			o.get(NORMALIZED_ORDERS.HQ_COUPON_KRW),
			o.get(NORMALIZED_ORDERS.STORE_COUPON_KRW),
			o.get(NORMALIZED_ORDERS.VAT_EXEMPT_KRW),
			o.get(NORMALIZED_ORDERS.NET_PAYMENT_KRW)
		);

		var ledgerRecords = dsl.select(
				LEDGER_ENTRIES.ID,
				LEDGER_ENTRIES.BUSINESS_DATE,
				LEDGER_ENTRIES.RULE_VERSION,
				LEDGER_ENTRIES.ENTRY_TYPE,
				LEDGER_ENTRIES.REVERSED_ENTRY_ID,
				LEDGER_ENTRIES.TOTAL_DEBIT_KRW,
				LEDGER_ENTRIES.TOTAL_CREDIT_KRW,
				LEDGER_ENTRIES.DESCRIPTION,
				LEDGER_ENTRIES.POSTED_AT
			)
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.orderBy(LEDGER_ENTRIES.POSTED_AT.asc(), LEDGER_ENTRIES.ID.asc())
			.fetch();

		List<UUID> entryIds = ledgerRecords.stream().map(r -> r.get(LEDGER_ENTRIES.ID)).toList();
		Map<UUID, List<OrderService.OrderLedgerLineView>> linesByEntry = Map.of();
		List<OrderService.OrderVoucherView> vouchers = List.of();
		if (!entryIds.isEmpty()) {
			LocalDate minDate = ledgerRecords.stream()
				.map(r -> r.get(LEDGER_ENTRIES.BUSINESS_DATE))
				.min(LocalDate::compareTo)
				.orElseThrow();
			LocalDate maxDate = ledgerRecords.stream()
				.map(r -> r.get(LEDGER_ENTRIES.BUSINESS_DATE))
				.max(LocalDate::compareTo)
				.orElseThrow();

			linesByEntry = dsl.select(
					LEDGER_LINES.LEDGER_ENTRY_ID,
					LEDGER_LINES.LINE_NO,
					LEDGER_LINES.ENTRY_SIDE,
					LEDGER_LINES.ACCOUNT_CODE,
					LEDGER_LINES.ACCOUNT_NAME,
					LEDGER_LINES.AMOUNT_KRW,
					LEDGER_LINES.MEMO
				)
				.from(LEDGER_LINES)
				.where(LEDGER_LINES.BUSINESS_DATE.between(minDate, maxDate))
				.and(LEDGER_LINES.LEDGER_ENTRY_ID.in(entryIds))
				.orderBy(LEDGER_LINES.LINE_NO.asc())
				.fetch()
				.stream()
				.collect(Collectors.groupingBy(
					r -> r.get(LEDGER_LINES.LEDGER_ENTRY_ID),
					Collectors.mapping(
						l -> new OrderService.OrderLedgerLineView(
							l.get(LEDGER_LINES.LINE_NO),
							l.get(LEDGER_LINES.ENTRY_SIDE),
							l.get(LEDGER_LINES.ACCOUNT_CODE),
							l.get(LEDGER_LINES.ACCOUNT_NAME),
							l.get(LEDGER_LINES.AMOUNT_KRW),
							l.get(LEDGER_LINES.MEMO)
						),
						Collectors.toList()
					)
				));

			List<UUID> linkedBatchVoucherIds = dsl.selectDistinct(VOUCHER_LEDGER_LINKS.VOUCHER_ID)
				.from(VOUCHER_LEDGER_LINKS)
				.where(VOUCHER_LEDGER_LINKS.BUSINESS_DATE.between(minDate, maxDate))
				.and(VOUCHER_LEDGER_LINKS.LEDGER_ENTRY_ID.in(entryIds))
				.fetch(VOUCHER_LEDGER_LINKS.VOUCHER_ID);

			var voucherCondition = linkedBatchVoucherIds.isEmpty()
				? ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.in(entryIds)
				: ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.in(entryIds)
					.or(ACCOUNTING_VOUCHERS.ID.in(linkedBatchVoucherIds));

			Field<Long> effectiveTotal = DSL.coalesce(
				ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
				LEDGER_ENTRIES.TOTAL_DEBIT_KRW
			).as("effective_total_krw");

			vouchers = dsl.select(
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
					effectiveTotal
				)
				.from(ACCOUNTING_VOUCHERS)
				.join(LEDGER_ENTRIES)
				.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
					.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
				.where(voucherCondition)
				.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.asc())
				.fetch(v -> new OrderService.OrderVoucherView(
					v.get(ACCOUNTING_VOUCHERS.ID),
					v.get(ACCOUNTING_VOUCHERS.BUSINESS_DATE),
					v.get(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID),
					v.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
					v.get(ACCOUNTING_VOUCHERS.ERP_PROVIDER),
					v.get(ACCOUNTING_VOUCHERS.STATUS),
					v.get(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO),
					v.get(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT),
					v.get(ACCOUNTING_VOUCHERS.LAST_ERROR),
					v.get(ACCOUNTING_VOUCHERS.SENT_AT),
					v.get(LEDGER_ENTRIES.ENTRY_TYPE),
					v.get(effectiveTotal)
				));
		}

		final Map<UUID, List<OrderService.OrderLedgerLineView>> finalLinesByEntry = linesByEntry;
		List<OrderService.OrderLedgerView> ledgerViews = ledgerRecords.stream()
			.map(e -> new OrderService.OrderLedgerView(
				e.get(LEDGER_ENTRIES.ID),
				e.get(LEDGER_ENTRIES.BUSINESS_DATE),
				e.get(LEDGER_ENTRIES.RULE_VERSION),
				e.get(LEDGER_ENTRIES.ENTRY_TYPE),
				e.get(LEDGER_ENTRIES.REVERSED_ENTRY_ID),
				e.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW),
				e.get(LEDGER_ENTRIES.TOTAL_CREDIT_KRW),
				e.get(LEDGER_ENTRIES.DESCRIPTION),
				e.get(LEDGER_ENTRIES.POSTED_AT),
				finalLinesByEntry.getOrDefault(e.get(LEDGER_ENTRIES.ID), List.of())
			))
			.toList();

		long totalRefundedKrw = OrderStatus.CANCELLED.name().equals(summary.orderStatus())
			? Math.max(0L, summary.netPaymentKrw())
			: ledgerRecords.stream()
				.filter(e -> EntryType.ADJUSTMENT.name().equals(e.get(LEDGER_ENTRIES.ENTRY_TYPE)))
				.mapToLong(e -> e.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW))
				.sum();
		long remainingRefundableKrw = Math.max(0L, summary.netPaymentKrw() - totalRefundedKrw);

		return Optional.of(new OrderService.OrderDetailView(
			summary,
			totalRefundedKrw,
			remainingRefundableKrw,
			ledgerViews,
			vouchers
		));
	}

	Optional<UUID> findOrderStoreId(UUID orderId) {
		return dsl.select(NORMALIZED_ORDERS.STORE_ID)
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.ID.eq(orderId))
			.fetchOptional(NORMALIZED_ORDERS.STORE_ID);
	}

	void lockStoreForNoKeyUpdate(UUID storeId) {
		storeRepository.findForUpdateById(storeId);
	}

	Optional<NormalizedOrderEntity> findOrderForUpdate(UUID orderId) {
		return orderJpaRepository.findForUpdateById(orderId);
	}

	Optional<LedgerEntryEntity> findExistingRefundLedger(UUID tenantId, String ledgerIdemKey) {
		return ledgerEntryRepository.findFirstByTenantIdAndIdempotencyKey(tenantId, ledgerIdemKey);
	}

	Optional<AccountingVoucherEntity> findExistingVoucher(UUID tenantId, String voucherIdemKey) {
		return voucherJpaRepository.findByTenantIdAndIdempotencyKey(tenantId, voucherIdemKey);
	}

	long sumAlreadyRefundedKrw(UUID orderId) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_ENTRIES.TOTAL_DEBIT_KRW), BigDecimal.ZERO))
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	long sumOriginalVatKrw(UUID originalEntryId, LocalDate orderBusinessDate, String vatPayableAccountCode) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_LINES.AMOUNT_KRW), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.where(LEDGER_LINES.LEDGER_ENTRY_ID.eq(originalEntryId))
			.and(LEDGER_LINES.BUSINESS_DATE.eq(orderBusinessDate))
			.and(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.CREDIT.name()))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(vatPayableAccountCode))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	long sumOriginalTaxableGrossKrw(
		UUID originalEntryId,
		LocalDate orderBusinessDate,
		String taxableSalesAccountCode,
		String vatPayableAccountCode
	) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_LINES.AMOUNT_KRW), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.where(LEDGER_LINES.LEDGER_ENTRY_ID.eq(originalEntryId))
			.and(LEDGER_LINES.BUSINESS_DATE.eq(orderBusinessDate))
			.and(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.CREDIT.name()))
			.and(LEDGER_LINES.ACCOUNT_CODE.in(taxableSalesAccountCode, vatPayableAccountCode))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	long sumAlreadyRefundedVatKrw(UUID orderId, String vatPayableAccountCode) {
		return dsl.select(DSL.coalesce(DSL.sum(LEDGER_LINES.AMOUNT_KRW), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.join(LEDGER_ENTRIES)
			.on(LEDGER_LINES.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(LEDGER_LINES.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ADJUSTMENT.name()))
			.and(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(vatPayableAccountCode))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	long sumRemainingPositiveReceivableKrw(UUID orderId, String receivableAccountCode) {
		Field<Long> signedAmount = DSL.when(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()), LEDGER_LINES.AMOUNT_KRW)
			.otherwise(LEDGER_LINES.AMOUNT_KRW.neg());
		long netReceivable = dsl.select(DSL.coalesce(DSL.sum(signedAmount), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.join(LEDGER_ENTRIES)
			.on(LEDGER_LINES.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(LEDGER_LINES.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(LEDGER_ENTRIES.ORDER_ID.eq(orderId))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.in(EntryType.ORIGINAL.name(), EntryType.ADJUSTMENT.name()))
			.and(LEDGER_LINES.ACCOUNT_CODE.eq(receivableAccountCode))
			.fetchSingle()
			.value1()
			.longValueExact();
		return Math.max(0L, netReceivable);
	}

	Optional<OriginalOrderLedgerMeta> findOriginalOrderLedgerMeta(UUID orderId, LocalDate orderBusinessDate) {
		return ledgerEntryRepository
			.findByOrderIdAndIdBusinessDateAndEntryType(orderId, orderBusinessDate, EntryType.ORIGINAL.name())
			.map(entry -> new OriginalOrderLedgerMeta(entry.getId().getId(), entry.getRuleVersion()));
	}

	PersistedPartialRefund persistPartialRefundAtomically(PartialRefundPersistenceCommand cmd) {
		NormalizedOrderEntity lockedOrder = cmd.lockedOrder();
		UUID tenantId = lockedOrder.getTenantId();
		UUID entryId = UUID.randomUUID();
		LocalDate refundBusinessDate = cmd.refundBusinessDate();
		Instant now = cmd.now();

		List<SettlementCalculationResult.LedgerLineDraft> lineDrafts = buildPartialRefundLineDrafts(cmd);
		SettlementCalculationResult.LedgerDraft balancedDraft = SettlementCalculationResult.LedgerDraft.balanced(
			refundBusinessDate,
			EntryType.ADJUSTMENT,
			cmd.description(),
			lineDrafts
		);

		LedgerEntryEntity header = new LedgerEntryEntity(
			new LedgerEntryId(entryId, refundBusinessDate),
			tenantId,
			lockedOrder.getStoreId(),
			lockedOrder.getId(),
			cmd.ruleVersion(),
			balancedDraft.entryType().name(),
			cmd.originalEntryId(),
			cmd.ledgerIdemKey(),
			balancedDraft.totalDebitKrw(),
			balancedDraft.totalCreditKrw(),
			balancedDraft.description(),
			now
		);
		ledgerEntryRepository.save(header);

		List<LedgerLineEntity> lines = balancedDraft.lines().stream()
			.map(line -> new LedgerLineEntity(
				new LedgerLineId(UUID.randomUUID(), refundBusinessDate),
				tenantId,
				entryId,
				line.lineNo(),
				line.entrySide().name(),
				line.accountCode(),
				line.accountName(),
				line.amountKrw(),
				line.memo(),
				now
			))
			.toList();
		ledgerLineRepository.saveAll(lines);

		UUID voucherId = UUID.randomUUID();
		String voucherIdemKey = "VCH:" + cmd.ledgerIdemKey();
		AccountingVoucherEntity voucher = new AccountingVoucherEntity(
			voucherId,
			tenantId,
			refundBusinessDate,
			entryId,
			voucherIdemKey,
			DEFAULT_ERP_PROVIDER,
			VoucherStatus.PENDING.name(),
			null,
			0,
			null,
			null,
			now,
			now
		);
		voucherJpaRepository.save(voucher);

		String outboxPayload = objectMapper.writeValueAsString(Map.of(
			"voucherId", voucherId.toString(),
			"tenantId", tenantId.toString(),
			"ledgerEntryId", entryId.toString(),
			"businessDate", refundBusinessDate.toString()
		));
		OutboxEventEntity outbox = new OutboxEventEntity(
			UUID.randomUUID(),
			tenantId,
			"ACCOUNTING_VOUCHER",
			voucherId,
			"VOUCHER_CREATED",
			VOUCHER_TOPIC,
			outboxPayload,
			OutboxStatus.PENDING.name(),
			0,
			now,
			null,
			null,
			now
		);
		outboxEventJpaRepository.save(outbox);

		OrderRefundEventEntity refundEvent = new OrderRefundEventEntity(
			UUID.randomUUID(),
			tenantId,
			lockedOrder.getId(),
			lockedOrder.getStoreId(),
			refundBusinessDate,
			lockedOrder.getBusinessDate(),
			cmd.refundAmountKrw(),
			cmd.goodsRefundKrw(),
			cmd.deliveryRefundKrw(),
			cmd.ledgerIdemKey(),
			now
		);
		orderRefundEventJpaRepository.save(refundEvent);

		lockedOrder.applyPartialRefund(cmd.refundAmountKrw(), OrderStatus.fromCode(cmd.newOrderStatus()), now);
		orderJpaRepository.saveAndFlush(lockedOrder);

		upsertDailySettlementRefundDelta(tenantId, lockedOrder, cmd);

		return new PersistedPartialRefund(entryId, voucherId);
	}

	private List<SettlementCalculationResult.LedgerLineDraft> buildPartialRefundLineDrafts(
		PartialRefundPersistenceCommand cmd
	) {
		List<SettlementCalculationResult.LedgerLineDraft> lines = new ArrayList<>();
		short lineNo = 1;
		String lineMemo = cmd.lineMemo();

		if (cmd.refundSupplyKrw() > 0L) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				lineNo++, EntrySide.DEBIT, cmd.allowanceAccountCode(), "매출환입(부분환불)", cmd.refundSupplyKrw(), lineMemo
			));
		}
		if (cmd.refundVatKrw() > 0L) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				lineNo++, EntrySide.DEBIT, cmd.vatPayableAccountCode(), "부가세예수금(부분환불)", cmd.refundVatKrw(), lineMemo
			));
		}
		if (cmd.deliveryRefundKrw() > 0L) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				lineNo++, EntrySide.DEBIT, cmd.deliveryFeePayableAccountCode(), "미지급금(배달대행비환불)", cmd.deliveryRefundKrw(), lineMemo
			));
		}
		long creditReceivableKrw = Math.min(cmd.refundAmountKrw(), Math.max(0L, cmd.remainingPositiveReceivableKrw()));
		long creditPayableOverflowKrw = Math.subtractExact(cmd.refundAmountKrw(), creditReceivableKrw);
		if (creditReceivableKrw > 0L) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				lineNo++, EntrySide.CREDIT, cmd.receivableAccountCode(), "외상매출금(플랫폼)", creditReceivableKrw, lineMemo
			));
		}
		if (creditPayableOverflowKrw > 0L) {
			lines.add(new SettlementCalculationResult.LedgerLineDraft(
				lineNo,
				EntrySide.CREDIT,
				com.settlebook.api.settlement.engine.SettlementCalculationEngine.PLATFORM_PAYABLE_ACCOUNT_CODE,
				"배달플랫폼 정산 미지급금(환불초과)",
				creditPayableOverflowKrw,
				lineMemo
			));
		}
		return lines;
	}

	private void upsertDailySettlementRefundDelta(
		UUID tenantId,
		NormalizedOrderEntity lockedOrder,
		PartialRefundPersistenceCommand cmd
	) {
		OffsetDateTime nowUtc = OffsetDateTime.ofInstant(cmd.now(), ZoneOffset.UTC);
		int cancelledDelta = OrderStatus.CANCELLED.name().equals(cmd.newOrderStatus()) ? 1 : 0;
		dsl.insertInto(DAILY_STORE_SETTLEMENTS)
			.set(DAILY_STORE_SETTLEMENTS.ID, UUID.randomUUID())
			.set(DAILY_STORE_SETTLEMENTS.TENANT_ID, tenantId)
			.set(DAILY_STORE_SETTLEMENTS.STORE_ID, lockedOrder.getStoreId())
			.set(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE, cmd.refundBusinessDate())
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE, lockedOrder.getPlatformCode())
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, 0)
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, cancelledDelta)
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, -cmd.goodsRefundKrw())
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, -cmd.deliveryRefundKrw())
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, -cmd.refundVatKrw())
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, -cmd.goodsRefundKrw())
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, nowUtc)
			.onConflict(
				DAILY_STORE_SETTLEMENTS.TENANT_ID,
				DAILY_STORE_SETTLEMENTS.STORE_ID,
				DAILY_STORE_SETTLEMENTS.BUSINESS_DATE,
				DAILY_STORE_SETTLEMENTS.PLATFORM_CODE
			)
			.doUpdate()
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT.plus(cancelledDelta))
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW.minus(cmd.goodsRefundKrw()))
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW.minus(cmd.deliveryRefundKrw()))
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW.minus(cmd.refundVatKrw()))
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW.minus(cmd.goodsRefundKrw()))
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, nowUtc)
			.execute();
	}

	record PartialRefundPersistenceCommand(
		NormalizedOrderEntity lockedOrder,
		String newOrderStatus,
		LocalDate refundBusinessDate,
		int ruleVersion,
		@Nullable UUID originalEntryId,
		String ledgerIdemKey,
		long refundAmountKrw,
		long goodsRefundKrw,
		long refundSupplyKrw,
		long refundVatKrw,
		long deliveryRefundKrw,
		String allowanceAccountCode,
		String vatPayableAccountCode,
		String deliveryFeePayableAccountCode,
		String receivableAccountCode,
		long remainingPositiveReceivableKrw,
		String description,
		String lineMemo,
		Instant now
	) {
	}

	record OriginalOrderLedgerMeta(UUID entryId, int ruleVersion) {
	}

	record PersistedPartialRefund(UUID ledgerEntryId, UUID voucherId) {
	}
}
