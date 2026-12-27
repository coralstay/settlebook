// ---
// title: settlebook-api/reconciliation/application/ExternalReconciliationEvaluator
// description: '배달 플랫폼 외부 정산서·내부 주문/전표·외부 회계 전표 간 키 단위 집합 차집합을 판정하는 순수 2계층 대사 평가기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-27'
// ---
// [왜] 합계 금액(SUM)만 비교하는 1계층 내부 대사는 웹훅 미발송 누락, 외부 회계 수동 삭제·유령 전표,
//   +X/-X 상쇄 착시, 규칙 단가 차이를 놓치므로 주문·멱등 키 단위의 순수 집합 차집합 평가기가 필요하다.
// [동작] 입력: ExternalReconciliationInput(1계층 스냅샷, 외부 플랫폼 정산서, 내부 주문·전송 전표·진행 중 전표 키, 외부 회계 전표) →
//   처리: 주문 키(platform:orderId) 및 멱등 키 기준 6종 차집합·단가 차이 산출 및 표준 원인 코드 분류 →
//   출력: ExternalGroundTruthReport 불변 레코드.
// [확인] ConcurrencyAndReconciliationExperimentTest, ExternalReconciliationEvaluatorUnitTest 및 FailurePointSafeguardTest로 검증한다.
// [한계] 입력 목록은 단일 고객사·단일 영업일 단위를 전제하며 대용량 스트리밍 분할 비교는 추후 확장 대상이다.

package com.settlebook.api.reconciliation.application;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.voucher.application.VoucherDispatchService;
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

	public static ExternalGroundTruthReport evaluate(@NonNull ExternalReconciliationInput input) {
		PlatformAxisComparison platformAxis = comparePlatformStatementAxis(
			input.externalPlatformOrders(),
			input.verifyPlatformStatement(),
			input.internalOrders()
		);
		ErpAxisComparison erpAxis = compareExternalErpAxis(
			input.internalSentVouchers(),
			input.externalErpVouchers(),
			input.inFlightInternalVoucherAmountsByKey()
		);
		List<String> reasonCodes = classifyReasonCodes(
			input.internalRun(), platformAxis.hasDrift(), erpAxis.hasDivergence()
		);

		boolean isInternalAlertable = Boolean.TRUE.equals(input.internalRun().details().get("alertable"));
		boolean isMatched = "MATCHED".equals(input.internalRun().status())
			&& !platformAxis.hasDrift()
			&& !erpAxis.hasDivergence();
		boolean isAlertable = platformAxis.hasDrift() || erpAxis.hasDivergence() || isInternalAlertable;

		return new ExternalGroundTruthReport(
			input.businessDate(),
			isMatched ? "MATCHED" : "MISMATCHED",
			isAlertable,
			reasonCodes,
			input.internalRun(),
			input.externalPlatformOrders().size(),
			input.internalOrders().size(),
			input.externalErpVouchers().size(),
			input.internalSentVouchers().size(),
			platformAxis.missingInSettlebook(),
			platformAxis.extraInSettlebook(),
			platformAxis.amountDrifts(),
			erpAxis.missingInExternalErp(),
			erpAxis.orphanInExternalErp(),
			erpAxis.amountDrifts()
		);
	}

	private static PlatformAxisComparison comparePlatformStatementAxis(
		List<ExternalPlatformOrderItem> externalPlatformOrders,
		boolean verifyPlatformStatement,
		List<InternalOrderRecord> internalOrders
	) {
		if (!verifyPlatformStatement) {
			return new PlatformAxisComparison(List.of(), List.of(), List.of());
		}
		Map<String, Long> externalAmountsByOrderKey = indexExternalPlatformOrders(externalPlatformOrders);
		List<String> missingInSettlebook = new ArrayList<>();
		List<String> extraInSettlebook = new ArrayList<>();
		List<String> platformAmountDrifts = new ArrayList<>();
		Map<String, Long> internalAmountsByOrderKey = indexInternalOrders(internalOrders, extraInSettlebook);

		collectPlatformAxisDiscrepancies(
			externalAmountsByOrderKey,
			internalAmountsByOrderKey,
			missingInSettlebook,
			extraInSettlebook,
			platformAmountDrifts
		);
		return new PlatformAxisComparison(
			List.copyOf(missingInSettlebook),
			List.copyOf(extraInSettlebook),
			List.copyOf(platformAmountDrifts)
		);
	}

	private static Map<String, Long> indexExternalPlatformOrders(
		List<ExternalPlatformOrderItem> externalPlatformOrders
	) {
		Map<String, Long> externalAmountsByOrderKey = new LinkedHashMap<>();
		for (ExternalPlatformOrderItem externalOrder : externalPlatformOrders) {
			String orderKey = normalizeOrderKey(externalOrder.platformCode(), externalOrder.externalOrderId());
			if (externalAmountsByOrderKey.put(orderKey, externalOrder.netPaymentKrw()) != null) {
				throw new IllegalArgumentException("Duplicate external platform order key in statement: " + orderKey);
			}
		}
		return externalAmountsByOrderKey;
	}

	private static Map<String, Long> indexInternalOrders(
		List<InternalOrderRecord> internalOrders,
		List<String> extraInSettlebook
	) {
		Map<String, Long> internalAmountsByOrderKey = new LinkedHashMap<>();
		for (InternalOrderRecord internalOrder : internalOrders) {
			String orderKey = normalizeOrderKey(internalOrder.platformCode(), internalOrder.externalOrderId());
			if (internalAmountsByOrderKey.putIfAbsent(orderKey, internalOrder.netPaymentKrw()) != null) {
				extraInSettlebook.add("DUPLICATE_INTERNAL:" + orderKey);
			}
		}
		return internalAmountsByOrderKey;
	}

	private static void collectPlatformAxisDiscrepancies(
		Map<String, Long> externalAmountsByOrderKey,
		Map<String, Long> internalAmountsByOrderKey,
		List<String> missingInSettlebook,
		List<String> extraInSettlebook,
		List<String> platformAmountDrifts
	) {
		for (Map.Entry<String, Long> externalEntry : externalAmountsByOrderKey.entrySet()) {
			String orderKey = externalEntry.getKey();
			Long externalNetAmountKrw = externalEntry.getValue();
			Long internalNetAmountKrw = internalAmountsByOrderKey.get(orderKey);
			if (internalNetAmountKrw == null) {
				missingInSettlebook.add(orderKey);
			} else if (!internalNetAmountKrw.equals(externalNetAmountKrw)) {
				platformAmountDrifts.add(
					orderKey + " (external=" + externalNetAmountKrw + ", internal=" + internalNetAmountKrw + ")"
				);
			}
		}
		for (String internalOrderKey : internalAmountsByOrderKey.keySet()) {
			if (!externalAmountsByOrderKey.containsKey(internalOrderKey)) {
				extraInSettlebook.add(internalOrderKey);
			}
		}
	}

	private static ErpAxisComparison compareExternalErpAxis(
		List<InternalSentVoucherRecord> internalSentVouchers,
		List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers,
		Map<String, Long> inFlightInternalVoucherAmountsByKey
	) {
		List<String> missingInExternalErp = new ArrayList<>();
		List<String> orphanInExternalErp = new ArrayList<>();
		List<String> erpAmountDrifts = new ArrayList<>();

		Map<String, InternalSentVoucherRecord> internalVouchersByKey = indexInternalSentVouchers(
			internalSentVouchers,
			missingInExternalErp
		);
		Map<String, VoucherDispatchService.ExternalErpVoucherSnapshot> externalVouchersByKey = indexExternalErpVouchers(
			externalErpVouchers,
			orphanInExternalErp
		);
		collectSentAgainstExternalErpDiscrepancies(
			internalVouchersByKey,
			externalVouchersByKey,
			missingInExternalErp,
			erpAmountDrifts
		);
		collectOrphanExternalErpVouchers(
			internalVouchersByKey,
			externalVouchersByKey,
			inFlightInternalVoucherAmountsByKey,
			orphanInExternalErp,
			erpAmountDrifts
		);

		return new ErpAxisComparison(
			List.copyOf(missingInExternalErp),
			List.copyOf(orphanInExternalErp),
			List.copyOf(erpAmountDrifts)
		);
	}

	private static Map<String, InternalSentVoucherRecord> indexInternalSentVouchers(
		List<InternalSentVoucherRecord> internalSentVouchers,
		List<String> missingInExternalErp
	) {
		Map<String, InternalSentVoucherRecord> internalVouchersByKey = new LinkedHashMap<>();
		for (InternalSentVoucherRecord sentVoucher : internalSentVouchers) {
			String idempotencyKey = sentVoucher.idempotencyKey().trim();
			if (internalVouchersByKey.putIfAbsent(idempotencyKey, sentVoucher) != null) {
				missingInExternalErp.add("DUPLICATE_INTERNAL_VOUCHER:" + idempotencyKey);
			}
		}
		return internalVouchersByKey;
	}

	private static Map<String, VoucherDispatchService.ExternalErpVoucherSnapshot> indexExternalErpVouchers(
		List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers,
		List<String> orphanInExternalErp
	) {
		Map<String, VoucherDispatchService.ExternalErpVoucherSnapshot> externalVouchersByKey = new LinkedHashMap<>();
		for (VoucherDispatchService.ExternalErpVoucherSnapshot externalVoucher : externalErpVouchers) {
			String idempotencyKey = externalVoucher.idempotencyKey().trim();
			if (externalVouchersByKey.putIfAbsent(idempotencyKey, externalVoucher) != null) {
				orphanInExternalErp.add("DUPLICATE_EXTERNAL_ERP:" + idempotencyKey);
			}
		}
		return externalVouchersByKey;
	}

	private static void collectSentAgainstExternalErpDiscrepancies(
		Map<String, InternalSentVoucherRecord> internalVouchersByKey,
		Map<String, VoucherDispatchService.ExternalErpVoucherSnapshot> externalVouchersByKey,
		List<String> missingInExternalErp,
		List<String> erpAmountDrifts
	) {
		for (Map.Entry<String, InternalSentVoucherRecord> sentEntry : internalVouchersByKey.entrySet()) {
			String idempotencyKey = sentEntry.getKey();
			InternalSentVoucherRecord sentVoucher = sentEntry.getValue();
			VoucherDispatchService.ExternalErpVoucherSnapshot externalVoucher = externalVouchersByKey.get(idempotencyKey);
			if (externalVoucher == null) {
				missingInExternalErp.add(idempotencyKey);
			} else if (externalVoucher.totalAmountKrw() != sentVoucher.totalDebitKrw()) {
				erpAmountDrifts.add(
					idempotencyKey
						+ " (external=" + externalVoucher.totalAmountKrw()
						+ ", internal=" + sentVoucher.totalDebitKrw() + ")"
				);
			}
		}
	}

	private static void collectOrphanExternalErpVouchers(
		Map<String, InternalSentVoucherRecord> internalVouchersByKey,
		Map<String, VoucherDispatchService.ExternalErpVoucherSnapshot> externalVouchersByKey,
		Map<String, Long> inFlightInternalVoucherAmountsByKey,
		List<String> orphanInExternalErp,
		List<String> erpAmountDrifts
	) {
		for (Map.Entry<String, VoucherDispatchService.ExternalErpVoucherSnapshot> externalEntry : externalVouchersByKey.entrySet()) {
			String idempotencyKey = externalEntry.getKey();
			if (internalVouchersByKey.containsKey(idempotencyKey)) {
				continue;
			}
			if (inFlightInternalVoucherAmountsByKey.containsKey(idempotencyKey)) {
				Long expectedAmountKrw = inFlightInternalVoucherAmountsByKey.get(idempotencyKey);
				long externalAmountKrw = externalEntry.getValue().totalAmountKrw();
				if (expectedAmountKrw != null && expectedAmountKrw != externalAmountKrw) {
					erpAmountDrifts.add(
						idempotencyKey
							+ " (external=" + externalAmountKrw
							+ ", internal=" + expectedAmountKrw + ")"
					);
				}
				continue;
			}
			String externalVoucherNo = externalEntry.getValue().externalVoucherNo();
			String orphanLabel = externalVoucherNo.isBlank()
				? idempotencyKey
				: idempotencyKey + " (" + externalVoucherNo + ")";
			orphanInExternalErp.add(orphanLabel);
		}
	}

	private static List<String> classifyReasonCodes(
		ReconciliationService.ReconciliationRunView internalRun,
		boolean hasPlatformDrift,
		boolean hasErpDivergence
	) {
		Set<String> reasonCodes = new LinkedHashSet<>();
		String internalReasonCode = String.valueOf(internalRun.details().getOrDefault("reasonCode", internalRun.status()));
		if (!"MATCHED".equals(internalReasonCode)) {
			reasonCodes.add(internalReasonCode);
		}
		if (hasPlatformDrift) {
			reasonCodes.add("EXTERNAL_PLATFORM_DRIFT");
		}
		if (hasErpDivergence) {
			reasonCodes.add("ERP_LEDGER_DIVERGENCE");
		}
		if (reasonCodes.isEmpty()) {
			reasonCodes.add("MATCHED");
		}
		return List.copyOf(reasonCodes);
	}

	private record PlatformAxisComparison(
		List<String> missingInSettlebook,
		List<String> extraInSettlebook,
		List<String> amountDrifts
	) {
		boolean hasDrift() {
			return !missingInSettlebook.isEmpty() || !extraInSettlebook.isEmpty() || !amountDrifts.isEmpty();
		}
	}

	private record ErpAxisComparison(
		List<String> missingInExternalErp,
		List<String> orphanInExternalErp,
		List<String> amountDrifts
	) {
		boolean hasDivergence() {
			return !missingInExternalErp.isEmpty() || !orphanInExternalErp.isEmpty() || !amountDrifts.isEmpty();
		}
	}

	private static String normalizeOrderKey(String platformCode, String externalOrderId) {
		return platformCode.trim().toUpperCase(Locale.ROOT) + ":" + externalOrderId.trim();
	}

	public record ExternalReconciliationInput(
		@NonNull LocalDate businessDate,
		@NonNull ReconciliationService.ReconciliationRunView internalRun,
		@NonNull List<ExternalPlatformOrderItem> externalPlatformOrders,
		boolean verifyPlatformStatement,
		@NonNull List<InternalOrderRecord> internalOrders,
		@NonNull List<InternalSentVoucherRecord> internalSentVouchers,
		@NonNull List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers,
		@NonNull Map<String, Long> inFlightInternalVoucherAmountsByKey
	) {
		public ExternalReconciliationInput(
			@NonNull LocalDate businessDate,
			@NonNull ReconciliationService.ReconciliationRunView internalRun,
			@NonNull List<ExternalPlatformOrderItem> externalPlatformOrders,
			boolean verifyPlatformStatement,
			@NonNull List<InternalOrderRecord> internalOrders,
			@NonNull List<InternalSentVoucherRecord> internalSentVouchers,
			@NonNull List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers,
			@NonNull Set<String> inFlightInternalVoucherKeys
		) {
			this(
				businessDate,
				internalRun,
				externalPlatformOrders,
				verifyPlatformStatement,
				internalOrders,
				internalSentVouchers,
				externalErpVouchers,
				toUnverifiedInFlightAmountMap(inFlightInternalVoucherKeys)
			);
		}

		public ExternalReconciliationInput(
			@NonNull LocalDate businessDate,
			@NonNull ReconciliationService.ReconciliationRunView internalRun,
			@NonNull List<ExternalPlatformOrderItem> externalPlatformOrders,
			@NonNull List<InternalOrderRecord> internalOrders,
			@NonNull List<InternalSentVoucherRecord> internalSentVouchers,
			@NonNull List<VoucherDispatchService.ExternalErpVoucherSnapshot> externalErpVouchers
		) {
			this(
				businessDate,
				internalRun,
				externalPlatformOrders,
				!externalPlatformOrders.isEmpty(),
				internalOrders,
				internalSentVouchers,
				externalErpVouchers,
				Map.of()
			);
		}

		private static Map<String, Long> toUnverifiedInFlightAmountMap(Set<String> keys) {
			Map<String, Long> map = new LinkedHashMap<>();
			for (String key : keys) {
				map.put(key.trim(), null);
			}
			return java.util.Collections.unmodifiableMap(map);
		}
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
