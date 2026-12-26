// ---
// title: settlebook-api/test/RateLimitFilterTest
// description: 'ApiRateLimitFilter 토큰 버킷 3등급(auth·webhook·api) HTTP 429 차단·Retry-After·토큰 재충전·헬스 우회·추적 상한 정리·메트릭 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-26'
// ---
// [왜] 인증 무차별 대입과 API/웹훅 플러딩 차단 필터가 RFC 9457 429 응답, Retry-After, X-RateLimit 헤더,
//   토큰 재충전, /actuator 우회, maxTrackedClients 메모리 보호 및 Micrometer 카운터를 정확히 지키는지 컨테이너 없이 검증한다.
// [동작] 가변 시계(MutableClock)와 SimpleMeterRegistry, MockHttpServletRequest/Response로 3등급 차단·재충전·
//   비활성화·추적 상한 정리·프로퍼티 기본값 보정을 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.security.infra.filter.RateLimitFilterTest 실행으로 검증한다.
// [한계] 다중 Cloud Run 인스턴스 간 분산 속도 제한은 엣지 WAF 계층 책임이며 이 테스트는 단일 인스턴스 버킷 정확도만 검증한다.

package com.settlebook.api.security.infra.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.security.infra.config.RateLimitProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitFilterTest {

	@Test
	void authTierBlocksBurstWithRfc9457429AndRefillsOverTime() throws Exception {
		MutableClock clock = new MutableClock(Instant.parse("2026-12-20T03:00:00Z"));
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		RateLimitProperties props = new RateLimitProperties(true, 30, 2, 600, 10, 1_200, 10, 200);
		ApiRateLimitFilter filter = new ApiRateLimitFilter(props, clock, registry);
		AtomicInteger downstreamCalls = new AtomicInteger();
		FilterChain chain = (req, res) -> downstreamCalls.incrementAndGet();

		for (int i = 0; i < 2; i++) {
			MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
			req.setRemoteAddr("203.0.113.10");
			MockHttpServletResponse res = new MockHttpServletResponse();
			filter.doFilter(req, res, chain);
			assertThat(res.getStatus()).isEqualTo(200);
			assertThat(res.getHeader(ApiRateLimitFilter.HEADER_LIMIT)).isEqualTo("30");
		}
		assertThat(downstreamCalls.get()).isEqualTo(2);

		// 3rd request within burst window is rejected with HTTP 429 + RFC 9457 + Retry-After
		MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
		blockedReq.setRemoteAddr("203.0.113.10");
		MockHttpServletResponse blockedRes = new MockHttpServletResponse();
		filter.doFilter(blockedReq, blockedRes, chain);

		assertThat(blockedRes.getStatus()).isEqualTo(429);
		assertThat(blockedRes.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		assertThat(blockedRes.getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
		assertThat(blockedRes.getHeader(ApiRateLimitFilter.HEADER_REMAINING)).isEqualTo("0");
		assertThat(blockedRes.getContentAsString())
			.contains("\"status\":429")
			.contains("rate-limit-exceeded")
			.contains("/api/v1/auth/login");
		assertThat(downstreamCalls.get()).isEqualTo(2);
		assertThat(registry.counter("settlebook.rate_limit.rejected.total", "tier", "auth").count()).isEqualTo(1.0);
		assertThat(registry.counter("settlebook.api.shed.total", "reason", "rate_limit_429").count()).isEqualTo(1.0);

		// Advance clock by 2 seconds (30 rpm = 1 token every 2s) -> next request succeeds
		clock.advanceSeconds(2);
		MockHttpServletRequest recoveredReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
		recoveredReq.setRemoteAddr("203.0.113.10");
		MockHttpServletResponse recoveredRes = new MockHttpServletResponse();
		filter.doFilter(recoveredReq, recoveredRes, chain);
		assertThat(recoveredRes.getStatus()).isEqualTo(200);
		assertThat(downstreamCalls.get()).isEqualTo(3);
	}

	@Test
	void actuatorProbesBypassRateLimitWhileWebhookAndApiTiersAreIsolated() throws Exception {
		MutableClock clock = new MutableClock(Instant.parse("2026-12-20T03:00:00Z"));
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		RateLimitProperties props = new RateLimitProperties(true, 30, 1, 60, 1, 60, 1, 200);
		ApiRateLimitFilter filter = new ApiRateLimitFilter(props, clock, registry);
		AtomicInteger calls = new AtomicInteger();
		FilterChain chain = (req, res) -> calls.incrementAndGet();

		// Actuator health never throttled
		for (int i = 0; i < 5; i++) {
			MockHttpServletRequest health = new MockHttpServletRequest("GET", "/actuator/health/liveness");
			health.setRemoteAddr("10.0.0.1");
			MockHttpServletResponse res = new MockHttpServletResponse();
			filter.doFilter(health, res, chain);
			assertThat(res.getStatus()).isEqualTo(200);
		}
		assertThat(calls.get()).isEqualTo(5);

		// Same IP hits webhook tier (allowed 1, blocked 2nd) and api tier (independent bucket -> allowed 1)
		MockHttpServletRequest wh1 = new MockHttpServletRequest("POST", "/webhooks/baemin_sim/events");
		wh1.setRemoteAddr("198.51.100.7");
		MockHttpServletResponse whRes1 = new MockHttpServletResponse();
		filter.doFilter(wh1, whRes1, chain);
		assertThat(whRes1.getStatus()).isEqualTo(200);

		MockHttpServletRequest wh2 = new MockHttpServletRequest("POST", "/webhooks/baemin_sim/events");
		wh2.setRemoteAddr("198.51.100.7");
		MockHttpServletResponse whRes2 = new MockHttpServletResponse();
		filter.doFilter(wh2, whRes2, chain);
		assertThat(whRes2.getStatus()).isEqualTo(429);

		MockHttpServletRequest api1 = new MockHttpServletRequest("GET", "/api/v1/reports/stores");
		api1.setRemoteAddr("198.51.100.7");
		MockHttpServletResponse apiRes1 = new MockHttpServletResponse();
		filter.doFilter(api1, apiRes1, chain);
		assertThat(apiRes1.getStatus()).isEqualTo(200);
		assertThat(registry.counter("settlebook.rate_limit.rejected.total", "tier", "webhook").count()).isEqualTo(1.0);

		// Sensitive authenticated mutation paths (change-password, mfa/totp/*) share strict auth tier
		MockHttpServletRequest cpReq1 = new MockHttpServletRequest("POST", "/api/v1/auth/change-password");
		cpReq1.setRemoteAddr("198.51.100.9");
		MockHttpServletResponse cpRes1 = new MockHttpServletResponse();
		filter.doFilter(cpReq1, cpRes1, chain);
		assertThat(cpRes1.getStatus()).isEqualTo(200);
		assertThat(cpRes1.getHeader(ApiRateLimitFilter.HEADER_LIMIT)).isEqualTo("30");

		MockHttpServletRequest mfaReq2 = new MockHttpServletRequest("POST", "/api/v1/auth/mfa/totp/disable");
		mfaReq2.setRemoteAddr("198.51.100.9");
		MockHttpServletResponse mfaRes2 = new MockHttpServletResponse();
		filter.doFilter(mfaReq2, mfaRes2, chain);
		assertThat(mfaRes2.getStatus()).isEqualTo(429);

		// Percent-encoded unreserved ASCII segments (/%61pi/..., /api/v1/auth/%6cogin) MUST NOT bypass auth tier
		MockHttpServletRequest encodedAuth1 = new MockHttpServletRequest("POST", "/%61pi/v1/auth/%6cogin");
		encodedAuth1.setRemoteAddr("198.51.100.12");
		MockHttpServletResponse encodedRes1 = new MockHttpServletResponse();
		filter.doFilter(encodedAuth1, encodedRes1, chain);
		assertThat(encodedRes1.getStatus()).isEqualTo(200);
		assertThat(encodedRes1.getHeader(ApiRateLimitFilter.HEADER_LIMIT)).isEqualTo("30");

		MockHttpServletRequest encodedAuth2 = new MockHttpServletRequest("POST", "/%61pi/v1/auth/login");
		encodedAuth2.setRemoteAddr("198.51.100.12");
		MockHttpServletResponse encodedRes2 = new MockHttpServletResponse();
		filter.doFilter(encodedAuth2, encodedRes2, chain);
		assertThat(encodedRes2.getStatus()).isEqualTo(429);
	}

	@Test
	void boundedClientTrackingEvictsBucketsAndDisabledFilterPassesAll() throws Exception {
		MutableClock clock = new MutableClock(Instant.parse("2026-12-20T03:00:00Z"));
		RateLimitProperties props = new RateLimitProperties(true, 30, 5, 600, 5, 1_200, 5, 100);
		ApiRateLimitFilter filter = new ApiRateLimitFilter(props, clock, new SimpleMeterRegistry());
		FilterChain chain = (req, res) -> {};

		for (int i = 0; i < 120; i++) {
			MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/reports/stores");
			req.setRemoteAddr("192.0.2." + (i % 250) + "." + i);
			filter.doFilter(req, new MockHttpServletResponse(), chain);
		}
		assertThat(filter.trackedBucketCount()).isLessThanOrEqualTo(100);

		RateLimitProperties normalized = new RateLimitProperties(false, 0, -1, 0, 0, -5, 0, 10);
		assertThat(normalized.authRequestsPerMinute()).isEqualTo(30);
		assertThat(normalized.authBurstCapacity()).isEqualTo(10);
		assertThat(normalized.webhookRequestsPerMinute()).isEqualTo(600);
		assertThat(normalized.apiRequestsPerMinute()).isEqualTo(1_200);
		assertThat(normalized.maxTrackedClients()).isEqualTo(10_000);

		ApiRateLimitFilter disabled = new ApiRateLimitFilter(normalized, clock, new SimpleMeterRegistry());
		AtomicInteger passCount = new AtomicInteger();
		for (int i = 0; i < 15; i++) {
			MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
			req.setRemoteAddr("203.0.113.99");
			MockHttpServletResponse res = new MockHttpServletResponse();
			disabled.doFilter(req, res, (r, s) -> passCount.incrementAndGet());
			assertThat(res.getStatus()).isEqualTo(200);
		}
		assertThat(passCount.get()).isEqualTo(15);
	}

	private static final class MutableClock extends Clock {
		private final AtomicReference<Instant> current;

		private MutableClock(Instant initial) {
			this.current = new AtomicReference<>(initial);
		}

		private void advanceSeconds(long seconds) {
			current.updateAndGet(now -> now.plusSeconds(seconds));
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return current.get();
		}
	}
}
