package com.settlebook.api.domain.tenant;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TenantSettlementRuleRepository extends JpaRepository<TenantSettlementRuleEntity, UUID> {

	List<TenantSettlementRuleEntity> findAllByTenantIdOrderByVersionDesc(UUID tenantId);

	Optional<TenantSettlementRuleEntity> findTopByTenantIdOrderByVersionDesc(UUID tenantId);

	Optional<TenantSettlementRuleEntity> findByTenantIdAndVersion(UUID tenantId, int version);

	@Query("""
		SELECT r
		  FROM TenantSettlementRuleEntity r
		 WHERE r.tenantId = :tenantId
		   AND r.effectiveFrom <= :asOf
		 ORDER BY r.effectiveFrom DESC, r.version DESC
		 LIMIT 1
		""")
	Optional<TenantSettlementRuleEntity> findEffectiveRule(
		@Param("tenantId") UUID tenantId,
		@Param("asOf") Instant asOf
	);
}
