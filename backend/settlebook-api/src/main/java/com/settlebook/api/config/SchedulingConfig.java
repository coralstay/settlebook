// ---
// title: settlebook-api/config/SchedulingConfig
// description: '아웃박스 주기적 중계를 위한 Spring 스케줄링 조건부 활성화 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 운영·개발 환경에서는 OutboxRelayWorker의 @Scheduled 주기 실행을 켜되, 통합 테스트에서는
//   백그라운드 폴링이 결정론적 검증을 방해하지 않도록 설정으로 끌 수 있어야 한다.
// [동작] settlebook.scheduling.enabled 속성이 true이거나 생략된 경우(matchIfMissing = true)에만
//   @EnableScheduling을 활성화한다.
// [확인] 미검증 — 테스트 설정(src/test/resources/application.yaml)에서 settlebook.scheduling.enabled=false로
//   비활성화되어 자동 스케줄러 실행은 통합 테스트에서 직접 검증하지 않으며, 조건부 비활성화 상태의
//   컨텍스트 기동(SettlebookApiApplicationTests)과 ArchitectureBoundaryTest만 확인됨.
// [한계] 분산 스케줄러 락 설정은 포함하지 않으며, 다중 인스턴스 환경에서의 중복 중계 방지는
//   OutboxRelayWorker의 데이터베이스 행 잠금(FOR UPDATE SKIP LOCKED)과 가시성 임대에 의존한다.

package com.settlebook.api.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "settlebook.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
