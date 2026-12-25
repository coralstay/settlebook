// ---
// title: settlebook-api/experiment/infra/scenario/EphemeralLabTenantFixtureFactory
// description: '실험용 ARCHIVED 임시 테넌트·매장·정산 규칙 및 테스트 배달 웹훅 본문을 공통 생성하는 팩토리 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] ExperimentLabService(C1~R4)와 ConcurrencyLabService(EXP1~EXP3)가 각자 복제하고 있던
//   ARCHIVED 임시 테넌트·매장·정산 규칙 생성과 표준 배달 페이로드 조립을 단일 팩토리로 통합해야 한다.
// [동작] ARCHIVED 상태의 임시 테넌트와 ACTIVE 매장 1개, 정액제/누진제 정산 규칙 v1을 PostgreSQL 18에 생성하고
//   표준 배민 시뮬레이터 웹훅 JSON 문자열과 KST 정오 타임스탬프를 제공한다.
// [확인] ExperimentLabIntegrationTest, ConcurrencyLabIntegrationTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 실험 종료 후 ARCHIVED 테넌트 레코드는 DB에 남지만 OutboxRelayWorker는 ACTIVE 테넌트만 폴링하므로 운영 트래픽과 격리된다.

package com.settlebook.api.experiment.infra.scenario;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Shared factory provisioning isolated ARCHIVED ephemeral tenants, stores, and canonical settlement rules for lab runs.
 */
@Component
@RequiredArgsConstructor
public class EphemeralLabTenantFixtureFactory {

	static final ZoneId KST = ZoneId.of("Asia/Seoul");

	private final TenantRepository tenantRepository;
	private final StoreRepository storeRepository;
	private final TenantRuleService tenantRuleService;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final Clock clock;

	public SeededLabStore seedStore(
		String tenantPrefix,
		String storeCodePrefix,
		String tenantLabel,
		SettlementRuleSpec ruleSpec,
		Instant orderedAt,
		String createdBy
	) {
		UUID tenantId = UUID.randomUUID();
		String shortSuffix = tenantId.toString().substring(0, 8);
		String storeCode = storeCodePrefix + "-" + shortSuffix;
		Instant now = clock.instant();
		// ARCHIVED isolates ephemeral experiments from OutboxRelayWorker (which only polls ACTIVE tenants)
		tenantRepository.saveAndFlush(
			new TenantEntity(tenantId, tenantPrefix + "_" + shortSuffix, tenantLabel, "ARCHIVED", now, now)
		);
		UUID storeId = UUID.randomUUID();
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, storeCode, "Lab Store " + shortSuffix, "123-45-67890", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(tenantId, orderedAt.minusSeconds(86_400L), ruleSpec, createdBy);
		return new SeededLabStore(tenantId, storeId, storeCode, shortSuffix);
	}

	public static Instant middayKst(LocalDate businessDate) {
		return businessDate.atTime(12, 0).atZone(KST).toInstant();
	}

	public static SettlementRuleSpec flatRateRule() {
		return new SettlementRuleSpec(
			0,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	public static SettlementRuleSpec tieredProgressiveRule() {
		return new SettlementRuleSpec(
			0,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				true,
				List.of(new SettlementRuleSpec.RoyaltyTier(20_000L, 200)),
				500
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	public static String baeminOrderPayload(String eventId, String storeCode, String orderNo, Instant orderedAt) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "%s",
			  "amounts": {"foodAmount": 20000, "deliveryTip": 2000}
			}
			""".formatted(eventId, storeCode, orderNo, orderedAt);
	}

	public record SeededLabStore(UUID tenantId, UUID storeId, String storeCode, String suffix) {
	}
}
