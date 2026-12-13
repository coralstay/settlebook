package com.settlebook.api.tenancy;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * Holds the active tenant identifier for the current request/worker execution and mirrors it to SLF4J MDC.
 */
public final class TenantContext {

	private static final String MDC_TENANT_KEY = "tenantId";
	private static final ThreadLocal<UUID> CURRENT_TENANT = new ThreadLocal<>();

	private TenantContext() {
	}

	public static void set(UUID tenantId) {
		if (tenantId == null) {
			clear();
			return;
		}
		CURRENT_TENANT.set(tenantId);
		MDC.put(MDC_TENANT_KEY, tenantId.toString());
	}

	public static Optional<UUID> get() {
		return Optional.ofNullable(CURRENT_TENANT.get());
	}

	public static UUID require() {
		UUID tenantId = CURRENT_TENANT.get();
		if (tenantId == null) {
			throw new IllegalStateException("TenantContext is not set for the current execution");
		}
		return tenantId;
	}

	public static void clear() {
		CURRENT_TENANT.remove();
		MDC.remove(MDC_TENANT_KEY);
	}
}
