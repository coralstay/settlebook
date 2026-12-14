// ---
// title: settlebook-api/voucher/AccountingVoucher
// description: '회계 전표 전송 생명주기와 실패 임계치 사서함 격리 규칙을 스스로 캡슐화하는 풍부한 도메인 집합 루트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 전표 전송 상태 전이(SENT·FAILED·DEAD_LETTER), 시도 횟수 누적, 오류 길이 정제를 서비스의 절차적 SQL 갱신에서 도메인 객체로 끌어올려야 한다.
// [동작] 영속성·HTTP 의존성 없는 순수 도메인 집합 루트로 isAlreadySent(), markSent(), recordDispatchFailure() 상태 전이 불변식을 강제한다.
// [확인] DomainModelInvariantTest, M3EndToEndPipelineIntegrationTest, ArchitectureBoundaryTest(풍부한 도메인 모델 무입출력 규칙)로 검증했다.
// [한계] 동시 다중 워커의 낙관적 잠금 버전 필드는 포함하지 않으며 외부 회계 시스템의 멱등 키 처리와 병행한다.

package com.settlebook.api.voucher;

import com.settlebook.api.kernel.VoucherStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Rich Domain Aggregate Root governing the external Accounting ERP voucher dispatch lifecycle.
 */
public final class AccountingVoucher {

	private static final int MAX_ERROR_LENGTH = 1000;

	private final UUID id;
	private final UUID tenantId;
	private final LocalDate businessDate;
	private final UUID ledgerEntryId;
	private final String idempotencyKey;
	private final String erpProvider;

	private VoucherStatus status;
	private String externalVoucherNo;
	private int attemptCount;
	private String lastError;
	private OffsetDateTime sentAt;
	private OffsetDateTime updatedAt;

	private AccountingVoucher(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		UUID ledgerEntryId,
		String idempotencyKey,
		String erpProvider,
		VoucherStatus status,
		String externalVoucherNo,
		int attemptCount,
		String lastError,
		OffsetDateTime sentAt,
		OffsetDateTime updatedAt
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.businessDate = Objects.requireNonNull(businessDate, "businessDate must not be null");
		this.ledgerEntryId = Objects.requireNonNull(ledgerEntryId, "ledgerEntryId must not be null");
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new IllegalArgumentException("idempotencyKey must not be blank");
		}
		if (erpProvider == null || erpProvider.isBlank()) {
			throw new IllegalArgumentException("erpProvider must not be blank");
		}
		this.idempotencyKey = idempotencyKey;
		this.erpProvider = erpProvider;
		this.status = Objects.requireNonNull(status, "status must not be null");
		this.externalVoucherNo = externalVoucherNo;
		if (attemptCount < 0) {
			throw new IllegalArgumentException("attemptCount must be non-negative: " + attemptCount);
		}
		this.attemptCount = attemptCount;
		this.lastError = lastError;
		this.sentAt = sentAt;
		this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
	}

	public static AccountingVoucher createPending(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		UUID ledgerEntryId,
		String idempotencyKey,
		String erpProvider,
		OffsetDateTime createdAt
	) {
		return new AccountingVoucher(
			id, tenantId, businessDate, ledgerEntryId, idempotencyKey, erpProvider,
			VoucherStatus.PENDING, null, 0, null, null, createdAt
		);
	}

	public static AccountingVoucher reconstitute(
		UUID id,
		UUID tenantId,
		LocalDate businessDate,
		UUID ledgerEntryId,
		String idempotencyKey,
		String erpProvider,
		VoucherStatus status,
		String externalVoucherNo,
		int attemptCount,
		String lastError,
		OffsetDateTime sentAt,
		OffsetDateTime updatedAt
	) {
		return new AccountingVoucher(
			id, tenantId, businessDate, ledgerEntryId, idempotencyKey, erpProvider,
			status, externalVoucherNo, attemptCount, lastError, sentAt, updatedAt
		);
	}

	public boolean isAlreadySent() {
		return status.isSent();
	}

	public boolean isReplayable() {
		return status.isReplayable();
	}

	public void markSent(String externalVoucherNo, OffsetDateTime sentAt) {
		if (externalVoucherNo == null || externalVoucherNo.isBlank()) {
			throw new IllegalArgumentException("externalVoucherNo must not be blank");
		}
		Objects.requireNonNull(sentAt, "sentAt must not be null");
		if (this.status == VoucherStatus.SENT) {
			return;
		}
		this.status = VoucherStatus.SENT;
		this.externalVoucherNo = externalVoucherNo;
		this.attemptCount += 1;
		this.lastError = null;
		this.sentAt = sentAt;
		this.updatedAt = sentAt;
	}

	public void recordDispatchFailure(String rawErrorReason, int maxAttempts, OffsetDateTime occurredAt) {
		if (maxAttempts <= 0) {
			throw new IllegalArgumentException("maxAttempts must be positive: " + maxAttempts);
		}
		Objects.requireNonNull(occurredAt, "occurredAt must not be null");
		if (this.status == VoucherStatus.SENT) {
			throw new IllegalStateException("Cannot record failure on an already SENT voucher: " + id);
		}
		String sanitized = rawErrorReason == null || rawErrorReason.isBlank() ? "UNKNOWN_ERROR" : rawErrorReason;
		if (sanitized.length() > MAX_ERROR_LENGTH) {
			sanitized = sanitized.substring(0, MAX_ERROR_LENGTH);
		}
		this.attemptCount += 1;
		this.status = this.attemptCount >= maxAttempts ? VoucherStatus.DEAD_LETTER : VoucherStatus.FAILED;
		this.lastError = sanitized;
		this.updatedAt = occurredAt;
	}

	/**
	 * Records transient infrastructure backpressure (CircuitBreaker OPEN, bulkhead saturation, shutdown interrupt)
	 * WITHOUT consuming attemptCount or promoting healthy vouchers to DEAD_LETTER.
	 */
	public void recordTransientDeferral(String rawReason, OffsetDateTime occurredAt) {
		Objects.requireNonNull(occurredAt, "occurredAt must not be null");
		if (this.status == VoucherStatus.SENT) {
			throw new IllegalStateException("Cannot defer an already SENT voucher: " + id);
		}
		String sanitized = rawReason == null || rawReason.isBlank() ? "TRANSIENT_DEFERRED" : rawReason;
		if (sanitized.length() > MAX_ERROR_LENGTH) {
			sanitized = sanitized.substring(0, MAX_ERROR_LENGTH);
		}
		if (this.status != VoucherStatus.DEAD_LETTER) {
			this.status = VoucherStatus.FAILED;
		}
		this.lastError = sanitized;
		this.updatedAt = occurredAt;
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public LocalDate businessDate() {
		return businessDate;
	}

	public UUID ledgerEntryId() {
		return ledgerEntryId;
	}

	public String idempotencyKey() {
		return idempotencyKey;
	}

	public String erpProvider() {
		return erpProvider;
	}

	public VoucherStatus status() {
		return status;
	}

	public String externalVoucherNo() {
		return externalVoucherNo;
	}

	public int attemptCount() {
		return attemptCount;
	}

	public String lastError() {
		return lastError;
	}

	public OffsetDateTime sentAt() {
		return sentAt;
	}

	public OffsetDateTime updatedAt() {
		return updatedAt;
	}
}
