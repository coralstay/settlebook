// ---
// title: settlebook-api/outbox/domain/VoucherDispatchDeferredException
// description: '회로 차단기 OPEN·벌크헤드 포화·인터럽트 등 일시 유예로 전표 전송이 보류되었음을 아웃박스 워커에 전달하는 예외'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 외부 회계 회로 차단기 OPEN이나 벌크헤드 포화로 전표 전송이 일시 유예될 때 일반 실패 예외로 전파하면
//   전표 attemptCount는 보존되면서도 outbox_events.retry_count만 5회 소진되어 DEAD_LETTER로 격리되는 불일치가 생긴다.
// [동작] DirectVoucherEventPublisher가 일시 유예 응답을 감지할 때 본 예외를 던지고,
//   OutboxRelayWorker가 이를 잡아 재시도 예산을 차감하지 않고 다음 시도 시각만 연기한다.
// [확인] OutboxAndSubscriberSafeguardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 외부 HTTP 5xx/429 오류에는 사용하지 않으며 반드시 일시 유예(deferral) 신호에만 사용한다.

package com.settlebook.api.outbox.domain;

/**
 * Signals that direct voucher dispatch was transiently deferred (e.g. circuit breaker OPEN or bulkhead saturated)
 * without consuming voucher attempt budget, so the outbox relay should reschedule without burning retryCount.
 */
public class VoucherDispatchDeferredException extends RuntimeException {

	public VoucherDispatchDeferredException(String message) {
		super(message);
	}
}
