// ---
// title: settlebook-api/config/SchedulingConfig
// description: '아웃박스 주기적 중계를 위한 Spring 스케줄링 조건부 활성화 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 운영·개발 환경에서는 OutboxRelayWorker의 @Scheduled 주기 실행을 켜되, 통합 테스트에서는
//   백그라운드 폴링이 결정론적 검증을 방해하지 않도록 설정으로 끌 수 있어야 한다.
// [동작] settlebook.scheduling.enabled 속성이 true이거나 생략된 경우(matchIfMissing = true)에만
//   @EnableScheduling을 활성화하고, Pub/Sub 스케줄러 빈과 충돌하지 않도록 @Primary 전용 taskScheduler(4스레드)를 등록한다.
// [확인] SettlebookApiApplicationTests 및 실운영 GKE 기동 로그(TaskSchedulerRouter 경고 제거)로 확인.
// [한계] 분산 스케줄러 락 설정은 포함하지 않으며, 다중 인스턴스 환경에서의 중복 중계 방지는
//   OutboxRelayWorker의 데이터베이스 행 잠금(FOR UPDATE SKIP LOCKED)과 가시성 임대에 의존한다.

package com.settlebook.api.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "settlebook.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {

	@Bean(name = "taskScheduler")
	@Primary
	TaskScheduler settlebookTaskScheduler() {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		scheduler.setPoolSize(4);
		scheduler.setThreadNamePrefix("settlebook-sched-");
		scheduler.setWaitForTasksToCompleteOnShutdown(true);
		scheduler.setAwaitTerminationSeconds(15);
		return scheduler;
	}
}
