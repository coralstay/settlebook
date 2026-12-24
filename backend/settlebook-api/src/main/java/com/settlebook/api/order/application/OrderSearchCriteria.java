// ---
// title: settlebook-api/order/application/OrderSearchCriteria
// description: '배달 주문 목록 검색 필터 조건과 조회 상한을 캡슐화하는 불변 조회 파라미터 객체'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 주문 목록 검색은 7개 이상의 선택적 필터를 조합하므로 위치 기반 다중 인자를 전달하면 가독성과 매개변수 상한이 깨진다.
// [동작] 기간 상한(366일)을 검증하고 조회 건수를 1..200 범위로 보정한 불변 검색 조건 레코드를 제공한다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest 및 checkstyleMain으로 검증한다.
// [한계] 테넌트 식별자는 TenantContext에서 별도로 해석하며 이 객체에 포함하지 않는다.

package com.settlebook.api.order.application;

import com.settlebook.api.kernel.ContractGuards;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Immutable search criteria value object for filtered delivery order queries.
 */
public record OrderSearchCriteria(
	@Nullable LocalDate from,
	@Nullable LocalDate to,
	@Nullable UUID storeId,
	@Nullable String platformCode,
	@Nullable String status,
	@Nullable String externalOrderIdQuery,
	int limit
) {
	static final int MIN_LIST_LIMIT = 1;
	static final int MAX_LIST_LIMIT = 200;
	public static final int DEFAULT_LIST_LIMIT = 50;

	public OrderSearchCriteria {
		ContractGuards.requireDateRangeBounded(from, to, OrderService.MAX_QUERY_RANGE_DAYS, "orders");
		limit = Math.clamp(limit, MIN_LIST_LIMIT, MAX_LIST_LIMIT);
	}
}
