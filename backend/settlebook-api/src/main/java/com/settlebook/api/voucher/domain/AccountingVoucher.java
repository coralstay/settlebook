// ---
// title: settlebook-api/voucher/domain/AccountingVoucher
// description: '회계 전표 전송 생명주기와 실패 임계치 사서함 격리 규칙을 스스로 캡슐화하는 풍부한 도메인 집합 루트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-24'
// ---
// [왜] 전표 전송 상태 전이(SENT·FAILED·DEAD_LETTER), 시도 횟수 누적, 오류 길이 정제를 서비스의 절차적 SQL 갱신에서 도메인 객체로 끌어올려야 한다.
// [동작] 영속성·HTTP 의존성 없는 순수 도메인 집합 루트로 isAlreadySent(), markSent(), recordDispatchFailure() 상태 전이 불변식을 강제한다.
// [확인] DomainModelInvariantTest, M3EndToEndPipelineIntegrationTest, ArchitectureBoundaryTest(풍부한 도메인 모델 무입출력 규칙)로 검증했다.
// [한계] 동시 다중 워커의 낙관적 잠금 버전 필드는 포함하지 않으며 외부 회계 시스템의 멱등 키 처리와 병행한다.

package com.settlebook.api.voucher.domain;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.kernel.VoucherStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Rich Domain Aggregate Root governing the external Accounting ERP voucher dispatch lifecycle.
 */
@Getter
@Accessors(fluent = true)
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

	private AccountingVoucher(AccountingVoucherSnapshot snapshot) {
		Objects.requireNonNull(snapshot, "snapshot must not be null");
		this.id = Objects.requireNonNull(snapshot.id(), "id must not be null");
		this.tenantId = Objects.requireNonNull(snapshot.tenantId(), "tenantId must not be null");
		this.businessDate = Objects.requireNonNull(snapshot.businessDate(), "businessDate must not be null");
		this.ledgerEntryId = Objects.requireNonNull(snapshot.ledgerEntryId(), "ledgerEntryId must not be null");
		ContractGuards.requireNonBlank(snapshot.idempotencyKey(), "idempotencyKey");
		ContractGuards.requireNonBlank(snapshot.erpProvider(), "erpProvider");
		this.idempotencyKey = snapshot.idempotencyKey();
		this.erpProvider = snapshot.erpProvider();
		this.status = Objects.requireNonNull(snapshot.status(), "status must not be null");
		this.externalVoucherNo = snapshot.externalVoucherNo();
		ContractGuards.requireNonNegative(snapshot.attemptCount(), "attemptCount");
		this.attemptCount = snapshot.attemptCount();
		this.lastError = snapshot.lastError();
		this.sentAt = snapshot.sentAt();
		this.updatedAt = Objects.requireNonNull(snapshot.updatedAt(), "updatedAt must not be null");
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
		return new AccountingVoucher(new AccountingVoucherSnapshot(
			id, tenantId, businessDate, ledgerEntryId, idempotencyKey, erpProvider,
			VoucherStatus.PENDING, null, 0, null, null, createdAt
		));
	}

	public static AccountingVoucher reconstitute(AccountingVoucherSnapshot snapshot) {
		return new AccountingVoucher(snapshot);
	}

	public boolean isAlreadySent() {
		return status.isSent();
	}

	public boolean isReplayable() {
		return status.isReplayable();
	}

	public void markSent(String externalVoucherNo, OffsetDateTime sentAt) {
		ContractGuards.requireNonBlank(externalVoucherNo, "externalVoucherNo");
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
		this.attemptCount += 1;
		this.status = this.attemptCount >= maxAttempts ? VoucherStatus.DEAD_LETTER : VoucherStatus.FAILED;
		this.lastError = sanitizeReason(rawErrorReason, "UNKNOWN_ERROR");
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
		if (this.status != VoucherStatus.DEAD_LETTER) {
			this.status = VoucherStatus.FAILED;
		}
		this.lastError = sanitizeReason(rawReason, "TRANSIENT_DEFERRED");
		this.updatedAt = occurredAt;
	}

	private static String sanitizeReason(String rawReason, String fallback) {
		String normalized = (rawReason == null || rawReason.isBlank()) ? fallback : rawReason;
		return normalized.length() > MAX_ERROR_LENGTH ? normalized.substring(0, MAX_ERROR_LENGTH) : normalized;
	}

	public record AccountingVoucherSnapshot(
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
	}
}
