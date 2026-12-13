// ---
// title: settlebook-api/test/TestcontainersConfiguration
// description: '통합 테스트용 PostgreSQL 17 Alpine Testcontainers 서비스 연결 스프링 테스트 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 모든 settlebook-api 통합 테스트가 H2 인메모리 DB가 아닌 실제 PostgreSQL 17(RLS·파티션·지연 트리거)
//   환경을 공유해 데이터베이스 방언 차이로 인한 거짓 통과를 원천 차단해야 했다.
// [동작] 준비: @TestConfiguration(proxyBeanMethods = false)으로 postgres:17-alpine 컨테이너 빈 선언 →
//   실행: @ServiceConnection으로 Spring Boot DataSource·Flyway 연결 속성을 자동 주입 →
//   단언: SettlebookApiApplicationTests 및 M1~M4 통합 테스트가 동일 PostgreSQL 17 컨테이너에 정상 연결됨.
// [확인] 이 설정을 임포트하는 전체 settlebook-api 통합 테스트 스위트 통과(./gradlew check, 2026-12-13).
// [한계] 로컬 Docker 호스트 가용성에 의존하며, Google Cloud Pub/Sub 에뮬레이터 등 보조 컨테이너는 각 테스트에서 별도 선언한다.

package com.settlebook.api;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
			.withDatabaseName("settlebook_settlement")
			.withUsername("settlebook_admin")
			.withPassword("settlebook_admin_dev");
	}
}
