// ---
// title: settlebook-api/outbox/infra/PubSubVoucherSubscriber
// description: 'Google Cloud Pub/Sub 전표 구독 메시지를 수신해 전표 전송 서비스로 위임하고 확인 응답을 처리'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] Pub/Sub 토픽에 발행된 전표 이벤트를 비동기 워커가 소비해 외부 회계 전사적 자원 관리 시스템으로 전송해야 한다.
// [동작] settlebook.pubsub.subscriber.enabled=true일 때 구독 스트림을 시작해 메시지를 VoucherCreatedEvent로 역직렬화하고,
//   VoucherDispatchService.dispatch 성공 시 ack, 예외 시 nack를 호출하며 종료 시 스트림을 비동기 중지한다.
// [확인] ArchitectureBoundaryTest 경계 검증 및 로컬 전체 스택 실기동(Pub/Sub Emulator -> PubSubVoucherSubscriber
//   -> external-simulator ERP 전표 2건 SENT 자동 전이, 3자 대사 차액 0원, 2026-12-13)으로 실시간 소비 경로를 확인했다.
// [한계] 구독 설정이 꺼져 있으면 빈이 등록되지 않으며, nack 반복 메시지의 최종 격리는 Pub/Sub 구독의 별도 사서함 토픽 설정에 의존한다.

package com.settlebook.api.outbox.infra;

import com.google.cloud.pubsub.v1.Subscriber;
import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.outbox.domain.VoucherCreatedEvent;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import jakarta.annotation.PreDestroy;
import java.util.NoSuchElementException;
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

/**
 * Subscribes to the Google Cloud Pub/Sub voucher subscription and delegates to VoucherDispatchService.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "settlebook.pubsub.subscriber", name = "enabled", havingValue = "true")
public class PubSubVoucherSubscriber {

	private final PubSubTemplate pubSubTemplate;
	private final VoucherDispatchService dispatchService;
	private final ObjectMapper objectMapper;
	private final String subscriptionName;
	private volatile Subscriber subscriber;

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

	@EventListener(ApplicationReadyEvent.class)
	public void start() {
		this.subscriber = pubSubTemplate.subscribe(subscriptionName, message -> {
			String raw = message.getPubsubMessage().getData().toStringUtf8();
			String messageId = message.getPubsubMessage().getMessageId();
			if (processMessagePayload(raw, messageId)) {
				message.ack();
			} else {
				message.nack();
			}
		});
		log.info("Started Google Cloud Pub/Sub subscriber on subscription={}", subscriptionName);
	}

	/**
	 * Returns true to ACK (terminal SENT/DEAD_LETTER) or false to NACK (transient FAILED/exception or poison payload)
	 * so Google Cloud Pub/Sub exponential backoff and Terraform-configured Dead-Letter Topic (max_delivery_attempts=5)
	 * handle automated retry and forensic quarantine without silent message loss.
	 */
	public boolean processMessagePayload(String rawJson, String messageId) {
		if (rawJson == null || rawJson.isBlank()) {
			log.error("Poison Pub/Sub voucher message (blank payload) id={}; NACKing for Dead-Letter Topic routing", messageId);
			return false;
		}
		try {
			VoucherCreatedEvent event = objectMapper.readValue(rawJson, VoucherCreatedEvent.class);
			VoucherDispatchService.DispatchOutcome outcome = dispatchService.dispatch(event.tenantId(), event.voucherId());
			if (VoucherDispatchService.isTransientBackpressureDeferral(outcome)) {
				log.warn(
					"ERP backpressure deferral durably stored for messageId={} voucherId={} reason={}; "
						+ "ACKing Pub/Sub delivery to prevent DLT storm while recovery worker drains backlog",
					messageId,
					event.voucherId(),
					outcome.error()
				);
				return true;
			}
			if (VoucherStatus.FAILED.name().equals(outcome.status())) {
				log.warn("Transient ERP dispatch failure for messageId={} voucherId={}; NACKing for Pub/Sub backoff retry",
					messageId, event.voucherId());
				return false;
			}
			return true;
		} catch (JacksonException | IllegalArgumentException | NullPointerException | NoSuchElementException exception) {
			log.error("Non-retryable poison Pub/Sub voucher message id={} reason={}; NACKing for Dead-Letter Topic routing",
				messageId, exception.getMessage());
			return false;
		} catch (Exception exception) {
			log.error("Failed processing Pub/Sub voucher message id={}", messageId, exception);
			return false;
		}
	}

	@PreDestroy
	public void stop() {
		Subscriber active = this.subscriber;
		if (active != null) {
			active.stopAsync();
			try {
				active.awaitTerminated(15, TimeUnit.SECONDS);
			} catch (TimeoutException exception) {
				log.warn("Timed out waiting 15s for Pub/Sub subscriber termination on subscription={}", subscriptionName);
			}
		}
	}
}
