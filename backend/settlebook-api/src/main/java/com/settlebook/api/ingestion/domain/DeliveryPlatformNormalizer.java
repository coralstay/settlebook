// ---
// title: settlebook-api/ingestion/domain/DeliveryPlatformNormalizer
// description: '배달 플랫폼별 원문 JSON 페이로드를 표준 주문 명령으로 변환하는 순수 도메인 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 신규 배달 플랫폼을 추가할 때 기존 정산·원장 적재 코드를 수정하지 않고 어댑터만 확장할 수 있어야 하며,
//   ingestion.domain 계층은 Jackson JsonNode 등 직렬화 라이브러리 없이 순수 Java 계약만 소유해야 한다.
// [동작] 구현체가 담당 플랫폼 코드와 원문 JSON 문자열에서 표준 NormalizedDeliveryCommand를 생성하는 계약을 정의한다.
// [확인] M3EndToEndPipelineIntegrationTest와 ArchitectureBoundaryTest로 검증한다.
// [한계] 단일 이벤트 JSON 객체 단위 변환만 표현하며 JSON 파싱 구현은 ingestion.infra 어댑터에 위임한다.

package com.settlebook.api.ingestion.domain;

public interface DeliveryPlatformNormalizer {

	String platformCode();

	NormalizedDeliveryCommand normalize(String rawPayloadJson);
}
