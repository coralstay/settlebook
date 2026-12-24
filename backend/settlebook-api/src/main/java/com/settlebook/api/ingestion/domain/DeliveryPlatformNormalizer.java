// ---
// title: settlebook-api/ingestion/domain/DeliveryPlatformNormalizer
// description: '배달 플랫폼별 상이한 웹훅 페이로드를 표준 주문 명령으로 변환하는 어댑터 포트 인터페이스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 신규 배달 플랫폼을 추가할 때 기존 정산·원장 적재 코드를 수정하지 않고 어댑터만 확장할 수 있어야 한다.
// [동작] 구현체가 담당 플랫폼 코드와 JSON 트리에서 표준 NormalizedDeliveryCommand를 생성하는 계약을 정의한다.
// [확인] M3EndToEndPipelineIntegrationTest와 ArchitectureBoundaryTest로 검증했다.
// [한계] 단일 이벤트 JSON 객체 단위 변환만 표현하며 배치 배열 웹훅 분할은 다루지 않는다.

package com.settlebook.api.ingestion.domain;

import tools.jackson.databind.JsonNode;

public interface DeliveryPlatformNormalizer {

	String platformCode();

	NormalizedDeliveryCommand normalize(JsonNode payload);
}
