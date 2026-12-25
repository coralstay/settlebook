// ---
// title: settlebook-api/tenancy/domain/TenantContext
// description: '현재 요청·워커 스레드의 테넌트 식별자를 ThreadLocal과 SLF4J MDC에 동기 보관하는 컨텍스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 요청 필터·컨트롤러·로그 출력 전반이 동일한 활성 고객사 식별자를 참조하고 스레드 재사용 시 오염을 방지해야 한다.
// [동작] ThreadLocal과 SLF4J MDC의 tenantId 키를 함께 설정·조회·필수 검증·제거하며 null 설정 시 즉시 초기화한다.
// [확인] M1FoundationIntegrationTest, M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest,
//   M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest, ArchitectureBoundaryTest로 검증했다.
// [한계] ThreadLocal 기반이므로 별도 자식 스레드나 비동기 풀로 컨텍스트가 자동 전파되지 않으며 명시적 전달이 필요하다.

package com.settlebook.api.tenancy.domain;

import java.util.Optional;
import java.util.UUID;
import lombok.experimental.UtilityClass;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/**
 * Holds the active tenant identifier for the current request/worker execution and mirrors it to SLF4J MDC.
 */
@UtilityClass
public class TenantContext {

	private static final String MDC_TENANT_KEY = "tenantId";
	private static final ThreadLocal<UUID> CURRENT_TENANT = new ThreadLocal<>();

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

	/**
	 * Resolves the active tenant ID from TenantContext (tenant-scoped JWT) or falls back to an explicit
	 * request parameter for SUPER_ADMIN operators.
	 */
	public static UUID resolveRequired(@Nullable UUID requestedTenantId) {
		UUID scoped = CURRENT_TENANT.get();
		if (scoped != null) {
			return scoped;
		}
		if (requestedTenantId == null) {
			throw new IllegalArgumentException("tenantId is required for SUPER_ADMIN requests");
		}
		return requestedTenantId;
	}

	public static void clear() {
		CURRENT_TENANT.remove();
		MDC.remove(MDC_TENANT_KEY);
	}
}
