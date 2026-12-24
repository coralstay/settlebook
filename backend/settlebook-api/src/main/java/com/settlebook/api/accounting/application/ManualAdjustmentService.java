// ---
// title: settlebook-api/accounting/application/ManualAdjustmentService
// description: '개방 영업일 수동 보정 복식부기 분개(ADJUSTMENT) 멱등 발행·일별 정산 투영 동기화·감사 기록을 전담하는 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] AccountingPeriodService가 회계 기간 마감/재개봉과 수동 보정 전표 발행을 함께 떠안던 618줄·12의존성 결합을
//   해소해 수동 보정의 멱등 충돌 검사·영업일 기준 규칙 해석·투영 동기화를 단일 책임 서비스로 분리해야 한다.
// [동작] 행 수준 보안 트랜잭션에서 회계 기간 공유 락과 보정 키 배타 락을 획득하고, 중복 재요청 시 금액·계정 일치를 검증하며,
//   신규 요청이면 개방 영업일 확인 후 원장·전표·아웃박스 및 daily_store_settlements 투영을 원자 반영한다.
// [확인] AccountingPeriodAndExternalReconIntegrationTest, SettlementIntegrityRegressionTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 차변 1행·대변 1행 단일 보정 분개만 지원하며 복합 다행 보정은 다건 발행으로 처리한다.

package com.settlebook.api.accounting.application;

import com.settlebook.api.accounting.infra.AccountingAdjustmentRepository;
import com.settlebook.api.accounting.infra.AccountingSettlementProjectionRepository;
import com.settlebook.api.audit.application.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerLineEntity;
import com.settlebook.api.domain.settlement.AccountingPeriodJpaRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.OutboxFlushRequestedEvent;
import com.settlebook.api.settlement.application.TenantRuleSpecLoader;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.AuthenticatedActor;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Dedicated application service for idempotent manual ADJUSTMENT ledger posting and projection synchronization.
 */
@Service
@RequiredArgsConstructor
public class ManualAdjustmentService {

	private final AccountingAdjustmentRepository adjustmentRepository;
	private final @Nullable AccountingSettlementProjectionRepository settlementProjectionRepository;
	private final AccountingPeriodJpaRepository accountingPeriodJpaRepository;
	private final TenantRuleSpecLoader ruleSpecLoader;
	private final AccountingApprovalPolicy approvalPolicy;
	private final TenantTransactionExecutor tenantTx;
	private final SecurityAuditService securityAuditService;
	private final ApplicationEventPublisher eventPublisher;
	private final Clock clock;

	public AccountingPeriodService.ManualAdjustmentResultView createManualAdjustment(
		@NonNull UUID tenantId,
		@NonNull AuthenticatedActor actor,
		@NonNull AccountingPeriodService.CreateManualAdjustmentCommand cmd
	) {
		ContractGuards.requireBusinessDateWindow(cmd.businessDate(), "businessDate");
		ContractGuards.requireNonBlank(actor.label(), "actorEmail");
		Instant now = clock.instant();

		ManualAdjustmentTxResult txResult = tenantTx.executeAsTenant(
			tenantId,
			() -> executeAdjustmentTransaction(tenantId, actor, cmd, now)
		);
		if (txResult.newlyCreated()) {
			eventPublisher.publishEvent(new OutboxFlushRequestedEvent(tenantId));
		}
		return txResult.view();
	}

	private ManualAdjustmentTxResult executeAdjustmentTransaction(
		UUID tenantId,
		AuthenticatedActor actor,
		AccountingPeriodService.CreateManualAdjustmentCommand cmd,
		Instant now
	) {
		String ledgerIdemKey = "ADJ:" + cmd.idempotencyKey().trim();
		tenantTx.acquireSharedAdvisoryXactLock("accounting-period:" + tenantId);
		tenantTx.acquireAdvisoryXactLock("manual-adjustment:" + tenantId + ":" + ledgerIdemKey);
		String approvalMode = approvalPolicy.resolveApprovalModeAndValidate(
			tenantId, actor.userId(), actor.role(), cmd.approverUserId()
		);

		Optional<LedgerEntryEntity> existing = adjustmentRepository.findExistingAdjustment(tenantId, ledgerIdemKey);
		if (existing.isPresent()) {
			return buildDuplicateResult(tenantId, existing.get(), cmd, "VCH:" + ledgerIdemKey, approvalMode);
		}
		return persistNewAdjustment(tenantId, actor, cmd, ledgerIdemKey, approvalMode, now);
	}

	private ManualAdjustmentTxResult buildDuplicateResult(
		UUID tenantId,
		LedgerEntryEntity existingEntry,
		AccountingPeriodService.CreateManualAdjustmentCommand cmd,
		String voucherIdemKey,
		String approvalMode
	) {
		verifyDuplicateAdjustmentMatchesCommand(existingEntry, cmd);
		UUID existingVoucherId = adjustmentRepository.findExistingVoucher(tenantId, voucherIdemKey)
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
		AccountingPeriodService.CreateManualAdjustmentCommand cmd,
		String ledgerIdemKey,
		String approvalMode,
		Instant now
	) {
		AccountingPeriodJpaRepository.requireOpenBusinessDate(
			accountingPeriodJpaRepository, tenantId, cmd.businessDate(), "post manual adjustment"
		);
		adjustmentRepository.requireStoreOwnedByTenant(tenantId, cmd.storeId());

		Optional<TenantRuleSpecLoader.ResolvedTenantRule> resolvedRule =
			ruleSpecLoader.findEffectiveRuleForBusinessDateOrLatest(tenantId, cmd.businessDate());
		int ruleVersion = resolvedRule.map(TenantRuleSpecLoader.ResolvedTenantRule::version).orElse(1);
		SettlementRuleSpec.AccountCodeMapping accounts = resolvedRule
			.map(rule -> rule.spec().accounts())
			.orElseGet(SettlementRuleSpec.AccountCodeMapping::koreanStandardDefault);

		String boundedDesc = truncate("[ADJUSTMENT|" + approvalMode + "|" + actor.label().trim() + "] " + cmd.reason().trim(), 500);
		String boundedMemo = truncate(cmd.reason().trim(), 300);
		String debitCode = cmd.debitAccountCode().trim();
		String creditCode = cmd.creditAccountCode().trim();

		AccountingAdjustmentRepository.PersistedAdjustment persisted = adjustmentRepository.persistAdjustmentAtomically(
			new AccountingAdjustmentRepository.ManualAdjustmentPostCommand(
				tenantId,
				cmd.storeId(),
				cmd.businessDate(),
				ruleVersion,
				ledgerIdemKey,
				new AccountingAdjustmentRepository.AccountLabel(debitCode, cmd.debitAccountName().trim()),
				new AccountingAdjustmentRepository.AccountLabel(creditCode, cmd.creditAccountName().trim()),
				cmd.amountKrw(),
				boundedDesc,
				boundedMemo,
				now
			)
		);
		syncProjectionIfAvailable(tenantId, cmd, debitCode, creditCode, accounts, now);
		recordAdjustmentAudit(tenantId, actor, persisted.ledgerEntryId(), cmd, approvalMode);
		return new ManualAdjustmentTxResult(
			new AccountingPeriodService.ManualAdjustmentResultView(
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
	}

	private void syncProjectionIfAvailable(
		UUID tenantId,
		AccountingPeriodService.CreateManualAdjustmentCommand cmd,
		String debitCode,
		String creditCode,
		SettlementRuleSpec.AccountCodeMapping accounts,
		Instant now
	) {
		if (settlementProjectionRepository == null) {
			return;
		}
		var delta = AccountingSettlementProjectionRepository.ManualAdjustmentProjectionDelta.fromManualAdjustment(
			debitCode, creditCode, cmd.amountKrw(), accounts
		);
		settlementProjectionRepository.applyManualAdjustmentDelta(tenantId, cmd.storeId(), cmd.businessDate(), delta, now);
	}

	private void recordAdjustmentAudit(
		UUID tenantId,
		AuthenticatedActor actor,
		UUID ledgerEntryId,
		AccountingPeriodService.CreateManualAdjustmentCommand cmd,
		String approvalMode
	) {
		securityAuditService.recordWithinTenantTransaction(tenantId, AuditEventCommand.withActor(
			AuditEventCommand.AuditActor.of(actor.userId(), actor.label(), actor.role()),
			SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
			"MANUAL_ADJUSTMENT_POSTED",
			"LEDGER_ENTRY",
			ledgerEntryId.toString(),
			SecurityAuditService.OUTCOME_SUCCESS,
			"businessDate=" + cmd.businessDate() + ",amountKrw=" + cmd.amountKrw() + ",mode=" + approvalMode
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
		AccountingPeriodService.CreateManualAdjustmentCommand cmd
	) {
		return hasLineAccount(existingLines, EntrySide.DEBIT, cmd.debitAccountCode().trim())
			&& hasLineAccount(existingLines, EntrySide.CREDIT, cmd.creditAccountCode().trim());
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
