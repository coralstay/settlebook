// ---
// title: external-simulator/ExternalSimulatorApplication
// description: '외부 배달 플랫폼 웹훅 발송기·회계 ERP·카오스 장애 주입 시뮬레이터 Spring Boot 진입점'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 로컬 개발·부하 테스트·장애 복구 시연에서 외부 배달 플랫폼과 외부 회계 ERP를 실제 프로세스 경계의
//   별도 HTTP 서버로 재현할 독립 Spring Boot 애플리케이션 진입점이 필요했다.
// [동작] 입력: 명령줄 인자(args) 및 application.yml 설정 → 처리: SpringApplication.run으로 컴포넌트 스캔과
//   내장 서블릿 컨테이너를 부트스트랩해 /sim/chaos · /sim/delivery · /erp/v1/vouchers 노출 → 출력: 실행 중인 시뮬레이터 서버.
// [확인] ExternalSimulatorApplicationTests(contextLoads) · AccountingErpSimulatorTests(./gradlew check, 2026-12-13).
// [한계] 시뮬레이터 전용 인메모리 상태를 사용하므로 프로세스 재시작 시 저장된 전표와 장애 설정이 초기화되며
//   운영 환경 배포를 전제하지 않는다.

package com.settlebook.simulator;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ExternalSimulatorApplication {

	public static void main(String[] args) {
		SpringApplication.run(ExternalSimulatorApplication.class, args);
	}

}
