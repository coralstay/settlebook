package com.settlebook.api.outbox;

import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Publishes outbox voucher events to Google Cloud Pub/Sub topics.
 */
@Component
@ConditionalOnProperty(prefix = "spring.cloud.gcp.pubsub", name = "enabled", havingValue = "true", matchIfMissing = true)
public class PubSubVoucherEventPublisher implements VoucherEventPublisher {

	private static final Logger log = LoggerFactory.getLogger(PubSubVoucherEventPublisher.class);

	private final PubSubTemplate pubSubTemplate;
	private final ObjectMapper objectMapper;

	public PubSubVoucherEventPublisher(PubSubTemplate pubSubTemplate, ObjectMapper objectMapper) {
		this.pubSubTemplate = pubSubTemplate;
		this.objectMapper = objectMapper;
	}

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
		} catch (Exception e) {
			throw new IllegalStateException("Failed to publish voucher event to Google Cloud Pub/Sub: " + event.voucherId(), e);
		}
	}
}
