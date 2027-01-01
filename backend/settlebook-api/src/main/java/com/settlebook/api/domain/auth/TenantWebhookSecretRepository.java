// ---
// title: settlebook-api/domain/auth/TenantWebhookSecretRepository
// description: '테넌트와 플랫폼 코드로 활성 웹훅 서명 비밀키를 조회하는 Spring Data JPA 저장소'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] WebhookSignatureVerificationFilter가 수신된 웹훅의 테넌트와 플랫폼 경로에 해당하는 현재 활성
//   비밀키 1건을 빠르게 조회해 해시 기반 메시지 인증 코드 서명을 검증해야 한다.
// [동작] findByTenantIdAndPlatformCodeAndActiveTrue 파생 메서드로 tenant_webhook_secrets의 활성 비밀키
//   부분 유일 인덱스를 조회해 Optional<TenantWebhookSecretEntity>를 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest·M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest
//   의 웹훅 인증 경로와 ArchitectureBoundaryTest로 검증됨.
// [한계] 유예 창이 0초(기본값)일 때는 활성 비밀키 1건만 허용하고, 유예 창이 양수일 때만 직전 회전 키 1건을
//   추가 조회해 무중단 이중 키 검증을 수행한다.

package com.settlebook.api.domain.auth;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TenantWebhookSecretRepository extends JpaRepository<TenantWebhookSecretEntity, UUID> {
	Optional<TenantWebhookSecretEntity> findByTenantIdAndPlatformCodeAndActiveTrue(UUID tenantId, String platformCode);

	Optional<TenantWebhookSecretEntity> findTopByTenantIdAndPlatformCodeAndActiveFalseAndRotatedAtAfterOrderByRotatedAtDesc(
		UUID tenantId,
		String platformCode,
		Instant rotatedAfter
	);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM TenantWebhookSecretEntity s WHERE s.tenantId = :tenantId AND s.platformCode = :platformCode AND s.active = true")
	Optional<TenantWebhookSecretEntity> findForUpdateByTenantIdAndPlatformCodeAndActiveTrue(
		@Param("tenantId") UUID tenantId,
		@Param("platformCode") String platformCode
	);

	List<TenantWebhookSecretEntity> findAllByTenantIdOrderByPlatformCodeAscCreatedAtDesc(UUID tenantId);

	List<TenantWebhookSecretEntity> findAllByTenantIdAndActiveTrue(UUID tenantId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM TenantWebhookSecretEntity s WHERE s.tenantId = :tenantId AND s.active = true ORDER BY s.createdAt ASC, s.id ASC")
	List<TenantWebhookSecretEntity> findAllActiveForUpdateByTenantId(@Param("tenantId") UUID tenantId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM TenantWebhookSecretEntity s WHERE s.tenantId = :tenantId ORDER BY s.createdAt ASC, s.id ASC")
	List<TenantWebhookSecretEntity> findAllForUpdateByTenantId(@Param("tenantId") UUID tenantId);

	@Query("""
		SELECT s FROM TenantWebhookSecretEntity s
		WHERE s.tenantId = :tenantId
		  AND s.platformCode = :platformCode
		  AND s.active = false
		  AND s.createdAt <= :receivedAtEnd
		  AND s.rotatedAt IS NOT NULL
		  AND s.rotatedAt >= :receivedAtStart
		ORDER BY s.rotatedAt DESC, s.id DESC
		""")
	List<TenantWebhookSecretEntity> findRotatedSecretsValidAt(
		@Param("tenantId") UUID tenantId,
		@Param("platformCode") String platformCode,
		@Param("receivedAtStart") Instant receivedAtStart,
		@Param("receivedAtEnd") Instant receivedAtEnd
	);
}
