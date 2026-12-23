// ---
// title: settlebook-api/domain/voucher/AccountingVoucherEntity
// description: '외부 회계 전표 단건 생성·잠금·상태 전이를 Spring Data JPA로 영속화하는 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-23'
// ---
// [왜] 복식부기 분개에 1:1 대응하는 회계 전표의 단건 생성과 전송 상태 전이(PENDING/SENT/FAILED/DEAD_LETTER)를
//   JPA 영속성 컨텍스트·비관적 잠금·더티 체킹 경계로 일관 관리하고, 순수 DDD AccountingVoucher의 불변식을 영속화한다.
// [동작] Persistable<UUID>로 신규 삽입 시 불필요한 SELECT 없이 직접 INSERT를 수행하며,
//   applyDomainState()로 도메인 모델(AccountingVoucher)이 검증한 상태 전이 결과만 갱신한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ConcurrencyStressIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 다건 목록 조인(listViews)과 재처리 대상 배치 ID 선택·3자 대사 합계 집계는 jOOQ 읽기 경로가 담당한다.

package com.settlebook.api.domain.voucher;

import com.settlebook.api.domain.AssignedIdEntity;
import com.settlebook.api.kernel.VoucherStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "accounting_vouchers")
public class AccountingVoucherEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "ledger_entry_id", nullable = false, updatable = false)
	private UUID ledgerEntryId;

	@Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
	private String idempotencyKey;

	@Column(name = "erp_provider", nullable = false, length = 64, updatable = false)
	private String erpProvider;

	@Column(name = "status", nullable = false, length = 32)
	private String status;

	@Column(name = "external_voucher_no", length = 128)
	private String externalVoucherNo;

	@Column(name = "attempt_count", nullable = false)
	private int attemptCount;

	@Column(name = "last_error", columnDefinition = "text")
	private String lastError;

	@Column(name = "sent_at")
	private Instant sentAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Column(name = "batch_grouping", nullable = false, length = 32, updatable = false)
	private String batchGrouping = "PER_ORDER";

	@Column(name = "batch_store_id", updatable = false)
	private UUID batchStoreId;

	@Column(name = "batch_total_debit_krw", updatable = false)
	private Long batchTotalDebitKrw;

	@Column(name = "batch_entry_count", nullable = false, updatable = false)
	private int batchEntryCount = 1;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "batch_lines", columnDefinition = "jsonb", updatable = false)
	private String batchLinesJson;

	public AccountingVoucherEntity(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		UUID ledgerEntryId,
		String idempotencyKey,
		String erpProvider,
		String status,
		String externalVoucherNo,
		int attemptCount,
		String lastError,
		Instant sentAt,
		Instant createdAt,
		Instant updatedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.businessDate = businessDate;
		this.ledgerEntryId = ledgerEntryId;
		this.idempotencyKey = idempotencyKey;
		this.erpProvider = erpProvider;
		this.status = VoucherStatus.fromCode(status).name();
		this.externalVoucherNo = externalVoucherNo;
		this.attemptCount = attemptCount;
		this.lastError = lastError;
		this.sentAt = sentAt;
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
		this.batchGrouping = "PER_ORDER";
		this.batchStoreId = null;
		this.batchTotalDebitKrw = null;
		this.batchEntryCount = 1;
		this.batchLinesJson = null;
	}

	public static AccountingVoucherEntity createDailyBatch(DailyBatchVoucherSpec spec) {
		Objects.requireNonNull(spec, "spec must not be null");
		if (spec.totalDebitKrw() <= 0L || spec.entryCount() < 1) {
			throw new IllegalArgumentException("DAILY_STORE_BATCH requires positive totalDebitKrw and entryCount >= 1");
		}
		Objects.requireNonNull(spec.storeId(), "storeId must not be null");
		if (spec.batchLinesJson() == null || spec.batchLinesJson().isBlank()) {
			throw new IllegalArgumentException("batchLinesJson must not be blank");
		}
		AccountingVoucherEntity entity = new AccountingVoucherEntity(
			spec.id(), spec.tenantId(), spec.businessDate(), spec.anchorLedgerEntryId(),
			spec.idempotencyKey(), spec.erpProvider(),
			VoucherStatus.PENDING.name(), null, 0, null, null, spec.now(), spec.now()
		);
		entity.batchGrouping = "DAILY_STORE_BATCH";
		entity.batchStoreId = spec.storeId();
		entity.batchTotalDebitKrw = spec.totalDebitKrw();
		entity.batchEntryCount = spec.entryCount();
		entity.batchLinesJson = spec.batchLinesJson();
		return entity;
	}

	public void applyDomainState(
		String status,
		String externalVoucherNo,
		int attemptCount,
		String lastError,
		Instant sentAt,
		Instant updatedAt
	) {
		this.status = VoucherStatus.fromCode(status).name();
		if (attemptCount < 0) {
			throw new IllegalArgumentException("attemptCount must be >= 0");
		}
		this.externalVoucherNo = externalVoucherNo;
		this.attemptCount = attemptCount;
		this.lastError = lastError;
		this.sentAt = sentAt;
		this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
	}

	public record DailyBatchVoucherSpec(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		UUID anchorLedgerEntryId,
		String idempotencyKey,
		String erpProvider,
		UUID storeId,
		long totalDebitKrw,
		int entryCount,
		String batchLinesJson,
		Instant now
	) {
	}
}
