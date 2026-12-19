// ---
// title: settlebook-api/voucher/VoucherRepository
// description: 'AccountingVoucher 단건 복원·상태 전이는 Spring Data JPA로, 다건 조인 조회·배치 재처리 ID 선택은 jOOQ로 분리한 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-19'
// ---
// [왜] DDD(AccountingVoucher 도메인 규칙 보호) + JPA(단건 상태/비관적 잠금/트랜잭션) + jOOQ(다건 조인·집합 조회)
//   책임 분리를 강제하고 VoucherDispatchService를 영속 세부 구현에서 격리한다.
// [동작] findForDispatch와 saveState는 AccountingVoucherJpaRepository·LedgerEntryRepository·LedgerLineRepository(JPA)로
//   단건 애그리거트와 SENT 덮어쓰기 방지 잠금을 처리하고, listViews와 findReplayableVoucherIds는 jOOQ로 조회한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 본 어댑터를 호출해야 한다.

package com.settlebook.api.voucher;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;

import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerEntryId;
import com.settlebook.api.domain.ledger.LedgerEntryRepository;
import com.settlebook.api.domain.ledger.LedgerLineRepository;
import com.settlebook.api.domain.voucher.AccountingVoucherEntity;
import com.settlebook.api.domain.voucher.AccountingVoucherJpaRepository;
import com.settlebook.api.kernel.VoucherStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal persistence adapter splitting single-aggregate AccountingVoucher state transitions (JPA)
 * from multi-table voucher list views and batch replay queries (jOOQ).
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class VoucherRepository {

	private final AccountingVoucherJpaRepository voucherJpaRepository;
	private final LedgerEntryRepository ledgerEntryRepository;
	private final LedgerLineRepository ledgerLineRepository;
	private final DSLContext dsl;
	Optional<VoucherDispatchBundle> findForDispatch(UUID tenantId, UUID voucherId) {
		Optional<AccountingVoucherEntity> maybeVoucher = voucherJpaRepository.findById(voucherId);
		if (maybeVoucher.isEmpty()) {
			return Optional.empty();
		}
		AccountingVoucherEntity row = maybeVoucher.get();

		AccountingVoucher voucher = AccountingVoucher.reconstitute(
			row.getId(),
			row.getTenantId(),
			row.getBusinessDate(),
			row.getLedgerEntryId(),
			row.getIdempotencyKey(),
			row.getErpProvider(),
			VoucherStatus.fromCode(row.getStatus()),
			row.getExternalVoucherNo(),
			row.getAttemptCount(),
			row.getLastError(),
			row.getSentAt() == null ? null : OffsetDateTime.ofInstant(row.getSentAt(), ZoneOffset.UTC),
			OffsetDateTime.ofInstant(row.getUpdatedAt(), ZoneOffset.UTC)
		);

		Optional<LedgerEntryEntity> maybeEntry = ledgerEntryRepository.findById(
			new LedgerEntryId(voucher.ledgerEntryId(), voucher.businessDate())
		);
		if (maybeEntry.isEmpty()) {
			return Optional.empty();
		}
		LedgerEntryEntity entry = maybeEntry.get();

		List<AccountingErpClient.ErpVoucherLine> lines = ledgerLineRepository
			.findByLedgerEntryIdAndIdBusinessDateOrderByLineNoAsc(
				entry.getId().getId(),
				entry.getId().getBusinessDate()
			)
			.stream()
			.map(line -> new AccountingErpClient.ErpVoucherLine(
				line.getEntrySide(),
				line.getAccountCode(),
				line.getAccountName(),
				line.getAmountKrw(),
				line.getMemo()
			))
			.toList();

		var request = new AccountingErpClient.ErpVoucherRequest(
			tenantId,
			voucher.idempotencyKey(),
			voucher.businessDate(),
			entry.getEntryType(),
			entry.getDescription(),
			lines
		);
		return Optional.of(new VoucherDispatchBundle(voucher, request));
	}

	Optional<AccountingVoucher> findByIdForUpdate(UUID voucherId) {
		return voucherJpaRepository.findForUpdateById(voucherId)
			.map(row -> AccountingVoucher.reconstitute(
				row.getId(),
				row.getTenantId(),
				row.getBusinessDate(),
				row.getLedgerEntryId(),
				row.getIdempotencyKey(),
				row.getErpProvider(),
				VoucherStatus.fromCode(row.getStatus()),
				row.getExternalVoucherNo(),
				row.getAttemptCount(),
				row.getLastError(),
				row.getSentAt() == null ? null : OffsetDateTime.ofInstant(row.getSentAt(), ZoneOffset.UTC),
				OffsetDateTime.ofInstant(row.getUpdatedAt(), ZoneOffset.UTC)
			));
	}

	void saveState(AccountingVoucher voucher) {
		// Pessimistic row lock + SENT guard via JPA prevents stale concurrent failure overwriting an already SENT voucher
		voucherJpaRepository.findForUpdateById(voucher.id()).ifPresent(entity -> {
			if (!VoucherStatus.SENT.name().equals(entity.getStatus())) {
				entity.applyDomainState(
					voucher.status().name(),
					voucher.externalVoucherNo(),
					voucher.attemptCount(),
					voucher.lastError(),
					voucher.sentAt() == null ? null : voucher.sentAt().toInstant(),
					voucher.updatedAt().toInstant()
				);
				voucherJpaRepository.saveAndFlush(entity);
			}
		});
	}

	List<UUID> findReplayableVoucherIds(int limit, OffsetDateTime stalePendingBefore) {
		return dsl.select(ACCOUNTING_VOUCHERS.ID)
			.from(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.STATUS.in(
				VoucherStatus.FAILED.name(),
				VoucherStatus.DEAD_LETTER.name()
			).or(ACCOUNTING_VOUCHERS.STATUS.eq(VoucherStatus.PENDING.name())
				.and(ACCOUNTING_VOUCHERS.CREATED_AT.le(stalePendingBefore))))
			.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.asc())
			.limit(limit)
			.fetch(ACCOUNTING_VOUCHERS.ID);
	}

	List<VoucherDispatchService.VoucherView> listViews(VoucherStatus statusFilter, LocalDate businessDate) {
		var query = dsl.select(
				ACCOUNTING_VOUCHERS.ID,
				ACCOUNTING_VOUCHERS.BUSINESS_DATE,
				ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID,
				ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY,
				ACCOUNTING_VOUCHERS.ERP_PROVIDER,
				ACCOUNTING_VOUCHERS.STATUS,
				ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO,
				ACCOUNTING_VOUCHERS.ATTEMPT_COUNT,
				ACCOUNTING_VOUCHERS.LAST_ERROR,
				ACCOUNTING_VOUCHERS.SENT_AT,
				LEDGER_ENTRIES.ENTRY_TYPE,
				LEDGER_ENTRIES.TOTAL_DEBIT_KRW
			)
			.from(ACCOUNTING_VOUCHERS)
			.join(LEDGER_ENTRIES)
			.on(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
				.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			.where(DSL.trueCondition());

		if (statusFilter != null) {
			query = query.and(ACCOUNTING_VOUCHERS.STATUS.eq(statusFilter.name()));
		}
		if (businessDate != null) {
			query = query.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(businessDate));
		}

		return query.orderBy(ACCOUNTING_VOUCHERS.CREATED_AT.desc())
			.limit(200)
			.fetch(r -> new VoucherDispatchService.VoucherView(
				r.get(ACCOUNTING_VOUCHERS.ID),
				r.get(ACCOUNTING_VOUCHERS.BUSINESS_DATE),
				r.get(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID),
				r.get(ACCOUNTING_VOUCHERS.IDEMPOTENCY_KEY),
				r.get(ACCOUNTING_VOUCHERS.ERP_PROVIDER),
				r.get(ACCOUNTING_VOUCHERS.STATUS),
				r.get(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO),
				r.get(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT),
				r.get(ACCOUNTING_VOUCHERS.LAST_ERROR),
				r.get(ACCOUNTING_VOUCHERS.SENT_AT),
				r.get(LEDGER_ENTRIES.ENTRY_TYPE),
				r.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW)
			));
	}

	record VoucherDispatchBundle(
		AccountingVoucher voucher,
		AccountingErpClient.ErpVoucherRequest erpRequest
	) {
	}
}
