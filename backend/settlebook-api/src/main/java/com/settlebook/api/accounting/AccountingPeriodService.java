// ---
// title: settlebook-api/accounting/AccountingPeriodService
// description: '회계 기간 마감 잠금·해제 감사 원장 관리와 단독 운영자 수동 보정 전표(ADJUSTMENT) 발행을 조율하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-23'
// ---
// [왜] 마감된 영업일의 과거 원장·대사 집계가 변조되지 않도록 기간 잠금과 변경 감사 이력을 제공하고,
//   1인 운영자 환경에서도 필수 사유·불변 감사 기록으로 수동 보정 전표(ADJUSTMENT)를 안전하게 발행해야 한다.
// [동작] accounting_periods 추가 전용 테이블로 마감/해제 상태를 관리하고, OpenFeature 플래그
//   (settlement_adjustment_require_dual_approval, 기본 false = SOLO_SELF_APPROVED)에 따라 승인 모드를 판정하며,
//   개방 영업일 검증 후 불변 원장 2행·전표·아웃박스를 원자 저장하고 OutboxFlushRequestedEvent를 발행한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 2인 승인(DUAL_APPROVED) 모드는 다인 조직 전환 시 OpenFeature 플래그를 true로 켜고 별도 승인자 ID를 전달해 활성화한다.

package com.settlebook.api.accounting;

import com.settlebook.api.audit.AuditEventCommand;
import com.settlebook.api.audit.SecurityAuditService;
import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerLineEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantSettlementRuleEntity;
import com.settlebook.api.domain.tenant.TenantSettlementRuleRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.feature.FeatureFlagDefinition;
import com.settlebook.api.feature.FeatureFlagService;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.OutboxFlushRequestedEvent;
import com.settlebook.api.settlement.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Application service managing immutable accounting period close/reopen audit trails
 * and open-period manual ADJUSTMENT double-entry posting (solo-admin immediate mode by default).
 */
@Service
public class AccountingPeriodService {

	public static final String ACTION_CLOSED = "CLOSED";
	public static final String ACTION_REOPENED = "REOPENED";
	public static final String MODE_SOLO = "SOLO_SELF_APPROVED";
	public static final String MODE_DUAL = "DUAL_APPROVED";

	private final AccountingPeriodJpaRepository accountingPeriodJpaRepository;
	private final AccountingAdjustmentRepository adjustmentRepository;
	private final @Nullable AccountingSettlementProjectionRepository settlementProjectionRepository;
	private final StoreRepository storeRepository;
	private final TenantSettlementRuleRepository ruleRepository;
	private final UserRepository userRepository;
	private final TenantTransactionExecutor tenantTx;
	private final FeatureFlagService featureFlagService;
	private final SecurityAuditService securityAuditService;
	private final ApplicationEventPublisher eventPublisher;
	private final ObjectMapper objectMapper;
	private final Clock clock;

	public AccountingPeriodService(
		AccountingPeriodJpaRepository accountingPeriodJpaRepository,
		AccountingAdjustmentRepository adjustmentRepository,
		StoreRepository storeRepository,
		TenantSettlementRuleRepository ruleRepository,
		UserRepository userRepository,
		TenantTransactionExecutor tenantTx,
		FeatureFlagService featureFlagService,
		SecurityAuditService securityAuditService,
		ApplicationEventPublisher eventPublisher,
		Clock clock
	) {
		this(
			accountingPeriodJpaRepository,
			adjustmentRepository,
			null,
			storeRepository,
			ruleRepository,
			userRepository,
			tenantTx,
			featureFlagService,
			securityAuditService,
			eventPublisher,
			new ObjectMapper(),
			clock
		);
	}

	@Autowired
	public AccountingPeriodService(
		AccountingPeriodJpaRepository accountingPeriodJpaRepository,
		AccountingAdjustmentRepository adjustmentRepository,
		@Nullable AccountingSettlementProjectionRepository settlementProjectionRepository,
		StoreRepository storeRepository,
		TenantSettlementRuleRepository ruleRepository,
		UserRepository userRepository,
		TenantTransactionExecutor tenantTx,
		FeatureFlagService featureFlagService,
		SecurityAuditService securityAuditService,
		ApplicationEventPublisher eventPublisher,
		ObjectMapper objectMapper,
		Clock clock
	) {
		this.accountingPeriodJpaRepository = accountingPeriodJpaRepository;
		this.adjustmentRepository = adjustmentRepository;
		this.settlementProjectionRepository = settlementProjectionRepository;
		this.storeRepository = storeRepository;
		this.ruleRepository = ruleRepository;
		this.userRepository = userRepository;
		this.tenantTx = tenantTx;
		this.featureFlagService = featureFlagService;
		this.securityAuditService = securityAuditService;
		this.eventPublisher = eventPublisher;
		this.objectMapper = objectMapper;
		this.clock = clock;
	}

	public AccountingPeriodStatusView getPeriodStatus(@NonNull UUID tenantId, @NonNull String actorRole) {
		boolean dualApprovalRequired = isDualApprovalRequired(tenantId, actorRole);
		return tenantTx.executeAsTenantReadOnly(tenantId, () -> {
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
		ContractGuards.requireNonBlank(reason, "reason");
		ContractGuards.requireMaxLength(reason, 500, "reason");
		ContractGuards.requireNonBlank(actorEmail, "actorEmail");
		// Period close is a one-way protective lock without a second approver; never label a null-approver row DUAL_APPROVED.
		String approvalMode = MODE_SOLO;

		return tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("accounting-period:" + tenantId);
			Instant now = clock.instant();
			Optional<AccountingPeriodEntity> latest =
				accountingPeriodJpaRepository.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId);
			LocalDate previousClosed = latest.map(AccountingPeriodEntity::getClosedThroughDate).orElse(null);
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
			long nextSeq = latest.map(e -> e.getSequenceNo() + 1L).orElse(1L);
			AccountingPeriodEntity saved = accountingPeriodJpaRepository.saveAndFlush(
				new AccountingPeriodEntity(
					UUID.randomUUID(),
					tenantId,
					nextSeq,
					ACTION_CLOSED,
					closedThroughDate,
					previousClosed,
					reason.trim(),
					actorUserId,
					actorEmail.trim(),
					approvalMode,
					null,
					now
				)
			);
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
				actorUserId,
				actorEmail,
				actorRole,
				SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
				"ACCOUNTING_PERIOD_CLOSED",
				"ACCOUNTING_PERIOD",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"closedThrough=" + closedThroughDate + ",previous=" + previousClosed + ",seq=" + nextSeq + ",mode=" + approvalMode
			));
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
		ContractGuards.requireNonBlank(reason, "reason");
		ContractGuards.requireMaxLength(reason, 500, "reason");
		ContractGuards.requireNonBlank(actorEmail, "actorEmail");

		return tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireAdvisoryXactLock("accounting-period:" + tenantId);
			Instant now = clock.instant();
			String approvalMode = resolveApprovalModeAndValidate(tenantId, actorUserId, actorRole, approverUserId);
			UUID verifiedApproverId = MODE_DUAL.equals(approvalMode) ? approverUserId : null;
			Optional<AccountingPeriodEntity> latest =
				accountingPeriodJpaRepository.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId);
			LocalDate previousClosed = latest.map(AccountingPeriodEntity::getClosedThroughDate).orElse(null);
			if (previousClosed == null) {
				throw new IllegalStateException("Accounting period is already fully open");
			}
			if (newClosedThroughDate != null && !newClosedThroughDate.isBefore(previousClosed)) {
				throw new IllegalStateException(
					"newClosedThroughDate (" + newClosedThroughDate + ") must be before current closed date (" + previousClosed + ")"
				);
			}
			long nextSeq = latest.map(e -> e.getSequenceNo() + 1L).orElse(1L);
			AccountingPeriodEntity saved = accountingPeriodJpaRepository.saveAndFlush(
				new AccountingPeriodEntity(
					UUID.randomUUID(),
					tenantId,
					nextSeq,
					ACTION_REOPENED,
					newClosedThroughDate,
					previousClosed,
					reason.trim(),
					actorUserId,
					actorEmail.trim(),
					approvalMode,
					verifiedApproverId,
					now
				)
			);
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
				actorUserId,
				actorEmail,
				actorRole,
				SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
				"ACCOUNTING_PERIOD_REOPENED",
				"ACCOUNTING_PERIOD",
				saved.getId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"newClosedThrough=" + newClosedThroughDate + ",previous=" + previousClosed
					+ ",seq=" + nextSeq + ",mode=" + approvalMode + ",approver=" + verifiedApproverId
			));
			return AccountingPeriodEventView.from(saved);
		});
	}

	public ManualAdjustmentResultView createManualAdjustment(
		@NonNull UUID tenantId,
		@Nullable UUID actorUserId,
		@NonNull String actorEmail,
		@NonNull String actorRole,
		@NonNull CreateManualAdjustmentCommand cmd
	) {
		ContractGuards.requireBusinessDateWindow(cmd.businessDate(), "businessDate");
		ContractGuards.requireNonBlank(actorEmail, "actorEmail");
		Instant now = clock.instant();
		String ledgerIdemKey = "ADJ:" + cmd.idempotencyKey().trim();
		String voucherIdemKey = "VCH:" + ledgerIdemKey;

		ManualAdjustmentTxResult txResult = tenantTx.executeAsTenant(tenantId, () -> {
			tenantTx.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
			tenantTx.acquireAdvisoryXactLock("manual-adjustment:" + tenantId + ":" + ledgerIdemKey);
			String approvalMode = resolveApprovalModeAndValidate(tenantId, actorUserId, actorRole, cmd.approverUserId());

			Optional<LedgerEntryEntity> existing = adjustmentRepository.findExistingAdjustment(tenantId, ledgerIdemKey);
			if (existing.isPresent()) {
				LedgerEntryEntity entry = existing.get();
				verifyDuplicateAdjustmentMatchesCommand(entry, cmd);
				UUID existingVoucherId = adjustmentRepository.findExistingVoucher(tenantId, voucherIdemKey)
					.map(voucher -> voucher.getId())
					.orElse(null);
				return new ManualAdjustmentTxResult(
					new ManualAdjustmentResultView(
						entry.getId().getId(),
						existingVoucherId,
						entry.getStoreId(),
						entry.getId().getBusinessDate(),
						entry.getTotalDebitKrw(),
						approvalMode,
						true,
						entry.getDescription(),
						OffsetDateTime.ofInstant(entry.getPostedAt(), ZoneOffset.UTC)
					),
					false
				);
			}

			LocalDate closedThrough = resolveClosedThroughDate(tenantId);
			if (closedThrough != null && !cmd.businessDate().isAfter(closedThrough)) {
				throw new IllegalStateException(
					"Cannot post manual adjustment into closed accounting period through " + closedThrough
				);
			}

			storeRepository.findById(cmd.storeId())
				.filter(store -> tenantId.equals(store.getTenantId()))
				.orElseThrow(() -> new NoSuchElementException("Store not found under tenant: " + cmd.storeId()));

			Instant ruleLookupInstant = cmd.businessDate()
				.atTime(12, 0)
				.atZone(SettlementCalculationEngine.KOREA_ZONE)
				.toInstant();
			Optional<TenantSettlementRuleEntity> effectiveRule = ruleRepository.findEffectiveRule(tenantId, ruleLookupInstant)
				.or(() -> ruleRepository.findTopByTenantIdOrderByVersionDesc(tenantId));
			int ruleVersion = effectiveRule.map(TenantSettlementRuleEntity::getVersion).orElse(1);
			SettlementRuleSpec.AccountCodeMapping accounts = effectiveRule
				.map(this::parseAccountMappingOrDefault)
				.orElseGet(SettlementRuleSpec.AccountCodeMapping::koreanStandardDefault);

			String rawDesc = "[ADJUSTMENT|" + approvalMode + "|" + actorEmail.trim() + "] " + cmd.reason().trim();
			String boundedDesc = rawDesc.length() > 500 ? rawDesc.substring(0, 500) : rawDesc;
			String boundedMemo = cmd.reason().trim().length() > 300
				? cmd.reason().trim().substring(0, 300)
				: cmd.reason().trim();
			String trimmedDebitCode = cmd.debitAccountCode().trim();
			String trimmedCreditCode = cmd.creditAccountCode().trim();

			AccountingAdjustmentRepository.PersistedAdjustment persisted = adjustmentRepository.persistAdjustmentAtomically(
				tenantId,
				cmd.storeId(),
				cmd.businessDate(),
				ruleVersion,
				ledgerIdemKey,
				trimmedDebitCode,
				cmd.debitAccountName().trim(),
				trimmedCreditCode,
				cmd.creditAccountName().trim(),
				cmd.amountKrw(),
				boundedDesc,
				boundedMemo,
				now
			);
			if (settlementProjectionRepository != null) {
				settlementProjectionRepository.applyManualAdjustmentDelta(
					tenantId,
					cmd.storeId(),
					cmd.businessDate(),
					trimmedDebitCode,
					trimmedCreditCode,
					cmd.amountKrw(),
					accounts,
					now
				);
			}
			securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
				actorUserId,
				actorEmail,
				actorRole,
				SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
				"MANUAL_ADJUSTMENT_POSTED",
				"LEDGER_ENTRY",
				persisted.ledgerEntryId().toString(),
				SecurityAuditService.OUTCOME_SUCCESS,
				"businessDate=" + cmd.businessDate() + ",amountKrw=" + cmd.amountKrw() + ",mode=" + approvalMode
			));
			return new ManualAdjustmentTxResult(
				new ManualAdjustmentResultView(
					persisted.ledgerEntryId(),
					persisted.voucherId(),
					cmd.storeId(),
					cmd.businessDate(),
					cmd.amountKrw(),
					approvalMode,
					false,
					boundedDesc,
					OffsetDateTime.ofInstant(now, ZoneOffset.UTC)
				),
				true
			);
		});

		if (txResult.newlyCreated()) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
		return txResult.view();
	}

	private void verifyDuplicateAdjustmentMatchesCommand(
		LedgerEntryEntity existingEntry,
		CreateManualAdjustmentCommand incomingCommand
	) {
		boolean coreMatches = existingEntry.getStoreId().equals(incomingCommand.storeId())
			&& existingEntry.getId().getBusinessDate().equals(incomingCommand.businessDate())
			&& existingEntry.getTotalDebitKrw() == incomingCommand.amountKrw();
		if (!coreMatches) {
			throw new IllegalStateException(
				"Conflicting manual adjustment parameters reused existing idempotencyKey: "
					+ incomingCommand.idempotencyKey()
			);
		}
		List<LedgerLineEntity> existingLines = adjustmentRepository.findEntryLines(
			existingEntry.getId().getId(),
			existingEntry.getId().getBusinessDate()
		);
		if (!existingLines.isEmpty()) {
			boolean debitMatched = existingLines.stream().anyMatch(
				line -> EntrySide.DEBIT.name().equals(line.getEntrySide())
					&& incomingCommand.debitAccountCode().trim().equals(line.getAccountCode())
			);
			boolean creditMatched = existingLines.stream().anyMatch(
				line -> EntrySide.CREDIT.name().equals(line.getEntrySide())
					&& incomingCommand.creditAccountCode().trim().equals(line.getAccountCode())
			);
			if (!debitMatched || !creditMatched) {
				throw new IllegalStateException(
					"Conflicting manual adjustment accounts reused existing idempotencyKey: "
						+ incomingCommand.idempotencyKey()
				);
			}
		}
	}

	private SettlementRuleSpec.AccountCodeMapping parseAccountMappingOrDefault(TenantSettlementRuleEntity ruleEntity) {
		try {
			return objectMapper.readValue(ruleEntity.getRuleSpec(), SettlementRuleSpec.class).accounts();
		} catch (JacksonException ignored) {
			return SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault();
		}
	}

	private @Nullable LocalDate resolveClosedThroughDate(UUID tenantId) {
		return accountingPeriodJpaRepository
			.findTopByTenantIdOrderBySequenceNoDescCreatedAtDescIdDesc(tenantId)
			.map(AccountingPeriodEntity::getClosedThroughDate)
			.orElse(null);
	}

	private boolean isDualApprovalRequired(UUID tenantId, String actorRole) {
		return Boolean.TRUE.equals(
			featureFlagService.evaluateBooleanDetails(
				FeatureFlagDefinition.DUAL_APPROVAL_ADJUSTMENT_FLAG_KEY,
				tenantId,
				actorRole,
				false
			).getValue()
		);
	}

	private String resolveApprovalModeAndValidate(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorRole,
		@Nullable UUID approverUserId
	) {
		if (!isDualApprovalRequired(tenantId, actorRole)) {
			return MODE_SOLO;
		}
		if (approverUserId == null || (actorUserId != null && approverUserId.equals(actorUserId))) {
			throw new IllegalStateException(
				"Dual approval policy requires a distinct approverUserId different from the requesting user"
			);
		}
		UserEntity approver = userRepository.findByIdAndTenantId(approverUserId, tenantId)
			.orElseThrow(() -> new IllegalStateException(
				"Dual approval requires an existing approver belonging to the same tenant: " + approverUserId
			));
		if (!approver.isEnabled()) {
			throw new IllegalStateException("Dual approval approver account is disabled: " + approverUserId);
		}
		if (!"TENANT_ADMIN".equals(approver.getRole()) && !"SUPER_ADMIN".equals(approver.getRole())) {
			throw new IllegalStateException(
				"Dual approval approver must hold TENANT_ADMIN or SUPER_ADMIN role: " + approverUserId
			);
		}
		return MODE_DUAL;
	}

	private record ManualAdjustmentTxResult(ManualAdjustmentResultView view, boolean newlyCreated) {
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
			ContractGuards.requireNonBlank(debitAccountCode, "debitAccountCode");
			ContractGuards.requireMaxLength(debitAccountCode, 32, "debitAccountCode");
			ContractGuards.requireNonBlank(debitAccountName, "debitAccountName");
			ContractGuards.requireMaxLength(debitAccountName, 120, "debitAccountName");
			ContractGuards.requireNonBlank(creditAccountCode, "creditAccountCode");
			ContractGuards.requireMaxLength(creditAccountCode, 32, "creditAccountCode");
			ContractGuards.requireNonBlank(creditAccountName, "creditAccountName");
			ContractGuards.requireMaxLength(creditAccountName, 120, "creditAccountName");
			if (debitAccountCode.trim().equalsIgnoreCase(creditAccountCode.trim())) {
				throw new IllegalArgumentException("debitAccountCode and creditAccountCode must be different");
			}
			if (amountKrw <= 0L) {
				throw new IllegalArgumentException("amountKrw must be positive");
			}
			ContractGuards.requireNonBlank(reason, "reason");
			ContractGuards.requireMaxLength(reason, 400, "reason");
			ContractGuards.requireNonBlank(idempotencyKey, "idempotencyKey");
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
			if (amountKrw <= 0L) {
				throw new IllegalArgumentException("amountKrw must be positive");
			}
			ContractGuards.requireAllowed(approvalMode, ALLOWED_MODES, "approvalMode");
			ContractGuards.requireNonBlank(description, "description");
		}
	}
}
