// ---
// title: settlebook-api/test/SettlebookApiApplicationTests
// description: 'Testcontainers PostgreSQL 17 환경에서 settlebook-api 전체 컨텍스트 기동 스모크 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] settlebook-api의 Flyway 마이그레이션, Hibernate ddl-auto=validate, jOOQ, 보안 필터 체인,
//   Resilience4j 서킷 브레이커 등 전체 빈 배선이 실제 PostgreSQL 17에 정상 연결되어 기동되는지 검증한다.
// [동작] 준비: TestcontainersConfiguration으로 PostgreSQL 17 컨테이너 연결 후 @SpringBootTest 부트스트랩 →
//   실행: contextLoads() 실행 → 단언: 예외 없이 애플리케이션 컨텍스트 초기화 성공.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 개별 도메인 로직·HTTP 엔드포인트 동작은 검증하지 않으며 Docker/Testcontainers 런타임이 필요하다.

package com.settlebook.api;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SettlebookApiApplicationTests {

	@Test
	void contextLoads() {
	}

}
