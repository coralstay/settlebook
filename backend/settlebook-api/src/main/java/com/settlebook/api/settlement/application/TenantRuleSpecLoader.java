// ---
// title: settlebook-api/settlement/application/TenantRuleSpecLoader
// description: '테넌트 정산 규칙(tenant_settlement_rules) 버전별·시점별 조회 및 JSONB 역직렬화를 단일화하는 공용 로더'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] ingestion·order·accounting·settlement 4개 패키지에 중복된 정산 규칙 JSONB 역직렬화와 오류 처리를
//   순수 도메인 코어(settlement.domain.engine/rule) 침범 및 모듈 순환 없이 단일 컴포넌트로 모아야 한다.
// [동작] 유효 시점(Instant), 영업일(LocalDate KST 정오), 또는 특정 버전 번호로 TenantSettlementRuleEntity를 조회해
//   불변 ResolvedTenantRule(entity + SettlementRuleSpec)로 반환한다.
// [확인] SettlementIntegrityRegressionTest, OrderSearchPartialRefundAndCsvIntegrationTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.settlement.application;

import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Single authoritative loader and JSONB deserializer for versioned tenant settlement rules.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantRuleSpecLoader {

	private final TenantSettlementRuleRepository ruleRepository;
	private final ObjectMapper objectMapper;

	public ResolvedTenantRule loadEffectiveRule(UUID tenantId, Instant effectiveAt) {
		TenantSettlementRuleEntity ruleEntity = ruleRepository.findEffectiveRule(tenantId, effectiveAt)
			.orElseThrow(() -> new IllegalStateException(
				"No effective settlement rule for tenant " + tenantId + " at " + effectiveAt
			));
		return new ResolvedTenantRule(ruleEntity, parseRuleSpec(tenantId, ruleEntity));
	}

	public Optional<ResolvedTenantRule> findEffectiveRuleForBusinessDateOrLatest(
		UUID tenantId,
		LocalDate businessDate
	) {
		Instant lookupInstant = businessDate
			.atTime(12, 0)
			.atZone(SettlementCalculationEngine.KOREA_ZONE)
			.toInstant();
		return ruleRepository.findEffectiveRule(tenantId, lookupInstant)
			.or(() -> ruleRepository.findTopByTenantIdOrderByVersionDesc(tenantId))
			.map(entity -> new ResolvedTenantRule(entity, parseRuleSpec(tenantId, entity)));
	}

	public Optional<SettlementRuleSpec> findRuleSpecByVersion(UUID tenantId, int ruleVersion) {
		return ruleRepository.findByTenantIdAndVersion(tenantId, ruleVersion)
			.map(entity -> parseRuleSpec(tenantId, entity));
	}

	public ResolvedTenantRule loadLatestRule(UUID tenantId) {
		TenantSettlementRuleEntity latest = ruleRepository.findTopByTenantIdOrderByVersionDesc(tenantId)
			.orElseThrow(() -> new IllegalStateException("No settlement rule found for tenant " + tenantId));
		return new ResolvedTenantRule(latest, parseRuleSpec(tenantId, latest));
	}

	public boolean hasAnyTieredProgressiveRule(UUID tenantId) {
		return ruleRepository.findTop100ByTenantIdOrderByVersionDesc(tenantId).stream()
			.map(entity -> parseRuleSpec(tenantId, entity))
			.anyMatch(spec -> spec.royaltyPolicy().type() == SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE);
	}

	public LocalDate resolveBusinessDate(Instant orderedAt, int businessDayCutoffHour) {
		return orderedAt.atZone(SettlementCalculationEngine.KOREA_ZONE)
			.minusHours(businessDayCutoffHour)
			.toLocalDate();
	}

	public SettlementRuleSpec parseRuleSpec(UUID tenantId, TenantSettlementRuleEntity entity) {
		try {
			return objectMapper.readValue(entity.getRuleSpec(), SettlementRuleSpec.class);
		} catch (JacksonException exception) {
			log.error("Corrupted settlement rule JSONB tenantId={} version={}", tenantId, entity.getVersion(), exception);
			throw new IllegalStateException("Failed to deserialize settlement rule spec", exception);
		}
	}

	public record ResolvedTenantRule(
		TenantSettlementRuleEntity entity,
		SettlementRuleSpec spec
	) {
		public int version() {
			return entity.getVersion();
		}
	}
}
