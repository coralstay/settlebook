// ---
// title: settlebook-api/kernel/event/UserAuthenticatedEvent
// description: '사용자 로그인 인증 커밋 직후 인증 컨텍스트가 발행하는 프레임워크 무의존 도메인 이벤트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 인증(Identity & Tenant) 컨텍스트가 분석·실험(Growth & Experimentation) 컨텍스트에 직접 의존하지 않고,
//   로그인 성공 시점의 익명 방문자->로그인 사용자 신원 연결(Identity Stitching)을 구독 기반으로 처리해야 한다.
// [동작] 사용자 식별자·테넌트 식별자(SUPER_ADMIN은 null 허용)·역할·세션 패밀리 식별자·다중 인증 여부·
//   선택적 익명 방문자 식별자·발생 시각을 불변 레코드로 검증해 전달하며 이메일·비밀번호·토큰·IP 등 개인정보는 포함하지 않는다.
// [확인] ModularMonolithDomainEventTest, AcquisitionAttributionIntegrationTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 단일 프로세스 내부 이벤트이며 인증 트랜잭션 커밋 이후 최선 노력(best-effort) 구독 처리에 사용한다.

package com.settlebook.api.kernel.event;

import com.settlebook.api.kernel.ContractGuards;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure domain event emitted immediately after a user authentication transaction commits.
 * Contains no raw PII (no email, password, IP address, or JWT payload).
 */
public record UserAuthenticatedEvent(
	UUID userId,
	UUID tenantId,
	String role,
	UUID sessionFamilyId,
	boolean usedMultiFactorAuth,
	String anonymousVisitorId,
	Instant occurredAt
) {
	public UserAuthenticatedEvent {
		Objects.requireNonNull(userId, "userId must not be null");
		ContractGuards.requireNonBlank(role, "role");
		Objects.requireNonNull(sessionFamilyId, "sessionFamilyId must not be null");
		if (anonymousVisitorId != null) {
			String trimmedVisitorId = anonymousVisitorId.trim();
			anonymousVisitorId = trimmedVisitorId.isEmpty() ? null : trimmedVisitorId;
			if (anonymousVisitorId != null && anonymousVisitorId.length() > 64) {
				throw new IllegalArgumentException("anonymousVisitorId length must be <= 64");
			}
		}
		Objects.requireNonNull(occurredAt, "occurredAt must not be null");
	}

	public UserAuthenticatedEvent(
		UUID userId,
		UUID tenantId,
		String role,
		UUID sessionFamilyId,
		boolean usedMultiFactorAuth,
		Instant occurredAt
	) {
		this(userId, tenantId, role, sessionFamilyId, usedMultiFactorAuth, null, occurredAt);
	}
}
