// ---
// title: settlebook-api/config/TimeConfig
// description: '전역 UTC Clock 빈을 제공해 서비스별 시간 의존성을 표준 Spring 주입으로 통일하는 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 각 서비스가 생성자 내부에서 Clock.systemUTC()를 직접 호출하던 중복을 제거하고, 표준 Spring 빈 주입과 결정론적 시간 테스트 주입을 일관되게 지원해야 한다.
// [동작] 애플리케이션 전역에 단일 Clock.systemUTC() 빈을 등록한다.
// [확인] ./gradlew check 통합 테스트 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 한국 영업일 경계(Asia/Seoul) 변환은 원천 UTC 시각을 받은 뒤 SettlementCalculationEngine에서 수행한다.

package com.settlebook.api.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides the shared UTC Clock bean across all application services and security filters.
 */
@Configuration
public class TimeConfig {

	@Bean
	Clock systemClock() {
		return Clock.systemUTC();
	}
}
