// ---
// title: settlebook-api/voucher/ErpClientProperties
// description: '회계 전사적 자원 관리 시스템 접속 주소·타임아웃·최대 재시도·회로 차단기 임계치 설정 프로퍼티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 환경별 회계 시스템 주소, 네트워크 타임아웃, 전표 최대 시도 횟수, 회로 차단기 민감도를 코드 변경 없이 제어해야 한다.
// [동작] settlebook.erp 접두사 설정을 불변 레코드로 바인딩하고 누락·비양수·범위 초과(0초·음수 타임아웃, 100% 초과·NaN 실패율, 비정상 URI)를
//   안전한 기본값으로 보정한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   FailurePointSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 정적 기동 시점 바인딩 방식이므로 런타임 무중단 설정 갱신(RefreshScope)은 지원하지 않는다.

package com.settlebook.api.voucher;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "settlebook.erp")
public record ErpClientProperties(
	String baseUrl,
	Duration connectTimeout,
	Duration readTimeout,
	int maxVoucherAttempts,
	int maxConcurrentCalls,
	Duration bulkheadMaxWait,
	CircuitBreakerSettings circuitBreaker,
	@DefaultValue("false") boolean internalIamAuthEnabled
) {
	private static final String DEFAULT_BASE_URL = "http://localhost:8081";

	@ConstructorBinding
	public ErpClientProperties {
		if (!isValidHttpBaseUrl(baseUrl)) {
			baseUrl = DEFAULT_BASE_URL;
		}
		if (connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()) {
			connectTimeout = Duration.ofSeconds(3);
		}
		if (readTimeout == null || readTimeout.isZero() || readTimeout.isNegative()) {
			readTimeout = Duration.ofSeconds(5);
		}
		if (maxVoucherAttempts <= 0) {
			maxVoucherAttempts = 3;
		}
		if (maxConcurrentCalls <= 0) {
			maxConcurrentCalls = 10;
		}
		if (bulkheadMaxWait == null || bulkheadMaxWait.isNegative()) {
			bulkheadMaxWait = Duration.ofSeconds(2);
		}
		if (circuitBreaker == null) {
			circuitBreaker = new CircuitBreakerSettings(4, 50.0f, Duration.ofSeconds(30), 2);
		}
	}

	public ErpClientProperties(
		String baseUrl,
		Duration connectTimeout,
		Duration readTimeout,
		int maxVoucherAttempts,
		int maxConcurrentCalls,
		Duration bulkheadMaxWait,
		CircuitBreakerSettings circuitBreaker
	) {
		this(baseUrl, connectTimeout, readTimeout, maxVoucherAttempts, maxConcurrentCalls, bulkheadMaxWait, circuitBreaker, false);
	}

	private static boolean isValidHttpBaseUrl(String candidate) {
		if (candidate == null || candidate.isBlank()) {
			return false;
		}
		try {
			URI uri = URI.create(candidate.trim());
			String scheme = uri.getScheme();
			return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
				&& uri.getHost() != null
				&& !uri.getHost().isBlank();
		} catch (IllegalArgumentException ex) {
			return false;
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
			if (Float.isNaN(failureRateThreshold) || Float.isInfinite(failureRateThreshold)
				|| failureRateThreshold <= 0.0f || failureRateThreshold > 100.0f) {
				failureRateThreshold = 50.0f;
			}
			if (waitDurationInOpenState == null || waitDurationInOpenState.isZero() || waitDurationInOpenState.isNegative()) {
				waitDurationInOpenState = Duration.ofSeconds(30);
			}
			if (permittedCallsInHalfOpenState <= 0) {
				permittedCallsInHalfOpenState = 2;
			}
		}
	}
}
