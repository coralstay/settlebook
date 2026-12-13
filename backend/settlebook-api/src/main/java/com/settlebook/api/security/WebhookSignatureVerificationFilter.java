// ---
// title: settlebook-api/security/WebhookSignatureVerificationFilter
// description: '테넌트별 HMAC-SHA256 서명과 타임스탬프 재전송 허용 창으로 외부 웹훅을 인증하는 보안 필터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 외부 배달 플랫폼 웹훅 엔드포인트는 사용자 JWT 없이 노출되므로 위조 요청, 정지 테넌트 접근,
//   과거 서명 재전송 공격을 차단하고 검증된 테넌트 식별자를 TenantContext에 격리해 전달해야 했다.
// [동작] 입력: /webhooks/{platform}/** HTTP 요청(테넌트 코드·타임스탬프·서명 헤더 및 본문) →
//   처리: 필수 헤더·타임스탬프 허용 오차·ACTIVE 테넌트·활성 플랫폼 비밀 키 조회 후 CachedBodyHttpServletRequest로
//   원문 바이트 HMAC 검증 통과 시 WebhookAuthenticationToken과 TenantContext 설정, finally에서 정리 →
//   출력: 검증 통과 시 하위 체인 실행, 실패 시 401 application/problem+json 응답.
// [확인] M2SecurityAndRulesIntegrationTest(헤더 누락·본문 변조·6분 만료 401, 정상 202) ·
//   M3EndToEndPipelineIntegrationTest · M3HardeningAndEdgeCaseTest(정지 테넌트 401)(./gradlew check, 2026-12-13).
// [한계] 허용 시간 창(기본 5분) 내 동일 요청 재전송 차단은 필터가 아니라 하위 이벤트 멱등 키(eventId)에 의존하며,
//   Clock이 Clock.systemUTC()로 고정되어 테스트용 시계 주입을 지원하지 않는다.

package com.settlebook.api.security;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.tenancy.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates external delivery platform callbacks on /webhooks/{platform}/** using
 * per-tenant HMAC-SHA256 signatures and a bounded timestamp replay window.
 */
public class WebhookSignatureVerificationFilter extends OncePerRequestFilter {

	private final TenantRepository tenantRepository;
	private final TenantWebhookSecretRepository secretRepository;
	private final SecurityProperties securityProperties;
	private final Clock clock;

	public WebhookSignatureVerificationFilter(
		TenantRepository tenantRepository,
		TenantWebhookSecretRepository secretRepository,
		SecurityProperties securityProperties
	) {
		this.tenantRepository = tenantRepository;
		this.secretRepository = secretRepository;
		this.securityProperties = securityProperties;
		this.clock = Clock.systemUTC();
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
			writeUnauthorized(response, "Missing required webhook authentication headers");
			return;
		}

		long timestampSeconds;
		try {
			timestampSeconds = Long.parseLong(timestampHeader.trim());
		} catch (NumberFormatException e) {
			writeUnauthorized(response, "Invalid webhook timestamp header");
			return;
		}

		Duration skew = Duration.between(Instant.ofEpochSecond(timestampSeconds), clock.instant()).abs();
		if (skew.compareTo(securityProperties.webhook().maxClockSkew()) > 0) {  // ---- 1
			writeUnauthorized(response, "Webhook timestamp outside allowed replay window");
			return;
		}

		Optional<TenantEntity> tenantOpt = tenantRepository.findByCode(tenantCode.trim())
			.filter(t -> "ACTIVE".equals(t.getStatus()));
		if (tenantOpt.isEmpty()) {
			writeUnauthorized(response, "Unknown or inactive tenant");
			return;
		}

		TenantEntity tenant = tenantOpt.get();
		Optional<TenantWebhookSecretEntity> secretOpt =
			secretRepository.findByTenantIdAndPlatformCodeAndActiveTrue(tenant.getId(), platformCode);
		if (secretOpt.isEmpty()) {
			writeUnauthorized(response, "Webhook secret not configured for platform");
			return;
		}

		CachedBodyHttpServletRequest wrappedRequest = new CachedBodyHttpServletRequest(request);  // ---- 2
		boolean valid = WebhookHmacSigner.verify(
			secretOpt.get().getSecretKey(),
			timestampSeconds,
			wrappedRequest.getCachedBody(),
			signatureHeader.trim()
		);
		if (!valid) {
			writeUnauthorized(response, "Invalid webhook HMAC signature");
			return;
		}

		var principal = new WebhookAuthenticationToken.WebhookPrincipal(tenant.getId(), tenant.getCode(), platformCode);
		SecurityContextHolder.getContext().setAuthentication(new WebhookAuthenticationToken(principal));
		TenantContext.set(tenant.getId());
		try {
			filterChain.doFilter(wrappedRequest, response);
		} finally {
			TenantContext.clear();
		}
	}

	private static String extractPlatformCode(String uri) {
		// Expected path: /webhooks/{platform}/...
		String[] segments = uri.split("/");
		if (segments.length < 3 || !"webhooks".equals(segments[1]) || segments[2].isBlank()) {
			return null;
		}
		return segments[2].toUpperCase();
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private static void writeUnauthorized(HttpServletResponse response, String detail) throws IOException {
		response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		String body = """
			{"title":"Unauthorized Webhook","status":401,"detail":"%s"}
			""".formatted(detail.replace("\"", "\\\""));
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
