// ---
// title: settlebook-api/security/infra/filter/JwtTenantContextFilter
// description: '검증된 JWT의 tenant_id 클레임을 TenantContext와 로그 MDC에 반영하고 요청 종료 시 정리하는 필터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] Spring Security 리소스 서버가 검증한 JWT의 테넌트 식별자를 요청 스레드 컨텍스트로 자동 전파하고
//   응답 후 반드시 정리해야 PostgreSQL 행 수준 보안(Row-Level Security)과 로깅에서 테넌트 누수를 막을 수 있었다.
// [동작] 입력: SecurityContextHolder의 인증 객체와 HTTP 요청 → 처리: JwtAuthenticationToken이면 tenant_id 클레임을
//   UUID로 파싱해 TenantContext.set 호출 후 필터 체인 실행, finally 블록에서 TenantContext.clear 실행 →
//   출력: 테넌트 격리가 적용된 하위 요청 처리 및 누수 없는 스레드 상태.
// [확인] M2SecurityAndRulesIntegrationTest · M3EndToEndPipelineIntegrationTest ·
//   M3HardeningAndEdgeCaseTest · M4ReconciliationAndQueryOptimizationTest(./gradlew check, 2026-12-13).
// [한계] tenant_id 클레임 문자열이 유효한 UUID 형식이 아니면 IllegalArgumentException이 발생하며,
//   시스템 관리자(tenant_id 미보유 토큰)의 테넌트 스코프 미설정 동작은 하위 서비스·RLS에 위임한다.

package com.settlebook.api.security.infra.filter;

import com.settlebook.api.tenancy.domain.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Mirrors verified JWT tenant_id claim into TenantContext and SLF4J MDC for request-scoped logging and RLS execution.
 */
public class JwtTenantContextFilter extends OncePerRequestFilter {

	@Override
	protected void doFilterInternal(
		HttpServletRequest request,
		HttpServletResponse response,
		FilterChain filterChain
	) throws ServletException, IOException {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth instanceof JwtAuthenticationToken jwtAuth) {
			String tenantClaim = jwtAuth.getToken().getClaimAsString("tenant_id");
			if (tenantClaim != null && !tenantClaim.isBlank()) {
				TenantContext.set(UUID.fromString(tenantClaim));
			}
		}
		try {
			filterChain.doFilter(request, response);
		} finally {
			TenantContext.clear();
		}
	}
}
