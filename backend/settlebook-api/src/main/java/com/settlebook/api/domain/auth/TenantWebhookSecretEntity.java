// ---
// title: settlebook-api/domain/auth/TenantWebhookSecretEntity
// description: '테넌트·배달 플랫폼별 웹훅 HMAC-SHA256 서명 검증 비밀키 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 배달 플랫폼 웹훅 요청을 테넌트별로 독립 검증하려면 테넌트와 플랫폼 코드 조합마다 별도의
//   해시 기반 메시지 인증 코드(HMAC-SHA256) 비밀키와 활성 여부를 데이터베이스에 관리해야 한다.
// [동작] V3 마이그레이션의 tenant_webhook_secrets 테이블에 매핑되며 tenantId·platformCode·secretKey·
//   createdAt은 생성 후 불변으로 고정한다. 데이터베이스 부분 유일 인덱스(active = TRUE 조건)로 동일
//   테넌트·플랫폼에 활성 비밀키가 최대 1건만 존재하도록 보장한다.
// [확인] Hibernate 7 ddl-auto=validate로 스키마 매핑이 검증되며, M2SecurityAndRulesIntegrationTest·
//   M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest에서 웹훅 서명 검증에 사용되고
//   ArchitectureBoundaryTest를 통과함.
// [한계] secretKey를 애플리케이션 계층 봉투 암호화 없이 문자열 컬럼으로 보관하며, active 비활성화나
//   rotatedAt 갱신용 도메인 메서드는 아직 구현되어 있지 않다. 또한 웹훅 필터가 테넌트 문맥 확정 전
//   조회해야 하므로 PostgreSQL 행 수준 보안 대상 테이블에는 포함되지 않는다.

package com.settlebook.api.domain.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenant_webhook_secrets")
public class TenantWebhookSecretEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "platform_code", nullable = false, length = 32, updatable = false)
	private String platformCode;

	@Column(name = "secret_key", nullable = false, length = 256, updatable = false)
	private String secretKey;

	@Column(name = "active", nullable = false)
	private boolean active;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "rotated_at")
	private Instant rotatedAt;

	protected TenantWebhookSecretEntity() {
	}

	public TenantWebhookSecretEntity(
		UUID id,
		UUID tenantId,
		String platformCode,
		String secretKey,
		boolean active,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.platformCode = platformCode;
		this.secretKey = secretKey;
		this.active = active;
		this.createdAt = createdAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public String getPlatformCode() {
		return platformCode;
	}

	public String getSecretKey() {
		return secretKey;
	}

	public boolean isActive() {
		return active;
	}
}
