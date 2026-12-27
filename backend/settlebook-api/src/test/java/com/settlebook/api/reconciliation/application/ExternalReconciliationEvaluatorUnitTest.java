// ---
// title: settlebook-api/test/reconciliation/application/ExternalReconciliationEvaluatorUnitTest
// description: '2계층 외부 정본 대사 순수 평가기(ExternalReconciliationEvaluator) 6종 차집합·중복 키 차단(외부/내부/ERP)·명시적 빈 명세서 검증(H8) 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-27'
// ---
// [왜] ExternalReconciliationEvaluator의 6종 차집합 판정과 중복 키 검출(C1)·명시적 빈 플랫폼 명세서 검증(H8)·
//   원인 코드·경보 플래그 분기에서 변이(PIT)가 살아남지 않도록 외부 I/O 없는 순수 단위 테스트로 검증해야 한다.
// [동작] 완전 일치, 플랫폼 누락/잉여/단가 차이, ERP 누락/고아(전표번호 유무)/금액 차이, 중복 외부·내부·ERP 키 차단,
//   verifyPlatformStatement=true일 때 빈 외부 명세서로 잉여 내부 주문을 포착하는 시나리오를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests ExternalReconciliationEvaluatorUnitTest :settlebook-api:pitest
// [한계] 영속 저장 및 외부 HTTP 호출은 AccountingPeriodAndExternalReconIntegrationTest가 검증한다.

package com.settlebook.api.reconciliation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalPlatformOrderItem;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.ExternalReconciliationInput;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.InternalOrderRecord;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator.InternalSentVoucherRecord;
import com.settlebook.api.voucher.application.VoucherDispatchService.ExternalErpVoucherSnapshot;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ExternalReconciliationEvaluatorUnitTest {

	private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
	private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
	private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 20, 3, 0, 0, 0, ZoneOffset.UTC);

	private static ReconciliationService.ReconciliationRunView runView(String status, String reasonCode, boolean alertable) {
		return new ReconciliationService.ReconciliationRunView(
			ID, DAY, status, 30_000L, 30_000L, 30_000L, 0L,
			Map.of("reasonCode", reasonCode, "alertable", alertable), NOW
		);
	}

	@Test
	void returnsMatchedWithZeroDiffsWhenAllAxesAgree() {
		var report = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MATCHED", "MATCHED", false),
			List.of(new ExternalPlatformOrderItem(" baemin_sim ", " ORD-1 ", 30_000L)),
			List.of(new InternalOrderRecord("BAEMIN_SIM", "ORD-1", 30_000L)),
			List.of(new InternalSentVoucherRecord("VCH:1", "ERP-1", 30_000L)),
			List.of(new ExternalErpVoucherSnapshot("ERP-1", "VCH:1", DAY, "ORIGINAL", 30_000L))
		));

		assertThat(report.status()).isEqualTo("MATCHED");
		assertThat(report.alertable()).isFalse();
		assertThat(report.reasonCodes()).containsExactly("MATCHED");
		assertThat(report.externalPlatformOrderCount()).isEqualTo(1);
		assertThat(report.internalOrderCount()).isEqualTo(1);
		assertThat(report.externalErpVoucherCount()).isEqualTo(1);
		assertThat(report.internalSentVoucherCount()).isEqualTo(1);
		assertThat(report.missingInSettlebookOrders()).isEmpty();
		assertThat(report.extraInSettlebookOrders()).isEmpty();
		assertThat(report.platformAmountDriftOrders()).isEmpty();
		assertThat(report.missingInExternalErpVouchers()).isEmpty();
		assertThat(report.orphanInExternalErpVouchers()).isEmpty();
		assertThat(report.erpAmountDriftVouchers()).isEmpty();
	}

	@Test
	void detectsAllSixSetDifferenceCategoriesAndClassifiesReasons() {
		var report = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MATCHED", "MATCHED", false),
			List.of(
				new ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-MISSING", 20_000L),
				new ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-DRIFT", 25_000L)
			),
			List.of(
				new InternalOrderRecord("BAEMIN_SIM", "ORD-DRIFT", 24_000L),
				new InternalOrderRecord("BAEMIN_SIM", "ORD-EXTRA", 15_000L)
			),
			List.of(
				new InternalSentVoucherRecord("VCH:MISSING", "ERP-M", 10_000L),
				new InternalSentVoucherRecord("VCH:DRIFT", "ERP-D", 12_000L)
			),
			List.of(
				new ExternalErpVoucherSnapshot("ERP-D", "VCH:DRIFT", DAY, "ORIGINAL", 11_000L),
				new ExternalErpVoucherSnapshot("ERP-ORPHAN-1", "VCH:ORPHAN1", DAY, "ORIGINAL", 9_000L),
				new ExternalErpVoucherSnapshot("   ", "VCH:ORPHAN2", DAY, "ORIGINAL", 8_000L)
			)
		));

		assertThat(report.status()).isEqualTo("MISMATCHED");
		assertThat(report.alertable()).isTrue();
		assertThat(report.reasonCodes()).containsExactly("EXTERNAL_PLATFORM_DRIFT", "ERP_LEDGER_DIVERGENCE");
		assertThat(report.missingInSettlebookOrders()).containsExactly("BAEMIN_SIM:ORD-MISSING");
		assertThat(report.extraInSettlebookOrders()).containsExactly("BAEMIN_SIM:ORD-EXTRA");
		assertThat(report.platformAmountDriftOrders()).containsExactly("BAEMIN_SIM:ORD-DRIFT (external=25000, internal=24000)");
		assertThat(report.missingInExternalErpVouchers()).containsExactly("VCH:MISSING");
		assertThat(report.orphanInExternalErpVouchers()).containsExactly("VCH:ORPHAN1 (ERP-ORPHAN-1)", "VCH:ORPHAN2");
		assertThat(report.erpAmountDriftVouchers()).containsExactly("VCH:DRIFT (external=11000, internal=12000)");
	}

	@Test
	void distinguishesSkippedEmptyStatementFromExplicitZeroOrderPlatformStatement() {
		var inFlight = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MISMATCHED", "PIPELINE_IN_FLIGHT", false),
			List.of(),
			List.of(new InternalOrderRecord("BAEMIN_SIM", "ORD-1", 30_000L)),
			List.of(),
			List.of()
		));
		assertThat(inFlight.status()).isEqualTo("MISMATCHED");
		assertThat(inFlight.alertable()).isFalse();
		assertThat(inFlight.reasonCodes()).containsExactly("PIPELINE_IN_FLIGHT");
		assertThat(inFlight.extraInSettlebookOrders()).isEmpty();

		// H8: Explicit verifyPlatformStatement=true with empty external list flags extra internal order
		var explicitEmpty = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MATCHED", "MATCHED", false),
			List.of(),
			true,
			List.of(new InternalOrderRecord("BAEMIN_SIM", "ORD-PHANTOM", 30_000L)),
			List.of(),
			List.of(),
			Set.of()
		));
		assertThat(explicitEmpty.status()).isEqualTo("MISMATCHED");
		assertThat(explicitEmpty.alertable()).isTrue();
		assertThat(explicitEmpty.reasonCodes()).containsExactly("EXTERNAL_PLATFORM_DRIFT");
		assertThat(explicitEmpty.extraInSettlebookOrders()).containsExactly("BAEMIN_SIM:ORD-PHANTOM");

		var hardMismatch = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MISMATCHED", "ERP_DISPATCH_FAILED", true),
			List.of(),
			List.of(),
			List.of(),
			List.of()
		));
		assertThat(hardMismatch.alertable()).isTrue();
		assertThat(hardMismatch.reasonCodes()).containsExactly("ERP_DISPATCH_FAILED");
	}

	@Test
	void rejectsDuplicateKeysAcrossAllThreeInputsAndEmptyReasonCodes() {
		assertThatThrownBy(() -> ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MATCHED", "MATCHED", false),
			List.of(
				new ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-DUP", 10_000L),
				new ExternalPlatformOrderItem("baemin_sim", " ORD-DUP ", 10_000L)
			),
			List.of(),
			List.of(),
			List.of()
		)))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Duplicate external platform order key");

		// C1: Duplicate internal order key (e.g. untrimmed whitespace collision) is surfaced as alertable MISMATCHED drift
		var dupInternal = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MATCHED", "MATCHED", false),
			List.of(new ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-1", 20_000L)),
			true,
			List.of(
				new InternalOrderRecord("BAEMIN_SIM", "ORD-1", 10_000L),
				new InternalOrderRecord("baemin_sim", " ORD-1 ", 20_000L)
			),
			List.of(),
			List.of(),
			Set.of()
		));
		assertThat(dupInternal.status()).isEqualTo("MISMATCHED");
		assertThat(dupInternal.alertable()).isTrue();
		assertThat(dupInternal.extraInSettlebookOrders()).contains("DUPLICATE_INTERNAL:BAEMIN_SIM:ORD-1");
		assertThat(dupInternal.platformAmountDriftOrders()).contains("BAEMIN_SIM:ORD-1 (external=20000, internal=10000)");

		// When verifyPlatformStatement=false, platform-axis indexing (including duplicate internal/external orders) is bypassed
		var skippedPlatformAxis = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MATCHED", "MATCHED", false),
			List.of(
				new ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-DUP", 10_000L),
				new ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-DUP", 10_000L)
			),
			false,
			List.of(
				new InternalOrderRecord("BAEMIN_SIM", "ORD-1", 10_000L),
				new InternalOrderRecord("BAEMIN_SIM", "ORD-1", 20_000L)
			),
			List.of(),
			List.of(),
			Set.of()
		));
		assertThat(skippedPlatformAxis.status()).isEqualTo("MATCHED");
		assertThat(skippedPlatformAxis.alertable()).isFalse();
		assertThat(skippedPlatformAxis.missingInSettlebookOrders()).isEmpty();
		assertThat(skippedPlatformAxis.extraInSettlebookOrders()).isEmpty();
		assertThat(skippedPlatformAxis.platformAmountDriftOrders()).isEmpty();

		// C1: Duplicate external ERP idempotencyKey is surfaced as alertable MISMATCHED orphan drift
		var dupErp = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MATCHED", "MATCHED", false),
			List.of(),
			false,
			List.of(),
			List.of(new InternalSentVoucherRecord("VCH:1", "ERP-1", 10_000L)),
			List.of(
				new ExternalErpVoucherSnapshot("ERP-1", "VCH:1", DAY, "ORIGINAL", 10_000L),
				new ExternalErpVoucherSnapshot("ERP-2", " VCH:1 ", DAY, "ORIGINAL", 10_000L)
			),
			Set.of()
		));
		assertThat(dupErp.status()).isEqualTo("MISMATCHED");
		assertThat(dupErp.alertable()).isTrue();
		assertThat(dupErp.orphanInExternalErpVouchers()).contains("DUPLICATE_EXTERNAL_ERP:VCH:1");

		assertThatThrownBy(() -> new ExternalReconciliationEvaluator.ExternalGroundTruthReport(
			DAY, "MATCHED", false, List.of(), runView("MATCHED", "MATCHED", false),
			0, 0, 0, 0, List.of(), List.of(), List.of(), List.of(), List.of(), List.of()
		))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("reasonCodes");
	}

	@Test
	void verifiesInFlightExternalVoucherAmountsInsteadOfBlindlySkippingDrift() {
		var inFlightMatched = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MISMATCHED", "PIPELINE_IN_FLIGHT", false),
			List.of(),
			false,
			List.of(),
			List.of(),
			List.of(new ExternalErpVoucherSnapshot("ERP-9", "VCH:INFLIGHT", DAY, "ORIGINAL", 25_000L)),
			Map.of("VCH:INFLIGHT", 25_000L)
		));
		assertThat(inFlightMatched.alertable()).isFalse();
		assertThat(inFlightMatched.orphanInExternalErpVouchers()).isEmpty();
		assertThat(inFlightMatched.erpAmountDriftVouchers()).isEmpty();

		var inFlightDrifted = ExternalReconciliationEvaluator.evaluate(new ExternalReconciliationInput(
			DAY,
			runView("MISMATCHED", "PIPELINE_IN_FLIGHT", false),
			List.of(),
			false,
			List.of(),
			List.of(),
			List.of(new ExternalErpVoucherSnapshot("ERP-9", "VCH:INFLIGHT", DAY, "ORIGINAL", 19_000L)),
			Map.of("VCH:INFLIGHT", 25_000L)
		));
		assertThat(inFlightDrifted.status()).isEqualTo("MISMATCHED");
		assertThat(inFlightDrifted.alertable()).isTrue();
		assertThat(inFlightDrifted.orphanInExternalErpVouchers()).isEmpty();
		assertThat(inFlightDrifted.erpAmountDriftVouchers())
			.containsExactly("VCH:INFLIGHT (external=19000, internal=25000)");
	}
}
