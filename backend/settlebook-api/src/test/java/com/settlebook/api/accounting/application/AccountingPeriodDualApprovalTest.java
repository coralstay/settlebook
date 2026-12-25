// ---
// title: settlebook-api/test/AccountingPeriodDualApprovalTest
// description: '회계 기간 재오픈·수동 보정 2인 승인(DUAL_APPROVED) 시 승인자 실존·동일 테넌트·활성·관리자 권한 검증 및 approverUserId 영속화 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] DUAL_APPROVED 정책에서 단순 ID 불일치만 확인하면 존재하지 않는 UUID, 타 테넌트 사용자, 비활성 계정,
//   읽기 전용 계정으로 2인 승인을 우회할 수 있으므로 승인자 자격을 실제 사용자 저장소로 엄격 검증하고 감사 컬럼에 기록해야 한다.
// [동작] OpenFeature 플래그를 true로 모의한 뒤 누락·본인·미존재·비활성·FINANCE_VIEWER 승인자 거절과
//   동일 테넌트 활성 TENANT_ADMIN 승인자의 통과 및 AccountingPeriodEntity.approverUserId 저장을 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.accounting.application.AccountingPeriodDualApprovalTest 실행으로 검증한다.
// [한계] 실제 DB 외래 키 제약(accounting_periods.approver_user_id -> users.id)은 Flyway V8 마이그레이션 테스트가 보장한다.

package com.settlebook.api.accounting.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.settlebook.api.accounting.infra.AccountingAdjustmentRepository;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.domain.FeatureFlagDefinition;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import dev.openfeature.sdk.FlagEvaluationDetails;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

class AccountingPeriodDualApprovalTest {

	@Test
	void dualApprovalRejectsInvalidApproversAndPersistsVerifiedSecondAdmin() {
		AccountingPeriodJpaRepository periodRepo = mock(AccountingPeriodJpaRepository.class);
		AccountingAdjustmentRepository adjRepo = mock(AccountingAdjustmentRepository.class);
		StoreRepository storeRepo = mock(StoreRepository.class);
		TenantSettlementRuleRepository ruleRepo = mock(TenantSettlementRuleRepository.class);
		UserRepository userRepo = mock(UserRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		FeatureFlagService flagService = mock(FeatureFlagService.class);
		ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
		Clock clock = Clock.fixed(Instant.parse("2026-12-21T06:00:00Z"), ZoneOffset.UTC);

		UUID tenantId = UUID.randomUUID();
		UUID actorId = UUID.randomUUID();
		UUID missingId = UUID.randomUUID();
		UUID disabledAdminId = UUID.randomUUID();
		UUID viewerId = UUID.randomUUID();
		UUID validApproverId = UUID.randomUUID();

		when(flagService.evaluateBooleanDetails(
			eq(FeatureFlagDefinition.DUAL_APPROVAL_ADJUSTMENT_FLAG_KEY),
			eq(tenantId),
			eq("TENANT_ADMIN"),
			eq(false)
		)).thenReturn(FlagEvaluationDetails.<Boolean>builder().value(true).build());

		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<Object> action = inv.getArgument(1);
			return action.get();
		});
		when(periodRepo.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)).thenReturn(Optional.of(
			new AccountingPeriodEntity(
				UUID.randomUUID(), tenantId, 1L, "CLOSED", LocalDate.of(2026, 12, 10), null,
				"close", actorId, "a@brand.test", "SOLO_SELF_APPROVED", null, clock.instant()
			)
		));
		when(periodRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

		when(userRepo.findByIdAndTenantId(missingId, tenantId)).thenReturn(Optional.empty());
		when(userRepo.findByIdAndTenantId(disabledAdminId, tenantId)).thenReturn(Optional.of(
			new UserEntity(disabledAdminId, tenantId, "dis@brand.test", "h", "TENANT_ADMIN", false, clock.instant(), clock.instant())
		));
		when(userRepo.findByIdAndTenantId(viewerId, tenantId)).thenReturn(Optional.of(
			new UserEntity(viewerId, tenantId, "v@brand.test", "h", "FINANCE_VIEWER", true, clock.instant(), clock.instant())
		));
		when(userRepo.findByIdAndTenantId(validApproverId, tenantId)).thenReturn(Optional.of(
			new UserEntity(validApproverId, tenantId, "admin2@brand.test", "h", "TENANT_ADMIN", true, clock.instant(), clock.instant())
		));

		SecurityAuditService auditService = mock(SecurityAuditService.class);
		AccountingApprovalPolicy approvalPolicy = new AccountingApprovalPolicy(flagService, userRepo);
		AccountingPeriodService service = new AccountingPeriodService(
			periodRepo, adjRepo, approvalPolicy, null, tenantTx, auditService, clock
		);

		assertThatThrownBy(() -> service.reopenPeriod(tenantId, actorId, "a@brand.test", "TENANT_ADMIN", null, "reopen", null))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.reopenPeriod(tenantId, actorId, "a@brand.test", "TENANT_ADMIN", null, "reopen", actorId))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.reopenPeriod(tenantId, actorId, "a@brand.test", "TENANT_ADMIN", null, "reopen", missingId))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("existing approver");
		assertThatThrownBy(() -> service.reopenPeriod(tenantId, actorId, "a@brand.test", "TENANT_ADMIN", null, "reopen", disabledAdminId))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("disabled");
		assertThatThrownBy(() -> service.reopenPeriod(tenantId, actorId, "a@brand.test", "TENANT_ADMIN", null, "reopen", viewerId))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("TENANT_ADMIN or SUPER_ADMIN");

		var event = service.reopenPeriod(tenantId, actorId, "a@brand.test", "TENANT_ADMIN", null, "verified reopen", validApproverId);
		assertThat(event.approvalMode()).isEqualTo("DUAL_APPROVED");

		ArgumentCaptor<AccountingPeriodEntity> captor = ArgumentCaptor.forClass(AccountingPeriodEntity.class);
		verify(periodRepo).saveAndFlush(captor.capture());
		assertThat(captor.getValue().getApproverUserId()).isEqualTo(validApproverId);
		verify(tenantTx, times(6)).acquireAdvisoryXactLock("accounting-period:" + tenantId);

		// Closing a period is a one-way lock without a second approver and must always record SOLO_SELF_APPROVED with null approverUserId
		var closeEvent = service.closePeriod(tenantId, actorId, "a@brand.test", "TENANT_ADMIN", LocalDate.of(2026, 12, 15), "month close");
		assertThat(closeEvent.approvalMode()).isEqualTo("SOLO_SELF_APPROVED");
		ArgumentCaptor<AccountingPeriodEntity> allSaved = ArgumentCaptor.forClass(AccountingPeriodEntity.class);
		verify(periodRepo, times(2)).saveAndFlush(allSaved.capture());
		assertThat(allSaved.getAllValues().get(1).getApproverUserId()).isNull();
	}
}
