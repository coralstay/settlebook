// ---
// title: settlebook-api/tenancy/infra/JdbcTenantTransactionExecutor
// description: '독립 트랜잭션마다 비슈퍼유저 역할과 로컬 테넌트 세션 변수를 설정해 행 수준 보안을 강제하는 JDBC 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-27'
// ---
// [왜] 커넥션 풀 공유 환경에서 애플리케이션 버그로 인한 교차 고객사 데이터 노출을 PostgreSQL 엔진 수준에서 원천 차단하면서
//   raw JdbcTemplate·SET LOCAL ROLE 구현을 tenancy.infra 경계 내부에 캡슐화해야 한다.
// [동작] REQUIRES_NEW 트랜잭션을 열어 SET LOCAL ROLE settlebook_app과 트랜잭션 로컬 set_config(app.current_tenant_id)를
//   적용하고, 일반 읽기 전용 트랜잭션(executeAsTenantReadOnly)에는 1,000ms Fail-Fast statement_timeout을 강제하며
//   대용량 CSV 스트리밍(executeAsTenantStreamingReadOnly)과 분리하고, pg_stat_database 버퍼 적중률 조회를 제공한다.
// [확인] M1FoundationIntegrationTest, M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest,
//   M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] 모든 호출이 새 물리 트랜잭션을 여므로 중첩 호출 시 커넥션을 추가 점유하며 호출자 트랜잭션과 롤백을 공유하지 않는다.

package com.settlebook.api.tenancy.infra;

import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.tenancy.domain.TenantContext;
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
 * PostgreSQL JDBC implementation of {@link TenantTransactionExecutor} enforcing Row-Level Security.
 */
@Component
public class JdbcTenantTransactionExecutor implements TenantTransactionExecutor {

	private static final long DEFAULT_READ_STATEMENT_TIMEOUT_MILLIS = 1_000L;
	private static final long DEFAULT_WRITE_STATEMENT_TIMEOUT_MILLIS = 15_000L;
	private static final long DEFAULT_LOCK_TIMEOUT_MILLIS = 5_000L;

	private final TransactionTemplate requiresNewTemplate;
	private final TransactionTemplate requiresNewReadOnlyTemplate;
	private final TransactionTemplate repeatableReadTemplate;
	private final TransactionTemplate repeatableReadOnlyTemplate;
	private final JdbcTemplate jdbcTemplate;
	private final long readStatementTimeoutMillis;
	private final long writeStatementTimeoutMillis;
	private final long lockTimeoutMillis;

	public JdbcTenantTransactionExecutor(PlatformTransactionManager transactionManager, JdbcTemplate jdbcTemplate) {
		this(
			transactionManager,
			jdbcTemplate,
			DEFAULT_READ_STATEMENT_TIMEOUT_MILLIS,
			DEFAULT_WRITE_STATEMENT_TIMEOUT_MILLIS,
			DEFAULT_LOCK_TIMEOUT_MILLIS
		);
	}

	public JdbcTenantTransactionExecutor(
		PlatformTransactionManager transactionManager,
		JdbcTemplate jdbcTemplate,
		long readStatementTimeoutMillis
	) {
		this(
			transactionManager,
			jdbcTemplate,
			readStatementTimeoutMillis,
			DEFAULT_WRITE_STATEMENT_TIMEOUT_MILLIS,
			DEFAULT_LOCK_TIMEOUT_MILLIS
		);
	}

	@Autowired
	public JdbcTenantTransactionExecutor(
		PlatformTransactionManager transactionManager,
		JdbcTemplate jdbcTemplate,
		@Value("${settlebook.database.read-statement-timeout-ms:1000}") long readStatementTimeoutMillis,
		@Value("${settlebook.database.write-statement-timeout-ms:15000}") long writeStatementTimeoutMillis,
		@Value("${settlebook.database.lock-timeout-ms:5000}") long lockTimeoutMillis
	) {
		this.requiresNewTemplate = new TransactionTemplate(transactionManager);
		this.requiresNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.requiresNewReadOnlyTemplate = new TransactionTemplate(transactionManager);
		this.requiresNewReadOnlyTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.requiresNewReadOnlyTemplate.setReadOnly(true);
		this.repeatableReadTemplate = new TransactionTemplate(transactionManager);
		this.repeatableReadTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.repeatableReadTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		this.repeatableReadOnlyTemplate = new TransactionTemplate(transactionManager);
		this.repeatableReadOnlyTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.repeatableReadOnlyTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		this.repeatableReadOnlyTemplate.setReadOnly(true);
		this.jdbcTemplate = jdbcTemplate;
		this.readStatementTimeoutMillis = Math.clamp(readStatementTimeoutMillis, 100L, 15_000L);
		this.writeStatementTimeoutMillis = Math.clamp(writeStatementTimeoutMillis, 1_000L, 60_000L);
		this.lockTimeoutMillis = Math.clamp(lockTimeoutMillis, 500L, 30_000L);
	}

	@Override
	public long readStatementTimeoutMillis() {
		return readStatementTimeoutMillis;
	}

	@Override
	public <T> T executeAsTenant(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(requiresNewTemplate, tenantId, writeStatementTimeoutMillis, action);
	}

	@Override
	public <T> T executeAsTenantReadOnly(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(requiresNewReadOnlyTemplate, tenantId, readStatementTimeoutMillis, action);
	}

	@Override
	public <T> T executeAsTenantStreamingReadOnly(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(requiresNewReadOnlyTemplate, tenantId, null, action);
	}

	@Override
	public <T> T executeAsTenantRepeatableRead(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(repeatableReadTemplate, tenantId, writeStatementTimeoutMillis, action);
	}

	@Override
	public <T> T executeAsTenantRepeatableReadOnly(UUID tenantId, Supplier<T> action) {
		return executeWithTemplate(repeatableReadOnlyTemplate, tenantId, readStatementTimeoutMillis, action);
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
		UUID previousTenantId = TenantContext.get().orElse(null);
		TenantContext.set(tenantId);
		try {
			return template.execute(status -> {
				jdbcTemplate.execute("SET LOCAL ROLE settlebook_app");
				applyTransactionLocalSettings(tenantId, statementTimeoutMillis);
				return action.get();
			});
		} finally {
			restoreTenantContext(previousTenantId);
		}
	}

	private void applyTransactionLocalSettings(UUID tenantId, Long statementTimeoutMillis) {
		if (statementTimeoutMillis != null && statementTimeoutMillis > 0L) {
			jdbcTemplate.queryForObject(
				"SELECT set_config('app.current_tenant_id', ?, true) || '|' "
					+ "|| set_config('statement_timeout', ?, true) || '|' "
					+ "|| set_config('lock_timeout', ?, true)",
				String.class,
				tenantId.toString(),
				statementTimeoutMillis + "ms",
				lockTimeoutMillis + "ms"
			);
			return;
		}
		jdbcTemplate.queryForObject(
			"SELECT set_config('app.current_tenant_id', ?, true) || '|' || set_config('lock_timeout', ?, true)",
			String.class,
			tenantId.toString(),
			lockTimeoutMillis + "ms"
		);
	}

	private static void restoreTenantContext(UUID previousTenantId) {
		if (previousTenantId != null) {
			TenantContext.set(previousTenantId);
		} else {
			TenantContext.clear();
		}
	}

	@Override
	public DatabaseBufferStats queryCurrentDatabaseBufferStats() {
		return requiresNewReadOnlyTemplate.execute(status -> jdbcTemplate.queryForObject(
			"SELECT COALESCE(blks_hit, 0), COALESCE(blks_read, 0), COALESCE(numbackends, 0), "
				+ "COALESCE(NULLIF(current_setting('max_connections', true), '')::integer, 25) "
				+ "FROM pg_stat_database WHERE datname = current_database()",
			(resultSet, rowNum) -> {
				long blocksHit = resultSet.getLong(1);
				long blocksRead = resultSet.getLong(2);
				int activeBackends = resultSet.getInt(3);
				int maxConnections = Math.max(1, resultSet.getInt(4));
				long totalBlocks = blocksHit + blocksRead;
				double hitRatioPercent = totalBlocks == 0L
					? 100.0d
					: Math.round((blocksHit * 10_000.0d) / totalBlocks) / 100.0d;
				return new DatabaseBufferStats(
					blocksHit, blocksRead, hitRatioPercent, activeBackends, maxConnections
				);
			}
		));
	}

	@Override
	public void runAsTenant(UUID tenantId, Runnable action) {
		executeAsTenant(tenantId, () -> {
			action.run();
			return null;
		});
	}

	@Override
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

	@Override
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

	@Override
	public <T> T executeSystemTransaction(Supplier<T> action) {
		return requiresNewTemplate.execute(status -> action.get());
	}

	@Override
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

	@Override
	public <T> T executeWithoutTenantContext(Supplier<T> action) {
		return requiresNewTemplate.execute(status -> {
			jdbcTemplate.execute("SET LOCAL ROLE settlebook_app");
			return action.get();
		});
	}
}
