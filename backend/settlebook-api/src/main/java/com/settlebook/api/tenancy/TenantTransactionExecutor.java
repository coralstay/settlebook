package com.settlebook.api.tenancy;

import java.util.UUID;
import java.util.function.Supplier;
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

	private final TransactionTemplate requiresNewTemplate;
	private final JdbcTemplate jdbcTemplate;

	public TenantTransactionExecutor(PlatformTransactionManager transactionManager, JdbcTemplate jdbcTemplate) {
		this.requiresNewTemplate = new TransactionTemplate(transactionManager);
		this.requiresNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.jdbcTemplate = jdbcTemplate;
	}

	public <T> T executeAsTenant(UUID tenantId, Supplier<T> action) {
		if (tenantId == null) {
			throw new IllegalArgumentException("tenantId must not be null");
		}
		UUID previous = TenantContext.get().orElse(null);
		TenantContext.set(tenantId);
		try {
			return requiresNewTemplate.execute(status -> {
				jdbcTemplate.execute("SET LOCAL ROLE settlebook_app");
				jdbcTemplate.queryForObject(
					"SELECT set_config('app.current_tenant_id', ?, true)",
					String.class,
					tenantId.toString()
				);
				return action.get();
			});
		} finally {
			if (previous != null) {
				TenantContext.set(previous);
			} else {
				TenantContext.clear();
			}
		}
	}

	public void runAsTenant(UUID tenantId, Runnable action) {
		executeAsTenant(tenantId, () -> {
			action.run();
			return null;
		});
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
