// ---
// title: settlebook-api/ingestion/domain/NormalizedDeliveryCommand
// description: '배달 플랫폼 어댑터가 생성하는 정수 원 단위 표준 배달 주문·취소 이벤트 레코드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 플랫폼별 JSON 어휘 차이를 제거해 정산 엔진과 적재 서비스가 하나의 불변 입력 모델만 다루도록 해야 한다.
// [동작] 주문·취소 유형, 매장·주문 식별자 길이 상한, 허용 영업 시각 창, 비음수·상한 정수 원(long) 금액을 콤팩트 생성자에서 강제한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3PubSubEmulatorIntegrationTest, FailurePointSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 통화는 원화(KRW) 정수 단일 기준이며 개별 메뉴 품목 상세나 부분 환불 금액 구조는 포함하지 않는다.

package com.settlebook.api.ingestion.domain;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import java.time.Instant;
import lombok.Builder;
import lombok.NonNull;
import lombok.With;

/**
 * Canonical normalized delivery event produced by platform-specific adapters.
 */
@Builder(toBuilder = true)
@With
public record NormalizedDeliveryCommand(
	@NonNull String platformCode,
	@NonNull String externalEventId,
	@NonNull EventType eventType,
	@NonNull String storeCode,
	@NonNull String externalOrderId,
	@NonNull Instant orderedAt,
	long grossAmountKrw,
	long deliveryFeeKrw,
	long platformCouponKrw,
	long hqCouponKrw,
	long storeCouponKrw,
	long sharedPromoCouponKrw,
	long vatExemptKrw
) {
	public static final int MAX_PLATFORM_CODE_LENGTH = 32;
	public static final int MAX_EXTERNAL_EVENT_ID_LENGTH = 128;
	public static final int MAX_STORE_CODE_LENGTH = 64;
	// Fits "VCH:ORIG:" + platformCode(<=32) + ":" + externalOrderId <= 128 for accounting_vouchers.idempotency_key
	public static final int MAX_EXTERNAL_ORDER_ID_LENGTH = 80;

	public NormalizedDeliveryCommand {
		platformCode = ContractGuards.requireMaxLength(platformCode, MAX_PLATFORM_CODE_LENGTH, "platformCode").trim();
		externalEventId = ContractGuards.requireMaxLength(externalEventId, MAX_EXTERNAL_EVENT_ID_LENGTH, "externalEventId").trim();
		storeCode = ContractGuards.requireMaxLength(storeCode, MAX_STORE_CODE_LENGTH, "storeCode").trim();
		externalOrderId = ContractGuards.requireMaxLength(externalOrderId, MAX_EXTERNAL_ORDER_ID_LENGTH, "externalOrderId").trim();
		ContractGuards.requireBusinessTimestampWindow(orderedAt, "orderedAt");
		validateBoundedAmount("grossAmountKrw", grossAmountKrw);
		validateBoundedAmount("deliveryFeeKrw", deliveryFeeKrw);
		validateBoundedAmount("platformCouponKrw", platformCouponKrw);
		validateBoundedAmount("hqCouponKrw", hqCouponKrw);
		validateBoundedAmount("storeCouponKrw", storeCouponKrw);
		validateBoundedAmount("sharedPromoCouponKrw", sharedPromoCouponKrw);
		validateBoundedAmount("vatExemptKrw", vatExemptKrw);
	}

	private static void validateBoundedAmount(String field, long value) {
		if (value < 0L || value > SettlementOrderInput.MAX_ORDER_AMOUNT_KRW) {
			throw new IllegalArgumentException(
				field + " must be between 0 and " + SettlementOrderInput.MAX_ORDER_AMOUNT_KRW + ", got: " + value
			);
		}
	}

	public OrderCoreFingerprint coreFingerprint() {
		return new OrderCoreFingerprint(
			storeCode,
			externalOrderId,
			grossAmountKrw,
			deliveryFeeKrw,
			platformCouponKrw,
			hqCouponKrw,
			storeCouponKrw,
			sharedPromoCouponKrw,
			vatExemptKrw
		);
	}

	public record OrderCoreFingerprint(
		String storeCode,
		String externalOrderId,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long platformCouponKrw,
		long hqCouponKrw,
		long storeCouponKrw,
		long sharedPromoCouponKrw,
		long vatExemptKrw
	) {
	}

	public enum EventType {
		ORDER_COMPLETED,
		ORDER_CANCELLED
	}
}
