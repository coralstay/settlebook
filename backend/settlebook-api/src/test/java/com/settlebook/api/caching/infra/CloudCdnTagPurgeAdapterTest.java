// ---
// title: settlebook-api/test/caching/infra/CloudCdnTagPurgeAdapterTest
// description: 'CloudCdnTagPurgeAdapter의 Compute Engine invalidateCache 요청 계약·10태그 배치 분할·Fail-Open 보호 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 실제 GCP 자격 증명이나 유료 Cloud CDN 없이도 invalidateCache 엔드포인트 URL·Bearer 헤더·
//   10개 상한 배치 분할·503 장애 시 Fail-Open 동작과 메트릭 계측을 로컬 루프백 서버로 정확히 검증해야 한다.
// [동작] JDK HttpServer 루프백 목 서버를 띄워 정상 다중 배치 무효화와 503 장애 Fail-Open 시나리오를 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests "*CloudCdnTagPurgeAdapterTest*"
// [한계] 실제 GCP 메타데이터 서버 토큰 발급과 IAM 권한(compute.urlMaps.invalidateCache)은 운영 Cloud Run 환경에서 검증한다.

package com.settlebook.api.caching.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.caching.domain.CdnTagPurgePort;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class CloudCdnTagPurgeAdapterTest {

	private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-25T05:00:00Z"), ZoneOffset.UTC);

	@Test
	void dispatchesKeyOnlyTagBatchesOfTenWithBearerTokenAndHostFilter() throws IOException {
		List<String> capturedPaths = new CopyOnWriteArrayList<>();
		List<String> capturedAuthHeaders = new CopyOnWriteArrayList<>();
		List<String> capturedBodies = new CopyOnWriteArrayList<>();

		HttpServer loopbackServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		loopbackServer.createContext("/compute/v1/projects/settlebook-prod/global/urlMaps/frontend-cdn/invalidateCache", exchange -> {
			capturedPaths.add(exchange.getRequestURI().getPath());
			capturedAuthHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
			capturedBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
		});
		loopbackServer.start();
		try {
			String baseUrl = "http://127.0.0.1:" + loopbackServer.getAddress().getPort();
			SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
			CloudCdnTagPurgeAdapter adapter = new CloudCdnTagPurgeAdapter(
				new CloudCdnTagPurgeAdapter.CloudCdnPurgeProperties(
					"settlebook-prod",
					"frontend-cdn",
					baseUrl,
					"cdn.settlebook.example"
				),
				RestClient.create(),
				() -> "gcp-oauth2-token-sample",
				FIXED_CLOCK,
				meterRegistry
			);

			List<String> twelveTags = IntStream.rangeClosed(1, 12)
				.mapToObj(index -> "tenant-portal-t" + index)
				.toList();
			adapter.purgeTags(twelveTags, "tenant_ui_profile_updated");

			assertThat(capturedPaths).hasSize(2);
			assertThat(capturedAuthHeaders).containsOnly("Bearer gcp-oauth2-token-sample");
			assertThat(capturedBodies.get(0)).contains("\"tenant-portal-t10\"").contains("\"host\":\"cdn.settlebook.example\"");
			assertThat(capturedBodies.get(1)).contains("\"tenant-portal-t11\"").contains("\"tenant-portal-t12\"");

			assertThat(adapter.totalPurgeCount()).isEqualTo(1L);
			CdnTagPurgePort.CdnTagPurgeRecord record = adapter.recentPurges().getFirst();
			assertThat(record.adapterMode()).isEqualTo("cloud-cdn-api (ok)");
			assertThat(record.payloadBytes()).isZero();
			assertThat(meterRegistry.counter("settlebook.cache.invalidation.signals.total", "channel", "cloud_cdn_tag").count())
				.isEqualTo(1.0d);
		} finally {
			loopbackServer.stop(0);
		}
	}

	@Test
	void failsOpenWhenCloudCdnApiReturns503AndRecordsErrorMetric() throws IOException {
		AtomicInteger calls = new AtomicInteger();
		HttpServer loopbackServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		loopbackServer.createContext("/compute/v1/projects/settlebook-prod/global/urlMaps/frontend-cdn/invalidateCache", exchange -> {
			calls.incrementAndGet();
			exchange.sendResponseHeaders(503, -1);
			exchange.close();
		});
		loopbackServer.start();
		try {
			String baseUrl = "http://127.0.0.1:" + loopbackServer.getAddress().getPort();
			SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
			CloudCdnTagPurgeAdapter adapter = new CloudCdnTagPurgeAdapter(
				new CloudCdnTagPurgeAdapter.CloudCdnPurgeProperties("settlebook-prod", "frontend-cdn", baseUrl, null),
				RestClient.create(),
				() -> "gcp-oauth2-token-sample",
				FIXED_CLOCK,
				meterRegistry
			);

			adapter.purgeTags(List.of("tenant-portal-chicken-king"), "tenant_ui_profile_updated");

			assertThat(calls.get()).isEqualTo(1);
			assertThat(adapter.totalPurgeCount()).isEqualTo(1L);
			assertThat(adapter.recentPurges().getFirst().adapterMode()).isEqualTo("cloud-cdn-api (fail-open)");
			assertThat(meterRegistry.counter("settlebook.cache.cdn.purge.errors.total", "provider", "cloud_cdn").count())
				.isEqualTo(1.0d);
			assertThat(meterRegistry.counter("settlebook.cache.invalidation.signals.total", "channel", "cloud_cdn_tag").count())
				.isZero();
		} finally {
			loopbackServer.stop(0);
		}
	}

	@Test
	void continuesRemainingBatchesAfterPartialFailureAndRejectsUnsafeInputs() throws IOException {
		AtomicInteger calls = new AtomicInteger();
		HttpServer loopbackServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		loopbackServer.createContext("/compute/v1/projects/settlebook-prod/global/urlMaps/frontend-cdn/invalidateCache", exchange -> {
			int attempt = calls.incrementAndGet();
			exchange.sendResponseHeaders(attempt == 1 ? 503 : 200, -1);
			exchange.close();
		});
		loopbackServer.start();
		try {
			String baseUrl = "http://127.0.0.1:" + loopbackServer.getAddress().getPort();
			SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
			CloudCdnTagPurgeAdapter adapter = new CloudCdnTagPurgeAdapter(
				new CloudCdnTagPurgeAdapter.CloudCdnPurgeProperties("settlebook-prod", "frontend-cdn", baseUrl, null),
				RestClient.create(),
				() -> "gcp-oauth2-token-sample",
				FIXED_CLOCK,
				meterRegistry
			);

			List<String> twelveTags = IntStream.rangeClosed(1, 12)
				.mapToObj(index -> "tag-" + index)
				.toList();
			adapter.purgeTags(twelveTags, "deploy\r\nforged-log");

			assertThat(calls.get()).isEqualTo(2);
			assertThat(adapter.recentPurges().getFirst().reason()).isEqualTo("deploy  forged-log");
			assertThat(adapter.recentPurges().getFirst().adapterMode()).isEqualTo("cloud-cdn-api (fail-open)");
			assertThat(meterRegistry.counter("settlebook.cache.cdn.purge.errors.total", "provider", "cloud_cdn").count())
				.isEqualTo(1.0d);
		} finally {
			loopbackServer.stop(0);
		}

		assertThatThrownBy(() -> new CloudCdnTagPurgeAdapter(
			new CloudCdnTagPurgeAdapter.CloudCdnPurgeProperties("settlebook-prod", "frontend-cdn", "http://compute.googleapis.com", null),
			FIXED_CLOCK,
			null
		)).isInstanceOf(IllegalArgumentException.class);

		assertThatThrownBy(() -> new CloudCdnTagPurgeAdapter(
			new CloudCdnTagPurgeAdapter.CloudCdnPurgeProperties("../evil", "frontend-cdn", "https://compute.googleapis.com", null),
			FIXED_CLOCK,
			null
		)).isInstanceOf(IllegalArgumentException.class);
	}
}
