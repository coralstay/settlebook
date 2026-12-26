// ---
// title: settlebook-api/test/PubSubVoucherSubscriberTest
// description: 'Pub/Sub 구독자의 일시 실패 NACK 재시도·종료 상태 ACK 판정과 회로 차단기 4xx 무시 정책 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-26'
// ---
// [왜] 외부 회계 시스템 일시 장애 시 PubSubVoucherSubscriber가 FAILED 전표를 조기 ack해 유실하던 결함과,
//   단일 고객사 400 오류가 공유 회로 차단기를 열던 이웃 소음 장애가 회귀하지 않도록 단위 수준에서 고정 검증한다.
// [동작] 모의 VoucherDispatchService로 SENT·DEAD_LETTER·FAILED·손상 JSON에 대한 processMessagePayload 반환값과,
//   ErpClientConfig 회로 차단기의 400 무시 및 429/503 개방 전환을 검증한다.
// [확인] ./gradlew check 실행으로 통과를 검증한다.
// [한계] 실제 Google Cloud Pub/Sub gRPC 스트림 전송은 M3PubSubEmulatorIntegrationTest와 실운영 검증이 담당한다.

package com.settlebook.api.outbox.application;

import com.settlebook.api.outbox.infra.PubSubVoucherSubscriber;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.settlebook.api.outbox.domain.VoucherCreatedEvent;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.settlebook.api.voucher.infra.ErpClientConfig;
import com.settlebook.api.voucher.infra.ErpClientProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import tools.jackson.databind.ObjectMapper;

class PubSubVoucherSubscriberTest {

	private final ObjectMapper objectMapper = new ObjectMapper();

	@Test
	void subscriberNacksTransientFailureAndAcksTerminalStates() {
		VoucherDispatchService dispatchService = mock(VoucherDispatchService.class);
		PubSubVoucherSubscriber subscriber = new PubSubVoucherSubscriber(
			mock(PubSubTemplate.class),
			dispatchService,
			objectMapper,
			"settlebook.vouchers.created.sub"
		);

		UUID tenantId = UUID.randomUUID();
		UUID voucherId = UUID.randomUUID();
		String validJson = objectMapper.writeValueAsString(new VoucherCreatedEvent(
			UUID.randomUUID(), tenantId, voucherId, UUID.randomUUID(), LocalDate.of(2026, 12, 14), "settlebook.vouchers.created"
		));

		when(dispatchService.dispatch(tenantId, voucherId))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "FAILED", null, "503"))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(
				voucherId, "FAILED", null, "CIRCUIT_BREAKER_OPEN: CircuitBreaker 'accountingErp' is OPEN"
			))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(
				voucherId, "FAILED", null, "ERP_BULKHEAD_SATURATED: max concurrent ERP calls reached"
			))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "SENT", "ERP-001", null))
			.thenReturn(new VoucherDispatchService.DispatchOutcome(voucherId, "DEAD_LETTER", null, "max attempts"));

		// Transient HTTP 503 FAILED -> MUST return false (NACK) for Pub/Sub exponential backoff retry
		assertThat(subscriber.processMessagePayload(validJson, "msg-1")).isFalse();
		// CircuitBreaker OPEN & Bulkhead deferrals -> MUST return true (ACK) to prevent 5x Pub/Sub DLT storm
		assertThat(subscriber.processMessagePayload(validJson, "msg-1b")).isTrue();
		assertThat(subscriber.processMessagePayload(validJson, "msg-1c")).isTrue();
		// Terminal SENT -> MUST return true (ACK)
		assertThat(subscriber.processMessagePayload(validJson, "msg-2")).isTrue();
		// Terminal DEAD_LETTER -> MUST return true (ACK)
		assertThat(subscriber.processMessagePayload(validJson, "msg-3")).isTrue();
		// Malformed JSON -> MUST return false (NACK -> Pub/Sub DLT after max delivery attempts)
		assertThat(subscriber.processMessagePayload("{bad-json", "msg-4")).isFalse();
	}

	@Test
	void erpCircuitBreakerIgnoresClient400ErrorsButOpensOn429And503() {
		ErpClientProperties props = new ErpClientProperties(
			"http://localhost:8081",
			Duration.ofSeconds(3),
			Duration.ofSeconds(5),
			3,
			10,
			Duration.ofSeconds(2),
			new ErpClientProperties.CircuitBreakerSettings(4, 50.0f, Duration.ofSeconds(30), 2)
		);
		CircuitBreaker cb = new ErpClientConfig().accountingErpCircuitBreaker(props, new SimpleMeterRegistry());

		// 6 consecutive 400 Bad Request errors MUST NOT open the shared circuit breaker
		for (int i = 0; i < 6; i++) {
			assertThatThrownBy(() -> cb.executeSupplier(() -> {
				throw HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
			})).isInstanceOf(HttpClientErrorException.class);
		}
		assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

		// 4 consecutive 429/503 errors MUST open the circuit breaker
		for (int i = 0; i < 2; i++) {
			assertThatThrownBy(() -> cb.executeSupplier(() -> {
				throw HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "Rate Limited", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
			})).isInstanceOf(HttpClientErrorException.class);
		}
		for (int i = 0; i < 2; i++) {
			assertThatThrownBy(() -> cb.executeSupplier(() -> {
				throw HttpServerErrorException.create(HttpStatus.SERVICE_UNAVAILABLE, "Unavailable", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
			})).isInstanceOf(HttpServerErrorException.class);
		}
		assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
	}
}
