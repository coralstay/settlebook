// ---
// title: settlebook-api/domain/tenant/UserRepository
// description: '대소문자 무시 이메일 기준 사용자 계정 조회용 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 콘솔 로그인 요청에서 사용자가 입력한 이메일 주소의 대소문자 차이와 무관하게 단일 사용자
//   계정을 찾아 비밀번호 해시와 활성 상태를 검증해야 한다.
// [동작] JpaRepository<UserEntity, UUID>를 확장해 findByEmailIgnoreCase(String email) 파생 메서드를
//   제공하며, AuthService.login에서 인증 대상 계정을 조회할 때 호출된다.
// [확인] M2SecurityAndRulesIntegrationTest·M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest·
//   M4ReconciliationAndQueryOptimizationTest의 로그인 경로와 ArchitectureBoundaryTest로 검증됨.
// [한계] users.email의 기본 유일 인덱스는 대소문자 구분 인덱스이므로 LOWER(email) 함수 인덱스가 없는
//   대규모 데이터에서는 대소문자 무시 조회가 일반 인덱스를 활용하지 못할 수 있으며, 대소문자만 다른
//   중복 이메일 방지는 저장 전 정규화에 의존한다.

package com.settlebook.api.domain.tenant;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {
	Optional<UserEntity> findByEmailIgnoreCase(String email);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT u FROM UserEntity u WHERE u.id = :id")
	Optional<UserEntity> findForUpdateById(@Param("id") UUID id);

	List<UserEntity> findAllByTenantIdOrderByCreatedAtAsc(UUID tenantId);

	Optional<UserEntity> findByIdAndTenantId(UUID id, UUID tenantId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT u FROM UserEntity u WHERE u.id = :id AND u.tenantId = :tenantId")
	Optional<UserEntity> findForUpdateByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

	@Query("SELECT u.id FROM UserEntity u WHERE u.tenantId = :tenantId ORDER BY u.id ASC")
	List<UUID> findIdsByTenantIdOrderByIdAsc(@Param("tenantId") UUID tenantId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT u FROM UserEntity u WHERE u.tenantId = :tenantId ORDER BY u.id ASC")
	List<UserEntity> findAllForUpdateByTenantId(@Param("tenantId") UUID tenantId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT u FROM UserEntity u WHERE u.tenantId IS NULL AND u.totpSecretEncrypted IS NOT NULL ORDER BY u.id ASC")
	List<UserEntity> findAllPlatformAdminsWithTotpForUpdate();

	long countByTenantIdAndRoleAndEnabledTrue(UUID tenantId, String role);
}
