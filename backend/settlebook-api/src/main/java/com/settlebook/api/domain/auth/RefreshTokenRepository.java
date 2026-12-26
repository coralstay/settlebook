// ---
// title: settlebook-api/domain/auth/RefreshTokenRepository
// description: '리프레시 토큰 해시 조회와 세션 패밀리 일괄 철회를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 토큰 갱신·로그아웃 시 쿠키 토큰 해시로 단일 레코드를 찾고, 토큰 탈취 의심(재사용 탐지) 또는
//   로그아웃 시 동일 familyId에 속한 미철회 토큰 전체를 단일 질의로 무효화해야 한다.
// [동작] findByTokenHash로 유일 해시 인덱스를 조회하고, findForUpdateByTokenHash는 @Lock(PESSIMISTIC_WRITE)
//   (Hibernate 7.4 PostgreSQLDialect 기준 FOR NO KEY UPDATE)로 토큰 행을 배타 잠금한다. revokeFamily는
//   @Modifying(clearAutomatically = true, flushAutomatically = true)로 미반영 변경을 선플러시한 뒤
//   familyId가 일치하면서 revokedAt이 비어 있는 모든 행을 일괄 철회하고 1차 캐시를 비운다.
// [확인] M2SecurityAndRulesIntegrationTest에서 토큰 회전 후 구 토큰 재전송 시 기존·신규 쿠키 모두
//   401로 차단되는 패밀리 철회 동작이 검증되었으며, ArchitectureBoundaryTest를 통과함.
// [한계] 만료 토큰 배치 삭제는 본 JPA 저장소가 아닌 MaintenanceRetentionRepository(jOOQ FOR UPDATE SKIP LOCKED)가 담당한다.

package com.settlebook.api.domain.auth;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, UUID> {

	Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT r FROM RefreshTokenEntity r WHERE r.tokenHash = :tokenHash")
	Optional<RefreshTokenEntity> findForUpdateByTokenHash(@Param("tokenHash") String tokenHash);

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("UPDATE RefreshTokenEntity r SET r.revokedAt = :now, r.version = r.version + 1 WHERE r.familyId = :familyId AND r.revokedAt IS NULL")
	int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now);

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("UPDATE RefreshTokenEntity r SET r.revokedAt = :now, r.version = r.version + 1 WHERE r.userId = :userId AND r.revokedAt IS NULL")
	int revokeAllActiveByUserId(@Param("userId") UUID userId, @Param("now") Instant now);

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("UPDATE RefreshTokenEntity r SET r.revokedAt = :now, r.version = r.version + 1 WHERE r.tenantId = :tenantId AND r.revokedAt IS NULL")
	int revokeAllActiveByTenantId(@Param("tenantId") UUID tenantId, @Param("now") Instant now);

	@Query("""
		SELECT r FROM RefreshTokenEntity r
		WHERE r.userId = :userId
		  AND r.revokedAt IS NULL
		  AND r.rotatedAt IS NULL
		  AND r.expiresAt > :now
		ORDER BY r.issuedAt DESC
		""")
	List<RefreshTokenEntity> findActiveSessionsByUserId(@Param("userId") UUID userId, @Param("now") Instant now);

	@Query("""
		SELECT r FROM RefreshTokenEntity r
		WHERE r.userId = :userId
		  AND r.familyId = :familyId
		  AND r.revokedAt IS NULL
		""")
	List<RefreshTokenEntity> findActiveByUserIdAndFamilyId(
		@Param("userId") UUID userId,
		@Param("familyId") UUID familyId
	);

	@Query("""
		SELECT CASE WHEN COUNT(r) > 0 THEN true ELSE false END
		FROM RefreshTokenEntity r
		WHERE r.userId = :userId
		  AND r.familyId = :familyId
		  AND r.revokedAt IS NULL
		  AND r.expiresAt > :now
		""")
	boolean existsActiveSessionByUserIdAndFamilyId(
		@Param("userId") UUID userId,
		@Param("familyId") UUID familyId,
		@Param("now") Instant now
	);
}
