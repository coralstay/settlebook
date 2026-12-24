// ---
// title: settlebook-api/tenancy/TenantTransactionExecutor
// description: '독립 트랜잭션마다 비슈퍼유저 역할과 로컬 테넌트 세션 변수를 설정해 행 수준 보안을 강제하는 실행기'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 커넥션 풀 공유 환경에서 애플리케이션 버그로 인한 교차 고객사 데이터 노출을 PostgreSQL 엔진 수준에서 원천 차단해야 한다.
// [동작] REQUIRES_NEW 트랜잭션을 열어 SET LOCAL ROLE settlebook_app과 트랜잭션 로컬 set_config(app.current_tenant_id)를
//   적용하고, 일반 읽기 전용 트랜잭션(executeAsTenantReadOnly)에는 1,000ms Fail-Fast statement_timeout을 강제하며
//   대용량 CSV 스트리밍(executeAsTenantStreamingReadOnly)과 분리하고, pg_stat_database 버퍼 적중률 조회를 제공한다.
// [확인] M1FoundationIntegrationTest(격리·미설정 0행 fail-closed), M2SecurityAndRulesIntegrationTest,
//   M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M3PubSubEmulatorIntegrationTest,
//   M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 모든 호출이 새 물리 트랜잭션을 여므로 중첩 호출 시 커넥션을 추가 점유하며 호출자 트랜잭션과 롤백을 공유하지 않는다.

package com.settlebook.api.tenancy;

import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes a database transaction under PostgreSQL Row-Level Security enforcement.
 *
 * Uses SET LOCAL ROLE settlebook_app and set_config('app.current_tenant_id', ..., true) so both the role
 * switch and tenant setting are strictly transaction-scoped and automatically cleared when the
 * connection returns to HikariCP.
 */
@Component
public class TenantTransactionExecutor {

	private static final long DEFAULT_READ_STATEMENT_TIMEOUT_MILLIS = 1_000L;

	private final TransactionTemplate requiresNewTemplate;
	private final TransactionTemplate requiresNewReadOnlyTemplate;
	private final TransactionTemplate repeatableReadTemplate;
	private final JdbcTemplate jdbcTemplate;
	private final long readStatementTimeoutMillis;

	public record DatabaseBufferStats(
		long blocksHit,
		long blocksRead,
		double bufferHitRatioPercent,
		int activeBackends
	) {
	}

	public TenantTransactionExecutor(PlatformTransactionManager transactionManager, JdbcTemplate jdbcTemplate) {
		this(transactionManager, jdbcTemplate, DEFAULT_READ_STATEMENT_TIMEOUT_MILLIS);
	}

	@Autowired
	public TenantTransactionExecutor(
		PlatformTransactionManager transactionManager,
		JdbcTemplate jdbcTemplate,
		@Value("${settlebook.database.read-statement-timeout-ms:1000}") long readStatementTimeoutMillis
	) {
		this.requiresNewTemplate = new TransactionTemplate(transactionManager);
		this.requiresNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW); // ---- 1
		this.requiresNewReadOnlyTemplate = new TransactionTemplate(transactionManager);
		this.requiresNewReadOnlyTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.requiresNewReadOnlyTemplate.setReadOnly(true);
		this.repeatableReadTemplate = new TransactionTemplate(transactionManager);
		this.repeatableReadTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.repeatableReadTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		this.jdbcTemplate = jdbcTemplate;
		this.readStatementTimeoutMillis = Math.clamp(readStatementTimeoutMillis, 100L, 15_000L);
	}

	public long readStatementTimeoutMillis() {
		return readStatementTimeoutMillis;
	}

	public <T> T executeAsTenant(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(requiresNewTemplate, tenantId, null, action);
	}

	/**
	 * Executes a read-only tenant-isolated transaction (SET TRANSACTION READ ONLY + Hibernate flush MANUAL)
	 * with a strict local statement_timeout (default 1,000ms) so warm read APIs enforce the <= 2,000ms worst-case budget.
	 */
	public <T> T executeAsTenantReadOnly(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(requiresNewReadOnlyTemplate, tenantId, readStatementTimeoutMillis, action);
	}

	/**
	 * Executes a read-only tenant-isolated transaction for bulk streaming exports (CSV) using the connection default
	 * statement_timeout (15,000ms) instead of the interactive 1,000ms interactive API Fail-Fast budget.
	 */
	public <T> T executeAsTenantStreamingReadOnly(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(requiresNewReadOnlyTemplate, tenantId, null, action);
	}

	/**
	 * Executes a tenant-isolated transaction under PostgreSQL REPEATABLE READ snapshot isolation
	 * so multi-table financial reconciliations observe one consistent point-in-time snapshot.
	 */
	public <T> T executeAsTenantRepeatableRead(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(repeatableReadTemplate, tenantId, null, action);
	}

	private <T> T executeWithTemplate(
		TransactionTemplate template,
		UUID tenantId,
		Long statementTimeoutMillis,
		Supplier<T> action
	) {
		if (tenantId == null) {
			throw new IllegalArgumentException("tenantId must not be null");
		}
		UUID previous = TenantContext.get().orElse(null);
		TenantContext.set(tenantId);
		try {
			return template.execute(status -> {
				jdbcTemplate.execute("SET LOCAL ROLE settlebook_app"); // ---- 2
				jdbcTemplate.queryForObject( // ---- 3
					"SELECT set_config('app.current_tenant_id', ?, true)",
					String.class,
					tenantId.toString()
				);
				applyLocalStatementTimeout(statementTimeoutMillis);
				return action.get();
			});
		} finally {
			restoreTenantContext(previous);
		}
	}

	private void applyLocalStatementTimeout(Long statementTimeoutMillis) {
		if (statementTimeoutMillis != null && statementTimeoutMillis > 0L) {
			jdbcTemplate.queryForObject(
				"SELECT set_config('statement_timeout', ?, true)",
				String.class,
				statementTimeoutMillis + "ms"
			);
		}
	}

	private static void restoreTenantContext(UUID previous) {
		if (previous != null) {
			TenantContext.set(previous);
		} else {
			TenantContext.clear();
		}
	}

	/**
	 * Reads current PostgreSQL database shared-buffer cache hit statistics (non-PII operational metadata).
	 */
	public DatabaseBufferStats queryCurrentDatabaseBufferStats() {
		return requiresNewReadOnlyTemplate.execute(status -> jdbcTemplate.queryForObject(
			"SELECT COALESCE(blks_hit, 0), COALESCE(blks_read, 0), COALESCE(numbackends, 0) "
				+ "FROM pg_stat_database WHERE datname = current_database()",
			(resultSet, rowNum) -> {
				long blocksHit = resultSet.getLong(1);
				long blocksRead = resultSet.getLong(2);
				int activeBackends = resultSet.getInt(3);
				long totalBlocks = blocksHit + blocksRead;
				double hitRatioPercent = totalBlocks == 0L
					? 100.0d
					: Math.round((blocksHit * 10_000.0d) / totalBlocks) / 100.0d;
				return new DatabaseBufferStats(blocksHit, blocksRead, hitRatioPercent, activeBackends);
			}
		));
	}

	public void runAsTenant(UUID tenantId, Runnable action) {
		executeAsTenant(tenantId, () -> {
			action.run();
			return null;
		});
	}

	/**
	 * Acquires a PostgreSQL transaction-scoped exclusive advisory lock inside an active tenant transaction
	 * so application services do not depend directly on JdbcTemplate.
	 */
	public void acquireAdvisoryXactLock(String lockKey) {
		if (lockKey == null || lockKey.isBlank()) {
			throw new IllegalArgumentException("lockKey must not be blank");
		}
		jdbcTemplate.queryForObject(
			"SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
			Object.class,
			lockKey
		);
	}

	/**
	 * Attempts to acquire a PostgreSQL transaction-scoped exclusive advisory lock without blocking.
	 * Returns true if the lock was obtained in the active transaction, false if held concurrently.
	 */
	public boolean tryAcquireAdvisoryXactLock(String lockKey) {
		if (lockKey == null || lockKey.isBlank()) {
			throw new IllegalArgumentException("lockKey must not be blank");
		}
		Boolean acquired = jdbcTemplate.queryForObject(
			"SELECT pg_try_advisory_xact_lock(hashtextextended(?, 0))",
			Boolean.class,
			lockKey
		);
		return Boolean.TRUE.equals(acquired);
	}

	/**
	 * Executes a system-scoped (non-RLS root table) transaction for tenant provisioning or demo seeding.
	 */
	public <T> T executeSystemTransaction(Supplier<T> action) {
		return requiresNewTemplate.execute(status -> action.get());
	}

	/**
	 * Acquires a PostgreSQL transaction-scoped shared advisory lock so concurrent write transactions
	 * proceed in parallel while serializing strictly against exclusive transitions (e.g. period close/reopen).
	 */
	public void acquireSharedAdvisoryXactLock(String lockKey) {
		if (lockKey == null || lockKey.isBlank()) {
			throw new IllegalArgumentException("lockKey must not be blank");
		}
		jdbcTemplate.queryForObject(
			"SELECT pg_advisory_xact_lock_shared(hashtextextended(?, 0))",
			Object.class,
			lockKey
		);
	}

	/**
	 * Executes a transaction as non-superuser settlebook_app WITHOUT setting app.current_tenant_id.
	 * Useful for verifying fail-closed RLS behavior (0 rows visible without tenant context).
	 */
	public <T> T executeWithoutTenantContext(Supplier<T> action) {
		return requiresNewTemplate.execute(status -> {
			jdbcTemplate.execute("SET LOCAL ROLE settlebook_app");
			return action.get();
		});
	}
}

// ======== 노트 ========
// 1 독립 트랜잭션 경계 강제
//   설명: PROPAGATION_REQUIRES_NEW로 호출자 트랜잭션과 완전히 분리된 경계를 열어 SET LOCAL 역할·테넌트 설정이 외부 트랜잭션으로 번지는 사고를 막는다.
//   관련: M1FoundationIntegrationTest.java, docs/adr/0001-architecture-and-tech-stack.md
//   개념: 트랜잭션 격리 전파(REQUIRES_NEW), 세션 오염 방지
// 2 비슈퍼유저 역할 로컬 전환
//   설명: NOBYPASSRLS 속성을 가진 settlebook_app 역할로 트랜잭션 범위만 전환해 PostgreSQL 행 수준 보안 정책 우회를 차단한다.
//   관련: docs/adr/0001-architecture-and-tech-stack.md, M1FoundationIntegrationTest.java
//   개념: 행 수준 보안(PostgreSQL Row-Level Security), 최소 권한 원칙
// 3 트랜잭션 로컬 테넌트 바인딩
//   설명: set_config 세 번째 인자 is_local=true로 테넌트 식별자를 현재 트랜잭션에만 한정해 HikariCP 풀 반환 시 다른 고객사 요청으로 누수되지 않게 한다.
//   관련: M1FoundationIntegrationTest.java, M3HardeningAndEdgeCaseTest.java
//   개념: 트랜잭션 스코프 세션 변수(Transaction-Local GUC), 커넥션 풀 안전성
