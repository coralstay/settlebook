// ---
// title: settlebook-api/security/application/RefreshTokenRevocationService
// description: '리프레시 토큰 패밀리 폐기를 독립 트랜잭션(REQUIRES_NEW)으로 즉시 커밋하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] AuthService.refresh가 리프레시 토큰 재사용을 탐지하면 즉시 BadCredentialsException을 던져 바깥 트랜잭션을
//   롤백하므로, 같은 트랜잭션 안에서 폐기를 수행하면 폐기 기록까지 함께 롤백되는 보안 결함이 발생한다.
// [동작] 입력: 세션 familyId와 현재 시각 Instant → 처리: REQUIRES_NEW 전파로 별도 스프링 프록시 트랜잭션을 열어
//   refreshTokenRepository.revokeFamily(familyId, now) 실행 후 즉시 커밋 → 출력: 폐기된 토큰 행 수(int).
// [확인] M2SecurityAndRulesIntegrationTest(loginRefreshRotationAndReuseDetectionRevokesEntireSessionFamily,
//   재사용 탐지 401 직후 cookie2 무효화 확인, ./gradlew check, 2026-12-13).
// [한계] 스프링 AOP 프록시 경계를 유지하기 위해 AuthService와 별도 빈으로 분리해야 하며,
//   REQUIRES_NEW 실행 시 호출 트랜잭션 외에 데이터베이스 커넥션 풀 슬롯 1개를 추가로 점유한다.

package com.settlebook.api.security.application;

import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commits refresh token family revocation in an independent REQUIRES_NEW transaction
 * so revocation is persisted even when the caller immediately throws an authentication error.
 */
@Service
@RequiredArgsConstructor
public class RefreshTokenRevocationService {

	private final RefreshTokenRepository refreshTokenRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;

	@Transactional(propagation = Propagation.REQUIRES_NEW)  // ---- 1
	public int revokeFamilyImmediately(UUID userId, UUID familyId, Instant now) {
		tenantTransactionExecutor.acquireSharedAdvisoryXactLock("user-sessions:" + userId);
		tenantTransactionExecutor.acquireAdvisoryXactLock("refresh-family:" + familyId);
		return refreshTokenRepository.revokeFamily(familyId, now);
	}
}

// ======== 노트 ========
// 1 바깥 롤백과 분리된 독립 트랜잭션 커밋
//   설명: 호출자(AuthService.refresh)가 예외를 던져 바깥 트랜잭션을 롤백하더라도 REQUIRES_NEW 트랜잭션이
//     이미 커밋되었으므로 동일 familyId 소속 모든 리프레시 토큰의 폐기 상태가 데이터베이스에 영구 보존된다.
//   관련: AuthService.java, M2SecurityAndRulesIntegrationTest.java
//   개념: 트랜잭션 전파 격리(Propagation.REQUIRES_NEW)
