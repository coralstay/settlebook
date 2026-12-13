package com.settlebook.api.domain.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "stores")
public class StoreEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "store_code", nullable = false, length = 64)
	private String storeCode;

	@Column(name = "name", nullable = false, length = 200)
	private String name;

	@Column(name = "business_registration_no", nullable = false, length = 32)
	private String businessRegistrationNo;

	@Column(name = "status", nullable = false, length = 32)
	private String status;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected StoreEntity() {
	}

	public StoreEntity(
		UUID id,
		UUID tenantId,
		String storeCode,
		String name,
		String businessRegistrationNo,
		String status,
		Instant createdAt,
		Instant updatedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.storeCode = storeCode;
		this.name = name;
		this.businessRegistrationNo = businessRegistrationNo;
		this.status = status;
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public String getStoreCode() {
		return storeCode;
	}

	public String getName() {
		return name;
	}

	public String getBusinessRegistrationNo() {
		return businessRegistrationNo;
	}

	public String getStatus() {
		return status;
	}
}
