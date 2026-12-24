// ---
// title: settlebook-api/outbox/domain/VoucherEventPublisher
// description: '특정 클라우드 메시지 브로커 구현에서 아웃박스 중계기를 분리하는 아웃바운드 발행 포트 인터페이스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 아웃박스 중계 로직이 Google Cloud Pub/Sub 라이브러리에 직접 결합되지 않도록 포트·어댑터 경계를 세워야 한다.
// [동작] 단일 VoucherCreatedEvent를 외부 브로커 또는 테스트 대체 경로로 발행하는 publish 메서드를 정의한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3PubSubEmulatorIntegrationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 단건 발행 계약만 제공하며 다건 일괄(batch) 발행 최적화는 포함하지 않는다.

package com.settlebook.api.outbox.domain;

/**
 * Outbound messaging port decoupled from the specific cloud message broker.
 */
public interface VoucherEventPublisher {

	void publish(VoucherCreatedEvent event);
}
