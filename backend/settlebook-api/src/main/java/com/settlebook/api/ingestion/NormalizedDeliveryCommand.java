// ---
// title: settlebook-api/ingestion/NormalizedDeliveryCommand
// description: '배달 플랫폼 어댑터가 생성하는 정수 원 단위 표준 배달 주문·취소 이벤트 레코드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] 플랫폼별 JSON 어휘 차이를 제거해 정산 엔진과 적재 서비스가 하나의 불변 입력 모델만 다루도록 해야 한다.
// [동작] 주문·취소 유형, 매장·주문 식별자, UTC 주문 시각, 매출·배달비·쿠폰·면세 금액을 정수 원(long) 필드로 보유한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3PubSubEmulatorIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 통화는 원화(KRW) 정수 단일 기준이며 개별 메뉴 품목 상세나 부분 환불 금액 구조는 포함하지 않는다.

package com.settlebook.api.ingestion;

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
	public enum EventType {
		ORDER_COMPLETED,
		ORDER_CANCELLED
	}
}
