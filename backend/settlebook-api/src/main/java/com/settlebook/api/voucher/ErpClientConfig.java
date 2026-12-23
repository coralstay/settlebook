// ---
// title: settlebook-api/voucher/ErpClientConfig
// description: 'Java HttpClient 기반 회계 시스템 클라이언트 프록시와 Micrometer 연동 Resilience4j 회로 차단기 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-23'
// ---
// [왜] 외부 회계 시스템 지연·장애 시 스레드 블로킹과 연쇄 장애를 막고 회로 차단기 상태를 관측 지표로 노출해야 한다.
// [동작] 연결·읽기 타임아웃이 적용된 Java HttpClient 기반 RestClient로 AccountingErpClient 프록시를 생성하고,
//   COUNT_BASED 슬라이딩 윈도우 Resilience4j CircuitBreaker를 Micrometer 레지스트리에 바인딩한다.
// [확인] M3EndToEndPipelineIntegrationTest(회로 차단기 OPEN 전환 및 복구), M3HardeningAndEdgeCaseTest,
//   M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 단일 회계 공급자(accounting-erp) 회로 차단기 인스턴스만 구성하며 다중 회계사별 독립 차단기 분리는 아직 구현하지 않았다.

package com.settlebook.api.voucher;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

/**
 * Configures the declarative @HttpExchange AccountingErpClient (Java 25 HttpClient + virtual threads)
 * and a Resilience4j CircuitBreaker exported to Micrometer/Prometheus.
 */
@Configuration
@EnableConfigurationProperties(ErpClientProperties.class)
public class ErpClientConfig {

	public static final String ERP_CIRCUIT_BREAKER_NAME = "accounting-erp";
	private static final Pattern JWT_EXP_PATTERN = Pattern.compile("\"exp\"\\s*:\\s*(\\d+)");

	private record CachedIdToken(String token, Instant expiresAt) {
	}

	@Bean
	AccountingErpClient accountingErpClient(ErpClientProperties properties, RestClient.Builder restClientBuilder) {
		HttpClient jdkHttpClient = HttpClient.newBuilder()
			.connectTimeout(properties.connectTimeout())
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(jdkHttpClient);
		requestFactory.setReadTimeout(properties.readTimeout());

		RestClient.Builder builder = restClientBuilder
			.baseUrl(properties.baseUrl())
			.requestFactory(requestFactory);

		if (properties.internalIamAuthEnabled()) {
			builder.requestInterceptor(cloudRunIdentityTokenInterceptor(properties.baseUrl(), jdkHttpClient));
		}

		RestClient restClient = builder.build();

		return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
			.build()
			.createClient(AccountingErpClient.class);
	}

	/**
	 * Attaches a thread-safe cached Google Cloud Run OIDC Identity Token when calling a private internal Cloud Run
	 * service protected by restrict_internal_run_invoker=true. Validates HTTPS origin strictly and retries once on 401/403.
	 */
	static ClientHttpRequestInterceptor cloudRunIdentityTokenInterceptor(String baseUrl, HttpClient httpClient) {
		HttpsOriginTarget originTarget = parseHttpsOriginTarget(baseUrl);
		URI metadataUri = buildMetadataIdentityUri(originTarget);
		ReentrantLock lock = new ReentrantLock();
		AtomicReference<CachedIdToken> cache = new AtomicReference<>();

		return (request, body, execution) -> {
			assertOriginMatches(request.getURI(), originTarget);
			String token = resolveCloudRunIdToken(httpClient, metadataUri, lock, cache, false);
			request.getHeaders().set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
			ClientHttpResponse response = execution.execute(request, body);
			int status = response.getStatusCode().value();
			if (status == 401 || status == 403) {
				response.close();
				String refreshed = resolveCloudRunIdToken(httpClient, metadataUri, lock, cache, true);
				request.getHeaders().set(HttpHeaders.AUTHORIZATION, "Bearer " + refreshed);
				return execution.execute(request, body);
			}
			return response;
		};
	}

	private record HttpsOriginTarget(String host, int normalizedPort) {
	}

	private static HttpsOriginTarget parseHttpsOriginTarget(String baseUrl) {
		URI target = URI.create(baseUrl.trim());
		boolean isValidHttpsHost = "https".equalsIgnoreCase(target.getScheme())
			&& target.getHost() != null
			&& !target.getHost().isBlank()
			&& target.getUserInfo() == null;
		if (!isValidHttpsHost) {
			throw new IllegalArgumentException(
				"internalIamAuthEnabled requires an https:// ERP baseUrl without userinfo"
			);
		}
		int normalizedPort = target.getPort() == 443 ? -1 : target.getPort();
		return new HttpsOriginTarget(target.getHost(), normalizedPort);
	}

	private static URI buildMetadataIdentityUri(HttpsOriginTarget originTarget) {
		String audience = originTarget.normalizedPort() > 0
			? "https://" + originTarget.host() + ":" + originTarget.normalizedPort()
			: "https://" + originTarget.host();
		return URI.create(
			"http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity?audience="
				+ URLEncoder.encode(audience, StandardCharsets.UTF_8)
				+ "&format=full"
		);
	}

	private static void assertOriginMatches(URI requestUri, HttpsOriginTarget expectedOrigin) throws IOException {
		int requestPort = requestUri.getPort() == 443 ? -1 : requestUri.getPort();
		boolean originMatches = "https".equalsIgnoreCase(requestUri.getScheme())
			&& expectedOrigin.host().equalsIgnoreCase(requestUri.getHost())
			&& requestPort == expectedOrigin.normalizedPort();
		if (!originMatches) {
			throw new IOException("Refusing to attach Cloud Run OIDC identity token to mismatched origin");
		}
	}

	private static String resolveCloudRunIdToken(
		HttpClient httpClient,
		URI metadataUri,
		ReentrantLock lock,
		AtomicReference<CachedIdToken> cache,
		boolean forceRefresh
	) throws IOException {
		Instant now = Instant.now();
		CachedIdToken current = cache.get();
		if (!forceRefresh && current != null && now.isBefore(current.expiresAt())) {
			return current.token();
		}
		lock.lock();
		try {
			now = Instant.now();
			current = cache.get();
			if (!forceRefresh && current != null && now.isBefore(current.expiresAt())) {
				return current.token();
			}
			HttpRequest metadataReq = HttpRequest.newBuilder(metadataUri)
				.timeout(Duration.ofSeconds(2))
				.header("Metadata-Flavor", "Google")
				.GET()
				.build();
			HttpResponse<String> resp = httpClient.send(metadataReq, HttpResponse.BodyHandlers.ofString());
			if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
				throw new IOException("Cloud Run metadata identity token request failed with HTTP " + resp.statusCode());
			}
			String token = resp.body().trim();
			Instant expiresAt = parseJwtExpirationOrDefault(token, now);
			cache.set(new CachedIdToken(token, expiresAt));
			return token;
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted while fetching Cloud Run identity token", ex);
		} finally {
			lock.unlock();
		}
	}

	private static Instant parseJwtExpirationOrDefault(String jwt, Instant now) {
		Instant fallback = now.plus(Duration.ofMinutes(45));
		try {
			String[] parts = jwt.split("\\.");
			if (parts.length < 2) {
				return fallback;
			}
			String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
			Matcher matcher = JWT_EXP_PATTERN.matcher(payloadJson);
			if (!matcher.find()) {
				return fallback;
			}
			long expEpochSeconds = Long.parseLong(matcher.group(1));
			Instant safeExpiry = Instant.ofEpochSecond(expEpochSeconds).minusSeconds(60);
			return safeExpiry.isAfter(now) ? safeExpiry : now.plusSeconds(10);
		} catch (IllegalArgumentException ex) {
			return fallback;
		}
	}

	@Bean
	public CircuitBreaker accountingErpCircuitBreaker(ErpClientProperties properties, MeterRegistry meterRegistry) {
		var cbSettings = properties.circuitBreaker();
		CircuitBreakerConfig config = CircuitBreakerConfig.custom()
			.slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
			.slidingWindowSize(cbSettings.slidingWindowSize())
			.minimumNumberOfCalls(cbSettings.slidingWindowSize())
			.failureRateThreshold(cbSettings.failureRateThreshold())
			.waitDurationInOpenState(cbSettings.waitDurationInOpenState())
			.permittedNumberOfCallsInHalfOpenState(cbSettings.permittedCallsInHalfOpenState())
			.automaticTransitionFromOpenToHalfOpenEnabled(true)
			// Do not let a single tenant's 400/404/422 payload bug trip the shared circuit breaker; still trip on 429/5xx/timeouts
			.ignoreException(ex -> ex instanceof HttpClientErrorException hce && hce.getStatusCode().value() != 429)
			.build();

		CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(config);
		TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meterRegistry);
		return registry.circuitBreaker(ERP_CIRCUIT_BREAKER_NAME);
	}

	@Bean
	Semaphore accountingErpBulkhead(ErpClientProperties properties) {
		return new Semaphore(properties.maxConcurrentCalls(), true);
	}
}
