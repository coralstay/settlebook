// ---
// title: settlebook-api/domain/tenant/TenantSettlementRuleEntity
// description: '효력 개시일과 버전별 불변 JSONB 정산 규칙 스냅샷을 저장하는 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 수수료율·쿠폰 분담·로열티 정책이 변경되더라도 과거 주문 시점의 재계산과 취소 역분개 시 당시
//   적용된 규칙을 그대로 재현할 수 있도록 버전별 불변 정산 규칙 스냅샷을 영속화해야 한다.
// [동작] tenant_settlement_rules 테이블에 매핑되며 모든 컬럼이 updatable = false다. ruleSpec은
//   @JdbcTypeCode(SqlTypes.JSON)으로 PostgreSQL jsonb 컬럼에 대응하고, 데이터베이스 계층에는 강제
//   행 수준 보안과 (tenant_id, version) 유일 제약, (tenant_id, effective_from DESC, version DESC)
//   복합 인덱스가 적용된다.
// [확인] Hibernate 7 ddl-auto=validate, M2SecurityAndRulesIntegrationTest(버전 1·2 발행 및 과거·현재
//   시점 미리보기 재현), M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest·
//   M3PubSubEmulatorIntegrationTest·M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로
//   검증됨.
// [한계] ruleSpec이 타입화된 값 객체가 아닌 원시 JSON 문자열로 보관되므로 직렬화·유효성 검증은
//   TenantRuleService와 SettlementRuleSpec에 위임되며, createdBy·createdAt 필드의 getter는 노출하지
//   않는다.

package com.settlebook.api.domain.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "tenant_settlement_rules")
public class TenantSettlementRuleEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "version", nullable = false, updatable = false)
	private int version;

	@Column(name = "effective_from", nullable = false, updatable = false)
	private Instant effectiveFrom;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "rule_spec", nullable = false, columnDefinition = "jsonb", updatable = false)
	private String ruleSpec;

	@Column(name = "created_by", nullable = false, length = 255, updatable = false)
	private String createdBy;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected TenantSettlementRuleEntity() {
	}

	public TenantSettlementRuleEntity(
		UUID id,
		UUID tenantId,
		int version,
		Instant effectiveFrom,
		String ruleSpec,
		String createdBy,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.version = version;
		this.effectiveFrom = effectiveFrom;
		this.ruleSpec = ruleSpec;
		this.createdBy = createdBy;
		this.createdAt = createdAt;
	}

	public UUID getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public int getVersion() {
		return version;
	}

	public Instant getEffectiveFrom() {
		return effectiveFrom;
	}

	public String getRuleSpec() {
		return ruleSpec;
	}
}
