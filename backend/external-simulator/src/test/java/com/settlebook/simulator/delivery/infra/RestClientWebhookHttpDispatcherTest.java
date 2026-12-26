// ---
// title: external-simulator/test/RestClientWebhookHttpDispatcherTest
// description: 'Cloud Run 내부 IAM OIDC 신원 토큰 조회·캐싱·HTTPS 출처 검증 및 HTTP 401/403 1회 강제 갱신 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-27'
// ---
// [왜] restrict_internal_run_invoker=true 상용 전환 시 external-simulator가 settlebook-api로 보내는 웹훅이
//   X-Serverless-Authorization OIDC ID 토큰을 정확히 부착·캐시하고 401/403 시 재시도하는지 검증해야 한다.
// [동작] 임베디드 모의 메타데이터 HTTP 서버로 audience 쿼리·Metadata-Flavor 헤더·토큰 캐싱·forceRefresh를 검증하고,
//   비-HTTPS URL 거부 및 internalIamAuthEnabled=false 모의 웹훅 전송을 단언한다.
// [확인] ./backend/gradlew -p backend :external-simulator:check로 검증한다.
// [한계] 실제 Google Cloud 메타데이터 서버 DNS(metadata.google.internal)는 모의 HTTP 서버 URL 주입으로 대체한다.

package com.settlebook.simulator.delivery.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.WebhookHttpDeliveryResponse;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RestClientWebhookHttpDispatcherTest {

	private HttpServer mockServer;
	private final AtomicInteger metadataCallCount = new AtomicInteger();
	private final AtomicReference<String> lastMetadataQuery = new AtomicReference<>();
	private final AtomicReference<String> lastMetadataFlavor = new AtomicReference<>();
	private final AtomicReference<String> lastServerlessAuth = new AtomicReference<>();

	@BeforeEach
	void startMockServer() throws IOException {
		metadataCallCount.set(0);
		mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		mockServer.createContext("/metadata/identity", exchange -> {
			int callNumber = metadataCallCount.incrementAndGet();
			lastMetadataQuery.set(exchange.getRequestURI().getRawQuery());
			lastMetadataFlavor.set(exchange.getRequestHeaders().getFirst("Metadata-Flavor"));
			long expEpoch = Instant.now().plusSeconds(3600).getEpochSecond();
			String payload = Base64.getUrlEncoder().withoutPadding()
				.encodeToString(("{\"exp\":" + expEpoch + "}").getBytes(StandardCharsets.UTF_8));
			String jwt = "hdr." + payload + ".sig" + callNumber;
			byte[] bytes = jwt.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, bytes.length);
			exchange.getResponseBody().write(bytes);
			exchange.close();
		});
		mockServer.createContext("/webhooks/baemin", exchange -> {
			lastServerlessAuth.set(exchange.getRequestHeaders().getFirst("X-Serverless-Authorization"));
			byte[] body = "{\"status\":\"PROCESSED\"}".getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(202, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		mockServer.start();
	}

	@AfterEach
	void stopMockServer() {
		if (mockServer != null) {
			mockServer.stop(0);
		}
	}

	@Test
	void cachesAndRefreshesCloudRunIdentityTokenAndRejectsPlaintextTargets() throws Exception {
		String metadataUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort() + "/metadata/identity";
		CloudRunWebhookTokenClient tokenClient = new CloudRunWebhookTokenClient(
			HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build(),
			metadataUrl
		);

		String firstToken = tokenClient.resolveIdentityToken(
			"https://settlebook-api-12345.asia-northeast3.run.app/webhooks/baemin_sim",
			false
		);
		String cachedToken = tokenClient.resolveIdentityToken(
			"https://settlebook-api-12345.asia-northeast3.run.app/webhooks/coupang_eats_sim",
			false
		);
		assertThat(cachedToken).isEqualTo(firstToken);
		assertThat(metadataCallCount.get()).isEqualTo(1);
		assertThat(lastMetadataFlavor.get()).isEqualTo("Google");
		assertThat(lastMetadataQuery.get()).contains("audience=https%3A%2F%2Fsettlebook-api-12345.asia-northeast3.run.app");

		String refreshedToken = tokenClient.resolveIdentityToken(
			"https://settlebook-api-12345.asia-northeast3.run.app/webhooks/baemin_sim",
			true
		);
		assertThat(refreshedToken).isNotEqualTo(firstToken);
		assertThat(metadataCallCount.get()).isEqualTo(2);

		assertThatThrownBy(() -> CloudRunWebhookTokenClient.extractHttpsAudienceOrigin("http://insecure.local/webhooks"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("HTTPS");
	}

	@Test
	void dispatchesPlainWebhookWithoutServerlessAuthWhenDisabled() {
		RestClientWebhookHttpDispatcher dispatcher = new RestClientWebhookHttpDispatcher(false);
		String targetUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort() + "/webhooks/baemin";
		WebhookHttpDeliveryResponse response = dispatcher.sendWebhook(
			targetUrl,
			"CHICKEN_KING",
			1_766_000_000L,
			"v1=sig",
			"{}".getBytes(StandardCharsets.UTF_8)
		);
		assertThat(response.statusCode()).isEqualTo(202);
		assertThat(lastServerlessAuth.get()).isNull();
	}
}
