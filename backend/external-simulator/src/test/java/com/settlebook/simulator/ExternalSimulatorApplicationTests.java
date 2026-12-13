// ---
// title: external-simulator/test/ExternalSimulatorApplicationTests
// description: 'external-simulator Spring Boot 애플리케이션 컨텍스트 기동 스모크 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] external-simulator 모듈의 의존성 주입, 자동 설정, 컨트롤러 빈 배선이 오류 없이 기동되는지 최소 기준선으로 검증한다.
// [동작] 준비: @SpringBootTest로 전체 애플리케이션 컨텍스트 구성 → 실행: contextLoads() 실행 →
//   단언: 예외 없이 Spring 컨텍스트 초기화 완료.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 개별 REST 엔드포인트의 HTTP 계약이나 장애 주입·웹훅 발송 비즈니스 동작은 검증하지 않는다.

package com.settlebook.simulator;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ExternalSimulatorApplicationTests {

	@Test
	void contextLoads() {
	}

}
