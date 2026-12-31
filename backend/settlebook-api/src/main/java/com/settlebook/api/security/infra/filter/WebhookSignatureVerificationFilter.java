// ---
// title: settlebook-api/security/infra/filter/WebhookSignatureVerificationFilter
// description: '테넌트별 HMAC-SHA256 서명과 타임스탬프 재전송 허용 창으로 외부 웹훅을 인증하는 보안 필터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 외부 배달 플랫폼 웹훅 엔드포인트는 사용자 JWT 없이 노출되므로 위조 요청, 정지 테넌트 접근,
//   과거 서명 재전송 공격, 초대형 본문 메모리 고갈(OOM), 테넌트 코드 열거를 차단하고
//   검증된 테넌트 식별자를 TenantContext에 격리해 전달해야 했다.
// [동작] 입력: /webhooks/{platform}/** HTTP 요청(테넌트 코드·타임스탬프·서명 헤더 및 본문) →
//   처리: 필수 헤더·타임스탬프 허용 오차·256 KiB 상한 CachedBodyHttpServletRequest로 본문을 읽은 뒤
//   WebhookCredentialResolver(단일 readOnly 트랜잭션)로 활성 테넌트·복호화 비밀키를 조회하고 원문 바이트 HMAC 검증 통과 시
//   WebhookAuthenticationToken과 TenantContext 설정, 실패 시 통일된 401/413 ProblemDetail 반환 →
//   출력: 검증 통과 시 하위 체인 실행, 실패 시 401 또는 413 application/problem+json 응답.
// [확인] M2SecurityAndRulesIntegrationTest(헤더 누락·본문 변조·6분 만료 401, 정상 202) ·
//   M3EndToEndPipelineIntegrationTest · M3HardeningAndEdgeCaseTest(정지 테넌트 401·본문 256 KiB 초과 413)(./gradlew check).
// [한계] 허용 시간 창(기본 5분) 내 동일 요청 재전송 차단은 필터가 아니라 하위 이벤트 멱등 키(eventId)에 의존한다.

package com.settlebook.api.security.infra.filter;

import com.settlebook.api.kernel.DatabaseSaturationDetector;
import com.settlebook.api.security.application.WebhookCredentialResolver;
import com.settlebook.api.kernel.WebhookPrincipal;
import com.settlebook.api.security.infra.config.SecurityProperties;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.tenancy.domain.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates external delivery platform callbacks on /webhooks/{platform}/** using
 * per-tenant HMAC-SHA256 signatures, bounded payload sizing, and a timestamp replay window.
 */
@Slf4j
public class WebhookSignatureVerificationFilter extends OncePerRequestFilter {

	private static final String GENERIC_AUTH_FAILURE = "Webhook authentication failed";
	private static final Pattern VALID_PLATFORM_CODE_PATTERN = Pattern.compile("^[A-Z0-9_]{1,32}$");

	private final WebhookCredentialResolver credentialResolver;
	private final SecurityProperties securityProperties;
	private final Clock clock;
	private final MeterRegistry meterRegistry;

	public WebhookSignatureVerificationFilter(
		WebhookCredentialResolver credentialResolver,
		SecurityProperties securityProperties,
		Clock clock,
		MeterRegistry meterRegistry
	) {
		this.credentialResolver = credentialResolver;
		this.securityProperties = securityProperties;
		this.clock = clock;
		this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
	}

	@Override
	protected void doFilterInternal(
		HttpServletRequest request,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		WebhookHeaders headers = extractRequiredHeaders(request, response);
		if (headers == null) {
			return;
		}
		Long timestampSeconds = parseAndValidateTimestamp(
			headers.timestampHeader(), headers.platformCode(), request.getRemoteAddr(), response
		);
		if (timestampSeconds == null) {
			return;
		}
		CachedBodyHttpServletRequest wrappedRequest = readBoundedBody(request, headers.platformCode(), response);
		if (wrappedRequest == null) {
			return;
		}
		WebhookCredentialResolver.ResolutionResult resolved = resolveVerifiedCredential(headers, request, response);
		if (resolved == null) {
			return;
		}
		if (!verifySignatureOrReject(resolved, headers, timestampSeconds, wrappedRequest, request, response)) {
			return;
		}
		authenticateAndContinue(
			resolved.tenantId(), resolved.tenantCode(), headers.platformCode(), wrappedRequest, response, filterChain
		);
	}

	private WebhookHeaders extractRequiredHeaders(HttpServletRequest request, HttpServletResponse response)
		throws IOException {
		String platformCode = extractPlatformCode(request.getRequestURI());
		String tenantCode = request.getHeader(WebhookHmacSigner.HEADER_TENANT_CODE);
		String timestampHeader = request.getHeader(WebhookHmacSigner.HEADER_TIMESTAMP);
		String signatureHeader = request.getHeader(WebhookHmacSigner.HEADER_SIGNATURE);
		boolean missingAny = platformCode == null
			|| isBlank(tenantCode)
			|| isBlank(timestampHeader)
			|| isBlank(signatureHeader);
		if (missingAny) {
			recordRejection("missing_headers");
			log.warn("Rejected webhook: missing auth headers platform={} remoteAddr={}",
				sanitizeForLog(platformCode), sanitizeForLog(request.getRemoteAddr()));
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", "Missing required webhook authentication headers");
			return null;
		}
		return new WebhookHeaders(platformCode, tenantCode.trim(), timestampHeader, signatureHeader.trim());
	}

	private WebhookCredentialResolver.ResolutionResult resolveVerifiedCredential(
		WebhookHeaders headers,
		HttpServletRequest request,
		HttpServletResponse response
	) throws IOException {
		WebhookCredentialResolver.ResolutionResult resolved;
		try {
			resolved = credentialResolver.resolveActiveCredential(headers.tenantCode(), headers.platformCode());
		} catch (RuntimeException lookupException) {
			if (DatabaseSaturationDetector.isDatabaseSaturation(lookupException)) {
				recordShedDatabaseSaturation();
				log.warn(
					"Shedding webhook during database pool saturation platform={} remoteAddr={}: {}",
					sanitizeForLog(headers.platformCode()),
					sanitizeForLog(request.getRemoteAddr()),
					lookupException.getMessage()
				);
				response.setHeader("Retry-After", "2");
				writeProblem(
					response,
					HttpServletResponse.SC_SERVICE_UNAVAILABLE,
					"Service Temporarily Unavailable",
					"Database temporarily busy; please retry shortly"
				);
				return null;
			}
			throw lookupException;
		}
		if (resolved.isVerified()) {
			return resolved;
		}
		String reason = resolved.rejectionReason() != null ? resolved.rejectionReason() : "auth_failed";
		recordRejection(reason);
		log.warn("Rejected webhook: reason={} tenantId={} platform={} remoteAddr={}",
			reason, resolved.tenantId(), sanitizeForLog(headers.platformCode()), sanitizeForLog(request.getRemoteAddr()));
		writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", GENERIC_AUTH_FAILURE);
		return null;
	}

	private boolean verifySignatureOrReject(
		WebhookCredentialResolver.ResolutionResult resolved,
		WebhookHeaders headers,
		long timestampSeconds,
		CachedBodyHttpServletRequest wrappedRequest,
		HttpServletRequest request,
		HttpServletResponse response
	) throws IOException {
		int matchedIndex = findMatchingSecretIndex(
			resolved.plaintextSecrets(),
			timestampSeconds,
			wrappedRequest.getCachedBody(),
			headers.signatureHeader()
		);
		if (matchedIndex == 0) {
			return true;
		}
		if (matchedIndex > 0) {
			String safePlatform = sanitizeForLog(headers.platformCode());
			meterRegistry.counter("settlebook.webhook.auth.grace_key.total", "platform", safePlatform).increment();
			log.info("Authenticated webhook via grace-window previous HMAC key tenantId={} platform={}",
				resolved.tenantId(), safePlatform);
			return true;
		}
		recordRejection("invalid_signature");
		log.warn("Rejected webhook: invalid HMAC signature tenantId={} platform={} remoteAddr={}",
			resolved.tenantId(), sanitizeForLog(headers.platformCode()), sanitizeForLog(request.getRemoteAddr()));
		writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", GENERIC_AUTH_FAILURE);
		return false;
	}

	private static int findMatchingSecretIndex(
		java.util.List<String> candidateSecrets,
		long timestampSeconds,
		byte[] cachedBody,
		String signatureHeader
	) {
		for (int index = 0; index < candidateSecrets.size(); index++) {
			if (WebhookHmacSigner.verify(candidateSecrets.get(index), timestampSeconds, cachedBody, signatureHeader)) {
				return index;
			}
		}
		return -1;
	}

	private record WebhookHeaders(
		String platformCode,
		String tenantCode,
		String timestampHeader,
		String signatureHeader
	) {
	}

	private Long parseAndValidateTimestamp(
		String timestampHeader,
		String platformCode,
		String remoteAddr,
		HttpServletResponse response
	) throws IOException {
		long timestampSeconds;
		try {
			timestampSeconds = Long.parseLong(timestampHeader.trim());
		} catch (NumberFormatException parseException) {
			recordRejection("invalid_timestamp");
			log.warn("Rejected webhook: invalid timestamp header platform={} remoteAddr={}",
				sanitizeForLog(platformCode), sanitizeForLog(remoteAddr));
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", "Invalid webhook timestamp header");
			return null;
		}

		Instant requestTimestamp;
		try {
			requestTimestamp = Instant.ofEpochSecond(timestampSeconds);
		} catch (DateTimeException | ArithmeticException rangeException) {
			recordRejection("invalid_timestamp");
			log.warn("Rejected webhook: out-of-range timestamp header platform={} remoteAddr={}",
				sanitizeForLog(platformCode), sanitizeForLog(remoteAddr));
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", "Invalid webhook timestamp header");
			return null;
		}

		Duration skew = Duration.between(requestTimestamp, clock.instant()).abs();
		if (skew.compareTo(securityProperties.webhook().maxClockSkew()) > 0) {  // ---- 1
			recordRejection("clock_skew");
			log.warn("Rejected webhook: timestamp skew={}s platform={} remoteAddr={}",
				skew.getSeconds(), sanitizeForLog(platformCode), sanitizeForLog(remoteAddr));
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", "Webhook timestamp outside allowed replay window");
			return null;
		}
		return timestampSeconds;
	}

	private CachedBodyHttpServletRequest readBoundedBody(
		HttpServletRequest request,
		String platformCode,
		HttpServletResponse response
	) throws IOException {
		try {
			return new CachedBodyHttpServletRequest(request, CachedBodyHttpServletRequest.DEFAULT_MAX_BODY_BYTES);  // ---- 2
		} catch (CachedBodyHttpServletRequest.PayloadTooLargeException payloadTooLargeException) {
			recordRejection("payload_too_large");
			log.warn("Rejected webhook: payload exceeded {} bytes platform={} remoteAddr={}",
				payloadTooLargeException.getMaxBodyBytes(), sanitizeForLog(platformCode), sanitizeForLog(request.getRemoteAddr()));
			writeProblem(response, 413, "Payload Too Large", "Webhook request body exceeds maximum allowed size");
			return null;
		}
	}

	private void recordRejection(String reason) {
		meterRegistry.counter("settlebook.webhook.rejected.total", "reason", reason).increment();
	}

	private void recordShedDatabaseSaturation() {
		meterRegistry.counter("settlebook.api.shed.total", "reason", "db_saturation_503").increment();
	}

	private void authenticateAndContinue(
		UUID tenantId,
		String tenantCode,
		String platformCode,
		CachedBodyHttpServletRequest wrappedRequest,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		var principal = new WebhookPrincipal(tenantId, tenantCode, platformCode);
		SecurityContextHolder.getContext().setAuthentication(new WebhookAuthenticationToken(principal));
		TenantContext.set(tenantId);
		try {
			filterChain.doFilter(wrappedRequest, response);
		} finally {
			TenantContext.clear();
		}
	}

	private static String extractPlatformCode(String uri) {
		String[] segments = uri.split("/");
		if (segments.length < 3 || !"webhooks".equals(segments[1]) || segments[2].isBlank()) {
			return null;
		}
		String normalizedPlatform = segments[2].toUpperCase(Locale.ROOT);
		return VALID_PLATFORM_CODE_PATTERN.matcher(normalizedPlatform).matches() ? normalizedPlatform : null;
	}

	private static String sanitizeForLog(String rawValue) {
		if (rawValue == null) {
			return "unknown";
		}
		return rawValue.replace('\r', '_').replace('\n', '_');
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private static void writeProblem(HttpServletResponse response, int status, String title, String detail) throws IOException {
		response.setStatus(status);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		String body = """
			{"title":"%s","status":%d,"detail":"%s"}
			""".formatted(title.replace("\"", "\\\""), status, detail.replace("\"", "\\\""));
		response.getWriter().write(body);
	}
}

// ======== 노트 ========
// 1 타임스탬프 재전송 허용 창(Replay Window) 검증
//   설명: 요청 헤더의 유닉스 타임스탬프와 서버 UTC 현재 시각의 절댓값 차이가 maxClockSkew(기본 5분)를
//     초과하면 서명이 유효하더라도 즉시 401로 거부해 탈취된 과거 웹훅 패킷의 재전송 공격을 차단한다.
//   관련: SecurityProperties.java, M2SecurityAndRulesIntegrationTest.java
//   개념: 재전송 공격 방어(Replay Attack Protection)
// 2 원본 요청 본문 바이트 캐싱 후 서명 검증 및 전달
//   설명: 서명 검증과 하위 컨트롤러 JSON 파싱이 정확히 동일한 바이트 배열을 사용하도록 본문을 1회 읽어 래핑한 뒤
//     wrappedRequest를 필터 체인으로 전달해 스트림 재읽기 실패와 검사-사용 불일치를 방지한다.
//   관련: CachedBodyHttpServletRequest.java, WebhookHmacSigner.java
//   개념: 동일 바이트 무결성(Byte-Exact Signature Verification)
