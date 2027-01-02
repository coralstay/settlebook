// ---
// title: settlebook-api/ingestion/infra/PubSubRawWebhookSubscriber
// description: 'Google Cloud Pub/Sub 원시 웹훅 구독(settlebook.webhooks.raw.sub)에서 메시지를 소비해 BufferedWebhookConsumerService에 위임하는 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-02'
// ---
// [왜] 로컬 Docker·GKE·Pub/Sub 에뮬레이터 환경에서 WAS 또는 PostgreSQL 장애 후 복구된 settlebook-api가
//   버퍼링된 원시 웹훅을 자동으로 풀(Pull) 드레인하고 일시 장애 시 NACK 백오프 재시도를 수행해야 한다.
// [동작] settlebook.pubsub.raw-webhook-subscriber.enabled=true일 때 ApplicationReadyEvent에서 구독을 시작해
//   JSON 봉투를 RawWebhookEnvelope로 역직렬화하고, shouldAckBroker()가 참이면 ack(), 거짓이면 nack()한다.
// [확인] OutageResilienceAndPubSubRawBufferIntegrationTest 및 scripts/verification/run_outage_resilience_drills.py로 검증한다.
// [한계] Cloud Run 서버리스 scale-to-zero 환경에서는 Pull 대신 PubSubWebhookPushController(Push 구독)를 사용한다.

package com.settlebook.api.ingestion.infra;

import com.google.cloud.pubsub.v1.Subscriber;
import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.settlebook.api.ingestion.application.BufferedWebhookConsumerService;
import com.settlebook.api.ingestion.domain.RawWebhookEnvelope;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "settlebook.pubsub.raw-webhook-subscriber", name = "enabled", havingValue = "true")
public class PubSubRawWebhookSubscriber {

	private final PubSubTemplate pubSubTemplate;
	private final BufferedWebhookConsumerService consumerService;
	private final ObjectMapper objectMapper;
	private final String subscriptionName;
	private volatile Subscriber subscriber;

	public PubSubRawWebhookSubscriber(
		PubSubTemplate pubSubTemplate,
		BufferedWebhookConsumerService consumerService,
		ObjectMapper objectMapper,
		@Value("${settlebook.pubsub.raw-webhook-subscription:settlebook.webhooks.raw.sub}") String subscriptionName
	) {
		this.pubSubTemplate = pubSubTemplate;
		this.consumerService = consumerService;
		this.objectMapper = objectMapper;
		this.subscriptionName = subscriptionName;
	}

	@EventListener(ApplicationReadyEvent.class)
	public void start() {
		this.subscriber = pubSubTemplate.subscribe(subscriptionName, message -> {
			String rawJson = message.getPubsubMessage().getData().toStringUtf8();
			String messageId = message.getPubsubMessage().getMessageId();
			if (processMessagePayload(rawJson, messageId)) {
				message.ack();
			} else {
				message.nack();
			}
		});
		log.info("Started Google Cloud Pub/Sub raw webhook subscriber on subscription={}", subscriptionName);
	}

	public boolean processMessagePayload(String rawJson, String messageId) {
		if (rawJson == null || rawJson.isBlank()) {
			log.warn("Blank Pub/Sub raw webhook payload messageId={}; ACKing malformed unauthenticated frame", messageId);
			return true;
		}
		RawWebhookEnvelope envelope;
		try {
			envelope = objectMapper.readValue(rawJson, RawWebhookEnvelope.class);
		} catch (JacksonException parseException) {
			log.warn("Unparseable Pub/Sub raw webhook envelope messageId={} reason={}; ACKing malformed frame",
				messageId, parseException.getMessage());
			return true;
		}
		BufferedWebhookConsumerService.ConsumptionResult result = consumerService.consume(envelope, messageId);
		return result.disposition().shouldAckBroker();
	}

	@PreDestroy
	public void stop() {
		Subscriber activeSubscriber = this.subscriber;
		if (activeSubscriber != null) {
			activeSubscriber.stopAsync();
			try {
				activeSubscriber.awaitTerminated(15, TimeUnit.SECONDS);
			} catch (TimeoutException timeoutException) {
				log.warn("Timed out waiting 15s for raw webhook Pub/Sub subscriber termination on {}", subscriptionName);
			}
		}
	}
}
