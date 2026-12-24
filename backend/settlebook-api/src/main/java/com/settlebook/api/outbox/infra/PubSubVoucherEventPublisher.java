// ---
// title: settlebook-api/outbox/infra/PubSubVoucherEventPublisher
// description: '아웃박스 전표 생성 이벤트를 Google Cloud Pub/Sub 토픽으로 직렬화해 발행하는 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 운영 환경에서 전표 생성 이벤트 발행과 외부 회계 시스템 전송 소비자를 비동기 메시지 브로커로 분리해야 한다.
// [동작] VoucherCreatedEvent를 JSON 문자열과 tenantId·voucherId·outboxEventId 속성 헤더로 구성해
//   PubSubTemplate.publish로 발행하고 최대 10초 안에 브로커 확인 응답을 기다린다.
// [확인] M3PubSubEmulatorIntegrationTest(실제 Pub/Sub 에뮬레이터 발행·수신 검증)와 ArchitectureBoundaryTest로 검증했다.
// [한계] 10초 동기 대기 초과나 브로커 장애 시 IllegalStateException을 던져 OutboxRelayWorker의 재시도·백오프에 위임한다.

package com.settlebook.api.outbox.infra;

import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.settlebook.api.outbox.domain.VoucherCreatedEvent;
import com.settlebook.api.outbox.domain.VoucherEventPublisher;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Publishes outbox voucher events to Google Cloud Pub/Sub topics.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "spring.cloud.gcp.pubsub", name = "enabled", havingValue = "true", matchIfMissing = true)
public class PubSubVoucherEventPublisher implements VoucherEventPublisher {

	private final PubSubTemplate pubSubTemplate;
	private final ObjectMapper objectMapper;

	@Override
	public void publish(VoucherCreatedEvent event) {
		try {
			String payload = objectMapper.writeValueAsString(event);
			Map<String, String> headers = Map.of(
				"tenantId", event.tenantId().toString(),
				"voucherId", event.voucherId().toString(),
				"outboxEventId", event.outboxEventId().toString()
			);
			String messageId = pubSubTemplate.publish(event.topicName(), payload, headers)
				.get(10, TimeUnit.SECONDS);
			log.debug("Published voucher event voucherId={} to topic={} messageId={}",
				event.voucherId(), event.topicName(), messageId);
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(
				"Interrupted while publishing voucher event to Google Cloud Pub/Sub: " + event.voucherId(),
				interruptedException
			);
		} catch (Exception publishException) {
			throw new IllegalStateException(
				"Failed to publish voucher event to Google Cloud Pub/Sub: " + event.voucherId(),
				publishException
			);
		}
	}
}
