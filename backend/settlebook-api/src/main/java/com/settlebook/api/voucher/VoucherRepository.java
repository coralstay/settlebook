// ---
// title: settlebook-api/voucher/VoucherRepository
// description: 'AccountingVoucher 단건 복원·상태 전이는 Spring Data JPA로, 다건 조인 조회·배치 재처리 ID 선택은 jOOQ로 분리한 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-22'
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
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.VOUCHER_LEDGER_LINKS;

import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerEntryId;
import com.settlebook.api.domain.ledger.LedgerEntryRepository;
import com.settlebook.api.domain.ledger.LedgerLineRepository;
import com.settlebook.api.domain.outbox.OutboxEventEntity;
import com.settlebook.api.domain.outbox.OutboxEventJpaRepository;
import com.settlebook.api.domain.voucher.AccountingVoucherEntity;
import com.settlebook.api.domain.voucher.AccountingVoucherJpaRepository;
import com.settlebook.api.domain.voucher.VoucherLedgerLinkEntity;
import com.settlebook.api.domain.voucher.VoucherLedgerLinkId;
import com.settlebook.api.domain.voucher.VoucherLedgerLinkJpaRepository;
import com.settlebook.api.kernel.EntrySide;
import com.settlebook.api.kernel.EntryType;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Hexagonal persistence adapter splitting single-aggregate AccountingVoucher state transitions (JPA)
 * from multi-table voucher list views and batch replay queries (jOOQ).
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class VoucherRepository {

	static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final AccountingVoucherJpaRepository voucherJpaRepository;
	private final VoucherLedgerLinkJpaRepository voucherLedgerLinkJpaRepository;
	private final LedgerEntryRepository ledgerEntryRepository;
	private final LedgerLineRepository ledgerLineRepository;
	private final OutboxEventJpaRepository outboxEventJpaRepository;
	private final DSLContext dsl;
	private final ObjectMapper objectMapper;
	Optional<VoucherDispatchBundle> findForDispatch(UUID tenantId, UUID voucherId) {
		Optional<AccountingVoucherEntity> maybeVoucher = voucherJpaRepository.findById(voucherId);
		if (maybeVoucher.isEmpty()) {
			return Optional.empty();
		}
		AccountingVoucherEntity row = maybeVoucher.get();
		AccountingVoucher voucher = toDomain(row);

		Optional<LedgerEntryEntity> maybeEntry = ledgerEntryRepository.findById(
			new LedgerEntryId(voucher.ledgerEntryId(), voucher.businessDate())
		);
		if (maybeEntry.isEmpty()) {
			return Optional.empty();
		}
		LedgerEntryEntity entry = maybeEntry.get();

		List<AccountingErpClient.ErpVoucherLine> lines;
		String description;
		if ("DAILY_STORE_BATCH".equals(row.getBatchGrouping()) && row.getBatchLinesJson() != null) {
			lines = objectMapper.readValue(
				row.getBatchLinesJson(),
				new TypeReference<List<AccountingErpClient.ErpVoucherLine>>() {}
			);
			description = "[DAILY_STORE_BATCH] " + voucher.businessDate() + " (" + row.getBatchEntryCount() + "건 합산)";
		} else {
			lines = ledgerLineRepository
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
			description = entry.getDescription();
		}

		var request = new AccountingErpClient.ErpVoucherRequest(
			tenantId,
			voucher.idempotencyKey(),
			voucher.businessDate(),
			entry.getEntryType(),
			description,
			lines
		);
		return Optional.of(new VoucherDispatchBundle(voucher, request));
	}

	Optional<AccountingVoucher> findByIdForUpdate(UUID voucherId) {
		return voucherJpaRepository.findForUpdateById(voucherId).map(VoucherRepository::toDomain);
	}

	private static AccountingVoucher toDomain(AccountingVoucherEntity row) {
		return AccountingVoucher.reconstitute(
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
	}

	void saveState(AccountingVoucher voucher) {
		// Reuses the already PESSIMISTIC_WRITE-locked managed entity from Hibernate L1 cache via em.find() (zero second SELECT)
		// while @Version optimistic locking + SENT guard prevent stale concurrent failure overwriting an already SENT voucher.
		voucherJpaRepository.findById(voucher.id()).ifPresent(entity -> {
			if (!VoucherStatus.SENT.name().equals(entity.getStatus())) {
				entity.applyDomainState(
					voucher.status().name(),
					voucher.externalVoucherNo(),
					voucher.attemptCount(),
					voucher.lastError(),
					voucher.sentAt() == null ? null : voucher.sentAt().toInstant(),
					voucher.updatedAt().toInstant()
				);
				voucherJpaRepository.save(entity);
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
		Field<Long> effectiveTotal = DSL.coalesce(
			ACCOUNTING_VOUCHERS.BATCH_TOTAL_DEBIT_KRW,
			LEDGER_ENTRIES.TOTAL_DEBIT_KRW
		).as("effective_total_krw");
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
				effectiveTotal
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
				r.get(effectiveTotal)
			));
	}

	List<UnvoucheredEntryRecord> findUnvoucheredOriginalEntries(LocalDate businessDate) {
		return dsl.select(LEDGER_ENTRIES.ID, LEDGER_ENTRIES.STORE_ID, LEDGER_ENTRIES.TOTAL_DEBIT_KRW)
			.from(LEDGER_ENTRIES)
			.where(LEDGER_ENTRIES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_ENTRIES.ENTRY_TYPE.eq(EntryType.ORIGINAL.name()))
			.andNotExists(
				DSL.selectOne()
					.from(ACCOUNTING_VOUCHERS)
					.where(ACCOUNTING_VOUCHERS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
						.and(ACCOUNTING_VOUCHERS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			)
			.andNotExists(
				DSL.selectOne()
					.from(VOUCHER_LEDGER_LINKS)
					.where(VOUCHER_LEDGER_LINKS.LEDGER_ENTRY_ID.eq(LEDGER_ENTRIES.ID)
						.and(VOUCHER_LEDGER_LINKS.BUSINESS_DATE.eq(LEDGER_ENTRIES.BUSINESS_DATE)))
			)
			.orderBy(LEDGER_ENTRIES.STORE_ID.asc(), LEDGER_ENTRIES.ID.asc())
			.fetch(r -> new UnvoucheredEntryRecord(
				r.get(LEDGER_ENTRIES.ID),
				r.get(LEDGER_ENTRIES.STORE_ID),
				r.get(LEDGER_ENTRIES.TOTAL_DEBIT_KRW)
			));
	}

	List<RawLedgerLineRecord> loadLinesForEntries(LocalDate businessDate, List<UUID> entryIds) {
		return dsl.select(
				LEDGER_LINES.LEDGER_ENTRY_ID,
				LEDGER_LINES.ENTRY_SIDE,
				LEDGER_LINES.ACCOUNT_CODE,
				LEDGER_LINES.ACCOUNT_NAME,
				LEDGER_LINES.AMOUNT_KRW
			)
			.from(LEDGER_LINES)
			.where(LEDGER_LINES.BUSINESS_DATE.eq(businessDate))
			.and(LEDGER_LINES.LEDGER_ENTRY_ID.in(entryIds))
			.orderBy(LEDGER_LINES.ENTRY_SIDE.asc(), LEDGER_LINES.ACCOUNT_CODE.asc(), LEDGER_LINES.LINE_NO.asc())
			.fetch(r -> new RawLedgerLineRecord(
				r.get(LEDGER_LINES.LEDGER_ENTRY_ID),
				r.get(LEDGER_LINES.ENTRY_SIDE),
				r.get(LEDGER_LINES.ACCOUNT_CODE),
				r.get(LEDGER_LINES.ACCOUNT_NAME),
				r.get(LEDGER_LINES.AMOUNT_KRW)
			));
	}

	UUID persistDailyStoreBatchVoucher(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		List<UUID> entryIds,
		long totalDebitKrw,
		List<AccountingErpClient.ErpVoucherLine> aggregatedLines,
		Instant now
	) {
		long debitSum = 0L;
		long creditSum = 0L;
		for (AccountingErpClient.ErpVoucherLine line : aggregatedLines) {
			if (EntrySide.DEBIT.name().equals(line.entrySide())) {
				debitSum = Math.addExact(debitSum, line.amountKrw());
			} else if (EntrySide.CREDIT.name().equals(line.entrySide())) {
				creditSum = Math.addExact(creditSum, line.amountKrw());
			} else {
				throw new IllegalStateException("Unsupported entrySide in consolidated batch line: " + line.entrySide());
			}
		}
		if (debitSum <= 0L || debitSum != creditSum || debitSum != totalDebitKrw) {
			throw new IllegalStateException(
				"DAILY_STORE_BATCH unbalanced: debit=" + debitSum + ", credit=" + creditSum + ", expected=" + totalDebitKrw
			);
		}
		UUID voucherId = UUID.randomUUID();
		UUID anchorEntryId = entryIds.getFirst();
		// Full 36-char anchor UUID prevents birthday collisions while fitting <= 128 chars (90 chars total)
		String idempotencyKey = "BATCH:" + storeId + ":" + businessDate + ":" + anchorEntryId;
		String linesJson = objectMapper.writeValueAsString(aggregatedLines);

		AccountingVoucherEntity voucher = AccountingVoucherEntity.createDailyBatch(
			voucherId,
			tenantId,
			businessDate,
			anchorEntryId,
			idempotencyKey,
			DEFAULT_ERP_PROVIDER,
			storeId,
			totalDebitKrw,
			entryIds.size(),
			linesJson,
			now
		);
		voucherJpaRepository.save(voucher);

		List<VoucherLedgerLinkEntity> links = entryIds.stream()
			.map(entryId -> new VoucherLedgerLinkEntity(
				new VoucherLedgerLinkId(voucherId, entryId, businessDate),
				tenantId,
				now
			))
			.toList();
		voucherLedgerLinkJpaRepository.saveAll(links);

		String outboxPayload = objectMapper.writeValueAsString(Map.of(
			"voucherId", voucherId.toString(),
			"tenantId", tenantId.toString(),
			"ledgerEntryId", anchorEntryId.toString(),
			"businessDate", businessDate.toString()
		));
		OutboxEventEntity outbox = new OutboxEventEntity(
			UUID.randomUUID(),
			tenantId,
			"ACCOUNTING_VOUCHER",
			voucherId,
			"VOUCHER_CREATED",
			VOUCHER_TOPIC,
			outboxPayload,
			OutboxStatus.PENDING.name(),
			0,
			now,
			null,
			null,
			now
		);
		outboxEventJpaRepository.save(outbox);
		return voucherId;
	}

	record UnvoucheredEntryRecord(UUID entryId, UUID storeId, long totalDebitKrw) {
	}

	record RawLedgerLineRecord(UUID entryId, String entrySide, String accountCode, String accountName, long amountKrw) {
	}

	record VoucherDispatchBundle(
		AccountingVoucher voucher,
		AccountingErpClient.ErpVoucherRequest erpRequest
	) {
	}
}
