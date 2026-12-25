// ---
// title: settlebook-api/tenancy/domain/AuthenticatedActor
// description: '인증 컨텍스트(JWT/Authentication)에서 추출한 행위자 식별자·이메일·역할 불변 값 객체'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 컨트롤러·감사 서비스·기능 플래그 서비스마다 사용자 ID·이메일·역할을 중복 파싱하면서 발생하는
//   순환 복잡도 증가와 Spring Security 7 FACTOR_* 권한 오판을 단일 값 객체로 제거해야 한다.
// [동작] userId(선택), label(이메일 또는 시스템 식별자), role(SUPER_ADMIN 등 정규화 역할)을 불변 보관한다.
// [확인] AuthenticatedActorResolver 호출부 전체 통합 테스트 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 인증 주체 메타데이터 보관만 담당하며 인가 판정은 @PreAuthorize가 수행한다.

package com.settlebook.api.tenancy.domain;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Immutable authenticated actor metadata extracted consistently from Spring Security Authentication.
 */
public record AuthenticatedActor(
	@Nullable UUID userId,
	String label,
	String role
) {
	public boolean isSuperAdmin() {
		return "SUPER_ADMIN".equals(role);
	}
}
