// ---
// title: settlebook-api/security/infra/filter/SecurityRequestPathNormalizer
// description: '퍼센트 인코딩된 비예약 경로 우회를 차단하기 위해 Spring MVC PathContainer와 동일 규칙으로 요청 경로를 디코딩·정규화하는 보안 필터 헬퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] Tomcat HttpServletRequest.getRequestURI()는 원시 비디코딩 문자열(/%61pi/...)을 반환하지만
//   Spring Security 7·Spring MVC 7 PathContainer는 비예약 ASCII 퍼센트 인코딩(%61->a)을 디코딩해 라우팅하므로,
//   보안 필터가 원시 URI로 경로를 분류하면 속도 제한과 0ms 실시간 토큰 회수 검사가 우회된다.
// [동작] ServletRequestPathUtils.parseAndCache(request)의 PathSegment.valueToMatch()를 조합해
//   Spring 라우터와 정확히 동일한 디코딩 애플리케이션 경로를 반환한다.
// [확인] RateLimitFilterTest 및 SecurityAndFinancialHardeningCycle2IntegrationTest로 검증한다.
// [한계] 컨텍스트 경로를 제외한 애플리케이션 내부 경로 매칭 전용이며 외부 리버스 프록시 규칙은 대체하지 않는다.

package com.settlebook.api.security.infra.filter;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.UriUtils;

/**
 * Normalizes servlet request paths using Spring's PathContainer decoding semantics so security filters
 * classify percent-encoded unreserved ASCII segments identically to Spring MVC and Spring Security matchers.
 */
final class SecurityRequestPathNormalizer {

	private SecurityRequestPathNormalizer() {
	}

	static String normalizeApplicationPath(HttpServletRequest request) {
		if (request == null) {
			return "";
		}
		try {
			RequestPath requestPath = ServletRequestPathUtils.parseAndCache(request);
			PathContainer pathWithinApplication = requestPath.pathWithinApplication();
			StringBuilder decodedBuilder = new StringBuilder();
			for (PathContainer.Element element : pathWithinApplication.elements()) {
				if (element instanceof PathContainer.PathSegment segment) {
					decodedBuilder.append('/').append(segment.valueToMatch());
				}
			}
			return decodedBuilder.isEmpty() ? "/" : decodedBuilder.toString();
		} catch (RuntimeException parseException) {
			return decodeRawUriFallback(request.getRequestURI());
		}
	}

	private static String decodeRawUriFallback(String rawUri) {
		if (rawUri == null || rawUri.isBlank()) {
			return "";
		}
		try {
			return UriUtils.decode(rawUri, StandardCharsets.UTF_8);
		} catch (IllegalArgumentException decodeException) {
			return rawUri;
		}
	}
}
