// ---
// title: settlebook-api/voucher/infra/VoucherCommandRepository
// description: 'AccountingVoucher 단건 복원·잠금·상태 전이 및 일별 합산 전표 저장을 Spring Data JPA로 수행하는 쓰기 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] 전표 단건 비관적 잠금·상태 전이·일별 합산 전표 원자 저장을 다건 조인 조회(jOOQ)에서 분리해
//   순수 JPA 쓰기 경계와 단일 책임을 유지해야 한다.
// [동작] 전송용 AccountingVoucher·분개 페이로드 조립, FOR UPDATE 잠금 조회, SENT 보호 상태 저장,
//   일별 합산 전표·연결 링크·아웃박스 이벤트 원자 저장을 수행한다.
// [확인] M3EndToEndPipelineIntegrationTest, DailyBatchVoucherAndYogiyoIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.voucher.infra;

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
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.kernel.VoucherStatus;
import com.settlebook.api.voucher.domain.AccountingVoucher;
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
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Pure Spring Data JPA write-side adapter for AccountingVoucher lifecycle and daily batch creation.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class VoucherCommandRepository {

	static final String VOUCHER_TOPIC = "settlebook.vouchers.created";
	static final String DEFAULT_ERP_PROVIDER = "ERP_SIM";

	private final AccountingVoucherJpaRepository voucherJpaRepository;
	private final VoucherLedgerLinkJpaRepository voucherLedgerLinkJpaRepository;
	private final LedgerEntryRepository ledgerEntryRepository;
	private final LedgerLineRepository ledgerLineRepository;
	private final OutboxEventJpaRepository outboxEventJpaRepository;
	private final ObjectMapper objectMapper;

	public Optional<VoucherDispatchBundle> findForDispatch(UUID tenantId, UUID voucherId) {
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
		ErpPayloadContent payloadContent = resolveErpPayloadContent(row, voucher, entry);

		var request = new AccountingErpClient.ErpVoucherRequest(
			tenantId,
			voucher.idempotencyKey(),
			voucher.businessDate(),
			entry.getEntryType(),
			payloadContent.description(),
			payloadContent.lines()
		);
		return Optional.of(new VoucherDispatchBundle(voucher, request));
	}

	public Optional<AccountingVoucher> findByIdForUpdate(UUID voucherId) {
		return voucherJpaRepository.findForUpdateById(voucherId).map(VoucherCommandRepository::toDomain);
	}

	public void saveState(AccountingVoucher voucher) {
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

	public UUID persistDailyStoreBatchVoucher(DailyBatchVoucherDraft draft) {
		verifyBatchBalance(draft.aggregatedLines(), draft.totalDebitKrw());

		UUID voucherId = UUID.randomUUID();
		UUID anchorEntryId = draft.entryIds().getFirst();
		String idempotencyKey = "BATCH:" + draft.storeId() + ":" + draft.businessDate() + ":" + anchorEntryId;
		String linesJson = objectMapper.writeValueAsString(draft.aggregatedLines());

		AccountingVoucherEntity voucher = AccountingVoucherEntity.createDailyBatch(
			new AccountingVoucherEntity.DailyBatchVoucherSpec(
				voucherId,
				draft.tenantId(),
				draft.businessDate(),
				anchorEntryId,
				idempotencyKey,
				DEFAULT_ERP_PROVIDER,
				draft.storeId(),
				draft.totalDebitKrw(),
				draft.entryIds().size(),
				linesJson,
				draft.now()
			)
		);
		voucherJpaRepository.save(voucher);

		List<VoucherLedgerLinkEntity> links = draft.entryIds().stream()
			.map(entryId -> new VoucherLedgerLinkEntity(
				new VoucherLedgerLinkId(voucherId, entryId, draft.businessDate()),
				draft.tenantId(),
				draft.now()
			))
			.toList();
		voucherLedgerLinkJpaRepository.saveAll(links);

		persistBatchOutboxEvent(draft.tenantId(), voucherId, anchorEntryId, draft.businessDate(), draft.now());
		return voucherId;
	}

	private ErpPayloadContent resolveErpPayloadContent(
		AccountingVoucherEntity row,
		AccountingVoucher voucher,
		LedgerEntryEntity entry
	) {
		if ("DAILY_STORE_BATCH".equals(row.getBatchGrouping()) && row.getBatchLinesJson() != null) {
			List<AccountingErpClient.ErpVoucherLine> lines = objectMapper.readValue(
				row.getBatchLinesJson(),
				new TypeReference<List<AccountingErpClient.ErpVoucherLine>>() {}
			);
			String description = "[DAILY_STORE_BATCH] " + voucher.businessDate()
				+ " (" + row.getBatchEntryCount() + "건 합산)";
			return new ErpPayloadContent(description, lines);
		}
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
		return new ErpPayloadContent(entry.getDescription(), lines);
	}

	private void persistBatchOutboxEvent(
		UUID tenantId,
		UUID voucherId,
		UUID anchorEntryId,
		LocalDate businessDate,
		Instant now
	) {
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
	}

	private static void verifyBatchBalance(
		List<AccountingErpClient.ErpVoucherLine> aggregatedLines,
		long expectedTotalDebitKrw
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
		if (debitSum <= 0L || debitSum != creditSum || debitSum != expectedTotalDebitKrw) {
			throw new IllegalStateException(
				"DAILY_STORE_BATCH unbalanced: debit=" + debitSum + ", credit=" + creditSum
					+ ", expected=" + expectedTotalDebitKrw
			);
		}
	}

	private static AccountingVoucher toDomain(AccountingVoucherEntity row) {
		return AccountingVoucher.reconstitute(new AccountingVoucher.AccountingVoucherSnapshot(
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

	private record ErpPayloadContent(String description, List<AccountingErpClient.ErpVoucherLine> lines) {
	}

	public record DailyBatchVoucherDraft(
		UUID tenantId,
		UUID storeId,
		LocalDate businessDate,
		List<UUID> entryIds,
		long totalDebitKrw,
		List<AccountingErpClient.ErpVoucherLine> aggregatedLines,
		Instant now
	) {
	}

	public record VoucherDispatchBundle(
		AccountingVoucher voucher,
		AccountingErpClient.ErpVoucherRequest erpRequest
	) {
	}
}
