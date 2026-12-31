// ---
// title: settlebook-api/security/infra/filter/ApiRateLimitFilter
// description: '순수 JDK 정수 토큰 버킷으로 인증·웹훅·일반 API 경로의 과다 요청을 HTTP 429(RFC 9457 + Retry-After)로 차단하는 보안 필터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2027-01-01'
// ---
// [왜] 외부 라이브러리·유료 Redis 없이도 로그인 무차별 대입 공격과 API/웹훅 플러딩을 애플리케이션 경계에서 즉시 차단하고
//   RFC 9457 ProblemDetail·Retry-After·X-RateLimit-* 헤더 및 Micrometer 거부 카운터를 일관되게 제공해야 한다.
// [동작] 헬스·프로메테우스 경로(/actuator/**)는 우회하고, auth(/api/v1/auth/login·refresh), webhook(/webhooks/**),
//   api(/api/v1/**·/v3/api-docs/**) 3등급으로 분류해 클라이언트 IP별 토큰 버킷을 평가한다. 한도 초과 시 HTTP 429와
//   Retry-After를 반환하고 settlebook.rate_limit.rejected.total 메트릭을 증가시키며, 추적 키 수가 maxTrackedClients를
//   넘으면 오래된 버킷을 정리해 메모리 고갈(OOM)을 막는다.
// [확인] RateLimitFilterTest(인증 429 차단·Retry-After·토큰 재충전·헬스 우회·추적 상한 정리·메트릭 증가) 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 단일 인스턴스 인메모리 토큰 버킷이므로 Cloud Run 인스턴스 2대 확장 시 실효 상한은 최대 2배가 되며,
//   글로벌 분산 차단이 필요한 대규모 상용 전환 시 엣지 WAF(Cloudflare/Cloud Armor)와 함께 운용한다.

package com.settlebook.api.security.infra.filter;

import com.settlebook.api.kernel.LogSanitizer;
import com.settlebook.api.security.infra.config.RateLimitProperties;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Pure-JDK integer-nanosecond token-bucket rate limiter protecting auth, webhook, and API tiers.
 */
@Slf4j
public class ApiRateLimitFilter extends OncePerRequestFilter {

	public static final String HEADER_LIMIT = "X-RateLimit-Limit";
	public static final String HEADER_REMAINING = "X-RateLimit-Remaining";
	private static final long MINUTE_NANOS = TimeUnit.MINUTES.toNanos(1);
	private static final long STALE_BUCKET_NANOS = TimeUnit.MINUTES.toNanos(10);

	private final RateLimitProperties properties;
	private final Clock clock;
	private final MeterRegistry meterRegistry;
	private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

	public ApiRateLimitFilter(RateLimitProperties properties, Clock clock, MeterRegistry meterRegistry) {
		this.properties = properties != null ? properties : RateLimitProperties.defaults();
		this.clock = clock != null ? clock : Clock.systemUTC();
		this.meterRegistry = meterRegistry;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		if (!properties.enabled()) {
			return true;
		}
		String normalizedPath = SecurityRequestPathNormalizer.normalizeApplicationPath(request);
		return normalizedPath.isEmpty() || normalizedPath.startsWith("/actuator/");
	}

	@Override
	protected void doFilterInternal(
		HttpServletRequest request,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		String normalizedPath = SecurityRequestPathNormalizer.normalizeApplicationPath(request);
		TierSpec tier = classifyTier(normalizedPath);
		if (tier == null) {
			filterChain.doFilter(request, response);
			return;
		}

		long nowNanos = currentTimeNanos();
		if (buckets.size() >= properties.maxTrackedClients()) {
			evictStaleBuckets(nowNanos);
		}

		String clientKey = tier.name() + ":" + resolveClientKey(request);
		TokenBucket bucket = buckets.computeIfAbsent(
			clientKey,
			ignored -> new TokenBucket(tier.burstCapacity(), tier.refillIntervalNanos(), nowNanos)
		);
		ConsumptionResult decision = bucket.tryConsume(nowNanos);

		response.setHeader(HEADER_LIMIT, String.valueOf(tier.requestsPerMinute()));
		response.setHeader(HEADER_REMAINING, String.valueOf(decision.remainingTokens()));

		if (!decision.allowed()) {
			long retryAfterSeconds = Math.max(1L, decision.retryAfterSeconds());
			if (meterRegistry != null) {
				meterRegistry.counter("settlebook.rate_limit.rejected.total", "tier", tier.name()).increment();
				meterRegistry.counter("settlebook.api.shed.total", "reason", "rate_limit_429").increment();
			}
			log.warn(
				"Rate limit exceeded tier={} path={} retryAfterSeconds={}",
				tier.name(),
				LogSanitizer.sanitize(normalizedPath),
				retryAfterSeconds
			);
			writeTooManyRequestsProblem(response, normalizedPath, tier, retryAfterSeconds);
			return;
		}

		filterChain.doFilter(request, response);
	}

	int trackedBucketCount() {
		return buckets.size();
	}

	private TierSpec classifyTier(String rawPath) {
		if (rawPath == null) {
			return null;
		}
		TierSpec exactTier = classifyExactEndpointTier(rawPath);
		if (exactTier != null) {
			return exactTier;
		}
		return classifyPrefixEndpointTier(rawPath);
	}

	private TierSpec classifyExactEndpointTier(String rawPath) {
		if (isAuthRateLimitedPath(rawPath)) {
			return new TierSpec("auth", properties.authRequestsPerMinute(), properties.authBurstCapacity());
		}
		if (rawPath.equals("/api/v1/analytics/events")) {
			int rpm = Math.min(60, Math.max(10, properties.apiRequestsPerMinute() / 10));
			return new TierSpec("analytics", rpm, Math.min(20, rpm));
		}
		return null;
	}

	private static boolean isAuthRateLimitedPath(String rawPath) {
		return rawPath.equals("/api/v1/auth/login")
			|| rawPath.equals("/api/v1/auth/refresh")
			|| rawPath.equals("/api/v1/auth/change-password")
			|| rawPath.equals("/api/v1/auth/logout-all")
			|| rawPath.startsWith("/api/v1/auth/mfa/");
	}

	private TierSpec classifyPrefixEndpointTier(String rawPath) {
		if (rawPath.startsWith("/api/v1/public/")) {
			int publicRequestsPerMinute = Math.min(30, Math.max(10, properties.apiRequestsPerMinute() / 20));
			return new TierSpec("public_acquisition", publicRequestsPerMinute, Math.min(10, publicRequestsPerMinute));
		}
		if (rawPath.startsWith("/webhooks/")) {
			return new TierSpec("webhook", properties.webhookRequestsPerMinute(), properties.webhookBurstCapacity());
		}
		if (isGeneralApiPath(rawPath)) {
			return new TierSpec("api", properties.apiRequestsPerMinute(), properties.apiBurstCapacity());
		}
		return null;
	}

	private static boolean isGeneralApiPath(String rawPath) {
		return rawPath.startsWith("/api/")
			|| rawPath.startsWith("/v3/api-docs")
			|| rawPath.startsWith("/swagger-ui");
	}

	private String resolveClientKey(HttpServletRequest request) {
		String remoteAddr = request.getRemoteAddr();
		if (remoteAddr != null && !remoteAddr.isBlank()) {
			return remoteAddr.trim();
		}
		return "unknown";
	}

	private long currentTimeNanos() {
		var now = clock.instant();
		return TimeUnit.SECONDS.toNanos(now.getEpochSecond()) + now.getNano();
	}

	private void evictStaleBuckets(long nowNanos) {
		Iterator<Map.Entry<String, TokenBucket>> it = buckets.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<String, TokenBucket> entry = it.next();
			if (entry.getValue().isStale(nowNanos, STALE_BUCKET_NANOS)) {
				it.remove();
			}
		}
		// Hard cap fallback against spoofed-IP flood within the stale window
		if (buckets.size() >= properties.maxTrackedClients()) {
			int toRemove = Math.max(1, buckets.size() / 4);
			Iterator<String> keys = buckets.keySet().iterator();
			while (toRemove > 0 && keys.hasNext()) {
				keys.next();
				keys.remove();
				toRemove--;
			}
		}
	}

	private void writeTooManyRequestsProblem(
		HttpServletResponse response,
		String requestPath,
		TierSpec tier,
		long retryAfterSeconds
	) throws IOException {
		response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
		String safeInstance = sanitizeJsonString(requestPath);
		String body = "{"
			+ "\"type\":\"https://settlebook.dev/problems/rate-limit-exceeded\","
			+ "\"title\":\"Too Many Requests\","
			+ "\"status\":429,"
			+ "\"detail\":\"Rate limit exceeded for tier '" + tier.name() + "'; retry after " + retryAfterSeconds + "s\","
			+ "\"instance\":\"" + safeInstance + "\""
			+ "}";
		response.getWriter().write(body);
	}

	private static String sanitizeJsonString(String raw) {
		if (raw == null) {
			return "";
		}
		StringBuilder sanitizedBuilder = new StringBuilder(Math.min(raw.length(), 120));
		int maxLength = Math.min(raw.length(), 120);
		for (int i = 0; i < maxLength; i++) {
			char currentChar = raw.charAt(i);
			if (currentChar == '"' || currentChar == '\\' || currentChar < 0x20) {
				continue;
			}
			sanitizedBuilder.append(currentChar);
		}
		return sanitizedBuilder.toString();
	}

	private record TierSpec(String name, int requestsPerMinute, int burstCapacity) {
		long refillIntervalNanos() {
			return Math.max(1L, MINUTE_NANOS / requestsPerMinute);
		}
	}

	private record ConsumptionResult(boolean allowed, long remainingTokens, long retryAfterSeconds) {
	}

	private static final class TokenBucket {
		private final long capacity;
		private final long refillIntervalNanos;
		private long availableTokens;
		private long lastRefillNanos;
		private long lastAccessNanos;

		private TokenBucket(long capacity, long refillIntervalNanos, long createdAtNanos) {
			this.capacity = capacity;
			this.refillIntervalNanos = refillIntervalNanos;
			this.availableTokens = capacity;
			this.lastRefillNanos = createdAtNanos;
			this.lastAccessNanos = createdAtNanos;
		}

		private synchronized ConsumptionResult tryConsume(long nowNanos) {
			refill(nowNanos);
			lastAccessNanos = nowNanos;
			if (availableTokens > 0L) {
				availableTokens -= 1L;
				return new ConsumptionResult(true, availableTokens, 0L);
			}
			long elapsedSinceLastRefill = Math.max(0L, nowNanos - lastRefillNanos);
			long waitNanos = Math.max(1L, refillIntervalNanos - elapsedSinceLastRefill);
			long retryAfterSeconds = (waitNanos + TimeUnit.SECONDS.toNanos(1) - 1L) / TimeUnit.SECONDS.toNanos(1);
			return new ConsumptionResult(false, 0L, Math.max(1L, retryAfterSeconds));
		}

		private synchronized boolean isStale(long nowNanos, long staleThresholdNanos) {
			return (nowNanos - lastAccessNanos) >= staleThresholdNanos;
		}

		private void refill(long nowNanos) {
			if (nowNanos <= lastRefillNanos) {
				return;
			}
			long elapsed = nowNanos - lastRefillNanos;
			long tokensToAdd = elapsed / refillIntervalNanos;
			if (tokensToAdd > 0L) {
				availableTokens = Math.min(capacity, availableTokens + tokensToAdd);
				lastRefillNanos += tokensToAdd * refillIntervalNanos;
				if (availableTokens >= capacity) {
					lastRefillNanos = nowNanos;
				}
			}
		}
	}
}
