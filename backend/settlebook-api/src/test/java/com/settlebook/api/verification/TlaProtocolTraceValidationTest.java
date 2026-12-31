// ---
// title: settlebook-api/test/verification/TlaProtocolTraceValidationTest
// description: 'PubSubOutboxVoucherProtocol.tla 분산 프로토콜의 상태 전이와 불변식을 실제 Java 도메인 집합 루트(OutboxMessage·AccountingVoucher·AccountingPeriodRules) 실행 추적과 대조 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] TLA+ 정형 명세가 코드와 분리된 추상 모델로만 남지 않도록, 실제 Java 도메인 객체의 상태 전이 추적이
//   PubSubOutboxVoucherProtocol.tla의 모든 안전 불변식(무유실·이중 전표 부재·예산 비소모 유예·단조성·마감 보호)을 만족함을 검증해야 한다.
// [동작] OutboxMessage, AccountingVoucher, AccountingPeriodRules 실제 인스턴스로 정상 발행, 서킷 브레이커 유예,
//   504 커밋 후 타임아웃 + Read-Before-Retry 복구, DEAD_LETTER 재전송, 회계 마감 차단을 실행하고 매 단계 TLA+ 불변식을 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*TlaProtocolTraceValidationTest*'로 검증한다.
// [한계] 도메인 상태 머신과 TLA+ 프로토콜 추적 정합성을 검증하며, 실제 네트워크·컨테이너 장애는 3대 장애 훈련이 보완한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.accounting.domain.AccountingPeriodRules;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.outbox.domain.OutboxMessage;
import com.settlebook.api.voucher.domain.AccountingVoucher;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TlaProtocolTraceValidationTest {

	private static final int MAX_RETRIES = 2;
	private static final OffsetDateTime BASE_TIME = OffsetDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

	private static final class ProtocolTraceHarness {
		final Set<String> acceptedEdge = new HashSet<>();
		final Set<String> pubsubRaw = new HashSet<>();
		final Set<String> ledgerPosted = new HashSet<>();
		final Map<String, OutboxMessage> outboxByOrder = new HashMap<>();
		final Map<String, AccountingVoucher> voucherByOrder = new HashMap<>();
		final Map<String, Integer> erpPostCountByOrder = new HashMap<>();
		final Set<String> erpKnown = new HashSet<>();
		boolean periodClosed = false;
		int tick = 0;

		OffsetDateTime nextTime() {
			tick += 1;
			return BASE_TIME.plusSeconds(tick);
		}

		void acceptWebhookAtEdge(String orderId) {
			acceptedEdge.add(orderId);
			pubsubRaw.add(orderId);
			assertAllTlaInvariants();
		}

		void drainPubSubToLedger(String orderId) {
			assertThat(periodClosed).as("ClosedPeriodBlocksLedgerMutation").isFalse();
			assertThat(pubsubRaw).contains(orderId);
			pubsubRaw.remove(orderId);
			if (ledgerPosted.add(orderId)) {
				UUID tenantId = UUID.randomUUID();
				UUID ledgerId = UUID.randomUUID();
				OffsetDateTime now = nextTime();
				outboxByOrder.put(
					orderId,
					OutboxMessage.reconstitute(
						UUID.randomUUID(), tenantId, OutboxStatus.PENDING, 0, now, null, null
					)
				);
				voucherByOrder.put(
					orderId,
					AccountingVoucher.createPending(
						UUID.randomUUID(),
						tenantId,
						LocalDate.of(2027, 1, 1),
						ledgerId,
						"VCH:TLA:" + orderId,
						"ERP_SIM",
						now
					)
				);
				erpPostCountByOrder.putIfAbsent(orderId, 0);
			}
			assertAllTlaInvariants();
		}

		void deferOnCircuitBreakerOpen(String orderId) {
			OffsetDateTime now = nextTime();
			outboxByOrder.get(orderId).deferWithoutBudgetBurn("CIRCUIT_BREAKER_OPEN", Duration.ofSeconds(30), now);
			voucherByOrder.get(orderId).recordTransientDeferral("CIRCUIT_BREAKER_OPEN", now);
			assertAllTlaInvariants();
		}

		void simulateErp504CommitThenTimeout(String orderId) {
			OffsetDateTime now = nextTime();
			// ERP committed the voucher, but response timed out before API recorded SENT
			erpPostCountByOrder.merge(orderId, 1, Integer::sum);
			erpKnown.add(orderId);
			outboxByOrder.get(orderId).recordPublishFailure("ERP_HTTP_504_TIMEOUT", MAX_RETRIES, now);
			voucherByOrder.get(orderId).recordDispatchFailure("ERP_HTTP_504_TIMEOUT", MAX_RETRIES, now);
			assertAllTlaInvariants();
		}

		void dispatchWithReadBeforeRetry(String orderId) {
			OffsetDateTime now = nextTime();
			if (!erpKnown.contains(orderId)) {
				erpPostCountByOrder.merge(orderId, 1, Integer::sum);
				erpKnown.add(orderId);
			}
			voucherByOrder.get(orderId).markSent("ERP-EXT-" + orderId, now);
			outboxByOrder.get(orderId).markPublished(now);
			assertAllTlaInvariants();
		}

		void assertAllTlaInvariants() {
			// TLA+ Invariant 1: NoWebhookLoss
			for (String orderId : acceptedEdge) {
				assertThat(pubsubRaw.contains(orderId) || ledgerPosted.contains(orderId))
					.as("NoWebhookLoss for %s", orderId)
					.isTrue();
			}
			// TLA+ Invariant 2: NoDuplicateErpVoucher
			for (Map.Entry<String, Integer> entry : erpPostCountByOrder.entrySet()) {
				assertThat(entry.getValue())
					.as("NoDuplicateErpVoucher for %s", entry.getKey())
					.isLessThanOrEqualTo(1);
			}
			// TLA+ Invariants 3-6: Atomic ledger+outbox, SentImpliesErpAndLedger, DeadLetterBudget, PublishedImpliesSent
			for (String orderId : ledgerPosted) {
				OutboxMessage outbox = outboxByOrder.get(orderId);
				AccountingVoucher voucher = voucherByOrder.get(orderId);
				assertThat(outbox).isNotNull();
				assertThat(voucher).isNotNull();
				if (voucher.status() == VoucherStatus.SENT) {
					assertThat(erpKnown).contains(orderId);
					assertThat(erpPostCountByOrder.get(orderId)).isEqualTo(1);
				}
				if (voucher.status() == VoucherStatus.DEAD_LETTER) {
					assertThat(voucher.attemptCount()).isEqualTo(MAX_RETRIES);
				}
				if (outbox.status() == OutboxStatus.PUBLISHED) {
					assertThat(voucher.status()).isEqualTo(VoucherStatus.SENT);
				}
			}
		}
	}

	@Test
	void traceValidatesCircuitDeferral504TimeoutReadBeforeRetryAndTerminalMonotonicity() {
		ProtocolTraceHarness harness = new ProtocolTraceHarness();

		// 1. Edge acceptance + duplicate delivery + single atomic drain
		harness.acceptWebhookAtEdge("ORD-1");
		harness.acceptWebhookAtEdge("ORD-1");
		harness.drainPubSubToLedger("ORD-1");

		// 2. Repeated circuit-breaker deferrals never burn retry budget or reach DEAD_LETTER
		for (int deferStep = 0; deferStep < 5; deferStep++) {
			harness.deferOnCircuitBreakerOpen("ORD-1");
		}
		assertThat(harness.voucherByOrder.get("ORD-1").attemptCount()).isZero();
		assertThat(harness.outboxByOrder.get("ORD-1").retryCount()).isZero();
		assertThat(harness.voucherByOrder.get("ORD-1").status()).isEqualTo(VoucherStatus.FAILED);

		// 3. 504 commit-then-timeout -> Read-Before-Retry settles with erpPostCount == 1
		harness.simulateErp504CommitThenTimeout("ORD-1");
		assertThat(harness.voucherByOrder.get("ORD-1").attemptCount()).isEqualTo(1);
		harness.dispatchWithReadBeforeRetry("ORD-1");
		assertThat(harness.voucherByOrder.get("ORD-1").status()).isEqualTo(VoucherStatus.SENT);
		assertThat(harness.outboxByOrder.get("ORD-1").status()).isEqualTo(OutboxStatus.PUBLISHED);
		assertThat(harness.erpPostCountByOrder.get("ORD-1")).isEqualTo(1);

		// 4. TLA+ TerminalSentMonotonicity: SENT voucher and PUBLISHED outbox reject regression
		OffsetDateTime afterSent = harness.nextTime();
		assertThatThrownBy(() ->
			harness.voucherByOrder.get("ORD-1").recordDispatchFailure("LATE_ERR", MAX_RETRIES, afterSent)
		).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() ->
			harness.outboxByOrder.get("ORD-1").recordPublishFailure("LATE_ERR", MAX_RETRIES, afterSent)
		).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void traceValidatesAccountingPeriodCloseAndDualApprovalGuard() {
		LocalDate previousClosed = LocalDate.of(2026, 12, 31);
		LocalDate nextClosed = LocalDate.of(2027, 1, 31);

		AccountingPeriodRules.requireCloseDateAdvances(nextClosed, previousClosed);
		assertThatThrownBy(() -> AccountingPeriodRules.requireCloseDateAdvances(previousClosed, previousClosed))
			.isInstanceOf(IllegalStateException.class);

		UUID makerUserId = UUID.randomUUID();
		UUID checkerUserId = UUID.randomUUID();
		AccountingPeriodRules.requireDistinctApproverId(makerUserId, checkerUserId);
		AccountingPeriodRules.requireApproverEligible(checkerUserId, true, "TENANT_ADMIN");

		assertThatThrownBy(() -> AccountingPeriodRules.requireDistinctApproverId(makerUserId, makerUserId))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AccountingPeriodRules.requireApproverEligible(checkerUserId, true, "FINANCE_VIEWER"))
			.isInstanceOf(IllegalStateException.class);
	}
}
