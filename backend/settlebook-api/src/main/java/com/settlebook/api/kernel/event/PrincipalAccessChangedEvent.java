// ---
// title: settlebook-api/kernel/event/PrincipalAccessChangedEvent
// description: '사용자 권한·활성화·비밀번호 변경 및 테넌트 오프보딩 커밋 후 액세스 토큰 검증 캐시와 테넌트 캐시/CDN을 즉시 무효화하기 위한 공유 커널 이벤트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] 사용자 비활성화·강등·비밀번호 변경·테넌트 오프보딩(ARCHIVED) 직후 미만료 RS256 액세스 토큰과
//   테넌트 캐시·CDN 공개 포털이 잔존하면 권한 회수 공백이 생기므로, 모듈 간 직접 결합 없이 순수 커널 이벤트로 무효화를 전파해야 한다.
// [동작] 변경된 userId, tenantId, tenantCode, tenantOffboarded 여부를 불변 레코드로 전달한다.
// [확인] SecurityAndFinancialHardeningCycle2IntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 단일 인스턴스 내 로컬 검증 캐시 즉시 제거와 분산 Valkey·CDN 태그 무효화 트리거를 담당한다.

package com.settlebook.api.kernel.event;

import java.util.UUID;

/**
 * Pure kernel event emitted when user access state, password version, or tenant lifecycle changes.
 */
public record PrincipalAccessChangedEvent(
	UUID userId,
	UUID tenantId,
	String tenantCode,
	boolean tenantOffboarded
) {

	public static PrincipalAccessChangedEvent forUserAccessChange(UUID userId, UUID tenantId) {
		return new PrincipalAccessChangedEvent(userId, tenantId, null, false);
	}

	public static PrincipalAccessChangedEvent forTenantOffboarding(UUID tenantId, String tenantCode) {
		return new PrincipalAccessChangedEvent(null, tenantId, tenantCode, true);
	}
}
