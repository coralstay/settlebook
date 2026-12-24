// ---
// title: settlebook-api/security/application/MfaRequiredException
// description: '비밀번호 1차 검증 통과 후 TOTP 2차 인증 코드가 누락되었음을 알리는 인증 예외'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 2차 인증(TOTP)이 활성화된 계정의 로그인 시 비밀번호 1차 검증을 통과한 정상 사용자에게만
//   2차 인증 입력 단계를 안내하고, 비밀번호가 틀린 공격자에게는 계정·MFA 존재 여부를 노출하지 않아야 한다.
// [동작] AuthService가 BCrypt 비밀번호 검증 통과 후 totpCode·backupCode가 모두 비어 있을 때만 발생시키며,
//   GlobalExceptionHandler가 HTTP 401 RFC 9457 ProblemDetail(code=MFA_REQUIRED)로 변환한다.
// [확인] ComplianceHardeningIntegrationTest에서 비밀번호 오입력(일반 401)과 비밀번호 정답+MFA 미입력(MFA_REQUIRED 401)을 검증한다.
// [한계] 2차 인증 챌린지 자체를 서버 세션에 저장하지 않고 동일 /api/v1/auth/login 재요청으로 무상태 완료한다.

package com.settlebook.api.security.application;

import org.springframework.security.core.AuthenticationException;

/**
 * Thrown strictly AFTER primary BCrypt password verification succeeds for an MFA-enabled account
 * when no TOTP or recovery backup code was supplied.
 */
public class MfaRequiredException extends AuthenticationException {

	public MfaRequiredException(String message) {
		super(message);
	}
}
