// ---
// title: settlebook-api/order/application/PartialRefundPersistenceCommand
// description: '부분 환불 원자 영속화·분개 조립·일별 정산 차감에 전달하는 불변 커맨드 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 부분 환불 쓰기 경로(OrderPartialRefundService, OrderRefundCommandRepository, OrderRefundQueryRepository,
//   PartialRefundLedgerLineBuilder)가 동일한 분개·금액·계정과목 스냅샷을 위치 기반 다중 인자 없이 공유해야 한다.
// [동작] 잠금된 주문 엔티티, 목표 주문 상태, 분해 금액, 계정과목 코드, 잔여 외상매출금, 감사 시각을 불변 레코드로 묶는다.
// [확인] OrderSearchPartialRefundAndCsvIntegrationTest 및 checkstyleMain으로 검증한다.
// [한계] 패키지 내부 전용 커맨드이며 금액 불변식은 PartialRefundCalculator가 선행 검증한다.

package com.settlebook.api.order.application;

import com.settlebook.api.domain.order.NormalizedOrderEntity;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record PartialRefundPersistenceCommand(
	NormalizedOrderEntity lockedOrder,
	String newOrderStatus,
	LocalDate refundBusinessDate,
	int ruleVersion,
	@Nullable UUID originalEntryId,
	String ledgerIdemKey,
	long refundAmountKrw,
	long goodsRefundKrw,
	long refundSupplyKrw,
	long refundVatKrw,
	long deliveryRefundKrw,
	String allowanceAccountCode,
	String vatPayableAccountCode,
	String deliveryFeePayableAccountCode,
	String receivableAccountCode,
	long remainingPositiveReceivableKrw,
	String description,
	String lineMemo,
	Instant now
) {
}
