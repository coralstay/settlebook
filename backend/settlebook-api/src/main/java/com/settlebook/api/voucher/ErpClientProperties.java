package com.settlebook.api.voucher;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "settlebook.erp")
public record ErpClientProperties(
	String baseUrl,
	Duration connectTimeout,
	Duration readTimeout,
	int maxVoucherAttempts,
	CircuitBreakerSettings circuitBreaker
) {
	public ErpClientProperties {
		if (baseUrl == null || baseUrl.isBlank()) {
			baseUrl = "http://localhost:8081";
		}
		if (connectTimeout == null) {
			connectTimeout = Duration.ofSeconds(3);
		}
		if (readTimeout == null) {
			readTimeout = Duration.ofSeconds(5);
		}
		if (maxVoucherAttempts <= 0) {
			maxVoucherAttempts = 3;
		}
		if (circuitBreaker == null) {
			circuitBreaker = new CircuitBreakerSettings(4, 50.0f, Duration.ofSeconds(30), 2);
		}
	}

	public record CircuitBreakerSettings(
		int slidingWindowSize,
		float failureRateThreshold,
		Duration waitDurationInOpenState,
		int permittedCallsInHalfOpenState
	) {
		public CircuitBreakerSettings {
			if (slidingWindowSize <= 0) {
				slidingWindowSize = 4;
			}
			if (failureRateThreshold <= 0.0f) {
				failureRateThreshold = 50.0f;
			}
			if (waitDurationInOpenState == null) {
				waitDurationInOpenState = Duration.ofSeconds(30);
			}
			if (permittedCallsInHalfOpenState <= 0) {
				permittedCallsInHalfOpenState = 2;
			}
		}
	}
}
