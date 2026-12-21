// ---
// title: settlebook-api/security/WebhookSignatureVerificationFilter
// description: '테넌트별 HMAC-SHA256 서명과 타임스탬프 재전송 허용 창으로 외부 웹훅을 인증하는 보안 필터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] 외부 배달 플랫폼 웹훅 엔드포인트는 사용자 JWT 없이 노출되므로 위조 요청, 정지 테넌트 접근,
//   과거 서명 재전송 공격, 초대형 본문 메모리 고갈(OOM), 테넌트 코드 열거를 차단하고
//   검증된 테넌트 식별자를 TenantContext에 격리해 전달해야 했다.
// [동작] 입력: /webhooks/{platform}/** HTTP 요청(테넌트 코드·타임스탬프·서명 헤더 및 본문) →
//   처리: 필수 헤더·타임스탬프 허용 오차·ACTIVE 테넌트·활성 플랫폼 비밀 키 조회 후 256 KiB 상한의
//   CachedBodyHttpServletRequest로 원문 바이트 HMAC 검증 통과 시 WebhookAuthenticationToken과 TenantContext 설정,
//   실패 시 사유는 서버 감사 로그(WARN)로만 기록하고 외부에는 통일된 401/413 ProblemDetail 반환 →
//   출력: 검증 통과 시 하위 체인 실행, 실패 시 401 또는 413 application/problem+json 응답.
// [확인] M2SecurityAndRulesIntegrationTest(헤더 누락·본문 변조·6분 만료 401, 정상 202) ·
//   M3EndToEndPipelineIntegrationTest · M3HardeningAndEdgeCaseTest(정지 테넌트 401·본문 256 KiB 초과 413)(./gradlew check, 2026-12-14).
// [한계] 허용 시간 창(기본 5분) 내 동일 요청 재전송 차단은 필터가 아니라 하위 이벤트 멱등 키(eventId)에 의존하며,
//   Clock이 Clock.systemUTC()로 고정되어 테스트용 시계 주입을 지원하지 않는다.

package com.settlebook.api.security;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.tenancy.TenantContext;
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
import java.util.Optional;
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

	private final TenantRepository tenantRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final SecurityProperties securityProperties;
	private final Clock clock;
	private final WebhookSecretCipher secretCipher;
	private final MeterRegistry meterRegistry;

	public WebhookSignatureVerificationFilter(
		TenantRepository tenantRepository,
		TenantWebhookSecretRepository secretRepository,
		SecurityProperties securityProperties,
		Clock clock
	) {
		this(tenantRepository, secretRepository, securityProperties, clock, WebhookSecretCipher.noop(), new SimpleMeterRegistry());
	}

	public WebhookSignatureVerificationFilter(
		TenantRepository tenantRepository,
		TenantWebhookSecretRepository secretRepository,
		SecurityProperties securityProperties,
		Clock clock,
		WebhookSecretCipher secretCipher
	) {
		this(tenantRepository, secretRepository, securityProperties, clock, secretCipher, new SimpleMeterRegistry());
	}

	public WebhookSignatureVerificationFilter(
		TenantRepository tenantRepository,
		TenantWebhookSecretRepository secretRepository,
		SecurityProperties securityProperties,
		Clock clock,
		WebhookSecretCipher secretCipher,
		MeterRegistry meterRegistry
	) {
		this.tenantRepository = tenantRepository;
		this.secretRepository = secretRepository;
		this.securityProperties = securityProperties;
		this.clock = clock;
		this.secretCipher = secretCipher != null ? secretCipher : WebhookSecretCipher.noop();
		this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
	}

	@Override
	protected void doFilterInternal(
		HttpServletRequest request,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		String platformCode = extractPlatformCode(request.getRequestURI());
		String tenantCode = request.getHeader(WebhookHmacSigner.HEADER_TENANT_CODE);
		String timestampHeader = request.getHeader(WebhookHmacSigner.HEADER_TIMESTAMP);
		String signatureHeader = request.getHeader(WebhookHmacSigner.HEADER_SIGNATURE);

		if (platformCode == null || isBlank(tenantCode) || isBlank(timestampHeader) || isBlank(signatureHeader)) {
			recordRejection("missing_headers");
			log.warn("Rejected webhook: missing auth headers platform={} remoteAddr={}", platformCode, request.getRemoteAddr());
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", "Missing required webhook authentication headers");
			return;
		}

		Long timestampSeconds = parseAndValidateTimestamp(timestampHeader, platformCode, request.getRemoteAddr(), response);
		if (timestampSeconds == null) {
			return;
		}

		CachedBodyHttpServletRequest wrappedRequest = readBoundedBody(request, platformCode, response);
		if (wrappedRequest == null) {
			return;
		}

		VerifiedTenantSecret verified = resolveActiveWebhookSecret(tenantCode.trim(), platformCode, request.getRemoteAddr(), response);
		if (verified == null) {
			return;
		}

		boolean valid = WebhookHmacSigner.verify(
			verified.secretKey(),
			timestampSeconds,
			wrappedRequest.getCachedBody(),
			signatureHeader.trim()
		);
		if (!valid) {
			recordRejection("invalid_signature");
			log.warn("Rejected webhook: invalid HMAC signature tenantId={} platform={} remoteAddr={}",
				verified.tenant().getId(), platformCode, request.getRemoteAddr());
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", GENERIC_AUTH_FAILURE);
			return;
		}

		authenticateAndContinue(verified.tenant(), platformCode, wrappedRequest, response, filterChain);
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
		} catch (NumberFormatException e) {
			recordRejection("invalid_timestamp");
			log.warn("Rejected webhook: invalid timestamp header platform={} remoteAddr={}", platformCode, remoteAddr);
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", "Invalid webhook timestamp header");
			return null;
		}

		Instant requestTimestamp;
		try {
			requestTimestamp = Instant.ofEpochSecond(timestampSeconds);
		} catch (DateTimeException | ArithmeticException e) {
			recordRejection("invalid_timestamp");
			log.warn("Rejected webhook: out-of-range timestamp header platform={} remoteAddr={}", platformCode, remoteAddr);
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", "Invalid webhook timestamp header");
			return null;
		}

		Duration skew = Duration.between(requestTimestamp, clock.instant()).abs();
		if (skew.compareTo(securityProperties.webhook().maxClockSkew()) > 0) {  // ---- 1
			recordRejection("clock_skew");
			log.warn("Rejected webhook: timestamp skew={}s platform={} remoteAddr={}", skew.getSeconds(), platformCode, remoteAddr);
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
		} catch (CachedBodyHttpServletRequest.PayloadTooLargeException e) {
			recordRejection("payload_too_large");
			log.warn("Rejected webhook: payload exceeded {} bytes platform={} remoteAddr={}",
				e.getMaxBodyBytes(), platformCode, request.getRemoteAddr());
			writeProblem(response, 413, "Payload Too Large", "Webhook request body exceeds maximum allowed size");
			return null;
		}
	}

	private VerifiedTenantSecret resolveActiveWebhookSecret(
		String tenantCode,
		String platformCode,
		String remoteAddr,
		HttpServletResponse response
	) throws IOException {
		Optional<TenantEntity> tenantOpt = tenantRepository.findByCode(tenantCode)
			.filter(t -> "ACTIVE".equals(t.getStatus()));
		if (tenantOpt.isEmpty()) {
			recordRejection("tenant_invalid");
			log.warn("Rejected webhook: unknown or inactive tenant platform={} remoteAddr={}", platformCode, remoteAddr);
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", GENERIC_AUTH_FAILURE);
			return null;
		}

		TenantEntity tenant = tenantOpt.get();
		Optional<TenantWebhookSecretEntity> secretOpt =
			secretRepository.findByTenantIdAndPlatformCodeAndActiveTrue(tenant.getId(), platformCode);
		if (secretOpt.isEmpty()) {
			recordRejection("secret_missing");
			log.warn("Rejected webhook: secret not configured tenantId={} platform={}", tenant.getId(), platformCode);
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", GENERIC_AUTH_FAILURE);
			return null;
		}
		String plaintextSecret;
		try {
			plaintextSecret = secretCipher.decrypt(secretOpt.get().getSecretKey());
		} catch (RuntimeException ex) {
			recordRejection("decrypt_failed");
			log.error("Rejected webhook: failed to decrypt active webhook secret tenantId={} platform={}: {}",
				tenant.getId(), platformCode, ex.getMessage());
			writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized Webhook", GENERIC_AUTH_FAILURE);
			return null;
		}
		return new VerifiedTenantSecret(tenant, plaintextSecret);
	}

	private void recordRejection(String reason) {
		meterRegistry.counter("settlebook.webhook.rejected.total", "reason", reason).increment();
	}

	private void authenticateAndContinue(
		TenantEntity tenant,
		String platformCode,
		CachedBodyHttpServletRequest wrappedRequest,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		var principal = new WebhookAuthenticationToken.WebhookPrincipal(tenant.getId(), tenant.getCode(), platformCode);
		SecurityContextHolder.getContext().setAuthentication(new WebhookAuthenticationToken(principal));
		TenantContext.set(tenant.getId());
		try {
			filterChain.doFilter(wrappedRequest, response);
		} finally {
			TenantContext.clear();
		}
	}

	private record VerifiedTenantSecret(TenantEntity tenant, String secretKey) {
	}

	private static String extractPlatformCode(String uri) {
		// Expected path: /webhooks/{platform}/...
		String[] segments = uri.split("/");
		if (segments.length < 3 || !"webhooks".equals(segments[1]) || segments[2].isBlank()) {
			return null;
		}
		return segments[2].toUpperCase(Locale.ROOT);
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
