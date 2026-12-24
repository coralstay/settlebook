// ---
// title: settlebook-api/caching/infra/CacheVersionRepository
// description: 'V21 cache_versions 테이블의 8바이트 테넌트·네임스페이스 버전 에포크를 타입 안전 jOOQ로 조회·증가하는 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] Cloud Run Tier 0(cpu_idle=true) 환경에서는 상시 PG LISTEN 커넥션 없이도 다중 인스턴스가 경량 8바이트
//   버전 에포크만 조회해 캐시 변경 여부를 판단하고 변경 시에만 본문을 Pull할 수 있어야 한다.
// [동작] jOOQ 생성 테이블 CACHE_VERSIONS를 사용해 행 수준 보안(RLS) 트랜잭션 내에서 에포크 조회(findEpoch)와
//   원자적 UPSERT 증가(incrementEpoch)를 수행한다.
// [확인] CachingStrategyIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor의 행 수준 보안 트랜잭션 내부에서 호출해야 한다.

package com.settlebook.api.caching.infra;

import static com.settlebook.api.jooq.Tables.CACHE_VERSIONS;

import com.settlebook.api.caching.domain.CacheNamespace;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * Type-safe jOOQ repository for V21 cache_versions 8-byte epoch tracking under PostgreSQL RLS.
 */
@Repository
@RequiredArgsConstructor
public class CacheVersionRepository {

	private final DSLContext dslContext;

	public long findEpoch(UUID tenantId, CacheNamespace namespace) {
		Long epochValue = dslContext.select(CACHE_VERSIONS.VERSION_EPOCH)
			.from(CACHE_VERSIONS)
			.where(CACHE_VERSIONS.TENANT_ID.eq(tenantId))
			.and(CACHE_VERSIONS.NAMESPACE.eq(namespace.namespaceKey()))
			.fetchOne(CACHE_VERSIONS.VERSION_EPOCH);
		return epochValue != null ? epochValue : 0L;
	}

	public long incrementEpoch(UUID tenantId, CacheNamespace namespace) {
		OffsetDateTime currentUtc = OffsetDateTime.now(ZoneOffset.UTC);
		Long updatedEpoch = dslContext.insertInto(CACHE_VERSIONS)
			.set(CACHE_VERSIONS.TENANT_ID, tenantId)
			.set(CACHE_VERSIONS.NAMESPACE, namespace.namespaceKey())
			.set(CACHE_VERSIONS.VERSION_EPOCH, 1L)
			.set(CACHE_VERSIONS.UPDATED_AT, currentUtc)
			.onConflict(CACHE_VERSIONS.TENANT_ID, CACHE_VERSIONS.NAMESPACE)
			.doUpdate()
			.set(CACHE_VERSIONS.VERSION_EPOCH, CACHE_VERSIONS.VERSION_EPOCH.plus(1L))
			.set(CACHE_VERSIONS.UPDATED_AT, currentUtc)
			.returningResult(CACHE_VERSIONS.VERSION_EPOCH)
			.fetchOne(CACHE_VERSIONS.VERSION_EPOCH);
		return updatedEpoch != null ? updatedEpoch : 1L;
	}
}
