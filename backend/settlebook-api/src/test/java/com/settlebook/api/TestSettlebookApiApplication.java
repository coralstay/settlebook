// ---
// title: settlebook-api/test/TestSettlebookApiApplication
// description: '로컬 개발 시 Testcontainers PostgreSQL 17을 자동 띄워 settlebook-api를 실행하는 테스트 부트스트랩'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 개발자가 별도 PostgreSQL 인스턴스를 설치·기동하지 않고도 IDE나 Gradle testRun에서
//   TestcontainersConfiguration이 결합된 settlebook-api를 즉시 실행할 수 있는 진입점이 필요했다.
// [동작] 준비: SettlebookApiApplication::main에 TestcontainersConfiguration을 결합 →
//   실행: SpringApplication.from(...).with(...).run(args) 호출 →
//   단언: PostgreSQL 17 컨테이너가 자동 기동되고 애플리케이션이 해당 DB에 연결되어 시작됨.
// [확인] 컴파일 및 전체 테스트 스위트 빌드 통과(./gradlew check, 2026-12-13). main() 직접 수동 기동 실행은 미검증.
// [한계] 자동화 JUnit 테스트로 main() 기동·종료 수명주기를 실행하지 않으며, 로컬 수동 개발 실행 보조 용도에 한정된다.

package com.settlebook.api;

import org.springframework.boot.SpringApplication;

public class TestSettlebookApiApplication {

	public static void main(String[] args) {
		SpringApplication.from(SettlebookApiApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
