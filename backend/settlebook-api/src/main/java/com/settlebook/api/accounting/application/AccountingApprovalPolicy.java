// ---
// title: settlebook-api/accounting/application/AccountingApprovalPolicy
// description: '회계 기간 해제 및 수동 보정 전표의 1인 즉시 승인(SOLO)과 2인 교차 승인(DUAL_APPROVED) 정책 판정 컴포넌트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 기간 재오픈과 수동 보정 분개 서비스가 동일한 OpenFeature 2인 승인 정책과 승인자 자격 검증을
//   중복 구현하지 않고 단일 정책 컴포넌트로 공유해야 한다.
// [동작] OpenFeature 플래그(settlement_adjustment_require_dual_approval)를 평가해 2인 승인 필수 여부를 판정하고,
//   활성 시 요청자와 상이한 동일 테넌트 활성 관리자(TENANT_ADMIN/SUPER_ADMIN)인지 검증한다.
// [확인] AccountingPeriodDualApprovalTest 및 AccountingPeriodAndExternalReconIntegrationTest로 검증한다.
// [한계] 승인자 조회는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.accounting.application;

import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.feature.domain.FeatureFlagDefinition;
import com.settlebook.api.feature.application.FeatureFlagService;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Evaluates solo vs dual (maker-checker) approval policy for accounting period reopen and manual adjustments.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AccountingApprovalPolicy {

	private final FeatureFlagService featureFlagService;
	private final UserRepository userRepository;

	boolean isDualApprovalRequired(UUID tenantId, String actorRole) {
		return Boolean.TRUE.equals(
			featureFlagService.evaluateBooleanDetails(
				FeatureFlagDefinition.DUAL_APPROVAL_ADJUSTMENT_FLAG_KEY,
				tenantId,
				actorRole,
				false
			).getValue()
		);
	}

	String resolveApprovalModeAndValidate(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorRole,
		@Nullable UUID approverUserId
	) {
		if (!isDualApprovalRequired(tenantId, actorRole)) {
			return AccountingPeriodService.MODE_SOLO;
		}
		requireDistinctApproverId(actorUserId, approverUserId);
		UserEntity approver = userRepository.findByIdAndTenantId(approverUserId, tenantId)
			.orElseThrow(() -> new IllegalStateException(
				"Dual approval requires an existing approver belonging to the same tenant: " + approverUserId
			));
		validateApproverEligibility(approver, approverUserId);
		return AccountingPeriodService.MODE_DUAL;
	}

	private static void requireDistinctApproverId(@Nullable UUID actorUserId, @Nullable UUID approverUserId) {
		if (approverUserId == null || approverUserId.equals(actorUserId)) {
			throw new IllegalStateException(
				"Dual approval policy requires a distinct approverUserId different from the requesting user"
			);
		}
	}

	private static void validateApproverEligibility(UserEntity approver, UUID approverUserId) {
		if (!approver.isEnabled()) {
			throw new IllegalStateException("Dual approval approver account is disabled: " + approverUserId);
		}
		boolean isAdminRole = "TENANT_ADMIN".equals(approver.getRole()) || "SUPER_ADMIN".equals(approver.getRole());
		if (!isAdminRole) {
			throw new IllegalStateException(
				"Dual approval approver must hold TENANT_ADMIN or SUPER_ADMIN role: " + approverUserId
			);
		}
	}
}
