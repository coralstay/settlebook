// ---
// title: settlebook-api/experiment/infra/persistence/ConcurrencyLabExperimentRepository
// description: '4축 무게중심 비교 실험(EXP1·EXP2·EXP3)의 대조군(무잠금·FOR UPDATE·트랜잭션 내 외부 입출력·READ COMMITTED) SQL을 격리 실행하는 jOOQ 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 운영 서비스(DeliveryEventIngestionService·VoucherDispatchService·ReconciliationService)의 안전한 동시성 제어 구현을
//   실험 플래그로 오염시키지 않고, 실제 PostgreSQL 18에서 A/B/C 무게중심 전략 차이를 실측 비교해야 한다.
// [동작] ARCHIVED 임시 테넌트의 행 수준 보안 트랜잭션 내부에서 ① stores FOR UPDATE vs FOR NO KEY UPDATE 및
//   자식 테이블 외래 키 FOR KEY SHARE 삽입, ② accounting_vouchers FOR UPDATE 잠금 유지,
//   ③ READ COMMITTED vs REPEATABLE READ 찢어진 읽기 대조 쿼리를 jOOQ로 수행한다.
// [확인] ConcurrencyLabIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 모든 메서드는 실험 전용 ARCHIVED 테넌트의 TenantTransactionExecutor 경계 안에서만 호출해야 한다.

package com.settlebook.api.experiment.infra.persistence;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.RAW_DELIVERY_EVENTS;
import static com.settlebook.api.jooq.Tables.STORES;

import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Isolated jOOQ persistence adapter for real PostgreSQL 18 A/B/C concurrency control trade-off experiments.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ConcurrencyLabExperimentRepository {

	private final DSLContext dsl;
	private final TenantTransactionExecutor tenantTransactionExecutor;

	public void lockStoreForUpdate(UUID storeId) {
		dsl.select(STORES.ID)
			.from(STORES)
			.where(STORES.ID.eq(storeId))
			.forUpdate()
			.fetchOptional(STORES.ID);
	}

	public void lockStoreForNoKeyUpdate(UUID storeId) {
		dsl.select(STORES.ID)
			.from(STORES)
			.where(STORES.ID.eq(storeId))
			.forNoKeyUpdate()
			.fetchOptional(STORES.ID);
	}

	public boolean insertRawEventIdempotently(
		UUID tenantId,
		LocalDate businessDate,
		String platformCode,
		String externalEventId,
		String rawPayloadJson,
		OffsetDateTime now
	) {
		int inserted = dsl.insertInto(RAW_DELIVERY_EVENTS)
			.set(RAW_DELIVERY_EVENTS.ID, UUID.randomUUID())
			.set(RAW_DELIVERY_EVENTS.TENANT_ID, tenantId)
			.set(RAW_DELIVERY_EVENTS.BUSINESS_DATE, businessDate)
			.set(RAW_DELIVERY_EVENTS.PLATFORM_CODE, platformCode)
			.set(RAW_DELIVERY_EVENTS.EXTERNAL_EVENT_ID, externalEventId)
			.set(RAW_DELIVERY_EVENTS.EVENT_TYPE, "ORDER_COMPLETED")
			.set(RAW_DELIVERY_EVENTS.PAYLOAD, JSONB.jsonb(rawPayloadJson))
			.set(RAW_DELIVERY_EVENTS.RECEIVED_AT, now)
			.onConflict(
				RAW_DELIVERY_EVENTS.TENANT_ID,
				RAW_DELIVERY_EVENTS.PLATFORM_CODE,
				RAW_DELIVERY_EVENTS.EXTERNAL_EVENT_ID,
				RAW_DELIVERY_EVENTS.BUSINESS_DATE
			)
			.doNothing()
			.execute();
		return inserted > 0;
	}

	public long findMonthToDateGrossSalesKrw(UUID storeId, LocalDate businessDate) {
		LocalDate monthStart = businessDate.withDayOfMonth(1);
		return dsl.select(DSL.coalesce(DSL.sum(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW), BigDecimal.ZERO))
			.from(DAILY_STORE_SETTLEMENTS)
			.where(DAILY_STORE_SETTLEMENTS.STORE_ID.eq(storeId))
			.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.ge(monthStart))
			.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.le(businessDate))
			.and(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE.eq("BAEMIN_SIM"))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	public void upsertDailySettlement(DailySettlementUpsertRow row) {
		dsl.insertInto(DAILY_STORE_SETTLEMENTS)
			.set(DAILY_STORE_SETTLEMENTS.ID, UUID.randomUUID())
			.set(DAILY_STORE_SETTLEMENTS.TENANT_ID, row.tenantId())
			.set(DAILY_STORE_SETTLEMENTS.STORE_ID, row.storeId())
			.set(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE, row.businessDate())
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE, row.platformCode())
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, 1)
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, 0)
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, row.grossSalesKrw())
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, row.royaltyFeeKrw())
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, row.netSettlementKrw())
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, row.updatedAt())
			.onConflict(
				DAILY_STORE_SETTLEMENTS.TENANT_ID,
				DAILY_STORE_SETTLEMENTS.STORE_ID,
				DAILY_STORE_SETTLEMENTS.BUSINESS_DATE,
				DAILY_STORE_SETTLEMENTS.PLATFORM_CODE
			)
			.doUpdate()
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, DAILY_STORE_SETTLEMENTS.ORDER_COUNT.plus(1))
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW.plus(row.grossSalesKrw()))
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW.plus(row.royaltyFeeKrw()))
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW.plus(row.netSettlementKrw()))
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, row.updatedAt())
			.execute();
	}

	public record DailySettlementUpsertRow(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		String platformCode,
		long grossSalesKrw,
		long royaltyFeeKrw,
		long netSettlementKrw,
		OffsetDateTime updatedAt
	) {
	}

	/**
	 * Inserts a child row referencing stores(id) with a distinct platform_code so PostgreSQL acquires
	 * an implicit FOR KEY SHARE lock on stores(id) without colliding on the BAEMIN_SIM aggregation row.
	 */
	public void insertForeignKeyProbeRow(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		String probePlatformCode,
		OffsetDateTime now
	) {
		dsl.insertInto(DAILY_STORE_SETTLEMENTS)
			.set(DAILY_STORE_SETTLEMENTS.ID, UUID.randomUUID())
			.set(DAILY_STORE_SETTLEMENTS.TENANT_ID, tenantId)
			.set(DAILY_STORE_SETTLEMENTS.STORE_ID, storeId)
			.set(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE, businessDate)
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE, probePlatformCode)
			.set(DAILY_STORE_SETTLEMENTS.ORDER_COUNT, 0)
			.set(DAILY_STORE_SETTLEMENTS.CANCELLED_COUNT, 0)
			.set(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.PLATFORM_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.DELIVERY_FEE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.COUPON_HQ_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.COUPON_STORE_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.VAT_AMOUNT_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.NET_SETTLEMENT_KRW, 0L)
			.set(DAILY_STORE_SETTLEMENTS.UPDATED_AT, now)
			.execute();
	}

	public DailySummarySnapshot findDailySummary(UUID storeId, LocalDate businessDate, String platformCode) {
		return dsl.select(
				DAILY_STORE_SETTLEMENTS.ORDER_COUNT,
				DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW,
				DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW
			)
			.from(DAILY_STORE_SETTLEMENTS)
			.where(DAILY_STORE_SETTLEMENTS.STORE_ID.eq(storeId))
			.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.eq(businessDate))
			.and(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE.eq(platformCode))
			.fetchOptional(summaryRecord -> new DailySummarySnapshot(
				summaryRecord.get(DAILY_STORE_SETTLEMENTS.ORDER_COUNT),
				summaryRecord.get(DAILY_STORE_SETTLEMENTS.GROSS_SALES_KRW),
				summaryRecord.get(DAILY_STORE_SETTLEMENTS.ROYALTY_FEE_KRW)
			))
			.orElse(new DailySummarySnapshot(0, 0L, 0L));
	}

	public Optional<LockedVoucherRow> lockVoucherForUpdate(UUID voucherId) {
		return dsl.select(
				ACCOUNTING_VOUCHERS.ID,
				ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY,
				ACCOUNTING_VOUCHERS.BUSINESS_DATE,
				ACCOUNTING_VOUCHERS.STATUS
			)
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.ID.eq(voucherId))
			.forUpdate()
			.fetchOptional(voucherRecord -> new LockedVoucherRow(
				voucherRecord.get(ACCOUNTING_VOUCHERS.ID),
				voucherRecord.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
				voucherRecord.get(ACCOUNTING_VOUCHERS.BUSINESS_DATE),
				voucherRecord.get(ACCOUNTING_VOUCHERS.STATUS)
			));
	}

	public Optional<LockedVoucherRow> findVoucherWithoutLock(UUID voucherId) {
		return dsl.select(
				ACCOUNTING_VOUCHERS.ID,
				ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY,
				ACCOUNTING_VOUCHERS.BUSINESS_DATE,
				ACCOUNTING_VOUCHERS.STATUS
			)
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.ID.eq(voucherId))
			.fetchOptional(voucherRecord -> new LockedVoucherRow(
				voucherRecord.get(ACCOUNTING_VOUCHERS.ID),
				voucherRecord.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
				voucherRecord.get(ACCOUNTING_VOUCHERS.BUSINESS_DATE),
				voucherRecord.get(ACCOUNTING_VOUCHERS.STATUS)
			));
	}

	public void markVoucherSent(UUID voucherId, String externalNo, OffsetDateTime now) {
		dsl.update(ACCOUNTING_VOUCHERS)
			.set(ACCOUNTING_VOUCHERS.STATUS, VoucherStatus.SENT.name())
			.set(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO, externalNo)
			.set(ACCOUNTING_VOUCHERS.SENT_AT, now)
			.set(ACCOUNTING_VOUCHERS.UPDATED_AT, now)
			.where(ACCOUNTING_VOUCHERS.ID.eq(voucherId))
			.and(ACCOUNTING_VOUCHERS.STATUS.ne(VoucherStatus.SENT.name()))
			.execute();
	}

	public boolean tryAcquireAdvisoryLock(UUID tenantId, LocalDate businessDate) {
		return tenantTransactionExecutor.tryAcquireAdvisoryXactLock("concurrency-lab-recon:" + tenantId + ":" + businessDate);
	}

	public long sumOrderNetPayments(LocalDate businessDate) {
		return dsl.select(DSL.coalesce(DSL.sum(NORMALIZED_ORDERS.NET_PAYMENT_KRW), BigDecimal.ZERO))
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.BUSINESS_DATE.eq(businessDate))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	public long sumLedgerPlatformMovement(LocalDate businessDate) {
		Field<Long> signedAmount = DSL.when(LEDGER_LINES.ENTRY_SIDE.eq(EntrySide.DEBIT.name()), LEDGER_LINES.AMOUNT_KRW)
			.otherwise(LEDGER_LINES.AMOUNT_KRW.neg());
		return dsl.select(DSL.coalesce(DSL.sum(signedAmount), BigDecimal.ZERO))
			.from(LEDGER_LINES)
			.join(LEDGER_ENTRIES)
			.on(LEDGER_LINES.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(LEDGER_LINES.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(LEDGER_LINES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_LINES.ACCOUNT_CODE.in("1080", "8310", "2590"))
			.fetchSingle()
			.value1()
			.longValueExact();
	}

	public int countPendingVouchers(LocalDate businessDate) {
		return dsl.fetchCount(
			ACCOUNTING_VOUCHERS,
			ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate)
				.and(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name()))
		);
	}

	public record DailySummarySnapshot(int orderCount, long grossSalesKrw, long royaltyFeeKrw) {
	}

	public record LockedVoucherRow(UUID id, String idempotencyKey, LocalDate businessDate, String status) {
	}
}
