// ---
// title: settlebook-api/kernel/OrderStatus
// description: '정규화 배달 주문의 상태와 취소 가능 여부를 정의하는 도메인 열거형'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 주문 취소 중복 판정과 대사 제외 필터가 문자열 리터럴("COMPLETED", "CANCELLED")에 의존하던 원시 타입 집착을 제거한다.
// [동작] COMPLETED, PARTIALLY_CANCELLED, CANCELLED, ADJUSTED 상태와 취소 판별·파싱을 제공한다.
// [확인] DomainModelInvariantTest, M3EndToEndPipelineIntegrationTest, M4ReconciliationAndQueryOptimizationTest로 검증했다.
// [한계] 데이터베이스 V1 normalized_orders.order_status CHECK 제약의 4종 상태에 1:1 대응한다.

package com.settlebook.api.kernel;

import java.util.Locale;

/**
 * Lifecycle states of a canonical normalized delivery order.
 */
public enum OrderStatus {
	COMPLETED,
	PARTIALLY_CANCELLED,
	CANCELLED,
	ADJUSTED;

	public boolean isCancelled() {
		return this == CANCELLED;
	}

	public static OrderStatus fromCode(String code) {
		if (code == null || code.isBlank()) {
			throw new IllegalArgumentException("OrderStatus code must not be blank");
		}
		return OrderStatus.valueOf(code.trim().toUpperCase(Locale.ROOT));
	}
}
