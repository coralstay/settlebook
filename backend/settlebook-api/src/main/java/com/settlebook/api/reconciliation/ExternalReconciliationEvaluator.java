// ---
// title: settlebook-api/reconciliation/ExternalReconciliationEvaluator
// description: '배달 플랫폼 외부 정산서·내부 주문/전표·외부 회계 전표 간 키 단위 집합 차집합을 판정하는 순수 2계층 대사 평가기'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-22'
// ---
// [왜] 합계 금액(SUM)만 비교하는 1계층 내부 대사는 웹훅 미발송 누락, 외부 회계 수동 삭제·유령 전표,
//   +X/-X 상쇄 착시, 규칙 단가 차이를 놓치므로 주문·멱등 키 단위의 순수 집합 차집합 평가기가 필요하다.
// [동작] 입력: 1계층 내부 스냅샷, 외부 플랫폼 정산서 주문 목록, 내부 주문·전송 전표 키 목록, 외부 회계 전표 목록 →
//   처리: 주문 키(platform:orderId) 및 멱등 키 기준 6종 차집합·단가 차이 산출 및 표준 원인 코드 분류 →
//   출력: ExternalGroundTruthReport 불변 레코드.
// [확인] ConcurrencyAndReconciliationExperimentTest 및 FailurePointSafeguardTest로 검증한다.
// [한계] 입력 목록은 단일 고객사·단일 영업일 단위를 전제하며 대용량 스트리밍 분할 비교는 추후 확장 대상이다.

package com.settlebook.api.reconciliation;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.voucher.VoucherDispatchService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.NonNull;
import lombok.experimental.UtilityClass;

/**
 * Pure zero-I/O 2-tier key-level set-difference evaluator comparing external delivery platform statements,
 * internal Settlebook ledger/order books, and external Accounting ERP posted vouchers.
 */
@UtilityClass
public class ExternalReconciliationEvaluator {

	public static ExternalGroundTruthReport evaluate(
		@NonNull LocalDate businessDate,
		@NonNull ReconciliationService.ReconciliationRunView internalRun,
		@NonNull List<ExternalPlatformOrderItem> externalPlatformOrders,
		@NonNull List<InternalOrderRecord> internalOrders,
		@NonNull List<InternalSentVoucherRecord> internalSentVouchers,
		@NonNull List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers
	) {
		return evaluate(
			businessDate,
			internalRun,
			externalPlatformOrders,
			!externalPlatformOrders.isEmpty(),
			internalOrders,
			internalSentVouchers,
			externalErpVouchers
		);
	}

	public static ExternalGroundTruthReport evaluate(
		@NonNull LocalDate businessDate,
		@NonNull ReconciliationService.ReconciliationRunView internalRun,
		@NonNull List<ExternalPlatformOrderItem> externalPlatformOrders,
		boolean verifyPlatformStatement,
		@NonNull List<InternalOrderRecord> internalOrders,
		@NonNull List<InternalSentVoucherRecord> internalSentVouchers,
		@NonNull List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers
	) {
		// Axis 1: External Delivery Platform Statement <-> Internal Settlebook normalized_orders
		Map<String, Long> extOrderByKey = new LinkedHashMap<>();
		for (ExternalPlatformOrderItem item : externalPlatformOrders) {
			String key = normalizeOrderKey(item.platformCode(), item.externalOrderId());
			if (extOrderByKey.put(key, item.netPaymentKrw()) != null) {
				throw new IllegalArgumentException("Duplicate external platform order key in statement: " + key);
			}
		}

		List<String> missingInSettlebook = new ArrayList<>();
		List<String> extraInSettlebook = new ArrayList<>();
		List<String> platformAmountDrifts = new ArrayList<>();
		Map<String, Long> intOrderByKey = new LinkedHashMap<>();
		for (InternalOrderRecord item : internalOrders) {
			String key = normalizeOrderKey(item.platformCode(), item.externalOrderId());
			if (intOrderByKey.put(key, item.netPaymentKrw()) != null) {
				extraInSettlebook.add("DUPLICATE_INTERNAL:" + key);
			}
		}

		if (verifyPlatformStatement) {
			for (Map.Entry<String, Long> ext : extOrderByKey.entrySet()) {
				Long internalAmt = intOrderByKey.get(ext.getKey());
				if (internalAmt == null) {
					missingInSettlebook.add(ext.getKey());
				} else if (!internalAmt.equals(ext.getValue())) {
					platformAmountDrifts.add(ext.getKey() + " (external=" + ext.getValue() + ", internal=" + internalAmt + ")");
				}
			}
			for (String intKey : intOrderByKey.keySet()) {
				if (!extOrderByKey.containsKey(intKey)) {
					extraInSettlebook.add(intKey);
				}
			}
		}

		// Axis 2: Internal SENT accounting_vouchers <-> External Accounting ERP stored vouchers
		List<String> missingInExternalErp = new ArrayList<>();
		List<String> orphanInExternalErp = new ArrayList<>();
		List<String> erpAmountDrifts = new ArrayList<>();
		Map<String, InternalSentVoucherRecord> intVoucherByKey = new LinkedHashMap<>();
		for (InternalSentVoucherRecord item : internalSentVouchers) {
			String key = item.idempotencyKey().trim();
			if (intVoucherByKey.put(key, item) != null) {
				missingInExternalErp.add("DUPLICATE_INTERNAL_VOUCHER:" + key);
			}
		}
		Map<String, VoucherDispatchService.ExternalErpVoucherSnapshot> extVoucherByKey = new LinkedHashMap<>();
		for (VoucherDispatchService.ExternalErpVoucherSnapshot item : externalErpVouchers) {
			String key = item.idempotencyKey().trim();
			if (extVoucherByKey.put(key, item) != null) {
				orphanInExternalErp.add("DUPLICATE_EXTERNAL_ERP:" + key);
			}
		}

		for (Map.Entry<String, InternalSentVoucherRecord> sent : intVoucherByKey.entrySet()) {
			VoucherDispatchService.ExternalErpVoucherSnapshot ext = extVoucherByKey.get(sent.getKey());
			if (ext == null) {
				missingInExternalErp.add(sent.getKey());
			} else if (ext.totalAmountKrw() != sent.getValue().totalDebitKrw()) {
				erpAmountDrifts.add(sent.getKey() + " (external=" + ext.totalAmountKrw() + ", internal=" + sent.getValue().totalDebitKrw() + ")");
			}
		}
		for (Map.Entry<String, VoucherDispatchService.ExternalErpVoucherSnapshot> ext : extVoucherByKey.entrySet()) {
			if (!intVoucherByKey.containsKey(ext.getKey())) {
				String label = ext.getValue().externalVoucherNo().isBlank()
					? ext.getKey()
					: ext.getKey() + " (" + ext.getValue().externalVoucherNo() + ")";
				orphanInExternalErp.add(label);
			}
		}

		boolean hasPlatformDrift = !missingInSettlebook.isEmpty() || !extraInSettlebook.isEmpty() || !platformAmountDrifts.isEmpty();
		boolean hasErpDivergence = !missingInExternalErp.isEmpty() || !orphanInExternalErp.isEmpty() || !erpAmountDrifts.isEmpty();

		Set<String> reasons = new LinkedHashSet<>();
		String internalReason = String.valueOf(internalRun.details().getOrDefault("reasonCode", internalRun.status()));
		boolean internalAlertable = Boolean.TRUE.equals(internalRun.details().get("alertable"));
		if (!"MATCHED".equals(internalReason)) {
			reasons.add(internalReason);
		}
		if (hasPlatformDrift) {
			reasons.add("EXTERNAL_PLATFORM_DRIFT");
		}
		if (hasErpDivergence) {
			reasons.add("ERP_LEDGER_DIVERGENCE");
		}
		if (reasons.isEmpty()) {
			reasons.add("MATCHED");
		}

		boolean matched = "MATCHED".equals(internalRun.status()) && !hasPlatformDrift && !hasErpDivergence;
		boolean alertable = hasPlatformDrift || hasErpDivergence || internalAlertable;

		return new ExternalGroundTruthReport(
			businessDate,
			matched ? "MATCHED" : "MISMATCHED",
			alertable,
			List.copyOf(reasons),
			internalRun,
			externalPlatformOrders.size(),
			internalOrders.size(),
			externalErpVouchers.size(),
			internalSentVouchers.size(),
			List.copyOf(missingInSettlebook),
			List.copyOf(extraInSettlebook),
			List.copyOf(platformAmountDrifts),
			List.copyOf(missingInExternalErp),
			List.copyOf(orphanInExternalErp),
			List.copyOf(erpAmountDrifts)
		);
	}

	private static String normalizeOrderKey(String platformCode, String externalOrderId) {
		return platformCode.trim().toUpperCase(Locale.ROOT) + ":" + externalOrderId.trim();
	}

	public record InternalOrderRecord(
		@NonNull String platformCode,
		@NonNull String externalOrderId,
		long netPaymentKrw
	) {
	}

	public record InternalSentVoucherRecord(
		@NonNull String idempotencyKey,
		String externalVoucherNo,
		long totalDebitKrw
	) {
	}

	public record ExternalPlatformOrderItem(
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String platformCode,
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String externalOrderId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long netPaymentKrw
	) {
		public ExternalPlatformOrderItem {
			ContractGuards.requireMaxLength(platformCode, 32, "platformCode");
			ContractGuards.requireMaxLength(externalOrderId, 128, "externalOrderId");
		}
	}

	public record ExternalGroundTruthReport(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"MATCHED", "MISMATCHED"}
		) String status,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean alertable,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> reasonCodes,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReconciliationService.ReconciliationRunView internalRun,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int externalPlatformOrderCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int internalOrderCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int externalErpVoucherCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int internalSentVoucherCount,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> missingInSettlebookOrders,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> extraInSettlebookOrders,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> platformAmountDriftOrders,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> missingInExternalErpVouchers,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> orphanInExternalErpVouchers,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> erpAmountDriftVouchers
	) {
		private static final Set<String> ALLOWED_STATUSES = Set.of("MATCHED", "MISMATCHED");

		public ExternalGroundTruthReport {
			ContractGuards.requireAllowed(status, ALLOWED_STATUSES, "status");
			reasonCodes = ContractGuards.immutableList(reasonCodes, "reasonCodes");
			if (reasonCodes.isEmpty()) {
				throw new IllegalArgumentException("reasonCodes must not be empty");
			}
			ContractGuards.requireNonNegative(externalPlatformOrderCount, "externalPlatformOrderCount");
			ContractGuards.requireNonNegative(internalOrderCount, "internalOrderCount");
			ContractGuards.requireNonNegative(externalErpVoucherCount, "externalErpVoucherCount");
			ContractGuards.requireNonNegative(internalSentVoucherCount, "internalSentVoucherCount");
			missingInSettlebookOrders = ContractGuards.immutableList(missingInSettlebookOrders, "missingInSettlebookOrders");
			extraInSettlebookOrders = ContractGuards.immutableList(extraInSettlebookOrders, "extraInSettlebookOrders");
			platformAmountDriftOrders = ContractGuards.immutableList(platformAmountDriftOrders, "platformAmountDriftOrders");
			missingInExternalErpVouchers = ContractGuards.immutableList(missingInExternalErpVouchers, "missingInExternalErpVouchers");
			orphanInExternalErpVouchers = ContractGuards.immutableList(orphanInExternalErpVouchers, "orphanInExternalErpVouchers");
			erpAmountDriftVouchers = ContractGuards.immutableList(erpAmountDriftVouchers, "erpAmountDriftVouchers");
		}
	}
}
