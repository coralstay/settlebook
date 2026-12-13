package com.settlebook.api.outbox;

import com.google.cloud.pubsub.v1.Subscriber;
import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.settlebook.api.voucher.VoucherDispatchService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Subscribes to the Google Cloud Pub/Sub voucher subscription and delegates to VoucherDispatchService.
 */
@Component
@ConditionalOnProperty(prefix = "settlebook.pubsub.subscriber", name = "enabled", havingValue = "true")
public class PubSubVoucherSubscriber {

	private static final Logger log = LoggerFactory.getLogger(PubSubVoucherSubscriber.class);

	private final PubSubTemplate pubSubTemplate;
	private final VoucherDispatchService dispatchService;
	private final ObjectMapper objectMapper;
	private final String subscriptionName;
	private Subscriber subscriber;

	public PubSubVoucherSubscriber(
		PubSubTemplate pubSubTemplate,
		VoucherDispatchService dispatchService,
		ObjectMapper objectMapper,
		@Value("${settlebook.pubsub.voucher-subscription:settlebook.vouchers.created.sub}") String subscriptionName
	) {
		this.pubSubTemplate = pubSubTemplate;
		this.dispatchService = dispatchService;
		this.objectMapper = objectMapper;
		this.subscriptionName = subscriptionName;
	}

	@PostConstruct
	public void start() {
		this.subscriber = pubSubTemplate.subscribe(subscriptionName, message -> {
			try {
				String raw = message.getPubsubMessage().getData().toStringUtf8();
				VoucherCreatedEvent event = objectMapper.readValue(raw, VoucherCreatedEvent.class);
				dispatchService.dispatch(event.tenantId(), event.voucherId());
				message.ack();
			} catch (Exception ex) {
				log.error("Failed processing Pub/Sub voucher message id={}",
					message.getPubsubMessage().getMessageId(), ex);
				message.nack();
			}
		});
		log.info("Started Google Cloud Pub/Sub subscriber on subscription={}", subscriptionName);
	}

	@PreDestroy
	public void stop() {
		if (this.subscriber != null) {
			this.subscriber.stopAsync();
		}
	}
}
