// ---
// title: settlebook-api/accounting/application/AccountingPeriodService
// description: '회계 기간 마감 잠금·해제 감사 원장 관리와 수동 보정 전표 위임을 담당하는 응용 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 마감된 영업일의 과거 원장·대사 집계가 변조되지 않도록 기간 잠금과 변경 감사 이력을 제공하고,
//   수동 보정 분개 발행은 ManualAdjustmentService로, 승인 정책은 AccountingApprovalPolicy로 분리해 단일 책임을 유지한다.
// [동작] accounting_periods 추가 전용 테이블로 마감/해제 상태를 직렬화 관리하며,
//   미발행·미완료 전표 차단 및 불변 감사 로그 기록을 수행하고 수동 보정 요청은 ManualAdjustmentService에 위임한다.
// [확인] AccountingPeriodDualApprovalTest, AccountingPeriodAndExternalReconIntegrationTest, SettlementIntegrityRegressionTest로 검증한다.
// [한계] 2인 승인(DUAL_APPROVED) 모드는 OpenFeature 플래그 활성화 시 별도 승인자 ID 검증을 통해 동작한다.

package com.settlebook.api.accounting.application;

import com.settlebook.api.accounting.infra.AccountingAdjustmentRepository;
import com.settlebook.api.audit.application.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.event.AccountingPeriodChangedEvent;
import com.settlebook.api.tenancy.domain.AuthenticatedActor;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Application service managing immutable accounting period close/reopen audit trails
 * and delegating open-period manual ADJUSTMENT posting to ManualAdjustmentService.
 */
@Service
public class AccountingPeriodService {

	public static final String ACTION_CLOSED = "CLOSED";
	public static final String ACTION_REOPENED = "REOPENED";
	public static final String MODE_SOLO = "SOLO_SELF_APPROVED";
	public static final String MODE_DUAL = "DUAL_APPROVED";

	private final AccountingPeriodJpaRepository accountingPeriodJpaRepository;
	private final AccountingAdjustmentRepository adjustmentRepository;
	private final AccountingApprovalPolicy approvalPolicy;
	private final @Nullable ManualAdjustmentService manualAdjustmentService;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final SecurityAuditService securityAuditService;
	private final Clock clock;
	private final @Nullable ApplicationEventPublisher eventPublisher;

	public AccountingPeriodService(
		AccountingPeriodJpaRepository accountingPeriodJpaRepository,
		AccountingAdjustmentRepository adjustmentRepository,
		AccountingApprovalPolicy approvalPolicy,
		@Nullable ManualAdjustmentService manualAdjustmentService,
		TenantTransactionExecutor tenantTransactionExecutor,
		SecurityAuditService securityAuditService,
		Clock clock
	) {
		this(
			accountingPeriodJpaRepository,
			adjustmentRepository,
			approvalPolicy,
			manualAdjustmentService,
			tenantTransactionExecutor,
			securityAuditService,
			clock,
			null
		);
	}

	@Autowired
	public AccountingPeriodService(
		AccountingPeriodJpaRepository accountingPeriodJpaRepository,
		AccountingAdjustmentRepository adjustmentRepository,
		AccountingApprovalPolicy approvalPolicy,
		@Nullable ManualAdjustmentService manualAdjustmentService,
		TenantTransactionExecutor tenantTransactionExecutor,
		SecurityAuditService securityAuditService,
		Clock clock,
		@Nullable ApplicationEventPublisher eventPublisher
	) {
		this.accountingPeriodJpaRepository = accountingPeriodJpaRepository;
		this.adjustmentRepository = adjustmentRepository;
		this.approvalPolicy = approvalPolicy;
		this.manualAdjustmentService = manualAdjustmentService;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.securityAuditService = securityAuditService;
		this.clock = clock;
		this.eventPublisher = eventPublisher;
	}

	public AccountingPeriodStatusView getPeriodStatus(@NonNull UUID tenantId, @NonNull String actorRole) {
		boolean dualApprovalRequired = approvalPolicy.isDualApprovalRequired(tenantId, actorRole);
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			List<AccountingPeriodEntity> history =
				accountingPeriodJpaRepository.findTop50ByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId);
			LocalDate currentClosedThrough = history.isEmpty() ? null : history.getFirst().getClosedThroughDate();
			List<AccountingPeriodEventView> events = history.stream()
				.map(AccountingPeriodEventView::from)
				.toList();
			return new AccountingPeriodStatusView(
				currentClosedThrough,
				!dualApprovalRequired,
				dualApprovalRequired ? MODE_DUAL : MODE_SOLO,
				events
			);
		});
	}

	public AccountingPeriodEventView closePeriod(
		@NonNull UUID tenantId,
		@Nullable UUID actorUserId,
		@NonNull String actorEmail,
		@NonNull String actorRole,
		@NonNull LocalDate closedThroughDate,
		@NonNull String reason
	) {
		ContractGuards.requireBusinessDateWindow(closedThroughDate, "closedThroughDate");
		ContractGuards.requireMaxLength(reason, 500, "reason");
		ContractGuards.requireNonBlank(actorEmail, "actorEmail");

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("accounting-period:" + tenantId);
			Instant now = clock.instant();
			Optional<AccountingPeriodEntity> latest =
				accountingPeriodJpaRepository.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId);
			LocalDate previousClosed = latest.map(AccountingPeriodEntity::getClosedThroughDate).orElse(null);
			validateClosePreconditions(tenantId, closedThroughDate, previousClosed);

			long nextSeq = latest.map(periodEntity -> periodEntity.getSequenceNo() + 1L).orElse(1L);
			AccountingPeriodEntity saved = accountingPeriodJpaRepository.saveAndFlush(
				new AccountingPeriodEntity(
					UUID.randomUUID(), tenantId, nextSeq, ACTION_CLOSED, closedThroughDate,
					previousClosed, reason.trim(), actorUserId, actorEmail.trim(), MODE_SOLO, null, now
				)
			);
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
				AuditEventCommand.AuditActor.of(actorUserId, actorEmail, actorRole),
				SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
				"ACCOUNTING_PERIOD_CLOSED", "ACCOUNTING_PERIOD", saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"closedThrough=" + closedThroughDate + ",previous=" + previousClosed + ",seq=" + nextSeq + ",mode=" + MODE_SOLO
			));
			publishPeriodChangedEvent(tenantId, nextSeq, ACTION_CLOSED, closedThroughDate, now);
			return AccountingPeriodEventView.from(saved);
		});
	}

	public AccountingPeriodEventView reopenPeriod(
		@NonNull UUID tenantId,
		@Nullable UUID actorUserId,
		@NonNull String actorEmail,
		@NonNull String actorRole,
		@Nullable LocalDate newClosedThroughDate,
		@NonNull String reason,
		@Nullable UUID approverUserId
	) {
		if (newClosedThroughDate != null) {
			ContractGuards.requireBusinessDateWindow(newClosedThroughDate, "newClosedThroughDate");
		}
		ContractGuards.requireMaxLength(reason, 500, "reason");
		ContractGuards.requireNonBlank(actorEmail, "actorEmail");

		return tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			tenantTransactionExecutor.acquireAdvisoryXactLock("accounting-period:" + tenantId);
			Instant now = clock.instant();
			String approvalMode = approvalPolicy.resolveApprovalModeAndValidate(
				tenantId, actorUserId, actorRole, approverUserId
			);
			UUID verifiedApproverId = MODE_DUAL.equals(approvalMode) ? approverUserId : null;
			Optional<AccountingPeriodEntity> latest =
				accountingPeriodJpaRepository.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId);
			LocalDate previousClosed = validateReopenPreconditions(latest, newClosedThroughDate);

			long nextSeq = latest.map(periodEntity -> periodEntity.getSequenceNo() + 1L).orElse(1L);
			AccountingPeriodEntity saved = accountingPeriodJpaRepository.saveAndFlush(
				new AccountingPeriodEntity(
					UUID.randomUUID(), tenantId, nextSeq, ACTION_REOPENED, newClosedThroughDate,
					previousClosed, reason.trim(), actorUserId, actorEmail.trim(), approvalMode, verifiedApproverId, now
				)
			);
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
				AuditEventCommand.AuditActor.of(actorUserId, actorEmail, actorRole),
				SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
				"ACCOUNTING_PERIOD_REOPENED", "ACCOUNTING_PERIOD", saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"newClosedThrough=" + newClosedThroughDate + ",previous=" + previousClosed
					+ ",seq=" + nextSeq + ",mode=" + approvalMode + ",approver=" + verifiedApproverId
			));
			publishPeriodChangedEvent(tenantId, nextSeq, ACTION_REOPENED, newClosedThroughDate, now);
			return AccountingPeriodEventView.from(saved);
		});
	}

	public ManualAdjustmentResultView createManualAdjustment(
		@NonNull UUID tenantId,
		@Nullable UUID actorUserId,
		@NonNull String actorEmail,
		@NonNull String actorRole,
		@NonNull CreateManualAdjustmentCommand command
	) {
		if (manualAdjustmentService == null) {
			throw new IllegalStateException("ManualAdjustmentService is not configured");
		}
		return manualAdjustmentService.createManualAdjustment(
			tenantId, new AuthenticatedActor(actorUserId, actorEmail, actorRole), command
		);
	}

	private void publishPeriodChangedEvent(
		UUID tenantId,
		long sequenceNo,
		String action,
		@Nullable LocalDate closedThroughDate,
		Instant occurredAt
	) {
		if (eventPublisher != null) {
			eventPublisher.publishEvent(
				new AccountingPeriodChangedEvent(tenantId, sequenceNo, action, closedThroughDate, occurredAt)
			);
		}
	}

	private void validateClosePreconditions(
		UUID tenantId,
		LocalDate closedThroughDate,
		@Nullable LocalDate previousClosed
	) {
		if (previousClosed != null && !closedThroughDate.isAfter(previousClosed)) {
			throw new IllegalStateException(
				"closedThroughDate (" + closedThroughDate + ") must be after current closed date (" + previousClosed + ")"
			);
		}
		long pendingBlockers = adjustmentRepository.countPendingPeriodCloseBlockers(tenantId, closedThroughDate);
		if (pendingBlockers > 0L) {
			throw new IllegalStateException(
				"Cannot close accounting period through " + closedThroughDate
					+ ": " + pendingBlockers + " unvouchered ledger entries or unresolved vouchers remain"
			);
		}
	}

	private static LocalDate validateReopenPreconditions(
		Optional<AccountingPeriodEntity> latest,
		@Nullable LocalDate newClosedThroughDate
	) {
		LocalDate previousClosed = latest.map(AccountingPeriodEntity::getClosedThroughDate).orElse(null);
		if (previousClosed == null) {
			throw new IllegalStateException("Accounting period is already fully open");
		}
		if (newClosedThroughDate != null && !newClosedThroughDate.isBefore(previousClosed)) {
			throw new IllegalStateException(
				"newClosedThroughDate (" + newClosedThroughDate + ") must be before current closed date (" + previousClosed + ")"
			);
		}
		return previousClosed;
	}

	public record CreateManualAdjustmentCommand(
		@NonNull UUID storeId,
		@NonNull LocalDate businessDate,
		@NonNull String debitAccountCode,
		@NonNull String debitAccountName,
		@NonNull String creditAccountCode,
		@NonNull String creditAccountName,
		long amountKrw,
		@NonNull String reason,
		@NonNull String idempotencyKey,
		@Nullable UUID approverUserId
	) {
		public CreateManualAdjustmentCommand {
			ContractGuards.requireMaxLength(debitAccountCode, 32, "debitAccountCode");
			ContractGuards.requireMaxLength(debitAccountName, 120, "debitAccountName");
			ContractGuards.requireMaxLength(creditAccountCode, 32, "creditAccountCode");
			ContractGuards.requireMaxLength(creditAccountName, 120, "creditAccountName");
			if (debitAccountCode.trim().equalsIgnoreCase(creditAccountCode.trim())) {
				throw new IllegalArgumentException("debitAccountCode and creditAccountCode must be different");
			}
			ContractGuards.requirePositive(amountKrw, "amountKrw");
			ContractGuards.requireMaxLength(reason, 400, "reason");
			ContractGuards.requireMaxLength(idempotencyKey, 96, "idempotencyKey");
		}
	}

	public record AccountingPeriodEventView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"CLOSED", "REOPENED"}) String action,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) LocalDate closedThroughDate,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) LocalDate previousClosedThroughDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actorEmail,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"SOLO_SELF_APPROVED", "DUAL_APPROVED"}) String approvalMode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt
	) {
		private static final Set<String> ALLOWED_ACTIONS = Set.of(ACTION_CLOSED, ACTION_REOPENED);
		private static final Set<String> ALLOWED_MODES = Set.of(MODE_SOLO, MODE_DUAL);

		public AccountingPeriodEventView {
			ContractGuards.requireAllowed(action, ALLOWED_ACTIONS, "action");
			if (ACTION_CLOSED.equals(action) && closedThroughDate == null) {
				throw new IllegalArgumentException("closedThroughDate is required when action is CLOSED");
			}
			ContractGuards.requireNonBlank(reason, "reason");
			ContractGuards.requireNonBlank(actorEmail, "actorEmail");
			ContractGuards.requireAllowed(approvalMode, ALLOWED_MODES, "approvalMode");
		}

		static AccountingPeriodEventView from(AccountingPeriodEntity entity) {
			return new AccountingPeriodEventView(
				entity.getId(),
				entity.getAction(),
				entity.getClosedThroughDate(),
				entity.getPreviousClosedThroughDate(),
				entity.getReason(),
				entity.getActorEmail(),
				entity.getApprovalMode(),
				OffsetDateTime.ofInstant(entity.getCreatedAt(), ZoneOffset.UTC)
			);
		}
	}

	public record AccountingPeriodStatusView(
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) LocalDate closedThroughDate,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean soloApprovalMode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"SOLO_SELF_APPROVED", "DUAL_APPROVED"}) String approvalMode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<AccountingPeriodEventView> recentEvents
	) {
		private static final Set<String> ALLOWED_MODES = Set.of(MODE_SOLO, MODE_DUAL);

		public AccountingPeriodStatusView {
			ContractGuards.requireAllowed(approvalMode, ALLOWED_MODES, "approvalMode");
			recentEvents = ContractGuards.immutableList(recentEvents, "recentEvents");
		}
	}

	public record ManualAdjustmentResultView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID ledgerEntryId,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID voucherId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID storeId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate businessDate,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long amountKrw,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"SOLO_SELF_APPROVED", "DUAL_APPROVED"}) String approvalMode,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean duplicateIgnored,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime postedAt
	) {
		private static final Set<String> ALLOWED_MODES = Set.of(MODE_SOLO, MODE_DUAL);

		public ManualAdjustmentResultView {
			ContractGuards.requirePositive(amountKrw, "amountKrw");
			ContractGuards.requireAllowed(approvalMode, ALLOWED_MODES, "approvalMode");
			ContractGuards.requireNonBlank(description, "description");
		}
	}
}
