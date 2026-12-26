// ---
// title: settlebook-api/test/DomainModelInvariantTest
// description: '공유 커널 값 객체, 전략 다형성, 도메인 모델(원장·전표·아웃박스·주문·3자 대사)의 불변식과 상태 전이 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-26'
// ---
// [왜] 영속성·스프링 컨텍스트 없이 순수 자바만으로 풍부한 도메인 객체가 스스로 불변식과 상태 전이 규칙을 지키는지 즉각 검증하고,
//   PIT 변이 테스트 및 JaCoCo 분기 커버리지(80%+) 기준에서 경계 조건·부정 분기·복원 경로의 빈틈을 제거한다.
// [동작] 공유 커널 8종, 반올림·로열티 1급 전략 6종, AccountingVoucher·OutboxMessage·NormalizedOrder·DailySettlementDelta·
//   ReconciliationSnapshot의 정상·경계·예외 분기와 복원(reconstitute) 불변식을 검증한다.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check pitest, 2026-12-14).
// [한계] 동시성 데이터베이스 잠금(FOR UPDATE SKIP LOCKED)과 PostgreSQL 지연 제약 트리거는 M1~M4·ConcurrencyStress 통합 테스트에서 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.ingestion.domain.DailySettlementDelta;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.domain.NormalizedOrder;
import com.settlebook.api.kernel.BasisPoints;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.ReconciliationStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.outbox.domain.OutboxMessage;
import com.settlebook.api.reconciliation.domain.ReconciliationSnapshot;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.CeilKrwRoundingStrategy;
import com.settlebook.api.settlement.domain.rule.FixedPerOrderRoyaltyStrategy;
import com.settlebook.api.settlement.domain.rule.FlatRateRoyaltyStrategy;
import com.settlebook.api.settlement.domain.rule.FloorKrwRoundingStrategy;
import com.settlebook.api.settlement.domain.rule.HalfUpRoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.domain.rule.TieredProgressiveRoyaltyStrategy;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Pure zero-Spring, zero-DB unit tests verifying Domain Model invariants, Shared Kernel value objects,
 * and first-class strategy boundaries (also driving L8 PIT mutation & L9 JaCoCo branch gates).
 */
class DomainModelInvariantTest {

	@Test
	void sharedKernelValueObjectsAndEnumsEnforceAllBoundariesAndParsing() {
		assertThat(MoneyKrw.of(0L)).isSameAs(MoneyKrw.ZERO);
		assertThat(MoneyKrw.ZERO.isZero()).isTrue();
		assertThat(MoneyKrw.ZERO.isPositive()).isFalse();
		assertThat(MoneyKrw.ZERO.isNegative()).isFalse();
		assertThat(MoneyKrw.ZERO.abs()).isEqualTo(MoneyKrw.ZERO);
		assertThat(MoneyKrw.of(-500L).abs()).isEqualTo(MoneyKrw.of(500L));
		assertThat(MoneyKrw.of(500L).abs()).isEqualTo(MoneyKrw.of(500L));
		assertThat(MoneyKrw.of(500L).isNegative()).isFalse();
		assertThat(MoneyKrw.of(500L).isZero()).isFalse();
		assertThat(MoneyKrw.of(10_000L).plus(MoneyKrw.of(2_500L))).isEqualTo(MoneyKrw.of(12_500L));
		assertThat(MoneyKrw.of(3_000L).minus(MoneyKrw.of(5_000L)).isNegative()).isTrue();
		assertThat(MoneyKrw.of(100L).min(MoneyKrw.of(100L))).isEqualTo(MoneyKrw.of(100L));
		assertThat(MoneyKrw.of(100L).min(MoneyKrw.of(200L))).isEqualTo(MoneyKrw.of(100L));
		assertThat(MoneyKrw.of(200L).min(MoneyKrw.of(100L))).isEqualTo(MoneyKrw.of(100L));
		assertThat(MoneyKrw.of(100L).max(MoneyKrw.of(100L))).isEqualTo(MoneyKrw.of(100L));
		assertThat(MoneyKrw.of(100L).max(MoneyKrw.of(200L))).isEqualTo(MoneyKrw.of(200L));
		assertThat(MoneyKrw.of(200L).max(MoneyKrw.of(100L))).isEqualTo(MoneyKrw.of(200L));
		assertThat(MoneyKrw.of(100L).compareTo(MoneyKrw.of(200L))).isNegative();
		assertThat(MoneyKrw.of(200L).compareTo(MoneyKrw.of(100L))).isPositive();
		assertThat(MoneyKrw.of(100L).compareTo(MoneyKrw.of(100L))).isZero();
		assertThat(MoneyKrw.positive(1L, "amt")).isEqualTo(MoneyKrw.of(1L));
		assertThat(MoneyKrw.nonNegative(0L, "amt")).isEqualTo(MoneyKrw.ZERO);
		assertThatThrownBy(() -> MoneyKrw.nonNegative(-1L, "gross")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> MoneyKrw.positive(0L, "lineAmount")).isInstanceOf(IllegalArgumentException.class);

		assertThat(BasisPoints.of(0)).isSameAs(BasisPoints.ZERO);
		assertThat(BasisPoints.of(10_000)).isSameAs(BasisPoints.FULL);
		assertThat(BasisPoints.ZERO.isZero()).isTrue();
		assertThat(BasisPoints.of(680).isZero()).isFalse();
		assertThat(BasisPoints.of(680).value()).isEqualTo(680);
		assertThatThrownBy(() -> BasisPoints.of(-1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BasisPoints.of(10_001)).isInstanceOf(IllegalArgumentException.class);

		assertThat(EntrySide.DEBIT.flip()).isEqualTo(EntrySide.CREDIT);
		assertThat(EntrySide.CREDIT.flip()).isEqualTo(EntrySide.DEBIT);
		assertThat(EntrySide.DEBIT.signed(MoneyKrw.of(500L))).isEqualTo(MoneyKrw.of(500L));
		assertThat(EntrySide.CREDIT.signed(MoneyKrw.of(500L))).isEqualTo(MoneyKrw.of(-500L));
		assertThat(EntrySide.fromCode(" debit ")).isEqualTo(EntrySide.DEBIT);
		assertThatThrownBy(() -> EntrySide.fromCode(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> EntrySide.fromCode("  ")).isInstanceOf(IllegalArgumentException.class);

		assertThat(EntryType.ORIGINAL.netSign()).isEqualTo(1);
		assertThat(EntryType.ADJUSTMENT.netSign()).isEqualTo(1);
		assertThat(EntryType.REVERSAL.netSign()).isEqualTo(-1);
		assertThat(EntryType.ORIGINAL.isReversal()).isFalse();
		assertThat(EntryType.REVERSAL.isReversal()).isTrue();
		assertThat(EntryType.ORIGINAL.applySign(MoneyKrw.of(1_000L))).isEqualTo(MoneyKrw.of(1_000L));
		assertThat(EntryType.REVERSAL.applySign(MoneyKrw.of(1_000L))).isEqualTo(MoneyKrw.of(-1_000L));
		assertThat(EntryType.fromCode("reversal")).isEqualTo(EntryType.REVERSAL);
		assertThatThrownBy(() -> EntryType.fromCode(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> EntryType.fromCode("")).isInstanceOf(IllegalArgumentException.class);

		assertThat(VoucherStatus.SENT.isSent()).isTrue();
		assertThat(VoucherStatus.SENT.isReplayable()).isFalse();
		assertThat(VoucherStatus.PENDING.isReplayable()).isTrue();
		assertThat(VoucherStatus.FAILED.isReplayable()).isTrue();
		assertThat(VoucherStatus.DEAD_LETTER.isReplayable()).isTrue();
		assertThat(VoucherStatus.fromCode("failed")).isEqualTo(VoucherStatus.FAILED);
		assertThatThrownBy(() -> VoucherStatus.fromCode(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> VoucherStatus.fromCode(" ")).isInstanceOf(IllegalArgumentException.class);

		assertThat(OutboxStatus.fromCode("published")).isEqualTo(OutboxStatus.PUBLISHED);
		assertThatThrownBy(() -> OutboxStatus.fromCode(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> OutboxStatus.fromCode("")).isInstanceOf(IllegalArgumentException.class);

		assertThat(OrderStatus.COMPLETED.isCancelled()).isFalse();
		assertThat(OrderStatus.CANCELLED.isCancelled()).isTrue();
		assertThat(OrderStatus.fromCode("completed")).isEqualTo(OrderStatus.COMPLETED);
		assertThatThrownBy(() -> OrderStatus.fromCode(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> OrderStatus.fromCode(" ")).isInstanceOf(IllegalArgumentException.class);

		assertThat(ReconciliationStatus.MATCHED.isMismatched()).isFalse();
		assertThat(ReconciliationStatus.MISMATCHED.isMismatched()).isTrue();
	}

	@Test
	void roundingAndRoyaltyStrategiesHandleExactMultiplesZeroAndInvalidFractions() {
		RoundingStrategy ceil = new CeilKrwRoundingStrategy();
		RoundingStrategy floor = new FloorKrwRoundingStrategy();
		RoundingStrategy halfUp = new HalfUpRoundingStrategy();

		// Exact multiples must NOT over-round under CEIL_KRW: 100 / 10 == 10, 101 / 10 == 11
		assertThat(ceil.divideToKrw(100L, 10L)).isEqualTo(10L);
		assertThat(ceil.divideToKrw(101L, 10L)).isEqualTo(11L);
		assertThat(ceil.divideToKrw(0L, 10L)).isEqualTo(0L);
		assertThat(floor.divideToKrw(109L, 10L)).isEqualTo(10L);
		assertThat(halfUp.divideToKrw(105L, 10L)).isEqualTo(11L);
		assertThat(halfUp.divideToKrw(104L, 10L)).isEqualTo(10L);

		// applyBps boundary conditions (0 base, 0 bps, MoneyKrw overload)
		assertThat(halfUp.applyBps(0L, 500)).isEqualTo(0L);
		assertThat(halfUp.applyBps(10_000L, 0)).isEqualTo(0L);
		assertThat(halfUp.applyBps(MoneyKrw.ZERO, BasisPoints.of(500))).isEqualTo(MoneyKrw.ZERO);
		assertThat(halfUp.applyBps(MoneyKrw.of(10_000L), BasisPoints.ZERO)).isEqualTo(MoneyKrw.ZERO);
		assertThat(halfUp.applyBps(MoneyKrw.of(10_000L), BasisPoints.of(680))).isEqualTo(MoneyKrw.of(680L));

		for (RoundingStrategy s : List.of(ceil, floor, halfUp)) {
			assertThatThrownBy(() -> s.divideToKrw(-1L, 10L)).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> s.divideToKrw(10L, 0L)).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> s.divideToKrw(10L, -5L)).isInstanceOf(IllegalArgumentException.class);
		}

		// Fixed per order & Tiered progressive boundary at 0 base and exact tier cap
		FixedPerOrderRoyaltyStrategy fixed = new FixedPerOrderRoyaltyStrategy();
		SettlementRuleSpec.RoyaltyPolicy fixedPol = new SettlementRuleSpec.RoyaltyPolicy(
			SettlementRuleSpec.RoyaltyType.FIXED_PER_ORDER, 0, 500L, true, List.of(), 0
		);
		assertThat(fixed.calculateRoyaltyKrw(0L, 0L, fixedPol, halfUp)).isEqualTo(0L);
		assertThat(fixed.calculateRoyaltyKrw(1L, 0L, fixedPol, halfUp)).isEqualTo(500L);

		TieredProgressiveRoyaltyStrategy tiered = new TieredProgressiveRoyaltyStrategy();
		SettlementRuleSpec.RoyaltyPolicy tieredPol = new SettlementRuleSpec.RoyaltyPolicy(
			SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE, 0, 0L, true,
			List.of(new SettlementRuleSpec.RoyaltyTier(10_000L, 200)), 500
		);
		assertThat(tiered.calculateRoyaltyKrw(0L, 0L, tieredPol, halfUp)).isEqualTo(0L);
		assertThat(tiered.calculateRoyaltyKrw(5_000L, 10_000L, tieredPol, halfUp)).isEqualTo(250L);
		assertThat(tiered.calculateRoyaltyKrw(10_000L, 0L, tieredPol, halfUp)).isEqualTo(200L);
	}

	@Test
	void accountingVoucherEncapsulatesLifecycleReconstitutionAndGuards() {
		UUID id = UUID.randomUUID();
		UUID tenantId = UUID.randomUUID();
		UUID entryId = UUID.randomUUID();
		LocalDate bizDate = LocalDate.of(2026, 12, 14);
		OffsetDateTime t0 = OffsetDateTime.of(2026, 12, 14, 1, 0, 0, 0, ZoneOffset.UTC);

		AccountingVoucher voucher = AccountingVoucher.createPending(
			id, tenantId, bizDate, entryId, "VCH:ORIG:BM:1", "ERP_SIM", t0
		);
		assertThat(voucher.id()).isEqualTo(id);
		assertThat(voucher.tenantId()).isEqualTo(tenantId);
		assertThat(voucher.businessDate()).isEqualTo(bizDate);
		assertThat(voucher.ledgerEntryId()).isEqualTo(entryId);
		assertThat(voucher.idempotencyKey()).isEqualTo("VCH:ORIG:BM:1");
		assertThat(voucher.erpProvider()).isEqualTo("ERP_SIM");
		assertThat(voucher.externalVoucherNo()).isNull();
		assertThat(voucher.sentAt()).isNull();
		assertThat(voucher.updatedAt()).isEqualTo(t0);
		assertThat(voucher.isAlreadySent()).isFalse();
		assertThat(voucher.isReplayable()).isTrue();

		// Failure threshold: 1, 2 -> FAILED; 3 (== maxAttempts=3) -> DEAD_LETTER
		voucher.recordDispatchFailure("", 3, t0.plusSeconds(10));
		assertThat(voucher.status()).isEqualTo(VoucherStatus.FAILED);
		assertThat(voucher.lastError()).isEqualTo("UNKNOWN_ERROR");
		assertThat(voucher.attemptCount()).isEqualTo(1);

		voucher.recordDispatchFailure("HTTP 503", 3, t0.plusSeconds(20));
		assertThat(voucher.status()).isEqualTo(VoucherStatus.FAILED);
		assertThat(voucher.updatedAt()).isEqualTo(t0.plusSeconds(20));

		voucher.recordDispatchFailure("x".repeat(1001), 3, t0.plusSeconds(30));
		assertThat(voucher.status()).isEqualTo(VoucherStatus.DEAD_LETTER);
		assertThat(voucher.attemptCount()).isEqualTo(3);
		assertThat(voucher.lastError()).hasSize(1000);

		// Replay succeeds -> SENT, clears lastError, no longer replayable, idempotent second markSent
		OffsetDateTime sentAt = t0.plusSeconds(60);
		voucher.markSent("ERP-20261214-000001", sentAt);
		assertThat(voucher.isAlreadySent()).isTrue();
		assertThat(voucher.isReplayable()).isFalse();
		assertThat(voucher.externalVoucherNo()).isEqualTo("ERP-20261214-000001");
		assertThat(voucher.sentAt()).isEqualTo(sentAt);
		assertThat(voucher.lastError()).isNull();
		assertThat(voucher.attemptCount()).isEqualTo(4);

		voucher.markSent("ERP-IGNORED", sentAt.plusSeconds(10));
		assertThat(voucher.externalVoucherNo()).isEqualTo("ERP-20261214-000001");
		assertThat(voucher.attemptCount()).isEqualTo(4);

		// Reconstitution round-trip preserves exact fields
		AccountingVoucher reconstituted = AccountingVoucher.reconstitute(
			new AccountingVoucher.AccountingVoucherSnapshot(
				id, tenantId, bizDate, entryId, "VCH:ORIG:BM:1", "ERP_SIM",
				VoucherStatus.SENT, "ERP-20261214-000001", 4, null, sentAt, sentAt
			)
		);
		assertThat(reconstituted.isAlreadySent()).isTrue();
		assertThat(reconstituted.externalVoucherNo()).isEqualTo("ERP-20261214-000001");

		assertThatThrownBy(() -> voucher.recordDispatchFailure("late", 3, t0.plusSeconds(70)))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AccountingVoucher.createPending(id, tenantId, bizDate, entryId, "VCH:2", "ERP_SIM", t0)
			.recordDispatchFailure("err", 0, t0))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void outboxMessageComputesExponentialBackoffReconstitutionAndDeadLettersAtRetryLimit() {
		UUID id = UUID.randomUUID();
		UUID tenantId = UUID.randomUUID();
		OffsetDateTime t0 = OffsetDateTime.of(2026, 12, 14, 1, 0, 0, 0, ZoneOffset.UTC);
		OutboxMessage msg = OutboxMessage.reconstitute(
			id, tenantId, OutboxStatus.PENDING, 0, t0, null, null
		);
		assertThat(msg.id()).isEqualTo(id);
		assertThat(msg.tenantId()).isEqualTo(tenantId);
		assertThat(msg.isDeadLetter()).isFalse();
		assertThat(msg.publishedAt()).isNull();
		assertThat(OutboxMessage.computeExponentialBackoff(1)).isEqualTo(Duration.ofSeconds(10));

		// Retry 1 -> +10s, Retry 2 -> +20s, Retry 3 (== maxRetries=3) -> DEAD_LETTER
		msg.recordPublishFailure("e".repeat(1001), 3, t0);
		assertThat(msg.status()).isEqualTo(OutboxStatus.PENDING);
		assertThat(msg.isDeadLetter()).isFalse();
		assertThat(msg.lastError()).hasSize(1000);
		assertThat(msg.nextAttemptAt()).isEqualTo(t0.plusSeconds(10));

		msg.recordPublishFailure("PubSub unavailable", 3, t0);
		assertThat(msg.status()).isEqualTo(OutboxStatus.PENDING);
		assertThat(msg.nextAttemptAt()).isEqualTo(t0.plusSeconds(20));

		msg.recordPublishFailure("PubSub unavailable", 3, t0);
		assertThat(msg.isDeadLetter()).isTrue();
		assertThat(msg.retryCount()).isEqualTo(3);

		OffsetDateTime pubAt = t0.plusMinutes(5);
		msg.markPublished(pubAt);
		assertThat(msg.status()).isEqualTo(OutboxStatus.PUBLISHED);
		assertThat(msg.isDeadLetter()).isFalse();
		assertThat(msg.publishedAt()).isEqualTo(pubAt);
		assertThat(msg.lastError()).isNull();

		assertThatThrownBy(() -> msg.recordPublishFailure("late", 3, pubAt))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> OutboxMessage.reconstitute(id, tenantId, OutboxStatus.PENDING, 0, t0, null, null)
			.recordPublishFailure("err", 0, t0))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void normalizedOrderAndLedgerDraftCollaborateCleanlyForCancellationReversal() {
		SettlementCalculationEngine engine = new SettlementCalculationEngine(
			new RoundingStrategyRegistry(),
			new RoyaltyStrategyRegistry()
		);
		SettlementRuleSpec rule = new SettlementRuleSpec(
			0,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		Instant orderedAt = Instant.parse("2026-12-14T02:00:00Z");
		OffsetDateTime now = OffsetDateTime.ofInstant(orderedAt, ZoneOffset.UTC);

		NormalizedDeliveryCommand cmd = new NormalizedDeliveryCommand(
			"BAEMIN_SIM", "evt-1", NormalizedDeliveryCommand.EventType.ORDER_COMPLETED,
			"CK-GANGNAM", "ORD-1",
			orderedAt, 30_000L, 3_000L, 0L, 1_000L, 500L, 0L, 0L
		);
		SettlementCalculationResult calc = engine.calculate(
			new SettlementOrderInput("BAEMIN_SIM", "ORD-1", orderedAt, 30_000L, 3_000L, 0L, 1_000L, 500L, 0L, 0L, 0L),
			rule, 1
		);

		UUID orderId = UUID.randomUUID();
		UUID tenantId = UUID.randomUUID();
		UUID storeId = UUID.randomUUID();
		UUID rawEventId = UUID.randomUUID();
		NormalizedOrder order = NormalizedOrder.createCompleted(
			new NormalizedOrder.OrderCreationContext(orderId, tenantId, storeId, rawEventId, calc.businessDate(), now),
			cmd,
			calc
		);
		assertThat(order.id()).isEqualTo(orderId);
		assertThat(order.tenantId()).isEqualTo(tenantId);
		assertThat(order.storeId()).isEqualTo(storeId);
		assertThat(order.rawEventId()).isEqualTo(rawEventId);
		assertThat(order.businessDate()).isEqualTo(calc.businessDate());
		assertThat(order.platformCode()).isEqualTo("BAEMIN_SIM");
		assertThat(order.externalOrderId()).isEqualTo("ORD-1");
		assertThat(order.orderedAt()).isEqualTo(orderedAt);
		assertThat(order.platformCoupon()).isEqualTo(MoneyKrw.ZERO);
		assertThat(order.vatExempt()).isEqualTo(MoneyKrw.ZERO);
		assertThat(order.createdAt()).isEqualTo(now);
		assertThat(order.updatedAt()).isEqualTo(now);
		assertThat(order.status()).isEqualTo(OrderStatus.COMPLETED);
		assertThat(order.isAlreadyCancelled()).isFalse();
		assertThat(order.netPayment()).isEqualTo(MoneyKrw.of(31_500L));

		// Reconstitution preserves all fields
		NormalizedOrder reconstituted = NormalizedOrder.reconstitute(new NormalizedOrder.NormalizedOrderSnapshot(
			orderId, tenantId, storeId, rawEventId, calc.businessDate(), "BAEMIN_SIM", "ORD-1",
			OrderStatus.COMPLETED, orderedAt,
			new NormalizedOrder.OrderMoneyAmounts(
				order.grossAmount(), order.deliveryFee(), order.platformCoupon(),
				order.hqCoupon(), order.storeCoupon(), order.vatExempt(), order.netPayment()
			),
			now, now
		));
		assertThat(reconstituted.netPayment()).isEqualTo(MoneyKrw.of(31_500L));

		DailySettlementDelta completedDelta = DailySettlementDelta.forCompletedOrder(calc);
		DailySettlementDelta cancelDelta = DailySettlementDelta.forCancelledOrder(order, calc.ledgerDraft(), rule.accounts());

		assertThat(completedDelta.grossDelta().plus(cancelDelta.grossDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(completedDelta.platformFeeDelta().plus(cancelDelta.platformFeeDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(completedDelta.royaltyDelta().plus(cancelDelta.royaltyDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(completedDelta.vatDelta().plus(cancelDelta.vatDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(completedDelta.netSettlementDelta().plus(cancelDelta.netSettlementDelta())).isEqualTo(MoneyKrw.ZERO);

		// Reversing a line with null memo stays safe
		var nullMemoLine = new SettlementCalculationResult.LedgerLineDraft((short) 1, EntrySide.DEBIT, "1080", "미수금", 100L, null);
		assertThat(nullMemoLine.flipForReversal().memo()).isEqualTo("역분개: ");

		// Constructor invariant guards on LedgerLineDraft and LedgerDraft
		LocalDate biz = LocalDate.of(2026, 12, 14);
		var validDebit = new SettlementCalculationResult.LedgerLineDraft((short) 1, EntrySide.DEBIT, "1080", "미수금", 1_000L, "d");
		var validCredit = new SettlementCalculationResult.LedgerLineDraft((short) 2, EntrySide.CREDIT, "4010", "매출", 1_000L, "c");
		var unbalancedCredit = new SettlementCalculationResult.LedgerLineDraft((short) 2, EntrySide.CREDIT, "4010", "매출", 900L, "c");

		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerLineDraft((short) 0, EntrySide.DEBIT, "1080", "미수금", 100L, "m"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerLineDraft((short) 1, EntrySide.DEBIT, null, "미수금", 100L, "m"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerLineDraft((short) 1, EntrySide.DEBIT, " ", "미수금", 100L, "m"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerLineDraft((short) 1, EntrySide.DEBIT, "1080", null, 100L, "m"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerLineDraft((short) 1, EntrySide.DEBIT, "1080", " ", 100L, "m"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerLineDraft((short) 1, EntrySide.DEBIT, "1080", "미수금", 0L, "m"))
			.isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerDraft(biz, EntryType.ORIGINAL, 1_000L, 1_000L, null, List.of(validDebit, validCredit)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerDraft(biz, EntryType.ORIGINAL, 1_000L, 1_000L, " ", List.of(validDebit, validCredit)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerDraft(biz, EntryType.ORIGINAL, 1_000L, 1_000L, "single", List.of(validDebit)))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerDraft(biz, EntryType.ORIGINAL, 1_000L, 900L, "unbal", List.of(validDebit, unbalancedCredit)))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerDraft(biz, EntryType.ORIGINAL, 999L, 1_000L, "hdr-mismatch-d", List.of(validDebit, validCredit)))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult.LedgerDraft(biz, EntryType.ORIGINAL, 1_000L, 999L, "hdr-mismatch-c", List.of(validDebit, validCredit)))
			.isInstanceOf(IllegalStateException.class);
		var validDraft = SettlementCalculationResult.LedgerDraft.balanced(biz, EntryType.ORIGINAL, "ok", List.of(validDebit, validCredit));
		assertThatThrownBy(() -> validDraft.reverse(biz, null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> validDraft.reverse(biz, " ")).isInstanceOf(IllegalArgumentException.class);

		order.cancel(now.plusMinutes(5));
		assertThat(order.isAlreadyCancelled()).isTrue();
		assertThat(order.updatedAt()).isEqualTo(now.plusMinutes(5));
		assertThatThrownBy(() -> order.cancel(now.plusMinutes(6))).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void reconciliationSnapshotEnforcesZeroDiscrepancyAndEachUnresolvedVoucherCategory() {
		UUID runId = UUID.randomUUID();
		UUID tenantId = UUID.randomUUID();
		LocalDate bizDate = LocalDate.of(2026, 12, 14);
		OffsetDateTime now = OffsetDateTime.of(2026, 12, 14, 3, 0, 0, 0, ZoneOffset.UTC);

		ReconciliationSnapshot matched = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(runId, tenantId, bizDate, now),
				new ReconciliationSnapshot.LedgerBookSummary(
					MoneyKrw.of(100_000L), MoneyKrw.of(100_000L),
					MoneyKrw.of(120_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(20_000L), MoneyKrw.ZERO
				),
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(120_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.of(20_000L),
					0, 0, 0, 0, 0
				)
			)
		);
		assertThat(matched.id()).isEqualTo(runId);
		assertThat(matched.tenantId()).isEqualTo(tenantId);
		assertThat(matched.businessDate()).isEqualTo(bizDate);
		assertThat(matched.status()).isEqualTo(ReconciliationStatus.MATCHED);
		assertThat(matched.isMismatched()).isFalse();
		assertThat(matched.platformNetTotal()).isEqualTo(MoneyKrw.of(100_000L));
		assertThat(matched.ledgerNetTotal()).isEqualTo(MoneyKrw.of(100_000L));
		assertThat(matched.erpVoucherNetTotal()).isEqualTo(MoneyKrw.of(100_000L));
		assertThat(matched.discrepancy()).isEqualTo(MoneyKrw.ZERO);
		assertThat(matched.executedAt()).isEqualTo(now);
		assertThat(matched.details())
			.containsEntry("ledgerPlatformNetTotalKrw", 100_000L)
			.containsEntry("platformVsLedgerDiscrepancyKrw", 0L)
			.containsEntry("ledgerVsErpDiscrepancyKrw", 0L)
			.containsEntry("ledgerOriginalKrw", 120_000L)
			.containsEntry("erpSentReversalKrw", 20_000L)
			.containsEntry("pendingVoucherCount", 0);

		// True 3-way check: platform vs ledger mismatch MUST flag MISMATCHED even when ledger == ERP and unresolved == 0
		ReconciliationSnapshot platformDiverged = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(UUID.randomUUID(), tenantId, bizDate, now),
				new ReconciliationSnapshot.LedgerBookSummary(
					MoneyKrw.of(105_000L), MoneyKrw.of(100_000L),
					MoneyKrw.of(100_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO
				),
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(100_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
					0, 0, 0, 0, 0
				)
			)
		);
		assertThat(platformDiverged.isMismatched()).isTrue();
		assertThat(platformDiverged.discrepancy()).isEqualTo(MoneyKrw.of(5_000L));
		assertThat(platformDiverged.details()).containsEntry("platformVsLedgerDiscrepancyKrw", 5_000L);

		// Each unresolved category (pending, failed, deadLetter) independently forces MISMATCHED
		ReconciliationSnapshot.LedgerBookSummary balancedBook = new ReconciliationSnapshot.LedgerBookSummary(
			MoneyKrw.of(100_000L), MoneyKrw.of(100_000L),
			MoneyKrw.of(100_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO
		);
		ReconciliationSnapshot withPending = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(UUID.randomUUID(), tenantId, bizDate, now),
				balancedBook,
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(100_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, 1, 1, 0, 0, 0
				)
			)
		);
		ReconciliationSnapshot withFailed = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(UUID.randomUUID(), tenantId, bizDate, now),
				balancedBook,
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(100_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, 0, 0, 1, 0, 0
				)
			)
		);
		ReconciliationSnapshot withDeadLetter = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(UUID.randomUUID(), tenantId, bizDate, now),
				balancedBook,
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(100_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, 0, 0, 0, 1, 0
				)
			)
		);
		assertThat(withPending.isMismatched()).isTrue();
		assertThat(withFailed.isMismatched()).isTrue();
		assertThat(withDeadLetter.isMismatched()).isTrue();

		// Unexplained ledger-vs-ERP drift MUST raise alertable LEDGER_ERP_AMOUNT_DRIFT even when 1 fresh pending voucher exists
		ReconciliationSnapshot maskedDriftCaught = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(UUID.randomUUID(), tenantId, bizDate, now),
				new ReconciliationSnapshot.LedgerBookSummary(
					MoneyKrw.of(110_000L), MoneyKrw.of(110_000L),
					MoneyKrw.of(110_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO
				),
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(50_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
					MoneyKrw.of(10_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
					1, 0, 0, 0, 0, 0
				)
			)
		);
		assertThat(maskedDriftCaught.reasonCode()).isEqualTo("LEDGER_ERP_AMOUNT_DRIFT");
		assertThat(maskedDriftCaught.alertable()).isTrue();
		assertThat(maskedDriftCaught.details()).containsEntry("unexplainedLedgerVsErpDriftKrw", 50_000L);

		// Dead-letter outbox event MUST raise alertable ERP_DISPATCH_FAILED immediately
		ReconciliationSnapshot deadLetterOutbox = ReconciliationSnapshot.evaluate(
			new ReconciliationSnapshot.ReconciliationEvaluationCommand(
				new ReconciliationSnapshot.ReconciliationScope(UUID.randomUUID(), tenantId, bizDate, now),
				balancedBook,
				new ReconciliationSnapshot.VoucherDispatchSummary(
					MoneyKrw.of(90_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
					MoneyKrw.of(10_000L), MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO, MoneyKrw.ZERO,
					1, 0, 0, 0, 1, 0
				)
			)
		);
		assertThat(deadLetterOutbox.reasonCode()).isEqualTo("ERP_DISPATCH_FAILED");
		assertThat(deadLetterOutbox.alertable()).isTrue();
		assertThat(deadLetterOutbox.details()).containsEntry("deadLetterOutboxCount", 1);
	}

	@Test
	void transientDeferralDoesNotConsumeAttemptsAndSettlementGuardsPreventLeaksAndCrashes() {
		OffsetDateTime now = OffsetDateTime.of(2026, 12, 14, 3, 0, 0, 0, ZoneOffset.UTC);
		AccountingVoucher voucher = AccountingVoucher.createPending(
			UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 14),
			UUID.randomUUID(), "VCH:DEFER:1", "ERP_SIM", now
		);
		for (int i = 0; i < 10; i++) {
			voucher.recordTransientDeferral("CIRCUIT_BREAKER_OPEN", now.plusSeconds(i));
		}
		assertThat(voucher.attemptCount()).isZero();
		assertThat(voucher.status()).isEqualTo(VoucherStatus.FAILED);
		assertThat(voucher.lastError()).isEqualTo("CIRCUIT_BREAKER_OPEN");
		voucher.recordTransientDeferral("   ", now.plusSeconds(11));
		assertThat(voucher.lastError()).isEqualTo("TRANSIENT_DEFERRED");
		voucher.recordTransientDeferral("X".repeat(1500), now.plusSeconds(12));
		assertThat(voucher.lastError()).hasSize(1000);
		voucher.markSent("ERP-OK-1", now.plusSeconds(13));
		assertThatThrownBy(() -> voucher.recordTransientDeferral("LATE", now.plusSeconds(14)))
			.isInstanceOf(IllegalStateException.class);

		SettlementCalculationEngine engine = new SettlementCalculationEngine(
			new RoundingStrategyRegistry(), new RoyaltyStrategyRegistry()
		);

		// FLOOR_KRW with 0% platform share and odd shared promo coupon (1,001 KRW) must NOT leak 1 KRW onto platform
		SettlementRuleSpec zeroPlatformShareRule = new SettlementRuleSpec(
			4, Map.of("baemin_sim", 0), false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 0, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.FLOOR_KRW, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		assertThat(zeroPlatformShareRule.platformCommissionBps()).containsKey("BAEMIN_SIM");

		SettlementOrderInput oddSharedOrder = new SettlementOrderInput(
			"BAEMIN_SIM", "ORD-ODD-1", Instant.parse("2026-12-14T03:00:00Z"),
			10_000L, 0L, 0L, 0L, 0L, 1_001L, 0L, 0L
		);
		var oddResult = engine.calculate(oddSharedOrder, zeroPlatformShareRule, 1);
		assertThat(oddResult.platformCouponKrw()).isZero();
		assertThat(oddResult.hqCouponKrw() + oddResult.storeCouponKrw()).isEqualTo(1_001L);

		// Valid 100%-merchant-coupon order with 0 fees & 0 delivery produces balanced memorandum ledger instead of crashing
		SettlementOrderInput fullCouponOrder = new SettlementOrderInput(
			"BAEMIN_SIM", "ORD-FULL-COUPON", Instant.parse("2026-12-14T03:00:00Z"),
			15_000L, 0L, 0L, 15_000L, 0L, 0L, 0L, 0L
		);
		var fullCouponResult = engine.calculate(fullCouponOrder, zeroPlatformShareRule, 1);
		assertThat(fullCouponResult.ledgerDraft().lines()).hasSize(2);
		assertThat(fullCouponResult.ledgerDraft().totalDebitKrw()).isEqualTo(15_000L);
		assertThat(fullCouponResult.ledgerDraft().totalCreditKrw()).isEqualTo(15_000L);

		// 64-bit signed overflow coupon bypass and duplicate royalty tiers are rejected
		assertThatThrownBy(() -> new SettlementOrderInput(
			"BAEMIN_SIM", "ORD-OVF", Instant.parse("2026-12-14T03:00:00Z"),
			10_000L, 0L, 0L, Long.MAX_VALUE, 1_000L, 0L, 0L, 0L
		)).isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(
			SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE, 0, 0L, true,
			List.of(
				new SettlementRuleSpec.RoyaltyTier(10_000_000L, 200),
				new SettlementRuleSpec.RoyaltyTier(10_000_000L, 300)
			),
			400
		)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void strategyRegistriesRejectDuplicateStrategyBeans() {
		assertThatThrownBy(() -> new RoyaltyStrategyRegistry(List.of(
			new FlatRateRoyaltyStrategy(), new FlatRateRoyaltyStrategy()
		))).isInstanceOf(IllegalStateException.class);

		assertThatThrownBy(() -> new RoundingStrategyRegistry(List.of(
			new HalfUpRoundingStrategy(), new HalfUpRoundingStrategy()
		))).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void contractGuardsAndSettlementRecordGuardsEnforceAllBoundaryInvariants() {
		// ContractGuards full boundary coverage (line, branch, PITest mutation kill)
		assertThat(ContractGuards.requireNonBlank("ok", "f")).isEqualTo("ok");
		assertThatThrownBy(() -> ContractGuards.requireNonBlank(null, "f")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> ContractGuards.requireNonBlank("   ", "f")).isInstanceOf(IllegalArgumentException.class);

		assertThat(ContractGuards.requireAllowed("A", java.util.Set.of("A", "B"), "f")).isEqualTo("A");
		assertThatThrownBy(() -> ContractGuards.requireAllowed("C", java.util.Set.of("A"), "f"))
			.isInstanceOf(IllegalArgumentException.class);

		assertThat(ContractGuards.requireNonNegative(0, "i")).isZero();
		assertThatThrownBy(() -> ContractGuards.requireNonNegative(-1, "i")).isInstanceOf(IllegalArgumentException.class);
		assertThat(ContractGuards.requireNonNegative(0L, "l")).isZero();
		assertThatThrownBy(() -> ContractGuards.requireNonNegative(-1L, "l")).isInstanceOf(IllegalArgumentException.class);

		assertThat(ContractGuards.requirePositive(1, "i")).isEqualTo(1);
		assertThatThrownBy(() -> ContractGuards.requirePositive(0, "i")).isInstanceOf(IllegalArgumentException.class);
		assertThat(ContractGuards.requirePositive(1L, "l")).isEqualTo(1L);
		assertThatThrownBy(() -> ContractGuards.requirePositive(0L, "l")).isInstanceOf(IllegalArgumentException.class);

		assertThat(ContractGuards.requireRange(0, 0, 10, "r")).isZero();
		assertThat(ContractGuards.requireRange(10, 0, 10, "r")).isEqualTo(10);
		assertThatThrownBy(() -> ContractGuards.requireRange(-1, 0, 10, "r")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> ContractGuards.requireRange(11, 0, 10, "r")).isInstanceOf(IllegalArgumentException.class);

		var mutableList = new java.util.ArrayList<String>();
		mutableList.add("x");
		var copyList = ContractGuards.immutableList(mutableList, "items");
		assertThat(copyList).containsExactly("x");
		assertThatThrownBy(() -> copyList.add("y")).isInstanceOf(UnsupportedOperationException.class);
		assertThatThrownBy(() -> ContractGuards.immutableList(null, "items")).isInstanceOf(IllegalArgumentException.class);
		var listWithNull = new java.util.ArrayList<String>();
		listWithNull.add(null);
		assertThatThrownBy(() -> ContractGuards.immutableList(listWithNull, "items")).isInstanceOf(IllegalArgumentException.class);

		var mutableMap = new java.util.LinkedHashMap<String, Object>();
		mutableMap.put("k", 1);
		var strictMap = ContractGuards.immutableMap(mutableMap, "m", false);
		assertThat(strictMap).containsEntry("k", 1);
		assertThatThrownBy(() -> strictMap.put("k2", 2)).isInstanceOf(UnsupportedOperationException.class);
		assertThatThrownBy(() -> ContractGuards.immutableMap(null, "m", false)).isInstanceOf(IllegalArgumentException.class);
		var mapBlankKey = new java.util.LinkedHashMap<String, Object>();
		mapBlankKey.put(" ", 1);
		assertThatThrownBy(() -> ContractGuards.immutableMap(mapBlankKey, "m", false)).isInstanceOf(IllegalArgumentException.class);
		var mapNullKey = new java.util.LinkedHashMap<String, Object>();
		mapNullKey.put(null, 1);
		assertThatThrownBy(() -> ContractGuards.immutableMap(mapNullKey, "m", false)).isInstanceOf(IllegalArgumentException.class);
		var mapNullVal = new java.util.LinkedHashMap<String, Object>();
		mapNullVal.put("k", null);
		assertThatThrownBy(() -> ContractGuards.immutableMap(mapNullVal, "m", false)).isInstanceOf(IllegalArgumentException.class);
		assertThat(ContractGuards.immutableMap(mapNullVal, "m", true)).containsEntry("k", null);

		// SettlementRuleSpec, CouponPolicy, RoyaltyTier, RoyaltyPolicy, AccountCodeMapping, SettlementCalculationResult guards
		var acc = SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault();
		var cp = new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY);
		var rp = new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0);
		assertThatThrownBy(() -> new SettlementRuleSpec(-1, Map.of("BAEMIN_SIM", 680), false, cp, rp, SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER, acc))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec(13, Map.of("BAEMIN_SIM", 680), false, cp, rp, SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER, acc))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec(4, Map.of("BAEMIN_SIM", 680), false, null, rp, SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER, acc))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec(4, Map.of("BAEMIN_SIM", 680), false, cp, null, SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER, acc))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec(4, Map.of("BAEMIN_SIM", 680), false, cp, rp, null, SettlementRuleSpec.VoucherGrouping.PER_ORDER, acc))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec(4, Map.of("BAEMIN_SIM", 680), false, cp, rp, SettlementRuleSpec.RoundingMode.HALF_UP, null, acc))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec(4, Map.of("BAEMIN_SIM", 680), false, cp, rp, SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER, null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.CouponPolicy(-1, 5_001, 5_000, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyTier(0L, 100)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyTier(100L, -1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyTier(100L, 5001)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(null, 0, 0L, true, List.of(), 0))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, -1, 0L, true, List.of(), 0))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 0, -1L, true, List.of(), 0))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 0, 10_000_001L, true, List.of(), 0))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 0, 0L, true, List.of(), 5001))
			.isInstanceOf(IllegalArgumentException.class);
		var tooManyTiers = java.util.stream.LongStream.rangeClosed(1, 21)
			.mapToObj(i -> new SettlementRuleSpec.RoyaltyTier(i * 1_000_000L, 100))
			.toList();
		assertThatThrownBy(() -> new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE, 0, 0L, true, tooManyTiers, 100))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.AccountCodeMapping(" ", "4010", "4020", "2550", "2510", "8310", "8320", "2520", "8331", "8332"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementRuleSpec.AccountCodeMapping(null, "4010", "4020", "2550", "2510", "8310", "8320", "2520", "8331", "8332"))
			.isInstanceOf(IllegalArgumentException.class);

		LocalDate biz = LocalDate.of(2026, 12, 17);
		var draft = SettlementCalculationResult.LedgerDraft.balanced(biz, EntryType.ORIGINAL, "desc", List.of(
			new SettlementCalculationResult.LedgerLineDraft((short) 1, EntrySide.DEBIT, "1080", "미수금", 1000L, null),
			new SettlementCalculationResult.LedgerLineDraft((short) 2, EntrySide.CREDIT, "4010", "매출", 1000L, "memo")
		));
		assertThatThrownBy(() -> new SettlementCalculationResult(null, 1, 1000L, 0L, 0L, 0L, 0L, 909L, 91L, 0L, 0L, 0L, 1000L, 1000L, draft))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult(biz, -1, 1000L, 0L, 0L, 0L, 0L, 909L, 91L, 0L, 0L, 0L, 1000L, 1000L, draft))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SettlementCalculationResult(biz, 1, 1000L, 0L, 0L, 0L, 0L, 909L, 91L, 0L, 0L, 0L, 1000L, 1000L, null))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
