// ---
// title: settlebook-api/caching/application/TenantOffboardingCacheInvalidator
// description: '테넌트 오프보딩(ARCHIVED) 시 BEFORE_COMMIT 에포크 증가와 AFTER_COMMIT 즉시 L4·Valkey·CDN 무효화를 분리 실행하는 리스너'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] Spring @TransactionalEventListener(AFTER_COMMIT) 시점에는 PostgreSQL 트랜잭션이 이미 커밋되어
//   app.current_tenant_id가 초기화되고 TransactionSynchronizationManager.isSynchronizationActive()는 여전히 참이므로,
//   AFTER_COMMIT 안에서 invalidateNamespaceAfterCommit을 호출하면 RLS 위반(42501)과 동기화 콜백 유실이 발생한다.
// [동작] BEFORE_COMMIT에서 활성 테넌트 RLS 트랜잭션 안에서 4개 CacheNamespace의 cache_versions 에포크를 증가시키고,
//   AFTER_COMMIT에서 evictNamespaceImmediately로 로컬 Caffeine·중앙 Valkey 무효화와 tenant-portal-{code} CDN 태그 퍼지를
//   개별 장애 격리로 즉시 실행하며, AFTER_ROLLBACK 시 대기 에포크 맵을 정리한다.
// [확인] SecurityAndFinancialHardeningCycle2IntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] CDN 태그 무효화는 CloudCdnTagPurgePort Fail-Open 정책을 따른다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.CdnTagPurgePort;
import com.settlebook.api.kernel.event.PrincipalAccessChangedEvent;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Coordinates RLS-safe BEFORE_COMMIT cache_versions epoch bumps with isolated AFTER_COMMIT local/Valkey
 * eviction and Cloud CDN portal tag invalidation upon tenant offboarding.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantOffboardingCacheInvalidator {

	private final TwoTierCacheService twoTierCacheService;
	private final CdnTagPurgePort cdnTagPurgePort;
	private final Map<UUID, Map<CacheNamespace, Long>> pendingOffboardEpochs = new ConcurrentHashMap<>();

	@TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
	public void bumpEpochsBeforeOffboardingCommit(PrincipalAccessChangedEvent event) {
		if (!event.tenantOffboarded() || event.tenantId() == null) {
			return;
		}
		UUID tenantId = event.tenantId();
		Map<CacheNamespace, Long> bumpedEpochs = new EnumMap<>(CacheNamespace.class);
		for (CacheNamespace namespace : CacheNamespace.values()) {
			long nextEpoch = twoTierCacheService.bumpNamespaceEpochInActiveTransaction(namespace, tenantId);
			bumpedEpochs.put(namespace, nextEpoch);
		}
		pendingOffboardEpochs.put(tenantId, bumpedEpochs);
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
	public void clearPendingEpochsAfterRollback(PrincipalAccessChangedEvent event) {
		if (event.tenantOffboarded() && event.tenantId() != null) {
			pendingOffboardEpochs.remove(event.tenantId());
		}
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	public void evictCachesAndCdnAfterOffboardingCommit(PrincipalAccessChangedEvent event) {
		if (!event.tenantOffboarded() || event.tenantId() == null) {
			return;
		}
		UUID tenantId = event.tenantId();
		Map<CacheNamespace, Long> bumpedEpochs = pendingOffboardEpochs.remove(tenantId);
		for (CacheNamespace namespace : CacheNamespace.values()) {
			long epoch = bumpedEpochs != null ? bumpedEpochs.getOrDefault(namespace, 0L) : 0L;
			evictNamespaceSafely(namespace, tenantId, epoch);
		}
		purgePortalTagSafely(tenantId, event.tenantCode());
	}

	private void evictNamespaceSafely(CacheNamespace namespace, UUID tenantId, long epoch) {
		try {
			twoTierCacheService.evictNamespaceImmediately(namespace, tenantId, epoch);
		} catch (RuntimeException evictionException) {
			log.error(
				"Isolated L4/Valkey eviction failure after tenant offboarding namespace={} tenantId={}: {}",
				namespace,
				tenantId,
				evictionException.getMessage()
			);
		}
	}

	private void purgePortalTagSafely(UUID tenantId, String tenantCode) {
		if (tenantCode == null || tenantCode.isBlank()) {
			return;
		}
		String portalTag = CacheKeyPolicy.buildTenantPortalCdnTag(tenantCode);
		try {
			cdnTagPurgePort.purgeTags(List.of(portalTag), "tenant_offboarded");
			log.info("Evicted L4 namespaces and CDN portal tag={} after tenant offboarding tenantId={}", portalTag, tenantId);
		} catch (RuntimeException purgeException) {
			log.error(
				"Isolated Cloud CDN portal tag purge failure after tenant offboarding tag={} tenantId={}: {}",
				portalTag,
				tenantId,
				purgeException.getMessage()
			);
		}
	}
}
