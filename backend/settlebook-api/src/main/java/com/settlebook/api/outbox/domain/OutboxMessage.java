// ---
// title: settlebook-api/outbox/domain/OutboxMessage
// description: '트랜잭션 아웃박스 발행 완료·지수 백오프 재시도·사서함 격리 규칙을 스스로 캡슐화하는 풍부한 도메인 집합 루트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-27'
// ---
// [왜] 아웃박스 발행 성공·지수 백오프 대기 시간 계산·재시도 한도 초과 사서함 격리 로직을 워커의 절차적 SQL 갱신에서 도메인 객체로 분리해야 한다.
// [동작] 영속성·브로커 의존성 없는 순수 도메인 집합 루트로 markPublished()와 recordPublishFailure() 상태 전이 및 2^retry*5초 백오프를 계산한다.
// [확인] DomainModelInvariantTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 백오프 상한(cap)이나 지터(jitter)는 포함하지 않으며 최대 재시도 횟수(기본 5회) 내 선형 지수 백오프를 사용한다.

package com.settlebook.api.outbox.domain;

import com.settlebook.api.kernel.OutboxStatus;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Rich Domain Aggregate Root governing transactional outbox relay state, exponential backoff, and dead-lettering.
 */
@Getter
@Accessors(fluent = true)
public final class OutboxMessage {

	private static final int MAX_ERROR_LENGTH = 1000;
	private static final long BACKOFF_BASE_SECONDS = 5L;

	private final UUID id;
	private final UUID tenantId;

	private OutboxStatus status;
	private int retryCount;
	private OffsetDateTime nextAttemptAt;
	private OffsetDateTime publishedAt;
	private String lastError;

	private OutboxMessage(
		UUID id,
		UUID tenantId,
		OutboxStatus status,
		int retryCount,
		OffsetDateTime nextAttemptAt,
		OffsetDateTime publishedAt,
		String lastError
	) {
		this.id = Objects.requireNonNull(id, "id must not be null");
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
		this.status = Objects.requireNonNull(status, "status must not be null");
		if (retryCount < 0) {
			throw new IllegalArgumentException("retryCount must be non-negative: " + retryCount);
		}
		this.retryCount = retryCount;
		this.nextAttemptAt = Objects.requireNonNull(nextAttemptAt, "nextAttemptAt must not be null");
		this.publishedAt = publishedAt;
		this.lastError = lastError;
	}

	public static OutboxMessage reconstitute(
		UUID id,
		UUID tenantId,
		OutboxStatus status,
		int retryCount,
		OffsetDateTime nextAttemptAt,
		OffsetDateTime publishedAt,
		String lastError
	) {
		return new OutboxMessage(id, tenantId, status, retryCount, nextAttemptAt, publishedAt, lastError);
	}

	public void markPublished(OffsetDateTime publishedAt) {
		Objects.requireNonNull(publishedAt, "publishedAt must not be null");
		if (this.status == OutboxStatus.PUBLISHED) {
			return;
		}
		this.status = OutboxStatus.PUBLISHED;
		this.publishedAt = publishedAt;
		this.lastError = null;
	}

	public void recordPublishFailure(String rawError, int maxRetries, OffsetDateTime now) {
		if (maxRetries <= 0) {
			throw new IllegalArgumentException("maxRetries must be positive: " + maxRetries);
		}
		Objects.requireNonNull(now, "now must not be null");
		if (this.status == OutboxStatus.PUBLISHED) {
			throw new IllegalStateException("Cannot record failure on an already PUBLISHED outbox message: " + id);
		}
		String sanitized = rawError != null && rawError.length() > MAX_ERROR_LENGTH
			? rawError.substring(0, MAX_ERROR_LENGTH)
			: rawError;

		this.retryCount += 1;
		this.lastError = sanitized;
		if (this.retryCount >= maxRetries) {
			this.status = OutboxStatus.DEAD_LETTER;
		} else {
			this.status = OutboxStatus.PENDING;
			this.nextAttemptAt = now.plus(computeExponentialBackoff(this.retryCount));
		}
	}

	/**
	 * Reschedules an outbox message when downstream dispatch was transiently deferred (circuit breaker OPEN
	 * or bulkhead saturated) WITHOUT consuming retryCount or transitioning to DEAD_LETTER.
	 */
	public void deferWithoutBudgetBurn(String rawReason, Duration deferDuration, OffsetDateTime now) {
		Objects.requireNonNull(deferDuration, "deferDuration must not be null");
		Objects.requireNonNull(now, "now must not be null");
		if (deferDuration.isNegative() || deferDuration.isZero()) {
			throw new IllegalArgumentException("deferDuration must be positive: " + deferDuration);
		}
		if (this.status != OutboxStatus.PENDING) {
			throw new IllegalStateException("Cannot defer outbox message in terminal status " + status + ": " + id);
		}
		String sanitized = rawReason != null && rawReason.length() > MAX_ERROR_LENGTH
			? rawReason.substring(0, MAX_ERROR_LENGTH)
			: rawReason;
		this.status = OutboxStatus.PENDING;
		this.lastError = sanitized;
		this.nextAttemptAt = now.plus(deferDuration);
	}

	/**
	 * Releases an active claim lease immediately so another worker pass can pick up the row right away
	 * without consuming retry budget or recording an error.
	 */
	public void releaseLeaseForImmediateRetry(OffsetDateTime now) {
		Objects.requireNonNull(now, "now must not be null");
		if (this.status != OutboxStatus.PENDING) {
			throw new IllegalStateException(
				"Cannot release lease on outbox message in terminal status " + status + ": " + id
			);
		}
		this.status = OutboxStatus.PENDING;
		this.nextAttemptAt = now;
	}

	public static Duration computeExponentialBackoff(int retryCount) {
		long multiplier = 1L << Math.min(retryCount, 20);
		return Duration.ofSeconds(multiplier * BACKOFF_BASE_SECONDS);
	}

	public boolean isDeadLetter() {
		return status == OutboxStatus.DEAD_LETTER;
	}
}
