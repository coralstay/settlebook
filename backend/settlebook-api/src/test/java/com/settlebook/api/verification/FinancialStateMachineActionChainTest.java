// ---
// title: settlebook-api/test/verification/FinancialStateMachineActionChainTest
// description: 'jqwik ActionChain 모델 기반·상태 머신 테스팅(Stateful MBT)으로 부분 환불·회계 전표·아웃박스·회계 기간 상태 전이를 참조 모델과 전 단계 대조'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 단일 함수 호출 단위 테스트만으로는 연기·실패·재시도·완료·마감·재개방·다회 부분 환불이 무작위 순서로
//   교차 실행될 때 발생하는 상태 역행(SENT->FAILED, CANCELLED 재환불, 마감일 역전, 예산 소진 오류)을 탐지하기 어렵다.
// [동작] jqwik ActionChain(체인당 최대 20단계, 시퀀스 자동 축소, 고정 시드 20261227)으로
//   PartialRefundCalculator, AccountingVoucher, OutboxMessage, AccountingPeriodRules의 무작위 명령 시퀀스를 실행하고
//   독립 인메모리 참조 모델(Reference Model)과 매 단계 상태 일치를 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*FinancialStateMachineActionChainTest*'로 검증한다.
// [한계] 도메인 상태 머신의 순수 전이 불변식에 초점을 두며, DB 동시성·네트워크 장애 주입은 결정론적 시뮬레이션 테스트가 검증한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.accounting.domain.AccountingPeriodRules;
import com.settlebook.api.kernel.MoneyKrw;
import com.settlebook.api.kernel.OrderStatus;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.order.domain.PartialRefundCalculator;
import com.settlebook.api.outbox.domain.OutboxMessage;
import com.settlebook.api.settlement.domain.rule.RoundingStrategy;
import com.settlebook.api.settlement.domain.rule.RoundingStrategyRegistry;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.state.Action;
import net.jqwik.api.state.ActionChain;
import net.jqwik.api.state.Transformer;

class FinancialStateMachineActionChainTest {

	private static final String FIXED_SEED = "20261227";
	private static final OffsetDateTime BASE_TIME = OffsetDateTime.of(2026, 12, 27, 1, 0, 0, 0, ZoneOffset.UTC);

	private final RoundingStrategyRegistry roundingRegistry = new RoundingStrategyRegistry();

	// =========================================================================
	// 1. Order Partial Refund State Machine vs Reference Model
	// =========================================================================

	static final class PartialRefundModelHarness {
		final long grossAmountKrw;
		final long deliveryFeeKrw;
		final long vatExemptKrw;
		final long netPaymentKrw;
		final long maxGoodsRefundableKrw;
		final long originalVatKrw;
		final long originalTaxableGrossKrw;
		final RoundingStrategy roundingStrategy;

		long alreadyRefundedKrw = 0L;
		long alreadyRefundedVatKrw = 0L;
		long cumulativeGoodsRefundedKrw = 0L;
		long cumulativeDeliveryRefundedKrw = 0L;
		OrderStatus modelStatus = OrderStatus.COMPLETED;

		PartialRefundModelHarness(
			long grossAmountKrw,
			long deliveryFeeKrw,
			long vatExemptKrw,
			long merchantCouponKrw,
			RoundingStrategy roundingStrategy
		) {
			this.grossAmountKrw = grossAmountKrw;
			this.deliveryFeeKrw = deliveryFeeKrw;
			this.vatExemptKrw = vatExemptKrw;
			long netGoodsKrw = Math.max(0L, grossAmountKrw - merchantCouponKrw);
			this.netPaymentKrw = Math.max(1L, netGoodsKrw + deliveryFeeKrw);
			this.maxGoodsRefundableKrw = Math.max(0L, this.netPaymentKrw - deliveryFeeKrw);
			this.originalVatKrw = PartialRefundCalculator.estimateOriginalVatKrw(
				netGoodsKrw, Math.min(vatExemptKrw, netGoodsKrw), roundingStrategy
			);
			this.originalTaxableGrossKrw = Math.max(0L, netGoodsKrw - Math.min(vatExemptKrw, netGoodsKrw));
			this.roundingStrategy = roundingStrategy;
		}

		long remainingRefundableKrw() {
			return netPaymentKrw - alreadyRefundedKrw;
		}
	}

	private record PartialRefundOrderSpec(
		long grossAmountKrw,
		long deliveryFeeKrw,
		long vatExemptKrw,
		long merchantCouponKrw,
		SettlementRuleSpec.RoundingMode roundingMode
	) {
	}

	@Provide
	Arbitrary<ActionChain<PartialRefundModelHarness>> partialRefundActionChains() {
		Arbitrary<PartialRefundOrderSpec> orderSpecs = Arbitraries.of(
			new PartialRefundOrderSpec(37_500L, 3_500L, 7_500L, 0L, SettlementRuleSpec.RoundingMode.HALF_UP),
			new PartialRefundOrderSpec(25_000L, 4_000L, 5_000L, 6_000L, SettlementRuleSpec.RoundingMode.FLOOR_KRW),
			new PartialRefundOrderSpec(15_000L, 3_000L, 0L, 15_000L, SettlementRuleSpec.RoundingMode.CEIL_KRW),
			new PartialRefundOrderSpec(10_005L, 2_500L, 3_333L, 1_111L, SettlementRuleSpec.RoundingMode.HALF_UP)
		);
		return orderSpecs.flatMap(spec ->
			ActionChain.startWith(() -> new PartialRefundModelHarness(
				spec.grossAmountKrw(),
				spec.deliveryFeeKrw(),
				spec.vatExemptKrw(),
				spec.merchantCouponKrw(),
				roundingRegistry.resolve(spec.roundingMode())
			))
				.withAction(new ApplyValidPartialRefundAction())
				.withAction(new RejectOverRefundAction())
				.withAction(new RejectNonPositiveRefundAction())
				.withAction(new ExhaustRemainingRefundAction())
				.withMaxTransformations(18)
		);
	}

	@Property(tries = 200, seed = FIXED_SEED)
	void partialRefundStateMachineMatchesReferenceModel(
		@ForAll("partialRefundActionChains") ActionChain<PartialRefundModelHarness> actionChain
	) {
		PartialRefundModelHarness finalState = actionChain
			.withInvariant("cumulative refund conservation and goods-before-delivery order", state -> {
				assertThat(state.alreadyRefundedKrw).isBetween(0L, state.netPaymentKrw);
				assertThat(state.cumulativeGoodsRefundedKrw + state.cumulativeDeliveryRefundedKrw)
					.isEqualTo(state.alreadyRefundedKrw);
				assertThat(state.alreadyRefundedVatKrw).isBetween(0L, state.originalVatKrw);
				if (state.cumulativeDeliveryRefundedKrw > 0L) {
					assertThat(state.cumulativeGoodsRefundedKrw).isEqualTo(state.maxGoodsRefundableKrw);
				}
				if (state.alreadyRefundedKrw == 0L) {
					assertThat(state.modelStatus).isEqualTo(OrderStatus.COMPLETED);
				} else if (state.alreadyRefundedKrw < state.netPaymentKrw) {
					assertThat(state.modelStatus).isEqualTo(OrderStatus.PARTIALLY_CANCELLED);
				} else {
					assertThat(state.modelStatus).isEqualTo(OrderStatus.CANCELLED);
					assertThat(state.alreadyRefundedVatKrw).isEqualTo(state.originalVatKrw);
					assertThat(state.cumulativeGoodsRefundedKrw).isEqualTo(state.maxGoodsRefundableKrw);
					assertThat(state.cumulativeDeliveryRefundedKrw)
						.isEqualTo(state.netPaymentKrw - state.maxGoodsRefundableKrw);
				}
			})
			.run();

		assertThat(finalState.remainingRefundableKrw()).isGreaterThanOrEqualTo(0L);
	}

	static final class ApplyValidPartialRefundAction implements Action.Dependent<PartialRefundModelHarness> {
		@Override
		public boolean precondition(PartialRefundModelHarness state) {
			return state.remainingRefundableKrw() > 0L;
		}

		@Override
		public Arbitrary<Transformer<PartialRefundModelHarness>> transformer(PartialRefundModelHarness state) {
			long remaining = state.remainingRefundableKrw();
			return Arbitraries.longs().between(1L, remaining).map(requestedKrw ->
				Transformer.mutate("applyPartialRefund(" + requestedKrw + ")", harness -> {
					PartialRefundCalculator.PartialRefundBreakdown breakdown = PartialRefundCalculator.calculate(
						new PartialRefundCalculator.PartialRefundInput(
							MoneyKrw.of(harness.grossAmountKrw),
							MoneyKrw.of(harness.deliveryFeeKrw),
							MoneyKrw.of(harness.vatExemptKrw),
							MoneyKrw.of(harness.netPaymentKrw),
							MoneyKrw.of(harness.alreadyRefundedKrw),
							MoneyKrw.of(harness.originalVatKrw),
							MoneyKrw.of(harness.originalTaxableGrossKrw),
							MoneyKrw.of(harness.alreadyRefundedVatKrw),
							MoneyKrw.of(requestedKrw),
							harness.roundingStrategy
						)
					);
					assertThat(breakdown.goodsRefundKrw() + breakdown.deliveryRefundKrw()).isEqualTo(requestedKrw);
					assertThat(breakdown.refundSupplyKrw() + breakdown.refundVatKrw())
						.isEqualTo(breakdown.goodsRefundKrw());
					assertThat(breakdown.remainingRefundableKrw()).isEqualTo(harness.remainingRefundableKrw() - requestedKrw);

					harness.alreadyRefundedKrw += requestedKrw;
					harness.alreadyRefundedVatKrw += breakdown.refundVatKrw();
					harness.cumulativeGoodsRefundedKrw += breakdown.goodsRefundKrw();
					harness.cumulativeDeliveryRefundedKrw += breakdown.deliveryRefundKrw();
					harness.modelStatus = breakdown.nextStatus();
				})
			);
		}
	}

	static final class RejectOverRefundAction implements Action.Dependent<PartialRefundModelHarness> {
		@Override
		public Arbitrary<Transformer<PartialRefundModelHarness>> transformer(PartialRefundModelHarness state) {
			long overAmount = state.remainingRefundableKrw() + 1L;
			return Arbitraries.longs().between(overAmount, overAmount + 10_000L).map(excessKrw ->
				Transformer.mutate("rejectOverRefund(" + excessKrw + ")", harness ->
					assertThatThrownBy(() -> PartialRefundCalculator.calculate(
						new PartialRefundCalculator.PartialRefundInput(
							MoneyKrw.of(harness.grossAmountKrw),
							MoneyKrw.of(harness.deliveryFeeKrw),
							MoneyKrw.of(harness.vatExemptKrw),
							MoneyKrw.of(harness.netPaymentKrw),
							MoneyKrw.of(harness.alreadyRefundedKrw),
							MoneyKrw.of(harness.originalVatKrw),
							MoneyKrw.of(harness.originalTaxableGrossKrw),
							MoneyKrw.of(harness.alreadyRefundedVatKrw),
							MoneyKrw.of(excessKrw),
							harness.roundingStrategy
						)
					)).isInstanceOf(IllegalStateException.class)
				)
			);
		}
	}

	static final class RejectNonPositiveRefundAction implements Action.Independent<PartialRefundModelHarness> {
		@Override
		public Arbitrary<Transformer<PartialRefundModelHarness>> transformer() {
			return Arbitraries.longs().between(-5_000L, 0L).map(nonPositiveKrw ->
				Transformer.mutate("rejectNonPositive(" + nonPositiveKrw + ")", harness ->
					assertThatThrownBy(() -> PartialRefundCalculator.calculate(
						new PartialRefundCalculator.PartialRefundInput(
							MoneyKrw.of(harness.grossAmountKrw),
							MoneyKrw.of(harness.deliveryFeeKrw),
							MoneyKrw.of(harness.vatExemptKrw),
							MoneyKrw.of(harness.netPaymentKrw),
							MoneyKrw.of(harness.alreadyRefundedKrw),
							MoneyKrw.of(harness.originalVatKrw),
							MoneyKrw.of(harness.originalTaxableGrossKrw),
							MoneyKrw.of(harness.alreadyRefundedVatKrw),
							MoneyKrw.of(nonPositiveKrw),
							harness.roundingStrategy
						)
					)).isInstanceOf(IllegalArgumentException.class)
				)
			);
		}
	}

	static final class ExhaustRemainingRefundAction implements Action.Dependent<PartialRefundModelHarness> {
		@Override
		public boolean precondition(PartialRefundModelHarness state) {
			return state.remainingRefundableKrw() > 0L;
		}

		@Override
		public Arbitrary<Transformer<PartialRefundModelHarness>> transformer(PartialRefundModelHarness state) {
			return Arbitraries.just(Transformer.mutate("exhaustRemainingRefund", harness -> {
				long remaining = harness.remainingRefundableKrw();
				PartialRefundCalculator.PartialRefundBreakdown breakdown = PartialRefundCalculator.calculate(
					new PartialRefundCalculator.PartialRefundInput(
						MoneyKrw.of(harness.grossAmountKrw),
						MoneyKrw.of(harness.deliveryFeeKrw),
						MoneyKrw.of(harness.vatExemptKrw),
						MoneyKrw.of(harness.netPaymentKrw),
						MoneyKrw.of(harness.alreadyRefundedKrw),
						MoneyKrw.of(harness.originalVatKrw),
						MoneyKrw.of(harness.originalTaxableGrossKrw),
						MoneyKrw.of(harness.alreadyRefundedVatKrw),
						MoneyKrw.of(remaining),
						harness.roundingStrategy
					)
				);
				assertThat(breakdown.remainingRefundableKrw()).isZero();
				assertThat(breakdown.nextStatus()).isEqualTo(OrderStatus.CANCELLED);
				harness.alreadyRefundedKrw += remaining;
				harness.alreadyRefundedVatKrw += breakdown.refundVatKrw();
				harness.cumulativeGoodsRefundedKrw += breakdown.goodsRefundKrw();
				harness.cumulativeDeliveryRefundedKrw += breakdown.deliveryRefundKrw();
				harness.modelStatus = breakdown.nextStatus();
			}));
		}
	}

	// =========================================================================
	// 2. AccountingVoucher State Machine vs Reference Model
	// =========================================================================

	static final class VoucherModelHarness {
		final int maxAttempts;
		final AccountingVoucher actualVoucher;
		VoucherStatus expectedStatus = VoucherStatus.PENDING;
		int expectedAttempts = 0;
		String expectedExternalVoucherNo = null;
		int stepCounter = 0;

		VoucherModelHarness(int maxAttempts) {
			this.maxAttempts = maxAttempts;
			this.actualVoucher = AccountingVoucher.createPending(
				UUID.randomUUID(),
				UUID.randomUUID(),
				LocalDate.of(2026, 12, 27),
				UUID.randomUUID(),
				"VCH:MBT:" + UUID.randomUUID(),
				"ERP_SIM",
				BASE_TIME
			);
		}

		OffsetDateTime nextTimestamp() {
			stepCounter++;
			return BASE_TIME.plusSeconds(stepCounter);
		}
	}

	@Provide
	Arbitrary<ActionChain<VoucherModelHarness>> voucherActionChains() {
		return ActionChain.<VoucherModelHarness>startWith(() -> new VoucherModelHarness(3))
			.withAction(new VoucherTransientDeferralAction())
			.withAction(new VoucherDispatchFailureAction())
			.withAction(new VoucherMarkSentAction())
			.withMaxTransformations(20);
	}

	@Property(tries = 200, seed = FIXED_SEED)
	void accountingVoucherStateMachineMatchesReferenceModel(
		@ForAll("voucherActionChains") ActionChain<VoucherModelHarness> actionChain
	) {
		actionChain
			.withInvariant("voucher matches reference model", harness -> {
				assertThat(harness.actualVoucher.status()).isEqualTo(harness.expectedStatus);
				assertThat(harness.actualVoucher.attemptCount()).isEqualTo(harness.expectedAttempts);
				assertThat(harness.actualVoucher.externalVoucherNo()).isEqualTo(harness.expectedExternalVoucherNo);
				assertThat(harness.actualVoucher.isAlreadySent())
					.isEqualTo(harness.expectedStatus == VoucherStatus.SENT);
				if (harness.expectedStatus == VoucherStatus.SENT) {
					assertThat(harness.actualVoucher.lastError()).isNull();
				}
				if (harness.actualVoucher.lastError() != null) {
					assertThat(harness.actualVoucher.lastError().length()).isLessThanOrEqualTo(1_000);
				}
			})
			.run();
	}

	static final class VoucherTransientDeferralAction implements Action.Independent<VoucherModelHarness> {
		@Override
		public Arbitrary<Transformer<VoucherModelHarness>> transformer() {
			return Arbitraries.of("CIRCUIT_BREAKER_OPEN", "ERP_BULKHEAD_SATURATED", "   ", "D".repeat(1_200))
				.map(reason -> Transformer.mutate("voucherDefer(" + reason.length() + ")", harness -> {
					OffsetDateTime now = harness.nextTimestamp();
					if (harness.expectedStatus == VoucherStatus.SENT) {
						assertThatThrownBy(() -> harness.actualVoucher.recordTransientDeferral(reason, now))
							.isInstanceOf(IllegalStateException.class);
					} else {
						harness.actualVoucher.recordTransientDeferral(reason, now);
						if (harness.expectedStatus != VoucherStatus.DEAD_LETTER) {
							harness.expectedStatus = VoucherStatus.FAILED;
						}
					}
				}));
		}
	}

	static final class VoucherDispatchFailureAction implements Action.Independent<VoucherModelHarness> {
		@Override
		public Arbitrary<Transformer<VoucherModelHarness>> transformer() {
			return Arbitraries.of("HTTP 503", "HTTP 504", "X".repeat(1_500))
				.map(errorReason -> Transformer.mutate("voucherFail", harness -> {
					OffsetDateTime now = harness.nextTimestamp();
					if (harness.expectedStatus == VoucherStatus.SENT) {
						assertThatThrownBy(() ->
							harness.actualVoucher.recordDispatchFailure(errorReason, harness.maxAttempts, now)
						).isInstanceOf(IllegalStateException.class);
					} else {
						harness.actualVoucher.recordDispatchFailure(errorReason, harness.maxAttempts, now);
						harness.expectedAttempts += 1;
						harness.expectedStatus = harness.expectedAttempts >= harness.maxAttempts
							? VoucherStatus.DEAD_LETTER
							: VoucherStatus.FAILED;
					}
				}));
		}
	}

	static final class VoucherMarkSentAction implements Action.Independent<VoucherModelHarness> {
		@Override
		public Arbitrary<Transformer<VoucherModelHarness>> transformer() {
			return Arbitraries.strings().alpha().ofMinLength(5).ofMaxLength(12)
				.map(suffix -> "ERP-" + suffix)
				.map(voucherNo -> Transformer.mutate("voucherMarkSent(" + voucherNo + ")", harness -> {
					OffsetDateTime now = harness.nextTimestamp();
					harness.actualVoucher.markSent(voucherNo, now);
					if (harness.expectedStatus != VoucherStatus.SENT) {
						harness.expectedStatus = VoucherStatus.SENT;
						harness.expectedExternalVoucherNo = voucherNo;
						harness.expectedAttempts += 1;
					}
				}));
		}
	}

	// =========================================================================
	// 3. OutboxMessage State Machine vs Reference Model
	// =========================================================================

	static final class OutboxModelHarness {
		final int maxRetries;
		final OutboxMessage actualOutbox;
		OutboxStatus expectedStatus = OutboxStatus.PENDING;
		int expectedRetries = 0;
		OffsetDateTime expectedNextAttemptAt = BASE_TIME;
		OffsetDateTime expectedPublishedAt = null;
		int stepCounter = 0;

		OutboxModelHarness(int maxRetries) {
			this.maxRetries = maxRetries;
			this.actualOutbox = OutboxMessage.reconstitute(
				UUID.randomUUID(), UUID.randomUUID(), OutboxStatus.PENDING, 0, BASE_TIME, null, null
			);
		}

		OffsetDateTime nextTimestamp() {
			stepCounter++;
			return BASE_TIME.plusSeconds(stepCounter * 10L);
		}
	}

	@Provide
	Arbitrary<ActionChain<OutboxModelHarness>> outboxActionChains() {
		return ActionChain.<OutboxModelHarness>startWith(() -> new OutboxModelHarness(4))
			.withAction(new OutboxDeferAction())
			.withAction(new OutboxReleaseLeaseAction())
			.withAction(new OutboxRecordFailureAction())
			.withAction(new OutboxMarkPublishedAction())
			.withMaxTransformations(20);
	}

	@Property(tries = 200, seed = FIXED_SEED)
	void outboxMessageStateMachineMatchesReferenceModel(
		@ForAll("outboxActionChains") ActionChain<OutboxModelHarness> actionChain
	) {
		actionChain
			.withInvariant("outbox matches reference model and enforces terminal immutability", harness -> {
				assertThat(harness.actualOutbox.status()).isEqualTo(harness.expectedStatus);
				assertThat(harness.actualOutbox.retryCount()).isEqualTo(harness.expectedRetries);
				assertThat(harness.actualOutbox.nextAttemptAt()).isEqualTo(harness.expectedNextAttemptAt);
				assertThat(harness.actualOutbox.publishedAt()).isEqualTo(harness.expectedPublishedAt);
				assertThat(harness.actualOutbox.isDeadLetter())
					.isEqualTo(harness.expectedStatus == OutboxStatus.DEAD_LETTER);
				if (harness.expectedStatus == OutboxStatus.PUBLISHED) {
					assertThat(harness.actualOutbox.lastError()).isNull();
				}
				if (harness.actualOutbox.lastError() != null) {
					assertThat(harness.actualOutbox.lastError().length()).isLessThanOrEqualTo(1_000);
				}
			})
			.run();
	}

	static final class OutboxDeferAction implements Action.Independent<OutboxModelHarness> {
		@Override
		public Arbitrary<Transformer<OutboxModelHarness>> transformer() {
			return Arbitraries.longs().between(1L, 120L).map(deferSeconds ->
				Transformer.mutate("outboxDefer(" + deferSeconds + "s)", harness -> {
					OffsetDateTime now = harness.nextTimestamp();
					Duration deferDuration = Duration.ofSeconds(deferSeconds);
					if (harness.expectedStatus != OutboxStatus.PENDING) {
						assertThatThrownBy(() ->
							harness.actualOutbox.deferWithoutBudgetBurn("CIRCUIT_OPEN", deferDuration, now)
						).isInstanceOf(IllegalStateException.class);
					} else {
						harness.actualOutbox.deferWithoutBudgetBurn("CIRCUIT_OPEN", deferDuration, now);
						harness.expectedStatus = OutboxStatus.PENDING;
						harness.expectedNextAttemptAt = now.plus(deferDuration);
					}
				})
			);
		}
	}

	static final class OutboxReleaseLeaseAction implements Action.Independent<OutboxModelHarness> {
		@Override
		public Arbitrary<Transformer<OutboxModelHarness>> transformer() {
			return Arbitraries.just(Transformer.mutate("outboxReleaseLease", harness -> {
				OffsetDateTime now = harness.nextTimestamp();
				if (harness.expectedStatus != OutboxStatus.PENDING) {
					assertThatThrownBy(() -> harness.actualOutbox.releaseLeaseForImmediateRetry(now))
						.isInstanceOf(IllegalStateException.class);
				} else {
					harness.actualOutbox.releaseLeaseForImmediateRetry(now);
					harness.expectedStatus = OutboxStatus.PENDING;
					harness.expectedNextAttemptAt = now;
				}
			}));
		}
	}

	static final class OutboxRecordFailureAction implements Action.Independent<OutboxModelHarness> {
		@Override
		public Arbitrary<Transformer<OutboxModelHarness>> transformer() {
			return Arbitraries.of("PUBSUB_TIMEOUT", "NETWORK_ERR", "F".repeat(1_300))
				.map(error -> Transformer.mutate("outboxFail", harness -> {
					OffsetDateTime now = harness.nextTimestamp();
					if (harness.expectedStatus == OutboxStatus.PUBLISHED) {
						assertThatThrownBy(() ->
							harness.actualOutbox.recordPublishFailure(error, harness.maxRetries, now)
						).isInstanceOf(IllegalStateException.class);
					} else {
						harness.actualOutbox.recordPublishFailure(error, harness.maxRetries, now);
						harness.expectedRetries += 1;
						if (harness.expectedRetries >= harness.maxRetries) {
							harness.expectedStatus = OutboxStatus.DEAD_LETTER;
						} else {
							harness.expectedStatus = OutboxStatus.PENDING;
							// Independent exponential backoff reference calculation (5s * 2^min(retry, 20))
							long expectedBackoffSeconds = 5L * (1L << Math.min(harness.expectedRetries, 20));
							harness.expectedNextAttemptAt = now.plusSeconds(expectedBackoffSeconds);
						}
					}
				}));
		}
	}

	static final class OutboxMarkPublishedAction implements Action.Independent<OutboxModelHarness> {
		@Override
		public Arbitrary<Transformer<OutboxModelHarness>> transformer() {
			return Arbitraries.just(Transformer.mutate("outboxMarkPublished", harness -> {
				OffsetDateTime now = harness.nextTimestamp();
				harness.actualOutbox.markPublished(now);
				if (harness.expectedStatus != OutboxStatus.PUBLISHED) {
					harness.expectedStatus = OutboxStatus.PUBLISHED;
					harness.expectedPublishedAt = now;
				}
			}));
		}
	}

	// =========================================================================
	// 4. AccountingPeriodRules State Machine vs Reference Model
	// =========================================================================

	static final class AccountingPeriodModelHarness {
		LocalDate closedThroughDate = null;
	}

	@Provide
	Arbitrary<ActionChain<AccountingPeriodModelHarness>> accountingPeriodActionChains() {
		return ActionChain.<AccountingPeriodModelHarness>startWith(AccountingPeriodModelHarness::new)
			.withAction(new ClosePeriodAction())
			.withAction(new ReopenPeriodAction())
			.withAction(new ReopenFullyAction())
			.withAction(new DualApprovalCheckAction())
			.withMaxTransformations(20);
	}

	@Property(tries = 200, seed = FIXED_SEED)
	void accountingPeriodStateMachineMatchesReferenceModel(
		@ForAll("accountingPeriodActionChains") ActionChain<AccountingPeriodModelHarness> actionChain
	) {
		actionChain
			.withInvariant("closed date boundary rejects non-advancing close and allows strictly later close", harness -> {
				if (harness.closedThroughDate != null) {
					LocalDate closed = harness.closedThroughDate;
					assertThatThrownBy(() -> AccountingPeriodRules.requireCloseDateAdvances(closed, closed))
						.isInstanceOf(IllegalStateException.class);
					AccountingPeriodRules.requireCloseDateAdvances(closed.plusDays(1), closed);
					assertThat(AccountingPeriodRules.requireReopenDateRollsBack(closed, closed.minusDays(1)))
						.isEqualTo(closed);
				} else {
					assertThatThrownBy(() -> AccountingPeriodRules.requireReopenDateRollsBack(null, null))
						.isInstanceOf(IllegalStateException.class);
				}
			})
			.run();
	}

	static final class ClosePeriodAction implements Action.Independent<AccountingPeriodModelHarness> {
		@Override
		public Arbitrary<Transformer<AccountingPeriodModelHarness>> transformer() {
			return Arbitraries.integers().between(1, 365).map(dayOfYear -> {
				LocalDate candidateDate = LocalDate.ofYearDay(2026, dayOfYear);
				return Transformer.mutate("close(" + candidateDate + ")", harness -> {
					boolean shouldSucceed = harness.closedThroughDate == null
						|| candidateDate.isAfter(harness.closedThroughDate);
					if (shouldSucceed) {
						AccountingPeriodRules.requireCloseDateAdvances(candidateDate, harness.closedThroughDate);
						harness.closedThroughDate = candidateDate;
					} else {
						assertThatThrownBy(() ->
							AccountingPeriodRules.requireCloseDateAdvances(candidateDate, harness.closedThroughDate)
						).isInstanceOf(IllegalStateException.class);
					}
				});
			});
		}
	}

	static final class ReopenPeriodAction implements Action.Independent<AccountingPeriodModelHarness> {
		@Override
		public Arbitrary<Transformer<AccountingPeriodModelHarness>> transformer() {
			return Arbitraries.integers().between(1, 365).map(dayOfYear -> {
				LocalDate targetDate = LocalDate.ofYearDay(2026, dayOfYear);
				return Transformer.mutate("reopen(" + targetDate + ")", harness -> {
					boolean shouldSucceed = harness.closedThroughDate != null
						&& targetDate.isBefore(harness.closedThroughDate);
					if (shouldSucceed) {
						LocalDate previous = AccountingPeriodRules.requireReopenDateRollsBack(
							harness.closedThroughDate, targetDate
						);
						assertThat(previous).isEqualTo(harness.closedThroughDate);
						harness.closedThroughDate = targetDate;
					} else {
						assertThatThrownBy(() ->
							AccountingPeriodRules.requireReopenDateRollsBack(harness.closedThroughDate, targetDate)
						).isInstanceOf(IllegalStateException.class);
					}
				});
			});
		}
	}

	static final class ReopenFullyAction implements Action.Independent<AccountingPeriodModelHarness> {
		@Override
		public Arbitrary<Transformer<AccountingPeriodModelHarness>> transformer() {
			return Arbitraries.just(Transformer.mutate("reopenFully", harness -> {
				if (harness.closedThroughDate == null) {
					assertThatThrownBy(() -> AccountingPeriodRules.requireReopenDateRollsBack(null, null))
						.isInstanceOf(IllegalStateException.class);
				} else {
					LocalDate previous = AccountingPeriodRules.requireReopenDateRollsBack(harness.closedThroughDate, null);
					assertThat(previous).isEqualTo(harness.closedThroughDate);
					harness.closedThroughDate = null;
				}
			}));
		}
	}

	static final class DualApprovalCheckAction implements Action.Independent<AccountingPeriodModelHarness> {
		@Override
		public Arbitrary<Transformer<AccountingPeriodModelHarness>> transformer() {
			return Arbitraries.of("TENANT_ADMIN", "SUPER_ADMIN", "FINANCE_OPERATOR", "VIEWER", null)
				.flatMap(role -> Arbitraries.of(true, false).flatMap(enabled ->
					Arbitraries.of("SAME", "NULL", "DISTINCT").map(approverCase ->
						Transformer.mutate("dualApproval(" + role + "," + enabled + "," + approverCase + ")", harness -> {
							UUID actorId = UUID.randomUUID();
							UUID approverId = switch (approverCase) {
								case "SAME" -> actorId;
								case "NULL" -> null;
								default -> UUID.randomUUID();
							};
							if (!"DISTINCT".equals(approverCase)) {
								assertThatThrownBy(() ->
									AccountingPeriodRules.requireDistinctApproverId(actorId, approverId)
								).isInstanceOf(IllegalStateException.class);
							} else {
								AccountingPeriodRules.requireDistinctApproverId(actorId, approverId);
							}
							boolean eligibleRole = "TENANT_ADMIN".equals(role) || "SUPER_ADMIN".equals(role);
							UUID candidateApproverId = approverId != null ? approverId : UUID.randomUUID();
							if (enabled && eligibleRole) {
								AccountingPeriodRules.requireApproverEligible(candidateApproverId, true, role);
							} else {
								assertThatThrownBy(() ->
									AccountingPeriodRules.requireApproverEligible(candidateApproverId, enabled, role)
								).isInstanceOf(IllegalStateException.class);
							}
						})
					)
				));
		}
	}
}
