// ---
// title: external-simulator/delivery/infra/RestClientWebhookHttpDispatcher
// description: '서명된 시뮬레이션 배달 웹훅을 3초/5초 타임아웃 RestClient로 대상 엔드포인트에 전송하는 인프라 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] DeliveryWebhookDispatcherController에 직접 섞여 있던 RestClient 생성과 아웃바운드 HTTP 전송 I/O를
//   delivery.infra 어댑터로 격리한다.
// [동작] 연결 3초·읽기 5초 타임아웃 RestClient로 서명 헤더와 JSON 본문을 전송하고 비정상 상태 코드도 예외 없이 반환한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 동기 블로킹 단일 요청 전송만 수행하며 비동기 재시도 큐는 제공하지 않는다.

package com.settlebook.simulator.delivery.infra;

import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.WebhookHttpDeliveryResponse;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.WebhookHttpDispatcher;
import java.time.Duration;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class RestClientWebhookHttpDispatcher implements WebhookHttpDispatcher {

	private final RestClient restClient;

	public RestClientWebhookHttpDispatcher() {
		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(Duration.ofSeconds(3));
		requestFactory.setReadTimeout(Duration.ofSeconds(5));
		this.restClient = RestClient.builder().requestFactory(requestFactory).build();
	}

	@Override
	public WebhookHttpDeliveryResponse sendWebhook(
		String endpointUrl,
		String tenantCode,
		long timestampSeconds,
		String signatureHeader,
		byte[] bodyBytes
	) {
		ResponseEntity<String> responseEntity = restClient.post()
			.uri(endpointUrl)
			.contentType(MediaType.APPLICATION_JSON)
			.header("X-Settlebook-Tenant-Code", tenantCode)
			.header("X-Settlebook-Timestamp", String.valueOf(timestampSeconds))
			.header("X-Settlebook-Signature", signatureHeader)
			.body(bodyBytes)
			.retrieve()
			.onStatus(status -> true, (httpRequest, httpResponse) -> {
				// Capture exact downstream HTTP status without throwing
			})
			.toEntity(String.class);
		return new WebhookHttpDeliveryResponse(
			responseEntity.getStatusCode().value(),
			responseEntity.getBody() != null ? responseEntity.getBody() : ""
		);
	}
}
