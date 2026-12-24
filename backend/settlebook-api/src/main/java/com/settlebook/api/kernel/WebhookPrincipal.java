// ---
// title: settlebook-api/kernel/WebhookPrincipal
// description: 'HMAC-SHA256 서명 검증을 통과한 배달 플랫폼 웹훅 요청의 불변 주체 값 객체'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] ingestion.api 컨트롤러가 Spring Security AbstractAuthenticationToken 구현체에 의존하지 않고
//   검증된 웹훅 테넌트·플랫폼 식별자만 순수 공유 커널 값 객체로 읽을 수 있어야 한다.
// [동작] tenantId, tenantCode, platformCode 불변 레코드를 생성 시점에 검증해 보관한다.
// [확인] ArchitectureBoundaryTest 및 M2SecurityAndRulesIntegrationTest로 검증한다.
// [한계] 인증 완료 여부 판정은 security.infra.filter.WebhookSignatureVerificationFilter에 위임한다.

package com.settlebook.api.kernel;

import java.util.Objects;
import java.util.UUID;

public record WebhookPrincipal(UUID tenantId, String tenantCode, String platformCode) {
	public WebhookPrincipal {
		Objects.requireNonNull(tenantId, "tenantId must not be null");
		ContractGuards.requireNonBlank(tenantCode, "tenantCode");
		ContractGuards.requireNonBlank(platformCode, "platformCode");
	}
}
