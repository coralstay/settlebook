// ---
// title: settlebook-api/kernel/event/AccountingPeriodChangedEvent
// description: '회계 기간 마감 또는 재개방 트랜잭션 내부에서 발행되는 프레임워크 무의존 순수 도메인 이벤트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] AccountingPeriodService가 캐시 인프라에 직접 의존하지 않고(ArchUnit 규칙 44 준수) 마감·재개방 시점에
//   ClosedMonthSummaryService의 마감 월 요약 L4 캐시를 커밋 직후 안전하게 무효화할 도메인 이벤트가 필요하다.
// [동작] 테넌트 ID·시퀀스 번호·행위(CLOSED/REOPENED)·마감 기준일·발생 시각을 불변 레코드로 전달한다.
// [확인] CachingStrategyIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 단일 프로세스 내부 트랜잭션 동기화 및 V21 에포크·L4b Valkey 키 무효화 트리거 전용 이벤트다.

package com.settlebook.api.kernel.event;

import com.settlebook.api.kernel.ContractGuards;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure domain event published when an accounting period is closed or reopened.
 */
public record AccountingPeriodChangedEvent(
	UUID tenantId,
	long sequenceNo,
	String action,
	LocalDate closedThroughDate,
	Instant occurredAt
) {
	public AccountingPeriodChangedEvent {
		Objects.requireNonNull(tenantId, "tenantId must not be null");
		ContractGuards.requirePositive(sequenceNo, "sequenceNo");
		ContractGuards.requireNonBlank(action, "action");
		Objects.requireNonNull(occurredAt, "occurredAt must not be null");
	}
}
