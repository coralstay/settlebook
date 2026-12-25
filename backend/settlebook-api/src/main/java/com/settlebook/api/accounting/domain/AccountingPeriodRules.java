// ---
// title: settlebook-api/accounting/domain/AccountingPeriodRules
// description: '회계 기간 마감·재개방 날짜 진행 규칙과 2인 교차 승인 자격 검증을 정의하는 순수 도메인 규칙'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 회계 기간 마감일 단조 전진·재개방일 후퇴 불변식과 2인 교차 승인(Maker-Checker) 자격 검증을
//   Spring 서비스에서 분리해 accounting.domain 순수 도메인 계층에 고정한다.
// [동작] 기간 상태 상수, 마감/재개방 날짜 전이 검증, 승인자 분리·활성 상태·관리자 역할 검증 순수 함수를 제공한다.
// [확인] AccountingPeriodDualApprovalTest, AccountingPeriodAndExternalReconIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 미전표 원장 조회와 영속성 저장은 accounting.application 및 accounting.infra가 담당한다.

package com.settlebook.api.accounting.domain;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Pure domain invariants for accounting period close/reopen transitions and dual-approval eligibility.
 */
public final class AccountingPeriodRules {

	public static final String ACTION_CLOSED = "CLOSED";
	public static final String ACTION_REOPENED = "REOPENED";
	public static final String MODE_SOLO = "SOLO_SELF_APPROVED";
	public static final String MODE_DUAL = "DUAL_APPROVED";

	public static final Set<String> ALLOWED_ACTIONS = Set.of(ACTION_CLOSED, ACTION_REOPENED);
	public static final Set<String> ALLOWED_APPROVAL_MODES = Set.of(MODE_SOLO, MODE_DUAL);
	private static final Set<String> APPROVER_ADMIN_ROLES = Set.of("TENANT_ADMIN", "SUPER_ADMIN");

	private AccountingPeriodRules() {
	}

	public static void requireCloseDateAdvances(
		LocalDate closedThroughDate,
		@Nullable LocalDate previousClosedDate
	) {
		if (previousClosedDate != null && !closedThroughDate.isAfter(previousClosedDate)) {
			throw new IllegalStateException(
				"closedThroughDate (" + closedThroughDate
					+ ") must be after current closed date (" + previousClosedDate + ")"
			);
		}
	}

	public static LocalDate requireReopenDateRollsBack(
		@Nullable LocalDate previousClosedDate,
		@Nullable LocalDate newClosedThroughDate
	) {
		if (previousClosedDate == null) {
			throw new IllegalStateException("Accounting period is already fully open");
		}
		if (newClosedThroughDate != null && !newClosedThroughDate.isBefore(previousClosedDate)) {
			throw new IllegalStateException(
				"newClosedThroughDate (" + newClosedThroughDate
					+ ") must be before current closed date (" + previousClosedDate + ")"
			);
		}
		return previousClosedDate;
	}

	public static void requireDistinctApproverId(@Nullable UUID actorUserId, @Nullable UUID approverUserId) {
		if (approverUserId == null || approverUserId.equals(actorUserId)) {
			throw new IllegalStateException(
				"Dual approval policy requires a distinct approverUserId different from the requesting user"
			);
		}
	}

	public static void requireApproverEligible(UUID approverUserId, boolean isEnabled, @Nullable String role) {
		if (!isEnabled) {
			throw new IllegalStateException("Dual approval approver account is disabled: " + approverUserId);
		}
		if (role == null || !APPROVER_ADMIN_ROLES.contains(role)) {
			throw new IllegalStateException(
				"Dual approval approver must hold TENANT_ADMIN or SUPER_ADMIN role: " + approverUserId
			);
		}
	}
}
