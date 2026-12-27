// ---
// title: settlebook-api/test/UniformModuleDomainPoliciesTest
// description: '소규모 모듈까지 균일 분리된 순수 도메인 규칙(AccountingPeriodRules·ManualAdjustmentProjectionDelta·RetentionPolicy·SecurityAuditPolicy·ConcurrencyLabFilterPolicy) 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-27'
// ---
// [왜] 파일 수가 적은 모듈에 균일 도입한 순수 도메인 계층의 경계 조건과 불변식을
//   스프링 컨텍스트 없이 밀리초 단위로 검증한다.
// [동작] 회계 기간 마감/재개방·2인 교차 승인 자격, 수기 조정 원장 델타, 데이터 보존 일수·파티션 누락 계산,
//   보안 감사 이메일 마스킹·심야 KST 판정, 동시성 실험 필터 정규화 경계값을 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests com.settlebook.api.UniformModuleDomainPoliciesTest 실행으로 검증한다.
// [한계] 실제 DB 트랜잭션·RLS 격리는 각 모듈의 통합 테스트가 보완한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.accounting.domain.AccountingPeriodRules;
import com.settlebook.api.accounting.domain.ManualAdjustmentProjectionDelta;
import com.settlebook.api.audit.domain.SecurityAuditPolicy;
import com.settlebook.api.experiment.domain.ConcurrencyLabFilterPolicy;
import com.settlebook.api.maintenance.domain.RetentionPolicy;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UniformModuleDomainPoliciesTest {

	@Test
	void accountingPeriodRulesEnforceMonotonicCloseRollbackAndDistinctAdminApprover() {
		LocalDate currentClosedDate = LocalDate.of(2026, 12, 15);
		AccountingPeriodRules.requireCloseDateAdvances(LocalDate.of(2026, 12, 20), currentClosedDate);
		assertThatThrownBy(() -> AccountingPeriodRules.requireCloseDateAdvances(currentClosedDate, currentClosedDate))
			.isInstanceOf(IllegalStateException.class);

		assertThat(AccountingPeriodRules.requireReopenDateRollsBack(currentClosedDate, LocalDate.of(2026, 12, 10)))
			.isEqualTo(currentClosedDate);
		assertThatThrownBy(() -> AccountingPeriodRules.requireReopenDateRollsBack(null, null))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AccountingPeriodRules.requireReopenDateRollsBack(currentClosedDate, currentClosedDate))
			.isInstanceOf(IllegalStateException.class);

		UUID requesterId = UUID.randomUUID();
		UUID approverId = UUID.randomUUID();
		AccountingPeriodRules.requireDistinctApproverId(requesterId, approverId);
		assertThatThrownBy(() -> AccountingPeriodRules.requireDistinctApproverId(requesterId, requesterId))
			.isInstanceOf(IllegalStateException.class);

		AccountingPeriodRules.requireApproverEligible(approverId, true, "TENANT_ADMIN");
		assertThatThrownBy(() -> AccountingPeriodRules.requireApproverEligible(approverId, false, "TENANT_ADMIN"))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AccountingPeriodRules.requireApproverEligible(approverId, true, "FINANCE_VIEWER"))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void manualAdjustmentProjectionDeltaMatchesDoubleEntryAccountSigns() {
		SettlementRuleSpec.AccountCodeMapping accounts = SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault();
		ManualAdjustmentProjectionDelta delta = ManualAdjustmentProjectionDelta.fromManualAdjustment(
			accounts.platformReceivable(),
			accounts.taxableSales(),
			15_000L,
			accounts
		);
		assertThat(delta.hasAnySettlementImpact()).isTrue();
		assertThat(delta.grossSalesDeltaKrw()).isEqualTo(15_000L);
		assertThat(delta.netSettlementDeltaKrw()).isEqualTo(15_000L);
		assertThat(delta.platformFeeDeltaKrw()).isZero();

		ManualAdjustmentProjectionDelta feeAndVatDelta = ManualAdjustmentProjectionDelta.fromManualAdjustment(
			accounts.platformCommissionExpense(),
			accounts.vatPayable(),
			3_000L,
			accounts
		);
		assertThat(feeAndVatDelta.platformFeeDeltaKrw()).isEqualTo(3_000L);
		assertThat(feeAndVatDelta.vatAmountDeltaKrw()).isEqualTo(3_000L);
		assertThat(feeAndVatDelta.grossSalesDeltaKrw()).isZero();

		// Contra-revenue 4090 must cancel symmetrically between DEBIT 4090 and reversing CREDIT 4090
		ManualAdjustmentProjectionDelta allowanceDebit = ManualAdjustmentProjectionDelta.fromManualAdjustment(
			"4090", accounts.platformReceivable(), 4_500L, accounts
		);
		ManualAdjustmentProjectionDelta allowanceCreditReversal = ManualAdjustmentProjectionDelta.fromManualAdjustment(
			accounts.platformReceivable(), "4090", 4_500L, accounts
		);
		assertThat(allowanceDebit.grossSalesDeltaKrw()).isEqualTo(-4_500L);
		assertThat(allowanceCreditReversal.grossSalesDeltaKrw()).isEqualTo(4_500L);
		assertThat(allowanceDebit.grossSalesDeltaKrw() + allowanceCreditReversal.grossSalesDeltaKrw()).isZero();
		assertThat(allowanceDebit.netSettlementDeltaKrw() + allowanceCreditReversal.netSettlementDeltaKrw()).isZero();
	}

	@Test
	void retentionPolicyComputesCutoffsAndMissingMonthlyPartitions() {
		OffsetDateTime referenceUtc = OffsetDateTime.of(2026, 12, 25, 0, 0, 0, 0, ZoneOffset.UTC);
		assertThat(RetentionPolicy.refreshTokenCutoff(referenceUtc)).isEqualTo(referenceUtc.minusDays(30));
		assertThat(RetentionPolicy.outboxCutoff(referenceUtc)).isEqualTo(referenceUtc.minusDays(14));
		assertThat(RetentionPolicy.uxTelemetryCutoff(referenceUtc)).isEqualTo(referenceUtc.minusDays(90));

		List<String> missing = RetentionPolicy.findMissingPartitionNames(
			LocalDate.of(2026, 12, 1),
			1,
			Set.of("raw_delivery_events_2026_12", "ledger_entries_2026_12", "ledger_lines_2026_12")
		);
		assertThat(missing).containsExactly(
			"raw_delivery_events_2027_01",
			"ledger_entries_2027_01",
			"ledger_lines_2027_01"
		);
	}

	@Test
	void securityAuditPolicyMasksEmailsAndClassifiesOffHoursPrivilegedEvents() {
		assertThat(SecurityAuditPolicy.maskEmail("admin@settlebook.dev")).isEqualTo("a***@settlebook.dev");
		assertThat(SecurityAuditPolicy.maskEmail("a@b.dev")).isEqualTo("***@b.dev");
		assertThat(SecurityAuditPolicy.maskEmail("  ")).isEqualTo("***");

		OffsetDateTime daytimeKst = OffsetDateTime.of(2026, 12, 25, 5, 0, 0, 0, ZoneOffset.UTC); // 14:00 KST
		OffsetDateTime nightKst = OffsetDateTime.of(2026, 12, 25, 14, 0, 0, 0, ZoneOffset.UTC); // 23:00 KST
		assertThat(SecurityAuditPolicy.isOffHoursPrivilegedEvent("DATA_EXPORT", nightKst)).isTrue();
		assertThat(SecurityAuditPolicy.isOffHoursPrivilegedEvent("DATA_EXPORT", daytimeKst)).isFalse();
		assertThat(SecurityAuditPolicy.isOffHoursPrivilegedEvent("AUTH", nightKst)).isFalse();
	}

	@Test
	void concurrencyLabFilterPolicyClampsLimitsAndNormalizesFilters() {
		assertThat(ConcurrencyLabFilterPolicy.clampPageLimit(0)).isEqualTo(4);
		assertThat(ConcurrencyLabFilterPolicy.clampPageLimit(999)).isEqualTo(50);
		assertThat(ConcurrencyLabFilterPolicy.clampPageLimit(12)).isEqualTo(12);
		assertThat(ConcurrencyLabFilterPolicy.normalizeFilter(null)).isEqualTo("ALL");
		assertThat(ConcurrencyLabFilterPolicy.normalizeFilter("  ")).isEqualTo("ALL");
		assertThat(ConcurrencyLabFilterPolicy.normalizeFilter(" c1_lost_update ")).isEqualTo("C1_LOST_UPDATE");
	}
}
