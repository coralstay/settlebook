// ---
// title: settlebook-api/test/RichDomainModelTest
// description: '공유 커널 값 객체, 전략 다형성, 풍부한 도메인 집합 루트(원장·전표·아웃박스·주문·3자 대사)의 불변식과 상태 전이 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 영속성·스프링 컨텍스트 없이 순수 자바만으로 풍부한 도메인 객체가 스스로 불변식과 상태 전이 규칙을 지키는지 즉각 검증한다.
// [동작] 준비: MoneyKrw·BasisPoints·EntrySide·EntryType·LedgerDraft·AccountingVoucher·OutboxMessage·NormalizedOrder·ReconciliationSnapshot 구성 →
//   실행: 정상 상태 전이·역분개 상계·지수 백오프·사서함 격리·중복 전략 등록 거부 호출 →
//   단언: 도메인 불변식 일치 및 비정상 전이 시 예외 발생 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-14).
// [한계] 동시성 데이터베이스 잠금(FOR UPDATE SKIP LOCKED)과 PostgreSQL 지연 제약 트리거는 M1~M4 통합 테스트에서 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.ingestion.DailySettlementDelta;
import com.settlebook.api.ingestion.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.NormalizedOrder;
import com.settlebook.api.kernel.BasisPoints;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.ReconciliationStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.outbox.OutboxMessage;
import com.settlebook.api.reconciliation.ReconciliationSnapshot;
import com.settlebook.api.settlement.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.engine.SettlementOrderInput;
import com.settlebook.api.settlement.rule.FlatRateRoyaltyStrategy;
import com.settlebook.api.settlement.rule.HalfUpRoundingStrategy;
import com.settlebook.api.settlement.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.rule.RoyaltyStrategyRegistry;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.voucher.AccountingVoucher;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Pure zero-Spring, zero-DB unit tests verifying Rich Domain Models and Shared Kernel invariants.
 */
class RichDomainModelTest {

	@Test
	void sharedKernelValueObjectsAndEnumsEnforceDomainInvariants() {
		assertThat(MoneyKrw.of(10_000L).plus(MoneyKrw.of(2_500L))).isEqualTo(MoneyKrw.of(12_500L));
		assertThat(MoneyKrw.of(3_000L).minus(MoneyKrw.of(5_000L)).isNegative()).isTrue();
		assertThatThrownBy(() -> MoneyKrw.nonNegative(-1L, "gross")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> MoneyKrw.positive(0L, "lineAmount")).isInstanceOf(IllegalArgumentException.class);

		assertThat(BasisPoints.of(680).value()).isEqualTo(680);
		assertThatThrownBy(() -> BasisPoints.of(-1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BasisPoints.of(10_001)).isInstanceOf(IllegalArgumentException.class);

		assertThat(EntrySide.DEBIT.flip()).isEqualTo(EntrySide.CREDIT);
		assertThat(EntrySide.CREDIT.signed(MoneyKrw.of(500L))).isEqualTo(MoneyKrw.of(-500L));
		assertThat(EntryType.REVERSAL.applySign(MoneyKrw.of(1_000L))).isEqualTo(MoneyKrw.of(-1_000L));
	}

	@Test
	void accountingVoucherEncapsulatesSentIdempotencyAndDeadLetterThreshold() {
		OffsetDateTime t0 = OffsetDateTime.of(2026, 12, 14, 1, 0, 0, 0, ZoneOffset.UTC);
		AccountingVoucher voucher = AccountingVoucher.createPending(
			UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 14),
			UUID.randomUUID(), "VCH:ORIG:BM:1", "ERP_SIM", t0
		);

		assertThat(voucher.isAlreadySent()).isFalse();
		assertThat(voucher.isReplayable()).isTrue();

		// 1st and 2nd failure -> FAILED; 3rd failure reaches maxAttempts=3 -> DEAD_LETTER
		voucher.recordDispatchFailure("HTTP 503", 3, t0.plusSeconds(10));
		assertThat(voucher.status()).isEqualTo(VoucherStatus.FAILED);
		assertThat(voucher.attemptCount()).isEqualTo(1);

		voucher.recordDispatchFailure("HTTP 503", 3, t0.plusSeconds(20));
		assertThat(voucher.status()).isEqualTo(VoucherStatus.FAILED);

		voucher.recordDispatchFailure("x".repeat(1500), 3, t0.plusSeconds(30));
		assertThat(voucher.status()).isEqualTo(VoucherStatus.DEAD_LETTER);
		assertThat(voucher.attemptCount()).isEqualTo(3);
		assertThat(voucher.lastError()).hasSize(1000);

		// Replay succeeds -> transitions to SENT and clears lastError
		voucher.markSent("ERP-20261214-000001", t0.plusSeconds(60));
		assertThat(voucher.isAlreadySent()).isTrue();
		assertThat(voucher.lastError()).isNull();
		assertThat(voucher.attemptCount()).isEqualTo(4);

		// Cannot record failure after SENT
		assertThatThrownBy(() -> voucher.recordDispatchFailure("late error", 3, t0.plusSeconds(70)))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void outboxMessageComputesExponentialBackoffAndDeadLettersAtRetryLimit() {
		OffsetDateTime t0 = OffsetDateTime.of(2026, 12, 14, 1, 0, 0, 0, ZoneOffset.UTC);
		OutboxMessage msg = OutboxMessage.reconstitute(
			UUID.randomUUID(), UUID.randomUUID(), OutboxStatus.PENDING, 0, t0, null, null
		);

		// Retry 1 -> +10s, Retry 2 -> +20s, Retry 3 (maxRetries=3) -> DEAD_LETTER
		msg.recordPublishFailure("PubSub unavailable", 3, t0);
		assertThat(msg.status()).isEqualTo(OutboxStatus.PENDING);
		assertThat(msg.nextAttemptAt()).isEqualTo(t0.plusSeconds(10));

		msg.recordPublishFailure("PubSub unavailable", 3, t0);
		assertThat(msg.status()).isEqualTo(OutboxStatus.PENDING);
		assertThat(msg.nextAttemptAt()).isEqualTo(t0.plusSeconds(20));

		msg.recordPublishFailure("PubSub unavailable", 3, t0);
		assertThat(msg.isDeadLetter()).isTrue();
		assertThat(msg.retryCount()).isEqualTo(3);

		// Republish after manual recovery marks PUBLISHED and clears error
		msg.markPublished(t0.plusMinutes(5));
		assertThat(msg.status()).isEqualTo(OutboxStatus.PUBLISHED);
		assertThat(msg.lastError()).isNull();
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

		NormalizedOrder order = NormalizedOrder.createCompleted(
			UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
			calc.businessDate(), cmd, calc, now
		);
		assertThat(order.status()).isEqualTo(OrderStatus.COMPLETED);
		assertThat(order.netPayment()).isEqualTo(MoneyKrw.of(31_500L));

		DailySettlementDelta completedDelta = DailySettlementDelta.forCompletedOrder(calc);
		DailySettlementDelta cancelDelta = DailySettlementDelta.forCancelledOrder(order, calc.ledgerDraft(), rule.accounts());

		// Completed + Cancelled deltas must net to exactly 0 KRW across every monetary column
		assertThat(completedDelta.grossDelta().plus(cancelDelta.grossDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(completedDelta.platformFeeDelta().plus(cancelDelta.platformFeeDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(completedDelta.royaltyDelta().plus(cancelDelta.royaltyDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(completedDelta.vatDelta().plus(cancelDelta.vatDelta())).isEqualTo(MoneyKrw.ZERO);
		assertThat(completedDelta.netSettlementDelta().plus(cancelDelta.netSettlementDelta())).isEqualTo(MoneyKrw.ZERO);

		order.cancel(now.plusMinutes(5));
		assertThat(order.isAlreadyCancelled()).isTrue();
		assertThatThrownBy(() -> order.cancel(now.plusMinutes(6))).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void reconciliationSnapshotEnforcesZeroDiscrepancyAndZeroUnresolvedVouchers() {
		OffsetDateTime now = OffsetDateTime.of(2026, 12, 14, 3, 0, 0, 0, ZoneOffset.UTC);
		ReconciliationSnapshot matched = ReconciliationSnapshot.evaluate(
			UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 14),
			MoneyKrw.of(100_000L),
			MoneyKrw.of(120_000L), MoneyKrw.ZERO, MoneyKrw.of(20_000L),
			MoneyKrw.of(120_000L), MoneyKrw.ZERO, MoneyKrw.of(20_000L),
			0, 0, 0, now
		);
		assertThat(matched.status()).isEqualTo(ReconciliationStatus.MATCHED);
		assertThat(matched.discrepancy()).isEqualTo(MoneyKrw.ZERO);

		// Even with 0 KRW discrepancy, a pending voucher forces MISMATCHED to prevent masking
		ReconciliationSnapshot maskedPending = ReconciliationSnapshot.evaluate(
			UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 14),
			MoneyKrw.of(100_000L),
			MoneyKrw.of(100_000L), MoneyKrw.ZERO, MoneyKrw.ZERO,
			MoneyKrw.of(100_000L), MoneyKrw.ZERO, MoneyKrw.ZERO,
			1, 0, 0, now
		);
		assertThat(maskedPending.status()).isEqualTo(ReconciliationStatus.MISMATCHED);
		assertThat(maskedPending.isMismatched()).isTrue();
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
}
