// ---
// title: settlebook-api/voucher/infra/ErpClientProperties
// description: '회계 전사적 자원 관리 시스템 접속 주소·타임아웃·최대 재시도·회로 차단기 임계치 설정 프로퍼티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 환경별 회계 시스템 주소, 네트워크 타임아웃, 전표 최대 시도 횟수, 회로 차단기 민감도를 코드 변경 없이 제어해야 한다.
// [동작] settlebook.erp 접두사 설정을 불변 레코드로 바인딩하고 누락·비양수·범위 초과(0초·음수 타임아웃, 100% 초과·NaN 실패율, 비정상 URI)를
//   안전한 기본값으로 보정한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   FailurePointSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 정적 기동 시점 바인딩 방식이므로 런타임 무중단 설정 갱신(RefreshScope)은 지원하지 않는다.

package com.settlebook.api.voucher.infra;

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
		baseUrl = isValidHttpBaseUrl(baseUrl) ? baseUrl : DEFAULT_BASE_URL;
		connectTimeout = defaultPositiveDuration(connectTimeout, Duration.ofSeconds(3));
		readTimeout = defaultPositiveDuration(readTimeout, Duration.ofSeconds(5));
		maxVoucherAttempts = defaultPositiveInt(maxVoucherAttempts, 3);
		maxConcurrentCalls = defaultPositiveInt(maxConcurrentCalls, 10);
		bulkheadMaxWait = defaultNonNegativeDuration(bulkheadMaxWait, Duration.ofSeconds(2));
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

	private static Duration defaultPositiveDuration(Duration candidate, Duration fallback) {
		return (candidate == null || candidate.isZero() || candidate.isNegative()) ? fallback : candidate;
	}

	private static Duration defaultNonNegativeDuration(Duration candidate, Duration fallback) {
		return (candidate == null || candidate.isNegative()) ? fallback : candidate;
	}

	private static int defaultPositiveInt(int candidate, int fallback) {
		return candidate <= 0 ? fallback : candidate;
	}

	private static float defaultValidPercentage(float candidate, float fallback) {
		boolean isInvalid = Float.isNaN(candidate)
			|| Float.isInfinite(candidate)
			|| candidate <= 0.0f
			|| candidate > 100.0f;
		return isInvalid ? fallback : candidate;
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
		} catch (IllegalArgumentException exception) {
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
			slidingWindowSize = defaultPositiveInt(slidingWindowSize, 4);
			failureRateThreshold = defaultValidPercentage(failureRateThreshold, 50.0f);
			waitDurationInOpenState = defaultPositiveDuration(waitDurationInOpenState, Duration.ofSeconds(30));
			permittedCallsInHalfOpenState = defaultPositiveInt(permittedCallsInHalfOpenState, 2);
		}
	}
}
