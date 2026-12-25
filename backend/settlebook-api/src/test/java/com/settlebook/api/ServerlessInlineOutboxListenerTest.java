// ---
// title: settlebook-api/test/ServerlessInlineOutboxListenerTest
// description: '서버리스 인라인 아웃박스 이벤트 레코드 불변식 및 예외 격리 동작 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 스케일-투-제로 서버리스 모드에서 웹훅 커밋 직후 아웃박스 인라인 중계가 정상 위임되고, 외부 전송 장애가 발생해도
//   커밋된 웹훅 응답이 500 오류로 번지지 않음을 빠르게 검증해야 한다.
// [동작] 모의 OutboxRelayWorker로 정상 고객사 위임, 중계 예외 격리, OutboxFlushRequestedEvent의 null 고객사 거부를 검증한다.
// [확인] ./gradlew :settlebook-api:test 및 GitHub Actions backend-verify 잡으로 검증한다.
// [한계] 실제 PostgreSQL 행 수준 보안과 외부 시뮬레이터 호출 통합 흐름은 M3EndToEndPipelineIntegrationTest가 담당한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.settlebook.api.kernel.event.OutboxFlushRequestedEvent;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.outbox.application.ServerlessInlineOutboxListener;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ServerlessInlineOutboxListenerTest {

	@Test
	void delegatesCommittedTenantToOutboxRelayWorker() {
		OutboxRelayWorker worker = mock(OutboxRelayWorker.class);
		UUID tenantId = UUID.randomUUID();
		when(worker.relayPendingForTenant(tenantId)).thenReturn(1);

		ServerlessInlineOutboxListener listener = new ServerlessInlineOutboxListener(worker);
		listener.onOutboxFlushRequested(new OutboxFlushRequestedEvent(tenantId));

		verify(worker).relayPendingForTenant(tenantId);
	}

	@Test
	void isolatesRelayExceptionsSoCommittedWebhookSucceeds() {
		OutboxRelayWorker worker = mock(OutboxRelayWorker.class);
		UUID tenantId = UUID.randomUUID();
		when(worker.relayPendingForTenant(tenantId)).thenThrow(new IllegalStateException("ERP simulator cold start timeout"));

		ServerlessInlineOutboxListener listener = new ServerlessInlineOutboxListener(worker);
		assertThatCode(() -> listener.onOutboxFlushRequested(new OutboxFlushRequestedEvent(tenantId)))
			.doesNotThrowAnyException();

		verify(worker).relayPendingForTenant(tenantId);
	}

	@Test
	void rejectsNullTenantIdInEvent() {
		assertThatThrownBy(() -> new OutboxFlushRequestedEvent(null))
			.isInstanceOf(NullPointerException.class)
			.hasMessageContaining("tenantId");
	}
}
