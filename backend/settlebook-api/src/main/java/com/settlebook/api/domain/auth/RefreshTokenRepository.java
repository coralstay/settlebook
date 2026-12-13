// ---
// title: settlebook-api/domain/auth/RefreshTokenRepository
// description: '리프레시 토큰 해시 조회와 세션 패밀리 일괄 철회를 담당하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 토큰 갱신·로그아웃 시 쿠키 토큰 해시로 단일 레코드를 찾고, 토큰 탈취 의심(재사용 탐지) 또는
//   로그아웃 시 동일 familyId에 속한 미철회 토큰 전체를 단일 질의로 무효화해야 한다.
// [동작] findByTokenHash로 유일 해시 인덱스를 조회하고, revokeFamily는 자바 영속성 질의어 @Modifying
//   갱신 문으로 familyId가 일치하면서 revokedAt이 비어 있는 모든 행에 철회 시각을 일괄 기록한 뒤
//   영향받은 행 수를 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest에서 토큰 회전 후 구 토큰 재전송 시 기존·신규 쿠키 모두
//   401로 차단되는 패밀리 철회 동작이 검증되었으며, ArchitectureBoundaryTest를 통과함.
// [한계] @Modifying 일괄 갱신에 clearAutomatically 옵션이 지정되어 있지 않아 같은 영속성 컨텍스트에서
//   동일 패밀리 엔티티를 재조회하면 1차 캐시와 불일치할 수 있다(현재는 별도 철회 서비스 경계에서 호출).
//   만료 토큰 일괄 삭제 메서드는 제공하지 않는다.

package com.settlebook.api.domain.auth;

import jakarta.persistence.LockModeType;
import java.time.Instant;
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
	@Query("UPDATE RefreshTokenEntity r SET r.revokedAt = :now WHERE r.familyId = :familyId AND r.revokedAt IS NULL")
	int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now);
}
