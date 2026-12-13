// ---
// title: settlebook-api/SettlebookApiApplication
// description: 'Settlebook 정산·복식부기 백엔드 Spring Boot 애플리케이션 진입점'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] com.settlebook.api 하위 모든 설정·도메인·보안·정산·수집·아웃박스·전표·대사 컴포넌트를
//   스캔해 정산 백엔드 서버를 기동하는 단일 진입점이 필요하다.
// [동작] @SpringBootApplication으로 자동 설정과 컴포넌트 스캔을 활성화하고 main 메서드에서
//   SpringApplication.run(SettlebookApiApplication.class, args)으로 내장 웹 서버와 애플리케이션
//   컨텍스트를 기동한다.
// [확인] SettlebookApiApplicationTests.contextLoads()와 M1FoundationIntegrationTest·
//   M2SecurityAndRulesIntegrationTest·M3EndToEndPipelineIntegrationTest·
//   M3HardeningAndEdgeCaseTest·M3PubSubEmulatorIntegrationTest·
//   M4ReconciliationAndQueryOptimizationTest의 @SpringBootTest 기동 및 ArchitectureBoundaryTest
//   정적 검사로 검증됨.
// [한계] 프로필별 초기화 로직이나 커스텀 실행 인자 처리는 이 클래스에 두지 않고 application.yaml과
//   개별 @Configuration·ApplicationRunner 빈에 위임한다.

package com.settlebook.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class SettlebookApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(SettlebookApiApplication.class, args);
	}

}
