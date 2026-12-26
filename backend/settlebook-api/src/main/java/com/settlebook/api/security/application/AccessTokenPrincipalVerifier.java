// ---
// title: settlebook-api/security/application/AccessTokenPrincipalVerifier
// description: '서명 유효한 RS256 JWT의 사용자 활성·역할 일치·비밀번호 세대·세션 패밀리 활성·테넌트 ACTIVE 상태를 실시간 검증하는 접근 회수 강제기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] 15분 만료 RS256 JWT는 서명 검증만으로는 비활성화·권한 강등된 TENANT_ADMIN의 자기 재상승,
//   비밀번호 변경·로그아웃·MFA 초기화 전 탈취 토큰, ARCHIVED 오프보딩 테넌트의 금융 변경 요청을 즉시 차단하지 못한다.
// [동작] 변경 요청(POST/PUT/PATCH/DELETE)과 /api/v1/admin/**·/api/v1/auth/me·/api/v1/auth/sessions·문서 경로는
//   항상 DB를 직접 조회해 즉시 회수를 강제하고, 일반 읽기(GET)는 5초 단기 인메모리 캐시(PrincipalAccessChangedEvent 커밋 직후
//   즉시 제거)로 1,000 req/s 조회 처리량을 보존한다.
// [확인] SecurityAndFinancialHardeningCycle2IntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 인스턴스 환경에서 일반 비관리자 GET 조회는 최대 5초의 짧은 회수 전파 창을 가지며,
//   모든 쓰기·관리자·프로필·세션 제어 요청은 0ms 즉시 DB 검증으로 차단한다.

package com.settlebook.api.security.application;

import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.event.PrincipalAccessChangedEvent;
import com.settlebook.api.tenancy.domain.TenantDirectoryLookup;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Enforces live user/tenant active status, role parity, session-family active status,
 * and password-version parity for verified RS256 JWTs.
 */
@Service
@RequiredArgsConstructor
public class AccessTokenPrincipalVerifier {

	private static final long POSITIVE_CACHE_TTL_NANOS = TimeUnit.SECONDS.toNanos(5L);
	private static final int MAX_CACHED_PRINCIPALS = 10_000;

	private final UserRepository userRepository;
	private final TenantDirectoryLookup tenantDirectoryLookup;
	private final RefreshTokenRepository refreshTokenRepository;
	private final Clock clock;
	private final Map<PrincipalCacheKey, CachedPrincipalSnapshot> cachedPrincipals = new ConcurrentHashMap<>();
	private final AtomicLong invalidationGeneration = new AtomicLong(0L);

	public VerificationResult verifyActivePrincipal(
		UUID userId,
		@Nullable UUID tokenTenantId,
		@Nullable UUID sessionFamilyId,
		@Nullable String tokenRole,
		@Nullable Long tokenPasswordVersionMillis,
		boolean bypassCache
	) {
		if (tokenRole == null || tokenRole.isBlank()) {
			return VerificationResult.rejected("missing_role");
		}
		PrincipalState liveState = resolvePrincipalState(userId, sessionFamilyId, bypassCache);
		if (liveState == null) {
			return VerificationResult.rejected("user_not_found");
		}
		return evaluatePrincipalState(liveState, tokenTenantId, tokenRole, tokenPasswordVersionMillis);
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	public void onPrincipalAccessChanged(PrincipalAccessChangedEvent event) {
		invalidationGeneration.incrementAndGet();
		if (event.tenantOffboarded()) {
			cachedPrincipals.clear();
			return;
		}
		if (event.userId() != null) {
			UUID changedUserId = event.userId();
			cachedPrincipals.keySet().removeIf(cacheKey -> cacheKey.userId().equals(changedUserId));
		}
	}

	public void clearCache() {
		invalidationGeneration.incrementAndGet();
		cachedPrincipals.clear();
	}

	private @Nullable PrincipalState resolvePrincipalState(
		UUID userId,
		@Nullable UUID sessionFamilyId,
		boolean bypassCache
	) {
		PrincipalCacheKey cacheKey = new PrincipalCacheKey(userId, sessionFamilyId);
		long nowNanos = System.nanoTime();
		if (!bypassCache) {
			CachedPrincipalSnapshot cached = cachedPrincipals.get(cacheKey);
			if (cached != null && nowNanos < cached.expiresAtNanos()) {
				return cached.state();
			}
		}
		long generationBeforeLoad = invalidationGeneration.get();
		PrincipalState freshState = loadFreshPrincipalState(userId, sessionFamilyId);
		if (freshState == null) {
			cachedPrincipals.remove(cacheKey);
			return null;
		}
		updateCacheAfterFreshLoad(cacheKey, freshState, nowNanos, generationBeforeLoad, bypassCache);
		return freshState;
	}

	private void updateCacheAfterFreshLoad(
		PrincipalCacheKey cacheKey,
		PrincipalState freshState,
		long nowNanos,
		long generationBeforeLoad,
		boolean bypassCache
	) {
		if (!freshState.isFullyActive()) {
			cachedPrincipals.remove(cacheKey);
			return;
		}
		if (!bypassCache) {
			cachePositiveStateIfActive(cacheKey, freshState, nowNanos, generationBeforeLoad);
		}
	}

	private @Nullable PrincipalState loadFreshPrincipalState(UUID userId, @Nullable UUID sessionFamilyId) {
		UserEntity user = userRepository.findById(userId).orElse(null);
		if (user == null) {
			return null;
		}
		boolean tenantActive = isTenantActiveForUser(user.getTenantId());
		boolean sessionActive = isSessionFamilyActive(userId, sessionFamilyId);
		Instant passwordChangedAt = user.getPasswordChangedAt();
		long passwordVersionMillis = passwordChangedAt != null ? passwordChangedAt.toEpochMilli() : 0L;
		return new PrincipalState(
			user.getTenantId(),
			user.getRole(),
			user.isEnabled(),
			tenantActive,
			sessionActive,
			passwordVersionMillis
		);
	}

	private boolean isTenantActiveForUser(@Nullable UUID tenantId) {
		if (tenantId == null) {
			return true;
		}
		return tenantDirectoryLookup.findById(tenantId)
			.map(TenantDirectoryLookup.TenantSummary::isActive)
			.orElse(false);
	}

	private boolean isSessionFamilyActive(UUID userId, @Nullable UUID sessionFamilyId) {
		if (sessionFamilyId == null) {
			return true;
		}
		return refreshTokenRepository.existsActiveSessionByUserIdAndFamilyId(
			userId,
			sessionFamilyId,
			clock.instant()
		);
	}

	private void cachePositiveStateIfActive(
		PrincipalCacheKey cacheKey,
		PrincipalState freshState,
		long nowNanos,
		long generationBeforeLoad
	) {
		if (invalidationGeneration.get() != generationBeforeLoad) {
			return;
		}
		if (cachedPrincipals.size() >= MAX_CACHED_PRINCIPALS && !cachedPrincipals.containsKey(cacheKey)) {
			cachedPrincipals.clear();
		}
		CachedPrincipalSnapshot snapshot = new CachedPrincipalSnapshot(freshState, nowNanos + POSITIVE_CACHE_TTL_NANOS);
		cachedPrincipals.put(cacheKey, snapshot);
		if (invalidationGeneration.get() != generationBeforeLoad) {
			cachedPrincipals.remove(cacheKey, snapshot);
		}
	}

	private static VerificationResult evaluatePrincipalState(
		PrincipalState liveState,
		@Nullable UUID tokenTenantId,
		String tokenRole,
		@Nullable Long tokenPasswordVersionMillis
	) {
		if (!liveState.enabled()) {
			return VerificationResult.rejected("user_disabled");
		}
		if (!liveState.tenantActive()) {
			return VerificationResult.rejected("tenant_inactive");
		}
		if (!liveState.sessionActive()) {
			return VerificationResult.rejected("session_revoked");
		}
		return evaluateClaimParity(liveState, tokenTenantId, tokenRole, tokenPasswordVersionMillis);
	}

	private static VerificationResult evaluateClaimParity(
		PrincipalState liveState,
		@Nullable UUID tokenTenantId,
		String tokenRole,
		@Nullable Long tokenPasswordVersionMillis
	) {
		if (!Objects.equals(liveState.tenantId(), tokenTenantId)) {
			return VerificationResult.rejected("tenant_mismatch");
		}
		if (!liveState.role().equals(tokenRole)) {
			return VerificationResult.rejected("role_changed");
		}
		if (tokenPasswordVersionMillis != null && tokenPasswordVersionMillis < liveState.passwordVersionMillis()) {
			return VerificationResult.rejected("password_changed");
		}
		return VerificationResult.ACTIVE;
	}

	private record PrincipalCacheKey(UUID userId, @Nullable UUID sessionFamilyId) {
	}

	private record PrincipalState(
		@Nullable UUID tenantId,
		String role,
		boolean enabled,
		boolean tenantActive,
		boolean sessionActive,
		long passwordVersionMillis
	) {
		boolean isFullyActive() {
			return enabled && tenantActive && sessionActive;
		}
	}

	private record CachedPrincipalSnapshot(PrincipalState state, long expiresAtNanos) {
	}

	public record VerificationResult(boolean active, @Nullable String rejectionReason) {
		static final VerificationResult ACTIVE = new VerificationResult(true, null);

		static VerificationResult rejected(String reason) {
			return new VerificationResult(false, reason);
		}
	}
}
