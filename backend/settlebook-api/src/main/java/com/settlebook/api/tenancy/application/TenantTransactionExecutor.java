// ---
// title: settlebook-api/tenancy/application/TenantTransactionExecutor
// description: '행 수준 보안(RLS) 격리 트랜잭션·권고 락·버퍼 통계 조회를 정의하는 테넌트 트랜잭션 실행 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-27'
// ---
// [왜] 모든 업무 모듈의 응용 서비스가 PostgreSQL/JdbcTemplate 세부 구현(tenancy.infra)에 직접 결합하지 않도록
//   테넌트 격리 트랜잭션 계약을 순수 응용 포트로 역전시킨다.
// [동작] 쓰기·읽기 전용(Fail-Fast)·스트리밍 읽기·REPEATABLE READ·시스템 트랜잭션·공유/배타 권고 락·
//   pg_stat_database 버퍼 통계 조회 메서드를 선언한다.
// [확인] ArchitectureBoundaryTest 및 전체 통합 테스트(./gradlew :settlebook-api:check)로 검증한다.
// [한계] 실제 SET LOCAL ROLE 및 set_config 실행은 tenancy.infra.JdbcTenantTransactionExecutor가 구현한다.

package com.settlebook.api.tenancy.application;

import java.util.UUID;
import java.util.function.Supplier;

public interface TenantTransactionExecutor {

	record DatabaseBufferStats(
		long blocksHit,
		long blocksRead,
		double bufferHitRatioPercent,
		int activeBackends,
		int maxConnections
	) {
		public DatabaseBufferStats(
			long blocksHit,
			long blocksRead,
			double bufferHitRatioPercent,
			int activeBackends
		) {
			this(blocksHit, blocksRead, bufferHitRatioPercent, activeBackends, 25);
		}
	}

	long readStatementTimeoutMillis();

	<T> T executeAsTenant(UUID tenantId, Supplier<T> action);

	<T> T executeAsTenantReadOnly(UUID tenantId, Supplier<T> action);

	<T> T executeAsTenantStreamingReadOnly(UUID tenantId, Supplier<T> action);

	<T> T executeAsTenantRepeatableRead(UUID tenantId, Supplier<T> action);

	default <T> T executeAsTenantRepeatableReadOnly(UUID tenantId, Supplier<T> action) {
		return executeAsTenantReadOnly(tenantId, action);
	}

	DatabaseBufferStats queryCurrentDatabaseBufferStats();

	void runAsTenant(UUID tenantId, Runnable action);

	void acquireAdvisoryXactLock(String lockKey);

	boolean tryAcquireAdvisoryXactLock(String lockKey);

	<T> T executeSystemTransaction(Supplier<T> action);

	void acquireSharedAdvisoryXactLock(String lockKey);

	<T> T executeWithoutTenantContext(Supplier<T> action);
}
