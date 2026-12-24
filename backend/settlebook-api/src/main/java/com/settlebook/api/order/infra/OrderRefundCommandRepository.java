// ---
// title: settlebook-api/order/infra/OrderRefundCommandRepository
// description: '부분 환불의 비관적 잠금·원장·전표·아웃박스·환불 이벤트·주문 상태 전이를 JPA로 원자 저장하는 쓰기 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 부분 환불의 단건 비관적 잠금과 불변 원장·전표·아웃박스·환불 이벤트 쓰기를 jOOQ 읽기 경로와 분리해
//   순수 JPA 쓰기 경계를 명확히 유지하고 메서드 길이를 줄여야 한다.
// [동작] 매장·주문 잠금, 멱등 원장/전표 조회, 원 분개 메타 조회를 제공하고, 부분 환불 원장·분개·전표·아웃박스·
//   환불 이벤트·주문 상태 갱신을 단계별 헬퍼로 단일 트랜잭션에 원자 저장한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest 및 Slice1And2ConcurrencyStressIntegrationTest로 검증한다.
// [한계] 일별 정산 프로젝션 차감 업서트는 OrderRefundQueryRepository가 담당한다.

package com.settlebook.api.order.infra;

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
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.order.application.PartialRefundLedgerLineBuilder;
import com.settlebook.api.order.application.PartialRefundPersistenceCommand;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * Pure Spring Data JPA write-side adapter for pessimistic-locked partial refund posting.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class OrderRefundCommandRepository {

	static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final StoreRepository storeRepository;
	private final NormalizedOrderJpaRepository orderJpaRepository;
	private final OrderRefundEventJpaRepository orderRefundEventJpaRepository;
	private final LedgerEntryRepository ledgerEntryRepository;
	private final LedgerLineRepository ledgerLineRepository;
	private final AccountingVoucherJpaRepository voucherJpaRepository;
	private final OutboxEventJpaRepository outboxEventJpaRepository;
	private final ObjectMapper objectMapper;

	public void lockStoreForNoKeyUpdate(UUID storeId) {
		storeRepository.findForUpdateById(storeId);
	}

	public Optional<NormalizedOrderEntity> findOrderForUpdate(UUID orderId) {
		return orderJpaRepository.findForUpdateById(orderId);
	}

	public Optional<LedgerEntryEntity> findExistingRefundLedger(UUID tenantId, String ledgerIdemKey) {
		return ledgerEntryRepository.findFirstByTenantIdAndIdempotencyKey(tenantId, ledgerIdemKey);
	}

	public Optional<AccountingVoucherEntity> findExistingVoucher(UUID tenantId, String voucherIdemKey) {
		return voucherJpaRepository.findByTenantIdAndIdempotencyKey(tenantId, voucherIdemKey);
	}

	public Optional<OriginalOrderLedgerMeta> findOriginalOrderLedgerMeta(UUID orderId, LocalDate orderBusinessDate) {
		return ledgerEntryRepository
			.findByOrderIdAndIdBusinessDateAndEntryType(orderId, orderBusinessDate, EntryType.ORIGINAL.name())
			.map(entry -> new OriginalOrderLedgerMeta(entry.getId().getId(), entry.getRuleVersion()));
	}

	public PersistedPartialRefund persistPartialRefundEntities(PartialRefundPersistenceCommand command) {
		UUID entryId = persistLedgerEntryAndLines(command);
		UUID voucherId = persistVoucherAndOutbox(command, entryId);
		persistRefundEventAndUpdateOrder(command);
		return new PersistedPartialRefund(entryId, voucherId);
	}

	private UUID persistLedgerEntryAndLines(PartialRefundPersistenceCommand command) {
		NormalizedOrderEntity lockedOrder = command.lockedOrder();
		UUID tenantId = lockedOrder.getTenantId();
		UUID entryId = UUID.randomUUID();
		LocalDate refundBusinessDate = command.refundBusinessDate();
		Instant now = command.now();

		List<SettlementCalculationResult.LedgerLineDraft> lineDrafts = PartialRefundLedgerLineBuilder.buildLines(command);
		SettlementCalculationResult.LedgerDraft balancedDraft = SettlementCalculationResult.LedgerDraft.balanced(
			refundBusinessDate,
			EntryType.ADJUSTMENT,
			command.description(),
			lineDrafts
		);

		LedgerEntryEntity header = new LedgerEntryEntity(
			new LedgerEntryId(entryId, refundBusinessDate),
			tenantId,
			lockedOrder.getStoreId(),
			lockedOrder.getId(),
			command.ruleVersion(),
			balancedDraft.entryType().name(),
			command.originalEntryId(),
			command.ledgerIdemKey(),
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
		return entryId;
	}

	private UUID persistVoucherAndOutbox(PartialRefundPersistenceCommand command, UUID entryId) {
		UUID tenantId = command.lockedOrder().getTenantId();
		LocalDate refundBusinessDate = command.refundBusinessDate();
		Instant now = command.now();
		UUID voucherId = UUID.randomUUID();

		AccountingVoucherEntity voucher = new AccountingVoucherEntity(
			voucherId,
			tenantId,
			refundBusinessDate,
			entryId,
			"VCH:" + command.ledgerIdemKey(),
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
		return voucherId;
	}

	private void persistRefundEventAndUpdateOrder(PartialRefundPersistenceCommand command) {
		NormalizedOrderEntity lockedOrder = command.lockedOrder();
		OrderRefundEventEntity refundEvent = new OrderRefundEventEntity(
			UUID.randomUUID(),
			lockedOrder.getTenantId(),
			lockedOrder.getId(),
			lockedOrder.getStoreId(),
			command.refundBusinessDate(),
			lockedOrder.getBusinessDate(),
			command.refundAmountKrw(),
			command.goodsRefundKrw(),
			command.deliveryRefundKrw(),
			command.ledgerIdemKey(),
			command.now()
		);
		orderRefundEventJpaRepository.save(refundEvent);

		lockedOrder.applyPartialRefund(
			command.refundAmountKrw(),
			OrderStatus.fromCode(command.newOrderStatus()),
			command.now()
		);
		orderJpaRepository.saveAndFlush(lockedOrder);
	}

	public record OriginalOrderLedgerMeta(UUID entryId, int ruleVersion) {
	}

	public record PersistedPartialRefund(UUID ledgerEntryId, UUID voucherId) {
	}
}
