// ---
// title: settlebook-api/audit/infra/ServletClientIpAddressResolver
// description: 'Spring ServletRequestAttributes에서 원격 클라이언트 IP를 추출하는 audit 인프라 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 서블릿 요청 문맥 접근 코드를 audit.infra로 격리해 audit.application 계층의 웹 계층 의존성을 제거한다.
// [동작] RequestContextHolder에서 ServletRequestAttributes를 확인해 HttpServletRequest.getRemoteAddr()를 반환하고,
//   비웹 문맥(배치·워커·단위 테스트)에서는 "internal"을 반환한다.
// [확인] ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 프록시 헤더 신뢰 해석은 Tomcat ForwardedHeaderFilter 설정에 위임한다.

package com.settlebook.api.audit.infra;

import com.settlebook.api.audit.application.ClientIpAddressResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Component
public class ServletClientIpAddressResolver implements ClientIpAddressResolver {

	@Override
	public String resolveClientIp() {
		RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
		if (requestAttributes instanceof ServletRequestAttributes servletRequestAttributes) {
			HttpServletRequest httpRequest = servletRequestAttributes.getRequest();
			if (httpRequest != null && httpRequest.getRemoteAddr() != null && !httpRequest.getRemoteAddr().isBlank()) {
				return httpRequest.getRemoteAddr().trim();
			}
		}
		return "internal";
	}
}
