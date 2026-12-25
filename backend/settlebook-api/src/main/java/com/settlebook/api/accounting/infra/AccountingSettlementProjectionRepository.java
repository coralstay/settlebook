// ---
// title: settlebook-api/accounting/infra/AccountingSettlementProjectionRepository
// description: '수동 보정 분개(ADJUSTMENT)가 정산 계정에 미치는 영향을 daily_store_settlements 투영 테이블에 원자 반영하는 jOOQ 투영 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] 수동 보정 전표(POST /api/v1/accounting/adjustments)가 외상매출금(1080)·미지급금(2590/2510/2520)·수수료(8310/8320)·
//   부가세(2550) 계정을 변경해도 daily_store_settlements 정산 리포트 투영이 갱신되지 않아 가맹점 지급액과 원장이 어긋나는
//   결함을 제거하고, AccountingAdjustmentRepository의 순수 JPA 경계를 지키면서 투영 동기화를 분리해야 한다.
// [동작] ManualAdjustmentProjectionDelta 값 객체로 수동 보정의 정산 계정 증감분을 산출하고,
//   영향이 있을 때만 daily_store_settlements(platform_code='MANUAL_ADJUSTMENT')에 ON CONFLICT DO UPDATE로 원자 반영한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest, SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.accounting.infra;

import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;

import com.settlebook.api.accounting.domain.ManualAdjustmentProjectionDelta;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * jOOQ CQRS projection updater keeping daily_store_settlements synchronized with manual ADJUSTMENT ledger lines
 * while preserving pure Spring Data JPA isolation in AccountingAdjustmentRepository.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AccountingSettlementProjectionRepository {

	static final String MANUAL_ADJUSTMENT_PLATFORM_CODE = "MANUAL_ADJUSTMENT";

	private final DSLContext dsl;

	public void applyManualAdjustmentDelta(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		ManualAdjustmentProjectionDelta delta,
		Instant postedAt
	) {
		if (!delta.hasAnySettlementImpact()) {
			return;
		}
		OffsetDateTime updatedAtUtc = OffsetDateTime.ofInstant(postedAt, ZoneOffset.UTC);
		dsl.insertInto(DAILY_STORE_SETTLEMENTS)
			.set(DAILY_STORE_SETTLEMENTS.ID, UUID.randomUUID())
			.set(DAILY_STORE_SETTLEMENTS.TENANT_ID, tenantId)
			.set(DAILY_STORE_SETTLEMENTS.STORE_ID, storeId)
			.set(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE, businessDate)
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE, MANUAL_ADJUSTMENT_PLATFORM_CODE)
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, 0)
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, 0)
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, delta.grossSalesDeltaKrw())
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, delta.platformFeeDeltaKrw())
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, delta.royaltyFeeDeltaKrw())
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, delta.deliveryFeeDeltaKrw())
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, delta.hqCouponDeltaKrw())
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, delta.storeCouponDeltaKrw())
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, delta.vatAmountDeltaKrw())
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, delta.netSettlementDeltaKrw())
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, updatedAtUtc)
			.onConflict(
				DAILY_STORE_SETTLEMENTS.TENANT_ID,
				DAILY_STORE_SETTLEMENTS.STORE_ID,
				DAILY_STORE_SETTLEMENTS.BUSINESS_DATE,
				DAILY_STORE_SETTLEMENTS.PLATFORM_CODE
			)
			.doUpdate()
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW.plus(delta.grossSalesDeltaKrw()))
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW.plus(delta.platformFeeDeltaKrw()))
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW.plus(delta.royaltyFeeDeltaKrw()))
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW.plus(delta.deliveryFeeDeltaKrw()))
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW.plus(delta.hqCouponDeltaKrw()))
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW.plus(delta.storeCouponDeltaKrw()))
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW.plus(delta.vatAmountDeltaKrw()))
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW.plus(delta.netSettlementDeltaKrw()))
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, updatedAtUtc)
			.execute();
	}
}
