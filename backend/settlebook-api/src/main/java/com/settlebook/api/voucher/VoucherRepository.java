// ---
// title: settlebook-api/voucher/VoucherRepository
// description: 'AccountingVoucher 도메인 집합 루트를 jOOQ로 복원·저장·조회하는 육각형 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-17'
// ---
// [왜] VoucherDispatchService가 SQL/jOOQ 세부 사항을 직접 다루지 않고 풍부한 AccountingVoucher 도메인 객체만 조율하도록 영속 경계를 분리한다.
// [동작] 행 수준 보안 트랜잭션 내부에서 전표·원장·분개선을 읽어 AccountingVoucher와 ERP 전송 페이로드를 복원하고,
//   상태 저장 직전 FOR UPDATE 행 잠금으로 최신 전표를 재조회해 동시 실패 갱신 손실과 사서함 역행을 차단한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 본 어댑터를 호출해야 한다.

package com.settlebook.api.voucher;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;

import com.settlebook.api.kernel.VoucherStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ persistence adapter translating between PostgreSQL tables and the rich AccountingVoucher aggregate.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class VoucherRepository {

	private final DSLContext dsl;

	Optional<VoucherDispatchBundle> findForDispatch(UUID tenantId, UUID voucherId) {
		var maybeRow = dsl.selectFrom(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.ID.eq(voucherId))
			.fetchOptional();
		if (maybeRow.isEmpty()) {
			return Optional.empty();
		}
		var row = maybeRow.get();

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
			row.getSentAt(),
			row.getUpdatedAt()
		);

		var maybeEntry = dsl.selectFrom(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.ID.eq(voucher.ledgerEntryId()))
			.and(LEDGER_ENTRIES.BUSINESS_DATE.eq(voucher.businessDate()))
			.fetchOptional();
		if (maybeEntry.isEmpty()) {
			return Optional.empty();
		}
		var entry = maybeEntry.get();

		List<AccountingErpClient.ErpVoucherLine> lines = dsl.selectFrom(LEDGER_LINES)
			.where(LEDGER_LINES.LEDGER_ENTRY_ID.eq(entry.getId()))
			.and(LEDGER_LINES.BUSINESS_DATE.eq(entry.getBusinessDate()))
			.orderBy(LEDGER_LINES.LINE_NO.asc())
			.fetch(l -> new AccountingErpClient.ErpVoucherLine(
				l.getEntrySide(),
				l.getAccountCode(),
				l.getAccountName(),
				l.getAmountKrw(),
				l.getMemo()
			));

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
		return dsl.selectFrom(ACCOUNTING_VOUCHERS)
			.where(ACCOUNTING_VOUCHERS.ID.eq(voucherId))
			.forUpdate()
			.fetchOptional(row -> AccountingVoucher.reconstitute(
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
				row.getSentAt(),
				row.getUpdatedAt()
			));
	}

	void saveState(AccountingVoucher voucher) {
		// Guard against stale concurrent failure overwriting an already SENT voucher
		dsl.update(ACCOUNTING_VOUCHERS)
			.set(ACCOUNTING_VOUCHERS.STATUS, voucher.status().name())
			.set(ACCOUNTING_VOUCHERS.EXTERNAL_VOUCHER_NO, voucher.externalVoucherNo())
			.set(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT, voucher.attemptCount())
			.set(ACCOUNTING_VOUCHERS.LAST_ERROR, voucher.lastError())
			.set(ACCOUNTING_VOUCHERS.SENT_AT, voucher.sentAt())
			.set(ACCOUNTING_VOUCHERS.UPDATED_AT, voucher.updatedAt())
			.where(ACCOUNTING_VOUCHERS.ID.eq(voucher.id()))
			.and(ACCOUNTING_VOUCHERS.STATUS.ne(VoucherStatus.SENT.name()))
			.execute();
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
