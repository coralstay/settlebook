// ---
// title: settlebook-api/security/application/WebhookAuthenticationToken
// description: 'HMAC-SHA256 서명 검증을 통과한 외부 배달 플랫폼 웹훅 요청용 Spring Security 인증 토큰'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 웹훅 수신 경로(/webhooks/{platform}/**)는 사용자 JWT 대신 테넌트별 HMAC 서명으로 인증되므로
//   Spring Security 컨텍스트에 ROLE_WEBHOOK 권한과 검증된 테넌트·플랫폼 주체 정보를 담을 전용 토큰이 필요했다.
// [동작] 입력: 검증 완료된 WebhookPrincipal(tenantId, tenantCode, platformCode) → 처리: ROLE_WEBHOOK 권한을
//   부여하고 인증 완료(authenticated=true) 상태로 초기화하며 자격 증명 원문은 빈 문자열로 마스킹 →
//   출력: SecurityContextHolder에 저장되는 불변 Authentication 객체.
// [확인] M2SecurityAndRulesIntegrationTest · M3EndToEndPipelineIntegrationTest ·
//   M3HardeningAndEdgeCaseTest(./gradlew check, 2026-12-13).
// [한계] 서명 검증 자체를 수행하지 않으므로 반드시 WebhookSignatureVerificationFilter가 검증을 끝낸 뒤에만 생성해야 한다.

package com.settlebook.api.security.application;

import java.util.List;
import java.util.UUID;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

public final class WebhookAuthenticationToken extends AbstractAuthenticationToken {

	private final WebhookPrincipal principal;

	public WebhookAuthenticationToken(WebhookPrincipal principal) {
		super(List.of(new SimpleGrantedAuthority("ROLE_WEBHOOK")));
		this.principal = principal;
		setAuthenticated(true);
	}

	@Override
	public Object getCredentials() {
		return "";
	}

	@Override
	public WebhookPrincipal getPrincipal() {
		return principal;
	}

	public record WebhookPrincipal(UUID tenantId, String tenantCode, String platformCode) {
	}
}
