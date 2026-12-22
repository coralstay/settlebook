// ---
// title: settlebook-api/kernel/event/TenantOnboardedEvent
// description: '신규 테넌트 원자 온보딩 커밋 직후 테넌트 관리 컨텍스트가 발행하는 프레임워크 무의존 도메인 이벤트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 신규 고객사 온보딩 시 관리(Identity & Tenant) 컨텍스트가 분석·UI 프로파일 컨텍스트에 직접 결합하지 않고,
//   기본 UI 설정·실험 초기화 같은 후속 작업을 느슨한 이벤트 구독으로 확장할 수 있어야 한다.
// [동작] 신규 테넌트 식별자·테넌트 코드·테넌트 이름·초기 관리자 식별자·데이터 저장 리전·발생 시각을
//   불변 레코드로 검증해 보관하며 원시 웹훅 비밀키나 관리자 이메일·비밀번호는 포함하지 않는다.
// [확인] ModularMonolithDomainEventTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 단일 프로세스 내부 이벤트이며 장애 복구가 필요한 정산 쓰기에는 기존 outbox_events 경로를 사용한다.

package com.settlebook.api.kernel.event;

import com.settlebook.api.kernel.ContractGuards;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure domain event emitted immediately after an atomic B2B tenant onboarding transaction commits.
 * Contains no secrets or personal credentials.
 */
public record TenantOnboardedEvent(
	UUID tenantId,
	String tenantCode,
	String tenantName,
	UUID initialAdminUserId,
	String dataResidencyRegion,
	Instant occurredAt
) {
	public TenantOnboardedEvent {
		Objects.requireNonNull(tenantId, "tenantId must not be null");
		ContractGuards.requireNonBlank(tenantCode, "tenantCode");
		ContractGuards.requireNonBlank(tenantName, "tenantName");
		Objects.requireNonNull(initialAdminUserId, "initialAdminUserId must not be null");
		ContractGuards.requireNonBlank(dataResidencyRegion, "dataResidencyRegion");
		Objects.requireNonNull(occurredAt, "occurredAt must not be null");
	}
}
