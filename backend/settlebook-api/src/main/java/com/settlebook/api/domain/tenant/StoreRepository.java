package com.settlebook.api.domain.tenant;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreRepository extends JpaRepository<StoreEntity, UUID> {
	List<StoreEntity> findAllByTenantId(UUID tenantId);
}
