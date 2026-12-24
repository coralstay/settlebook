// ---
// title: settlebook-api/outbox/domain/VoucherCreatedEvent
// description: '아웃박스 중계기와 메시지 브로커 사이에서 전달되는 회계 전표 생성 이벤트 페이로드 레코드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 아웃박스 발행기와 구독자가 전표 전체 분개 본문 대신 식별자 중심의 경량 계약을 일관되게 주고받아야 한다.
// [동작] outboxEventId, tenantId, voucherId, ledgerEntryId, businessDate, topicName의 null·공백을 콤팩트 생성자에서 차단하는 불변 레코드다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M3PubSubEmulatorIntegrationTest,
//   M4ReconciliationAndQueryOptimizationTest, FailurePointSafeguardTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 분개 상세 행을 싣지 않으므로 소비자는 수신 시 테넌트 행 수준 보안 트랜잭션으로 데이터베이스를 재조회해야 한다.

package com.settlebook.api.outbox.domain;

import com.settlebook.api.kernel.ContractGuards;
import java.time.LocalDate;
import java.util.UUID;
import lombok.NonNull;

public record VoucherCreatedEvent(
	@NonNull UUID outboxEventId,
	@NonNull UUID tenantId,
	@NonNull UUID voucherId,
	@NonNull UUID ledgerEntryId,
	@NonNull LocalDate businessDate,
	@NonNull String topicName
) {
	public VoucherCreatedEvent {
		ContractGuards.requireNonBlank(topicName, "topicName");
	}
}
