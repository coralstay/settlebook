// ---
// title: settlebook-api/test/kernel/DatabaseSaturationDetectorTest
// description: '데이터베이스 풀 고갈·타임아웃 원인 체인 판별 유틸리티 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] JpaTransactionManager가 감싼 CannotCreateTransactionException·SQLTransientConnectionException을
//   일반 내부 오류(500)와 정확히 구분해 503 Retry-After로 전환하는지 빠르게 검증해야 한다.
// [동작] 직·간접 중첩 원인 체인과 비포화 예외(IllegalArgumentException·IllegalStateException)의 판정 결과를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests '*DatabaseSaturationDetectorTest*'로 검증한다.
// [한계] 실제 HikariCP 풀 고갈 통합 검증은 PoolSaturationAndForwardedIpIntegrationTest가 수행한다.

package com.settlebook.api.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

class DatabaseSaturationDetectorTest {

	@Test
	void detectsNestedHikariTimeoutWrappedInJpaTransactionException() {
		SQLTransientConnectionException hikariTimeout = new SQLTransientConnectionException(
			"settlebook-api-hikari - Connection is not available, request timed out after 1000ms"
		);
		CannotCreateTransactionException jpaWrapper = new CannotCreateTransactionException(
			"Could not open JPA EntityManager for transaction",
			hikariTimeout
		);
		TransactionSystemException outerWrapper = new TransactionSystemException("Transaction failure", hikariTimeout);

		assertThat(DatabaseSaturationDetector.isDatabaseSaturation(jpaWrapper)).isTrue();
		assertThat(DatabaseSaturationDetector.isDatabaseSaturation(outerWrapper)).isTrue();
		assertThat(DatabaseSaturationDetector.isDatabaseSaturation(new CoalescedReadTimeoutException(1_200L, "daily"))).isTrue();
	}

	@Test
	void ignoresNonSaturationDomainAndRuntimeExceptions() {
		assertThat(DatabaseSaturationDetector.isDatabaseSaturation(null)).isFalse();
		assertThat(DatabaseSaturationDetector.isDatabaseSaturation(new IllegalArgumentException("bad input"))).isFalse();
		assertThat(DatabaseSaturationDetector.isDatabaseSaturation(
			new TransactionSystemException("JPA validation error", new IllegalStateException("constraint"))
		)).isFalse();
	}
}
