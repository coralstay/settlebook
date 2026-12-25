// ---
// title: settlebook-api/outbox/application/ServerlessInlineOutboxListener
// description: 'Cloud Run 스케일-투-제로 환경에서 커밋된 아웃박스 행을 요청 생명주기 안에서 즉시 중계하는 이벤트 리스너'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 요청 기반 과금(cpu_idle=true, min_instance_count=0) 서버리스 런타임에서는 @Scheduled 백그라운드 폴링이 유휴 시
//   동결되므로, 웹훅 커밋 직후 활성 HTTP 요청 안에서 전표 아웃박스를 즉시 전달해야 한다.
// [동작] settlebook.outbox.inline-flush=true일 때만 빈으로 등록되며, OutboxFlushRequestedEvent 수신 시
//   OutboxRelayWorker.relayPendingForTenant(tenantId)를 호출하고 일시적 중계 예외는 경고 로그만 남겨
//   이미 커밋된 웹훅 응답을 실패시키지 않는다.
// [확인] ServerlessInlineOutboxListenerTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 외부 회계 시뮬레이터 일시 장애로 인라인 중계가 실패하면 해당 행은 PENDING 상태로 PostgreSQL에 남아
//   다음 웹훅 유입 또는 관리자 수동 재시도 API 호출 시 다시 중계된다.

package com.settlebook.api.outbox.application;

import com.settlebook.api.kernel.event.OutboxFlushRequestedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Flushes pending tenant outbox rows inline within the active HTTP request when running in scale-to-zero serverless mode.
 */
@Component
@ConditionalOnProperty(prefix = "settlebook.outbox", name = "inline-flush", havingValue = "true")
public class ServerlessInlineOutboxListener {

	private static final Logger log = LoggerFactory.getLogger(ServerlessInlineOutboxListener.class);

	private final OutboxRelayWorker outboxRelayWorker;

	public ServerlessInlineOutboxListener(OutboxRelayWorker outboxRelayWorker) {
		this.outboxRelayWorker = outboxRelayWorker;
	}

	@EventListener
	public void onOutboxFlushRequested(OutboxFlushRequestedEvent event) {
		try {
			int relayed = outboxRelayWorker.relayPendingForTenant(event.tenantId());
			log.debug("Inline outbox flush finished for tenantId={} relayed={}", event.tenantId(), relayed);
		} catch (Exception exception) {
			log.warn(
				"Inline outbox flush deferred for tenantId={}; durable outbox row remains pending: {}",
				event.tenantId(),
				exception.getMessage()
			);
		}
	}
}
