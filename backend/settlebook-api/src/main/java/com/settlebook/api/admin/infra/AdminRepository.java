// ---
// title: settlebook-api/admin/infra/AdminRepository
// description: '운영 관리 콘솔 상태 점검(OpsStatus)용 매장·사용자·비밀키·전표·아웃박스·회계 마감일 다중 테이블 집계를 jOOQ로 조회하는 영속 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-24'
// ---
// [왜] 운영 상태 점검 API는 stores·users·tenant_webhook_secrets·accounting_vouchers·outbox_events·accounting_periods
//   6개 테이블의 건수·최신 마감일을 단일 행 수준 보안 트랜잭션에서 집계해야 하며, 서비스 계층이 jOOQ DSLContext에 직접 의존할 수 없다.
// [동작] TenantTransactionExecutor 경계 내부에서 테넌트 격리된 jOOQ 카운트 쿼리와 최신 회계 마감일 조회를 수행해 OpsStatusView를 구성한다.
// [확인] AdminConsoleAndSecretRotationIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.admin.infra;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_PERIODS;
import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.ORDER_REFUND_EVENTS;
import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static com.settlebook.api.jooq.Tables.RECONCILIATION_RUNS;
import static com.settlebook.api.jooq.Tables.SECURITY_AUDIT_LOGS;
import static com.settlebook.api.jooq.Tables.STORES;
import static com.settlebook.api.jooq.Tables.TENANT_SETTLEMENT_RULES;
import static com.settlebook.api.jooq.Tables.TENANT_WEBHOOK_SECRETS;
import static com.settlebook.api.jooq.Tables.USERS;

import com.settlebook.api.admin.application.AdminViews;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * jOOQ read adapter aggregating real-time tenant operational counts for the Admin Console Ops Status view.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AdminRepository {

	private final DSLContext dsl;

	public AdminViews.OpsStatusView fetchOpsStatus(UUID tenantId, String revision, OffsetDateTime checkedAt) {
		long activeStoreCount = dsl.fetchCount(
			STORES,
			STORES.TENANT_ID.eq(tenantId).and(STORES.STATUS.eq("ACTIVE"))
		);
		long activeUserCount = dsl.fetchCount(
			USERS,
			USERS.TENANT_ID.eq(tenantId).and(USERS.ENABLED.isTrue())
		);
		long activeWebhookSecretCount = dsl.fetchCount(
			TENANT_WEBHOOK_SECRETS,
			TENANT_WEBHOOK_SECRETS.TENANT_ID.eq(tenantId).and(TENANT_WEBHOOK_SECRETS.ACTIVE.isTrue())
		);
		var voucherCounts = dsl.select(
				DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name())),
				DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.FAILED.name())),
				DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.DEAD_LETTER.name()))
			)
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.TENANT_ID.eq(tenantId))
			.fetchSingle();
		var outboxCounts = dsl.select(
				DSL.count().filterWhere(OUTBOX_EVENTS.STATUS.eq(OutboxStatus.PENDING.name())),
				DSL.count().filterWhere(OUTBOX_EVENTS.STATUS.eq(OutboxStatus.DEAD_LETTER.name()))
			)
			.from(OUTBOX_EVENTS)
			.where(OUTBOX_EVENTS.TENANT_ID.eq(tenantId))
			.fetchSingle();
		LocalDate closedThroughDate = dsl.select(ACCOUNTING_PERIODS.CLOSED_THROUGH_DATE)
			.from(ACCOUNTING_PERIODS)
			.where(ACCOUNTING_PERIODS.TENANT_ID.eq(tenantId))
			.orderBy(ACCOUNTING_PERIODS.SEQUENCE_NO.desc(), ACCOUNTING_PERIODS.CREATED_AT.desc(), ACCOUNTING_PERIODS.ID.desc())
			.limit(1)
			.fetchOne(ACCOUNTING_PERIODS.CLOSED_THROUGH_DATE);

		return new AdminViews.OpsStatusView(
			revision,
			activeStoreCount,
			activeUserCount,
			activeWebhookSecretCount,
			voucherCounts.value1(),
			voucherCounts.value2(),
			voucherCounts.value3(),
			outboxCounts.value1(),
			outboxCounts.value2(),
			closedThroughDate,
			checkedAt
		);
	}

	public AdminViews.TenantExportCountsView fetchTenantExportCounts(UUID tenantId) {
		long storeCount = dsl.fetchCount(STORES, STORES.TENANT_ID.eq(tenantId));
		long userCount = dsl.fetchCount(USERS, USERS.TENANT_ID.eq(tenantId));
		long settlementRuleCount = dsl.fetchCount(TENANT_SETTLEMENT_RULES, TENANT_SETTLEMENT_RULES.TENANT_ID.eq(tenantId));
		long normalizedOrderCount = dsl.fetchCount(NORMALIZED_ORDERS, NORMALIZED_ORDERS.TENANT_ID.eq(tenantId));
		long ledgerEntryCount = dsl.fetchCount(LEDGER_ENTRIES, LEDGER_ENTRIES.TENANT_ID.eq(tenantId));
		long accountingVoucherCount = dsl.fetchCount(ACCOUNTING_VOUCHERS, ACCOUNTING_VOUCHERS.TENANT_ID.eq(tenantId));
		long reconciliationRunCount = dsl.fetchCount(RECONCILIATION_RUNS, RECONCILIATION_RUNS.TENANT_ID.eq(tenantId));
		long accountingPeriodCount = dsl.fetchCount(ACCOUNTING_PERIODS, ACCOUNTING_PERIODS.TENANT_ID.eq(tenantId));
		long securityAuditLogCount = dsl.fetchCount(SECURITY_AUDIT_LOGS, SECURITY_AUDIT_LOGS.TENANT_ID.eq(tenantId));
		return new AdminViews.TenantExportCountsView(
			storeCount,
			userCount,
			settlementRuleCount,
			normalizedOrderCount,
			ledgerEntryCount,
			accountingVoucherCount,
			reconciliationRunCount,
			accountingPeriodCount,
			securityAuditLogCount
		);
	}

	public AdminViews.TenantUsageMeterView fetchTenantUsageMeter(
		UUID tenantId,
		String tenantCode,
		YearMonth billingMonth,
		String dataResidencyRegion,
		OffsetDateTime measuredAt
	) {
		LocalDate periodStart = billingMonth.atDay(1);
		LocalDate periodEnd = billingMonth.atEndOfMonth();
		ZoneId kst = ZoneId.of("Asia/Seoul");
		OffsetDateTime auditFrom = periodStart.atStartOfDay(kst).toOffsetDateTime();
		OffsetDateTime auditToExclusive = periodEnd.plusDays(1).atStartOfDay(kst).toOffsetDateTime();

		long activeStoreCount = dsl.fetchCount(STORES, STORES.TENANT_ID.eq(tenantId).and(STORES.STATUS.eq("ACTIVE")));
		long activeUserCount = dsl.fetchCount(USERS, USERS.TENANT_ID.eq(tenantId).and(USERS.ENABLED.isTrue()));
		MonthlyOrderStats orderStats = fetchMonthlyOrderStats(tenantId, periodStart, periodEnd);
		MonthlyVoucherStats voucherStats = fetchMonthlyVoucherStats(tenantId, periodStart, periodEnd);
		long monthlyPartialRefundCount = dsl.fetchCount(
			ORDER_REFUND_EVENTS,
			ORDER_REFUND_EVENTS.TENANT_ID.eq(tenantId).and(ORDER_REFUND_EVENTS.BUSINESS_DATE.between(periodStart, periodEnd))
		);
		long monthlyLedgerEntryCount = dsl.fetchCount(
			LEDGER_ENTRIES,
			LEDGER_ENTRIES.TENANT_ID.eq(tenantId).and(LEDGER_ENTRIES.BUSINESS_DATE.between(periodStart, periodEnd))
		);
		long monthlyDailySettlementRowCount = dsl.fetchCount(
			DAILY_STORE_SETTLEMENTS,
			DAILY_STORE_SETTLEMENTS.TENANT_ID.eq(tenantId)
				.and(DAILY_STORE_SETTLEMENTS.BUSINESS_DATE.between(periodStart, periodEnd))
		);
		long monthlySecurityAuditLogCount = dsl.fetchCount(
			SECURITY_AUDIT_LOGS,
			SECURITY_AUDIT_LOGS.TENANT_ID.eq(tenantId)
				.and(SECURITY_AUDIT_LOGS.CREATED_AT.ge(auditFrom))
				.and(SECURITY_AUDIT_LOGS.CREATED_AT.lt(auditToExclusive))
		);

		return new AdminViews.TenantUsageMeterView(
			tenantId, tenantCode, billingMonth.toString(), periodStart, periodEnd, dataResidencyRegion,
			activeStoreCount, activeUserCount, orderStats.orderCount(), monthlyPartialRefundCount,
			monthlyLedgerEntryCount, voucherStats.sentCount(), voucherStats.pendingOrFailedCount(),
			voucherStats.deadLetterCount(), monthlyDailySettlementRowCount, monthlySecurityAuditLogCount,
			orderStats.grossVolumeKrw(), measuredAt
		);
	}

	private MonthlyOrderStats fetchMonthlyOrderStats(UUID tenantId, LocalDate periodStart, LocalDate periodEnd) {
		var record = dsl.select(
				DSL.count(),
				DSL.coalesce(DSL.sum(NORMALIZED_ORDERS.GROSS_AMOUNT_KRW), BigDecimal.ZERO)
			)
			.from(NORMALIZED_ORDERS)
			.where(NORMALIZED_ORDERS.TENANT_ID.eq(tenantId))
			.and(NORMALIZED_ORDERS.BUSINESS_DATE.between(periodStart, periodEnd))
			.fetchSingle();
		return new MonthlyOrderStats(record.value1(), record.value2().longValueExact());
	}

	private MonthlyVoucherStats fetchMonthlyVoucherStats(UUID tenantId, LocalDate periodStart, LocalDate periodEnd) {
		var record = dsl.select(
				DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.SENT.name())),
				DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.in(VoucherStatus.PENDING.name(), VoucherStatus.FAILED.name())),
				DSL.count().filterWhere(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.DEAD_LETTER.name()))
			)
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.TENANT_ID.eq(tenantId))
			.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.between(periodStart, periodEnd))
			.fetchSingle();
		return new MonthlyVoucherStats(record.value1(), record.value2(), record.value3());
	}

	private record MonthlyOrderStats(long orderCount, long grossVolumeKrw) {
	}

	private record MonthlyVoucherStats(long sentCount, long pendingOrFailedCount, long deadLetterCount) {
	}
}
