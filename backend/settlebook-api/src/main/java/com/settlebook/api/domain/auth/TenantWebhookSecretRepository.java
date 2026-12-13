package com.settlebook.api.domain.auth;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantWebhookSecretRepository extends JpaRepository<TenantWebhookSecretEntity, UUID> {
	Optional<TenantWebhookSecretEntity> findByTenantIdAndPlatformCodeAndActiveTrue(UUID tenantId, String platformCode);
}
