// ---
// title: settlebook-api/voucher/infra/ErpClientConfig
// description: 'Java HttpClient 기반 회계 시스템 클라이언트 프록시와 Micrometer 연동 Resilience4j 회로 차단기 설정'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 외부 회계 시스템 지연·장애 시 스레드 블로킹과 연쇄 장애를 막고 회로 차단기 상태를 관측 지표로 노출해야 한다.
// [동작] 연결·읽기 타임아웃이 적용된 Java HttpClient 기반 RestClient로 AccountingErpClient 프록시를 생성하고,
//   COUNT_BASED 슬라이딩 윈도우 Resilience4j CircuitBreaker를 Micrometer 레지스트리에 바인딩한다.
// [확인] M3EndToEndPipelineIntegrationTest(회로 차단기 OPEN 전환 및 복구), M3HardeningAndEdgeCaseTest,
//   M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 단일 회계 공급자(accounting-erp) 회로 차단기 인스턴스만 구성하며 다중 회계사별 독립 차단기 분리는 아직 구현하지 않았다.

package com.settlebook.api.voucher.infra;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import java.util.concurrent.Semaphore;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestInterceptor;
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

	static ClientHttpRequestInterceptor cloudRunIdentityTokenInterceptor(String baseUrl, HttpClient httpClient) {
		return CloudRunIdentityTokenProvider.createInterceptor(baseUrl, httpClient);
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
			.ignoreException(exception -> exception instanceof HttpClientErrorException clientError && clientError.getStatusCode().value() != 429)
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
