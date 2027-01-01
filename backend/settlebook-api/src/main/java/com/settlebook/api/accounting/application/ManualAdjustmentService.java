// ---
// title: settlebook-api/accounting/application/ManualAdjustmentService
// description: '개방 영업일 수동 보정 복식부기 분개(ADJUSTMENT) 멱등 발행·일별 정산 투영 동기화·감사 기록을 전담하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2027-01-01'
// ---
// [왜] AccountingPeriodService가 회계 기간 마감/재개봉과 수동 보정 전표 발행을 함께 떠안던 618줄·12의존성 결합을
//   해소해 수동 보정의 멱등 충돌 검사·영업일 기준 규칙 해석·투영 동기화를 단일 책임 서비스로 분리해야 한다.
// [동작] 행 수준 보안 트랜잭션에서 회계 기간 공유 락과 보정 키 배타 락을 획득하고, 중복 재요청 시 금액·계정 일치를 검증하며,
//   신규 요청이면 개방 영업일 확인 후 원장·전표·아웃박스 및 daily_store_settlements 투영을 원자 반영한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest, SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 차변 1행·대변 1행 단일 보정 분개만 지원하며 복합 다행 보정은 다건 발행으로 처리한다.

package com.settlebook.api.accounting.application;

import com.settlebook.api.accounting.domain.ManualAdjustmentProjectionDelta;
import com.settlebook.api.accounting.infra.AccountingAdjustmentRepository;
import com.settlebook.api.accounting.infra.AccountingSettlementProjectionRepository;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerLineEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.event.OutboxFlushRequestedEvent;
import com.settlebook.api.settlement.application.TenantRuleSpecLoader;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.domain.AuthenticatedActor;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Dedicated application service for idempotent manual ADJUSTMENT ledger posting and projection synchronization.
 */
@Service
public class ManualAdjustmentService {

	private static final ZoneId KST_ZONE = ZoneId.of("Asia/Seoul");
	private static final int MAX_MANUAL_ADJUSTMENT_FUTURE_DAYS = 2;

	private final AccountingAdjustmentRepository adjustmentRepository;
	private final @Nullable AccountingSettlementProjectionRepository settlementProjectionRepository;
	private final AccountingPeriodJpaRepository accountingPeriodJpaRepository;
	private final TenantRuleSpecLoader ruleSpecLoader;
	private final AccountingApprovalPolicy approvalPolicy;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final SecurityAuditService securityAuditService;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;

	@Autowired
	public ManualAdjustmentService(
		ManualAdjustmentRepositories repositories,
		TenantRuleSpecLoader ruleSpecLoader,
		AccountingApprovalPolicy approvalPolicy,
		TenantTransactionExecutor tenantTransactionExecutor,
		SecurityAuditService securityAuditService,
		ApplicationEventPublisher eventPublisher,
		Clock clock
	) {
		this.adjustmentRepository = repositories.adjustmentRepository();
		this.settlementProjectionRepository = repositories.settlementProjectionRepository();
		this.accountingPeriodJpaRepository = repositories.accountingPeriodJpaRepository();
		this.ruleSpecLoader = ruleSpecLoader;
		this.approvalPolicy = approvalPolicy;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.securityAuditService = securityAuditService;
		this.eventPublisher = eventPublisher;
		this.clock = clock;
	}

	public AccountingPeriodService.ManualAdjustmentResultView createManualAdjustment(
		@NonNull UUID tenantId,
		@NonNull AuthenticatedActor actor,
		@NonNull AccountingPeriodService.CreateManualAdjustmentCommand command
	) {
		Instant now = clock.instant();
		LocalDate todayKst = LocalDate.ofInstant(now, KST_ZONE);
		ContractGuards.requireNotFarFutureBusinessDate(
			command.businessDate(), todayKst, MAX_MANUAL_ADJUSTMENT_FUTURE_DAYS, "businessDate"
		);
		ContractGuards.requireNonBlank(actor.label(), "actorEmail");

		ManualAdjustmentTxResult txResult = tenantTransactionExecutor.executeAsTenant(
			tenantId,
			() -> executeAdjustmentTransaction(tenantId, actor, command, now)
		);
		if (txResult.newlyCreated()) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
		return txResult.view();
	}

	private ManualAdjustmentTxResult executeAdjustmentTransaction(
		UUID tenantId,
		AuthenticatedActor actor,
		AccountingPeriodService.CreateManualAdjustmentCommand command,
		Instant now
	) {
		String ledgerIdempotencyKey = "ADJ:" + command.idempotencyKey().trim();
		tenantTransactionExecutor.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
		tenantTransactionExecutor.acquireAdvisoryXactLock("manual-adjustment:" + tenantId + ":" + ledgerIdempotencyKey);
		String approvalMode = approvalPolicy.resolveApprovalModeAndValidate(
			tenantId, actor.userId(), actor.role(), command.approverUserId()
		);

		Optional<LedgerEntryEntity> existing = adjustmentRepository.findExistingAdjustment(tenantId, ledgerIdempotencyKey);
		if (existing.isPresent()) {
			return buildDuplicateResult(tenantId, existing.get(), command, "VCH:" + ledgerIdempotencyKey, approvalMode);
		}
		return persistNewAdjustment(tenantId, actor, command, ledgerIdempotencyKey, approvalMode, now);
	}

	private ManualAdjustmentTxResult buildDuplicateResult(
		UUID tenantId,
		LedgerEntryEntity existingEntry,
		AccountingPeriodService.CreateManualAdjustmentCommand command,
		String voucherIdempotencyKey,
		String approvalMode
	) {
		verifyDuplicateAdjustmentMatchesCommand(existingEntry, command);
		UUID existingVoucherId = adjustmentRepository.findExistingVoucher(tenantId, voucherIdempotencyKey)
			.map(voucher -> voucher.getId())
			.orElse(null);
		return new ManualAdjustmentTxResult(
			new AccountingPeriodService.ManualAdjustmentResultView(
				existingEntry.getId().getId(),
				existingVoucherId,
				existingEntry.getStoreId(),
				existingEntry.getId().getBusinessDate(),
				existingEntry.getTotalDebitKrw(),
				approvalMode,
				true,
				existingEntry.getDescription(),
				OffsetDateTime.ofInstant(existingEntry.getPostedAt(), ZoneOffset.UTC)
			),
			false
		);
	}

	private ManualAdjustmentTxResult persistNewAdjustment(
		UUID tenantId,
		AuthenticatedActor actor,
		AccountingPeriodService.CreateManualAdjustmentCommand command,
		String ledgerIdempotencyKey,
		String approvalMode,
		Instant now
	) {
		AccountingPeriodJpaRepository.requireOpenBusinessDate(
			accountingPeriodJpaRepository, tenantId, command.businessDate(), "post manual adjustment"
		);
		adjustmentRepository.requireStoreOwnedByTenant(tenantId, command.storeId());

		Optional<TenantRuleSpecLoader.ResolvedTenantRule> resolvedRule =
			ruleSpecLoader.findEffectiveRuleForBusinessDateOrLatest(tenantId, command.businessDate());
		int ruleVersion = resolvedRule.map(TenantRuleSpecLoader.ResolvedTenantRule::version).orElse(1);
		SettlementRuleSpec.AccountCodeMapping accounts = resolvedRule
			.map(rule -> rule.spec().accounts())
			.orElseGet(SettlementRuleSpec.AccountCodeMapping::koreanStandardDefault);

		String boundedDescription = truncate(
			"[ADJUSTMENT|" + approvalMode + "|" + actor.label().trim() + "] " + command.reason().trim(),
			500
		);
		String boundedMemo = truncate(command.reason().trim(), 300);
		String debitCode = command.debitAccountCode().trim();
		String creditCode = command.creditAccountCode().trim();

		AccountingAdjustmentRepository.PersistedAdjustment persisted = adjustmentRepository.persistAdjustmentAtomically(
			new AccountingAdjustmentRepository.ManualAdjustmentPostCommand(
				tenantId,
				command.storeId(),
				command.businessDate(),
				ruleVersion,
				ledgerIdempotencyKey,
				new AccountingAdjustmentRepository.AccountLabel(debitCode, command.debitAccountName().trim()),
				new AccountingAdjustmentRepository.AccountLabel(creditCode, command.creditAccountName().trim()),
				command.amountKrw(),
				boundedDescription,
				boundedMemo,
				now
			)
		);
		syncProjectionIfAvailable(tenantId, command, debitCode, creditCode, accounts, now);
		recordAdjustmentAudit(tenantId, actor, persisted.ledgerEntryId(), command, approvalMode);
		return new ManualAdjustmentTxResult(
			new AccountingPeriodService.ManualAdjustmentResultView(
				persisted.ledgerEntryId(),
				persisted.voucherId(),
				command.storeId(),
				command.businessDate(),
				command.amountKrw(),
				approvalMode,
				false,
				boundedDescription,
				OffsetDateTime.ofInstant(now, ZoneOffset.UTC)
			),
			true
		);
	}

	private void syncProjectionIfAvailable(
		UUID tenantId,
		AccountingPeriodService.CreateManualAdjustmentCommand command,
		String debitCode,
		String creditCode,
		SettlementRuleSpec.AccountCodeMapping accounts,
		Instant now
	) {
		if (settlementProjectionRepository == null) {
			return;
		}
		var delta = ManualAdjustmentProjectionDelta.fromManualAdjustment(
			debitCode, creditCode, command.amountKrw(), accounts
		);
		settlementProjectionRepository.applyManualAdjustmentDelta(tenantId, command.storeId(), command.businessDate(), delta, now);
	}

	private void recordAdjustmentAudit(
		UUID tenantId,
		AuthenticatedActor actor,
		UUID ledgerEntryId,
		AccountingPeriodService.CreateManualAdjustmentCommand command,
		String approvalMode
	) {
		securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
			AuditEventCommand.AuditActor.of(actor.userId(), actor.label(), actor.role()),
			SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
			"MANUAL_ADJUSTMENT_POSTED",
			"LEDGER_ENTRY",
			ledgerEntryId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"businessDate=" + command.businessDate() + ",amountKrw=" + command.amountKrw() + ",mode=" + approvalMode
		));
	}

	private void verifyDuplicateAdjustmentMatchesCommand(
		LedgerEntryEntity existingEntry,
		AccountingPeriodService.CreateManualAdjustmentCommand incomingCommand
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
		if (!existingLines.isEmpty() && !matchesBothAccounts(existingLines, incomingCommand)) {
			throw new IllegalStateException(
				"Conflicting manual adjustment accounts reused existing idempotencyKey: "
					+ incomingCommand.idempotencyKey()
			);
		}
	}

	private static boolean matchesBothAccounts(
		List<LedgerLineEntity> existingLines,
		AccountingPeriodService.CreateManualAdjustmentCommand command
	) {
		return hasLineAccount(existingLines, EntrySide.DEBIT, command.debitAccountCode().trim())
			&& hasLineAccount(existingLines, EntrySide.CREDIT, command.creditAccountCode().trim());
	}

	private static boolean hasLineAccount(List<LedgerLineEntity> lines, EntrySide side, String expectedCode) {
		return lines.stream().anyMatch(
			line -> side.name().equals(line.getEntrySide()) && expectedCode.equals(line.getAccountCode())
		);
	}

	private static String truncate(String value, int maxLength) {
		return value.length() <= maxLength ? value : value.substring(0, maxLength);
	}

	private record ManualAdjustmentTxResult(
		AccountingPeriodService.ManualAdjustmentResultView view,
		boolean newlyCreated
	) {
	}
}
