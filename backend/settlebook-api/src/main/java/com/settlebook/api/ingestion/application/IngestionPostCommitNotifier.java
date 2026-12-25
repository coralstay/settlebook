// ---
// title: settlebook-api/ingestion/application/IngestionPostCommitNotifier
// description: '배달 웹훅 적재 트랜잭션 커밋 후 UTC 시각 제공·수집 메트릭 계수·아웃박스 플러시 이벤트 발행을 담당하는 보조 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 수집 서비스의 트랜잭션 이후 관측 지표 기록과 인라인 아웃박스 플러시 트리거를 별도 컴포넌트로 분리해
//   DeliveryEventIngestionService의 생성자 의존성을 7개 이하로 유지한다.
// [동작] 주입된 Clock으로 UTC 현재 시각을 제공하고, 커밋 완료 후 Micrometer 카운터 증가 및 voucherId 존재 시
//   OutboxFlushRequestedEvent를 발행한다.
// [확인] ServerlessInlineOutboxListenerTest 및 M3EndToEndPipelineIntegrationTest로 검증한다.
// [한계] 커밋 후 알림 전용이며 트랜잭션 경계 자체는 관리하지 않는다.

package com.settlebook.api.ingestion.application;

import com.settlebook.api.kernel.event.OutboxFlushRequestedEvent;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Provides UTC timestamps and post-commit metrics / outbox flush notifications for webhook ingestion.
 */
@Component
class IngestionPostCommitNotifier {

	private final Clock clock;
	private final ApplicationEventPublisher eventPublisher;
	private final MeterRegistry meterRegistry;

	@Autowired
	IngestionPostCommitNotifier(
		Clock clock,
		ApplicationEventPublisher eventPublisher,
		@Nullable MeterRegistry meterRegistry
	) {
		this.clock = clock;
		this.eventPublisher = eventPublisher;
		this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
	}

	OffsetDateTime nowUtc() {
		return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
	}

	void notifyAfterCommit(UUID tenantId, DeliveryEventIngestionService.IngestionOutcome outcome) {
		meterRegistry.counter(
			"settlebook.ingestion.events.total",
			"platform", outcome.platformCode(),
			"status", outcome.status()
		).increment();
		if (outcome.voucherId() != null) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
	}
}
