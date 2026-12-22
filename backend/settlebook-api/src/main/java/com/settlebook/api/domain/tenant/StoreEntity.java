// ---
// title: settlebook-api/domain/tenant/StoreEntity
// description: '프랜차이즈 테넌트 소속 가맹점·직영점 마스터 정보를 표현하는 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 주문 정규화, 복식부기 분개, 일일 정산 집계를 테넌트 내부 매장 단위로 분리 귀속하고 사업자
//   등록번호와 운영 상태를 관리할 가맹점 마스터 모델이 필요하다.
// [동작] stores 테이블에 매핑되며 식별자와 소속 tenantId·createdAt은 불변(updatable = false)으로
//   고정하고 storeCode·name·businessRegistrationNo·status·updatedAt을 보관한다. 데이터베이스 계층에는
//   강제 행 수준 보안과 (tenant_id, store_code) 유일 제약, 상태 CHECK 제약이 적용된다.
// [확인] Hibernate 7 ddl-auto=validate와 M1FoundationIntegrationTest(테넌트별 매장 격리 및 타 테넌트
//   매장 삽입 WITH CHECK 차단)·M2SecurityAndRulesIntegrationTest·M3EndToEndPipelineIntegrationTest·
//   M3HardeningAndEdgeCaseTest·M3PubSubEmulatorIntegrationTest·M4ReconciliationAndQueryOptimizationTest
//   및 ArchitectureBoundaryTest로 검증됨.
// [한계] 매장 상태 전환(비활성·폐점)이나 사업자등록번호 형식 검증 메서드는 엔티티에 구현되어 있지
//   않으며, 상태 허용값 검증은 데이터베이스 CHECK 제약에 의존한다.

package com.settlebook.api.domain.tenant;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "stores")
public class StoreEntity extends AssignedIdEntity<UUID> {

	private static final Set<String> ALLOWED_STATUSES = Set.of("ACTIVE", "INACTIVE", "CLOSED");

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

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

	public void updateProfile(String name, String businessRegistrationNo, String status, Instant now) {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("Store name must not be blank");
		}
		if (businessRegistrationNo == null || businessRegistrationNo.isBlank()) {
			throw new IllegalArgumentException("Store businessRegistrationNo must not be blank");
		}
		if (status == null || !ALLOWED_STATUSES.contains(status)) {
			throw new IllegalArgumentException("Unsupported store status: " + status);
		}
		this.name = name.trim();
		this.businessRegistrationNo = businessRegistrationNo.trim();
		this.status = status;
		this.updatedAt = Objects.requireNonNull(now, "now must not be null");
	}
}
