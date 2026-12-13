// ---
// title: settlebook-api/settlement/service/TenantRuleService
// description: '행 수준 보안 트랜잭션으로 고객사 불변 버전 정산 규칙을 생성·조회·시점 해석·미리보기하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 정산 규칙이 변경되어도 과거 주문 시점에 적용되었던 규칙 스냅샷을 재현할 수 있도록 불변 버전 관리가 필요하다.
// [동작] 행 수준 보안 트랜잭션 안에서 고객사별 최신 버전 번호를 증가시켜 JSONB 명세를 저장하고,
//   특정 시각 기준 유효 규칙을 조회해 SettlementCalculationEngine 미리보기 계산을 실행한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest,
//   M3PubSubEmulatorIntegrationTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 동일 테넌트 규칙 생성은 트랜잭션 범위 PostgreSQL 자문 잠금(pg_advisory_xact_lock)으로 직렬화되므로 초당 수천 건의 동시 규칙 변경 워크로드에는 적합하지 않다.

package com.settlebook.api.settlement.service;

import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.settlement.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.engine.SettlementOrderInput;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages immutable versioned tenant settlement rules under PostgreSQL Row-Level Security
 * and resolves exact historical rule snapshots by effective timestamp.
 */
@Service
public class TenantRuleService {

	private final TenantSettlementRuleRepository ruleRepository;
	private final TenantTransactionExecutor tenantTx;
	private final SettlementCalculationEngine calculationEngine;
	private final JdbcTemplate jdbcTemplate;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public TenantRuleService(
		TenantSettlementRuleRepository ruleRepository,
		TenantTransactionExecutor tenantTx,
		SettlementCalculationEngine calculationEngine,
		JdbcTemplate jdbcTemplate,
		ObjectMapper objectMapper,
		Clock clock
	) {
		this.ruleRepository = ruleRepository;
		this.tenantTx = tenantTx;
		this.calculationEngine = calculationEngine;
		this.jdbcTemplate = jdbcTemplate;
		this.objectMapper = objectMapper;
		this.clock = clock;
	}

	public RuleSnapshot createNewVersion(
		UUID tenantId,
		Instant effectiveFrom,
		SettlementRuleSpec spec,
		String createdBy
	) {
		Instant now = clock.instant();
		Instant effective = effectiveFrom != null ? effectiveFrom : now;
		String specJson = objectMapper.writeValueAsString(spec);

		return tenantTx.executeAsTenant(tenantId, () -> {
			// Serialize version numbering per tenant using a transaction-scoped advisory lock
			// so concurrent rule updates produce contiguous versions without duplicate-key collisions.
			jdbcTemplate.queryForObject(
				"SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
				Object.class,
				"tenant-rule-version:" + tenantId
			);
			int nextVersion = ruleRepository.findTopByTenantIdOrderByVersionDesc(tenantId)
				.map(r -> r.getVersion() + 1)
				.orElse(1);

			TenantSettlementRuleEntity saved = ruleRepository.saveAndFlush(new TenantSettlementRuleEntity(
				UUID.randomUUID(),
				tenantId,
				nextVersion,
				effective,
				specJson,
				createdBy,
				now
			));
			return toSnapshot(saved);
		});
	}

	public List<RuleSnapshot> listVersions(UUID tenantId) {
		return tenantTx.executeAsTenant(tenantId, () ->
			ruleRepository.findTop100ByTenantIdOrderByVersionDesc(tenantId).stream()
				.map(this::toSnapshot)
				.toList()
		);
	}

	public RuleSnapshot resolveEffectiveRule(UUID tenantId, Instant asOf) {
		Instant target = asOf != null ? asOf : clock.instant();
		return tenantTx.executeAsTenant(tenantId, () ->
			ruleRepository.findEffectiveRule(tenantId, target)
				.map(this::toSnapshot)
				.orElseThrow(() -> new NoSuchElementException(
					"No settlement rule effective at " + target + " for tenant " + tenantId
				))
		);
	}

	public SettlementCalculationResult preview(
		UUID tenantId,
		SettlementOrderInput sampleOrder,
		SettlementRuleSpec overrideRuleSpec,
		Instant asOf
	) {
		if (overrideRuleSpec != null) {
			return calculationEngine.calculate(sampleOrder, overrideRuleSpec, 0);
		}
		RuleSnapshot snapshot = resolveEffectiveRule(tenantId, asOf != null ? asOf : sampleOrder.orderedAt());
		return calculationEngine.calculate(sampleOrder, snapshot.ruleSpec(), snapshot.version());
	}

	private RuleSnapshot toSnapshot(TenantSettlementRuleEntity entity) {
		SettlementRuleSpec parsed = objectMapper.readValue(entity.getRuleSpec(), SettlementRuleSpec.class);
		return new RuleSnapshot(
			entity.getId(),
			entity.getTenantId(),
			entity.getVersion(),
			entity.getEffectiveFrom(),
			parsed
		);
	}

	public record RuleSnapshot(
		UUID id,
		UUID tenantId,
		int version,
		Instant effectiveFrom,
		SettlementRuleSpec ruleSpec
	) {
	}
}
