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
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public TenantRuleService(
		TenantSettlementRuleRepository ruleRepository,
		TenantTransactionExecutor tenantTx,
		SettlementCalculationEngine calculationEngine,
		ObjectMapper objectMapper
	) {
		this.ruleRepository = ruleRepository;
		this.tenantTx = tenantTx;
		this.calculationEngine = calculationEngine;
		this.objectMapper = objectMapper;
		this.clock = Clock.systemUTC();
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
			ruleRepository.findAllByTenantIdOrderByVersionDesc(tenantId).stream()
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
