package com.settlebook.api.voucher;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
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
			.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(jdkHttpClient);
		requestFactory.setReadTimeout(properties.readTimeout());

		RestClient restClient = restClientBuilder
			.baseUrl(properties.baseUrl())
			.requestFactory(requestFactory)
			.build();

		return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
			.build()
			.createClient(AccountingErpClient.class);
	}

	@Bean
	CircuitBreaker accountingErpCircuitBreaker(ErpClientProperties properties, MeterRegistry meterRegistry) {
		var cbSettings = properties.circuitBreaker();
		CircuitBreakerConfig config = CircuitBreakerConfig.custom()
			.slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
			.slidingWindowSize(cbSettings.slidingWindowSize())
			.minimumNumberOfCalls(cbSettings.slidingWindowSize())
			.failureRateThreshold(cbSettings.failureRateThreshold())
			.waitDurationInOpenState(cbSettings.waitDurationInOpenState())
			.permittedNumberOfCallsInHalfOpenState(cbSettings.permittedCallsInHalfOpenState())
			.automaticTransitionFromOpenToHalfOpenEnabled(true)
			.build();

		CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(config);
		TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meterRegistry);
		return registry.circuitBreaker(ERP_CIRCUIT_BREAKER_NAME);
	}
}
