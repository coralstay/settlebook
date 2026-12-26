// ---
// title: settlebook-api/kernel/DatabaseSaturationDetector
// description: '예외 원인 체인을 순회해 데이터베이스 커넥션 풀 고갈·쿼리 타임아웃·잠금 경합 예외를 프레임워크 비의존 방식으로 판별하는 순수 커널 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] JpaTransactionManager는 HikariCP 커넥션 타임아웃(SQLTransientConnectionException)을
//   CannotCreateTransactionException으로 감싸기 때문에, GlobalExceptionHandler와 서블릿 필터가
//   동일한 판별 기준을 공유하지 않으면 실제 풀 고갈 시 503 Retry-After 대신 미처리 HTTP 500이 반환된다.
// [동작] 예외 원인 체인을 최대 12단계까지 순회해 커넥션 풀·잠금·쿼리 타임아웃 계열 예외 클래스명과
//   CoalescedReadTimeoutException 여부를 판별한다(Spring·JDBC·Hibernate 임포트 0건으로 공유 커널 순수성 유지).
// [확인] GlobalExceptionHandler·WebhookSignatureVerificationFilter·CachingStrategyIntegrationTest(실풀 고갈 503 재현)로 검증한다.
// [한계] 예외 클래스명 기반 판별이므로 커스텀 래퍼가 원인을 삼키고 메시지를 대체하는 경우에는 탐지할 수 없다.

package com.settlebook.api.kernel;

import java.util.Set;

/**
 * Pure kernel classifier detecting transient database connection-pool, lock, or query-timeout saturation
 * across nested exception cause chains without introducing Spring or JDBC dependencies into kernel.
 */
public final class DatabaseSaturationDetector {

	private static final int MAX_CAUSE_DEPTH = 12;

	private static final Set<String> SATURATION_EXCEPTION_SIMPLE_NAMES = Set.of(
		"SQLTransientConnectionException",
		"SQLTimeoutException",
		"SQLTransientException",
		"JDBCConnectionException",
		"CannotCreateTransactionException",
		"CannotGetJdbcConnectionException",
		"QueryTimeoutException",
		"CannotAcquireLockException",
		"DeadlockLoserDataAccessException",
		"PessimisticLockingFailureException",
		"LockTimeoutException",
		"CoalescedReadTimeoutException"
	);

	private DatabaseSaturationDetector() {
	}

	public static boolean isDatabaseSaturation(Throwable rootException) {
		Throwable currentCause = rootException;
		int traversedDepth = 0;
		while (currentCause != null && traversedDepth < MAX_CAUSE_DEPTH) {
			if (isDirectSaturationException(currentCause)) {
				return true;
			}
			Throwable nextCause = currentCause.getCause();
			if (nextCause == currentCause) {
				return false;
			}
			currentCause = nextCause;
			traversedDepth++;
		}
		return false;
	}

	private static boolean isDirectSaturationException(Throwable throwable) {
		if (throwable instanceof CoalescedReadTimeoutException) {
			return true;
		}
		return SATURATION_EXCEPTION_SIMPLE_NAMES.contains(throwable.getClass().getSimpleName());
	}
}
