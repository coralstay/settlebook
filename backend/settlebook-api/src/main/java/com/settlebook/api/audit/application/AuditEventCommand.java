// ---
// title: settlebook-api/audit/application/AuditEventCommand
// description: '불변 보안 감사 로그 기록 시 다중 위치 인자를 대체하는 자기 서술형 명령 객체(Introduce Parameter Object)'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 여러 도메인 서비스가 위치 기반 다중 인자로 감사 로그 메서드를 반복 호출하면 인자 순서 혼동과 가독성 저하가
//   생기므로 리팩터링 2판 6.8절(매개변수 객체 만들기)에 따라 의미가 명확한 불변 명령 레코드로 통합한다.
// [동작] 현재 인증 주체를 자동 해석하는 of() 정적 팩토리와, 명시적 행위자(AuditActor)를 전달하는
//   withActor() 팩토리를 제공한다.
// [확인] ComplianceHardeningIntegrationTest 및 전체 백엔드 통합 테스트로 검증한다.
// [한계] 카테고리·결과 허용 집합 최종 검증과 문자열 절단은 SecurityAuditService.buildEntity()가 담당한다.

package com.settlebook.api.audit.application;

import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Self-documenting command object encapsulating a single immutable security audit event.
 */
public record AuditEventCommand(
	@NonNull String category,
	@NonNull String action,
	@Nullable String targetType,
	@Nullable String targetId,
	@NonNull String outcome,
	@Nullable String detail,
	@Nullable UUID explicitActorUserId,
	@Nullable String explicitActorEmail,
	@Nullable String explicitActorRole
) {

	public static AuditEventCommand of(
		String category,
		String action,
		@Nullable String targetType,
		@Nullable String targetId,
		String outcome,
		@Nullable String detail
	) {
		return new AuditEventCommand(category, action, targetType, targetId, outcome, detail, null, null, null);
	}

	public static AuditEventCommand withActor(
		@Nullable AuditActor actor,
		String category,
		String action,
		@Nullable String targetType,
		@Nullable String targetId,
		String outcome,
		@Nullable String detail
	) {
		return new AuditEventCommand(
			category,
			action,
			targetType,
			targetId,
			outcome,
			detail,
			actor != null ? actor.userId() : null,
			actor != null ? actor.email() : null,
			actor != null ? actor.role() : null
		);
	}

	public record AuditActor(
		@Nullable UUID userId,
		@Nullable String email,
		@Nullable String role
	) {
		public static AuditActor of(@Nullable UUID userId, @Nullable String email, @Nullable String role) {
			return new AuditActor(userId, email, role);
		}

		public static AuditActor emailOnly(@Nullable String email) {
			return new AuditActor(null, email, null);
		}
	}
}
