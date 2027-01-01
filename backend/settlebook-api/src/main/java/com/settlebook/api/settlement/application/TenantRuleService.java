// ---
// title: settlebook-api/settlement/application/TenantRuleService
// description: '행 수준 보안 트랜잭션과 Spring Data JPA로 고객사 불변 버전 정산 규칙을 생성·조회·시점 해석·미리보기하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 정산 규칙이 변경되어도 과거 주문 시점에 적용되었던 규칙 스냅샷을 재현할 수 있도록 불변 버전 관리가 필요하며,
//   응용 서비스는 원시 JdbcTemplate 없이 도메인 규칙과 Spring Data JPA 저장소·TenantTransactionExecutor만 조율해야 한다.
// [동작] 행 수준 보안 트랜잭션 안에서 TenantTransactionExecutor.acquireAdvisoryXactLock()으로 테넌트 버전 채번을
//   직렬화하고, TenantSettlementRuleRepository(JPA)로 버전 저장·유효 규칙 해석 후 SettlementCalculationEngine을 실행한다.
// [확인] M2~M4 통합 테스트, ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 동일 테넌트 규칙 생성은 트랜잭션 범위 PostgreSQL 자문 잠금으로 직렬화된다.

package com.settlebook.api.settlement.application;

import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages immutable versioned tenant settlement rules under PostgreSQL Row-Level Security
 * and resolves exact historical rule snapshots by effective timestamp.
 */
@Slf4j
@Service
public class TenantRuleService {

	private static final String VERSIONS_LIST_CACHE_KEY = "versions-top100";
	private static final TypeReference<List<RuleSnapshot>> RULE_LIST_TYPE = new TypeReference<>() {
	};

	private final TenantSettlementRuleRepository ruleRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final SettlementCalculationEngine calculationEngine;
	private final ObjectMapper objectMapper;
	private final Clock clock;
	private final @Nullable SecurityAuditService securityAuditService;
	private final @Nullable AccountingPeriodJpaRepository accountingPeriodRepository;
	private final @Nullable TwoTierCacheService twoTierCacheService;

	public TenantRuleService(
		TenantSettlementRuleRepository ruleRepository,
		TenantTransactionExecutor tenantTransactionExecutor,
		SettlementCalculationEngine calculationEngine,
		ObjectMapper objectMapper,
		Clock clock
	) {
		this(ruleRepository, tenantTransactionExecutor, calculationEngine, objectMapper, clock, null, null, null);
	}

	@Autowired
	public TenantRuleService(
		TenantSettlementRuleRepository ruleRepository,
		TenantTransactionExecutor tenantTransactionExecutor,
		SettlementCalculationEngine calculationEngine,
		ObjectMapper objectMapper,
		Clock clock,
		@Nullable SecurityAuditService securityAuditService,
		@Nullable AccountingPeriodJpaRepository accountingPeriodRepository,
		@Nullable TwoTierCacheService twoTierCacheService
	) {
		this.ruleRepository = ruleRepository;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.calculationEngine = calculationEngine;
		this.objectMapper = objectMapper;
		this.clock = clock;
		this.securityAuditService = securityAuditService;
		this.accountingPeriodRepository = accountingPeriodRepository;
		this.twoTierCacheService = twoTierCacheService;
	}
	public RuleSnapshot createNewVersion(
		@NonNull UUID tenantId,
		@Nullable Instant effectiveFrom,
		@NonNull SettlementRuleSpec spec,
		@NonNull String createdBy
	) {
		ContractGuards.requireMaxLength(createdBy, 255, "createdBy");
		spec.validateForNewVersionCreation();
		Instant now = clock.instant();
		Instant effective = effectiveFrom != null ? effectiveFrom : now;
		ContractGuards.requireBusinessTimestampWindow(effective, "effectiveFrom");
		String specJson = objectMapper.writeValueAsString(spec);

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
			tenantTransactionExecutor.acquireAdvisoryXactLock("tenant-rule-version:" + tenantId);
			if (accountingPeriodRepository != null) {
				LocalDate closedThrough = accountingPeriodRepository
					.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)
					.map(AccountingPeriodEntity::getClosedThroughDate)
					.orElse(null);
				LocalDate effectiveBusinessDate = calculationEngine.resolveBusinessDate(
					effective, spec.businessDayCutoffHour()
				);
				if (closedThrough != null && !effectiveBusinessDate.isAfter(closedThrough)) {
					throw new IllegalStateException(
						"Cannot create settlement rule effective on or before closed accounting period " + closedThrough
					);
				}
			}
			int nextVersion = ruleRepository.findTopByTenantIdOrderByVersionDesc(tenantId)
				.map(ruleRecord -> ruleRecord.getVersion() + 1)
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
			if (securityAuditService != null) {
				securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.of(
					SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
					"SETTLEMENT_RULE_CREATED",
					"SETTLEMENT_RULE",
					saved.getId().toString(),
					SecurityAuditService.OUTCOME_SUCCESS,
					"version=" + nextVersion + ",effectiveFrom=" + effective
				));
			}
			if (twoTierCacheService != null) {
				twoTierCacheService.invalidateNamespaceAfterCommit(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId);
			}
			return toSnapshot(saved);
		});
	}

	public List<RuleSnapshot> listVersions(@NonNull UUID tenantId) {
		List<RuleSnapshot> snapshots = listVersionsWithCacheMetadata(tenantId).value();
		return snapshots != null ? snapshots : List.of();
	}

	public CacheLookupResult<List<RuleSnapshot>> listVersionsWithCacheMetadata(@NonNull UUID tenantId) {
		if (twoTierCacheService == null) {
			long startNanos = System.nanoTime();
			List<RuleSnapshot> loaded = queryVersionsFromDatabase(tenantId);
			long durationMicros = Math.max(1L, TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNanos));
			return new CacheLookupResult<>(loaded, CacheLookupResult.CacheHitLayer.L6_DATABASE, 0L, durationMicros);
		}
		CacheLookupResult<List<RuleSnapshot>> cachedResult = twoTierCacheService.getOrLoad(
			CacheNamespace.RULE_VERSION_SNAPSHOT,
			tenantId,
			VERSIONS_LIST_CACHE_KEY,
			() -> Optional.of(queryVersionsFromDatabase(tenantId)),
			objectMapper::writeValueAsString,
			rawJson -> objectMapper.readValue(rawJson, RULE_LIST_TYPE)
		);
		List<RuleSnapshot> snapshots = cachedResult.value() != null ? cachedResult.value() : List.of();
		return new CacheLookupResult<>(
			snapshots, cachedResult.hitLayer(), cachedResult.remainingTtlSeconds(), cachedResult.durationMicros()
		);
	}

	private List<RuleSnapshot> queryVersionsFromDatabase(UUID tenantId) {
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () ->
			ruleRepository.findTop100ByTenantIdOrderByVersionDesc(tenantId).stream()
				.map(this::toSnapshot)
				.toList()
		);
	}

	public RuleSnapshot resolveEffectiveRule(@NonNull UUID tenantId, @Nullable Instant asOf) {
		Instant target = asOf != null ? asOf : clock.instant();
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () ->
			ruleRepository.findEffectiveRule(tenantId, target)
				.map(this::toSnapshot)
				.orElseThrow(() -> new NoSuchElementException(
					"No settlement rule effective at " + target + " for tenant " + tenantId
				))
		);
	}

	public SettlementCalculationResult preview(
		@NonNull UUID tenantId,
		@NonNull SettlementOrderInput sampleOrder,
		@Nullable SettlementRuleSpec overrideRuleSpec,
		@Nullable Instant asOf
	) {
		if (overrideRuleSpec != null) {
			return calculationEngine.calculate(sampleOrder, overrideRuleSpec, 0);
		}
		RuleSnapshot snapshot = resolveEffectiveRule(tenantId, asOf != null ? asOf : sampleOrder.orderedAt());
		return calculationEngine.calculate(sampleOrder, snapshot.ruleSpec(), snapshot.version());
	}

	private RuleSnapshot toSnapshot(TenantSettlementRuleEntity entity) {
		SettlementRuleSpec parsed;
		try {
			parsed = objectMapper.readValue(entity.getRuleSpec(), SettlementRuleSpec.class);
		} catch (JacksonException parseException) {
			log.error("Corrupted settlement rule JSONB ruleId={} version={}", entity.getId(), entity.getVersion(), parseException);
			throw new IllegalStateException("Corrupted settlement rule specification for version " + entity.getVersion());
		}
		return new RuleSnapshot(
			entity.getId(),
			entity.getTenantId(),
			entity.getVersion(),
			entity.getEffectiveFrom(),
			parsed
		);
	}

	public record RuleSnapshot(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int version,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant effectiveFrom,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SettlementRuleSpec ruleSpec
	) {
		public RuleSnapshot {
			ContractGuards.requirePositive(version, "version");
		}
	}
}
