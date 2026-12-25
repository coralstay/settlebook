// ---
// title: settlebook-api/kernel/event/OutboxFlushRequestedEvent
// description: '아웃박스 행 커밋 직후 서버리스 인라인 중계를 트리거하기 위한 프레임워크 무의존 공유 커널 이벤트 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] Cloud Run 스케일-투-제로 환경에서 커밋 직후 인라인 발행을 요청하는 순수 도메인 이벤트를
//   다른 공유 커널 도메인 이벤트와 동일하게 kernel.event 패키지로 일원화한다.
// [동작] 고객사 식별자(tenantId)를 필수 검증해 불변 레코드로 보관하며, java 표준 라이브러리 외 외부 의존을 두지 않는다.
// [확인] ServerlessInlineOutboxListenerTest 및 ArchitectureBoundaryTest(규칙 42 공유 커널 이벤트 순수성)로 검증한다.
// [한계] 단일 프로세스 내부 메모리 이벤트 전달용이며 프로세스 중단 시 미전송 행은 PostgreSQL outbox_events에 남아
//   후속 요청이나 수동 재전송으로 복구된다.

package com.settlebook.api.kernel.event;

import java.util.Objects;
import java.util.UUID;

/**
 * Pure domain notification emitted after an outbox row is durably committed for a tenant.
 */
public record OutboxFlushRequestedEvent(UUID tenantId) {

	public OutboxFlushRequestedEvent {
		Objects.requireNonNull(tenantId, "tenantId must not be null");
	}
}
