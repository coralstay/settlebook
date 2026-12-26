// ---
// title: settlebook-api/maintenance/infra/MaintenanceRetentionRepository
// description: '만료 리프레시 토큰과 발행 완료 아웃박스 행을 제한 배치로 정리하는 jOOQ 영속 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-27'
// ---
// [왜] refresh_tokens와 outbox_events가 정리 없이 누적되면 장기 운영 시 디스크 고갈과 인덱스 팽창(Bloat)을 유발하므로 제한된 배치로 안전하게 삭제해야 한다.
// [동작] 활성 고객사 목록을 조회하고, 만료·폐기된 refresh_tokens와 PUBLISHED 상태의 오래된 outbox_events를 LIMIT 배치 단위로 삭제한다.
// [확인] ProductionResilienceIntegrationTest와 ArchitectureBoundaryTest로 검증한다.
// [한계] purgePublishedOutboxBatch는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 안에서 호출해야 한다.

package com.settlebook.api.maintenance.infra;

import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static com.settlebook.api.jooq.Tables.REFRESH_TOKENS;

import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.jooq.Routines;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.maintenance.domain.MaintenanceRetentionPort;
import com.settlebook.api.maintenance.domain.RetentionPolicy;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * Hexagonal jOOQ repository implementing MaintenanceRetentionPort for bounded batch purges and partition checks.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class MaintenanceRetentionRepository implements MaintenanceRetentionPort {

	private final TenantRepository tenantRepository;
	private final DSLContext dsl;

	@Override
	public List<UUID> findActiveTenantIds() {
		return tenantRepository.findIdsByStatus("ACTIVE");
	}

	@Override
	public List<UUID> findAllTenantIds() {
		return tenantRepository.findAllIds();
	}

	public int purgeExpiredRefreshTokensBatch(OffsetDateTime expiredBefore, OffsetDateTime revokedBefore, int batchLimit) {
		List<UUID> ids = dsl.select(REFRESH_TOKENS.ID)
			.from(REFRESH_TOKENS)
			.where(REFRESH_TOKENS.EXPIRES_AT.lt(expiredBefore)
				.or(REFRESH_TOKENS.REVOKED_AT.isNotNull().and(REFRESH_TOKENS.REVOKED_AT.lt(revokedBefore))))
			.limit(batchLimit)
			.forUpdate()
			.skipLocked()
			.fetch(REFRESH_TOKENS.ID);
		if (ids.isEmpty()) {
			return 0;
		}
		return dsl.deleteFrom(REFRESH_TOKENS)
			.where(REFRESH_TOKENS.ID.in(ids))
			.execute();
	}

	public int purgeExpiredRefreshTokensForTenantBatch(
		UUID tenantId,
		OffsetDateTime expiredBefore,
		OffsetDateTime revokedBefore,
		int batchLimit
	) {
		List<UUID> ids = dsl.select(REFRESH_TOKENS.ID)
			.from(REFRESH_TOKENS)
			.where(REFRESH_TOKENS.TENANT_ID.eq(tenantId))
			.and(REFRESH_TOKENS.EXPIRES_AT.lt(expiredBefore)
				.or(REFRESH_TOKENS.REVOKED_AT.isNotNull().and(REFRESH_TOKENS.REVOKED_AT.lt(revokedBefore))))
			.limit(batchLimit)
			.forUpdate()
			.skipLocked()
			.fetch(REFRESH_TOKENS.ID);
		if (ids.isEmpty()) {
			return 0;
		}
		return dsl.deleteFrom(REFRESH_TOKENS)
			.where(REFRESH_TOKENS.ID.in(ids))
			.and(REFRESH_TOKENS.TENANT_ID.eq(tenantId))
			.execute();
	}

	public int purgePublishedOutboxBatch(OffsetDateTime publishedBefore, int batchLimit) {
		List<UUID> ids = dsl.select(OUTBOX_EVENTS.ID)
			.from(OUTBOX_EVENTS)
			.where(OUTBOX_EVENTS.STATUS.eq(OutboxStatus.PUBLISHED.name()))
			.and(OUTBOX_EVENTS.PUBLISHED_AT.lt(publishedBefore))
			.limit(batchLimit)
			.forUpdate()
			.skipLocked()
			.fetch(OUTBOX_EVENTS.ID);
		if (ids.isEmpty()) {
			return 0;
		}
		return dsl.deleteFrom(OUTBOX_EVENTS)
			.where(OUTBOX_EVENTS.ID.in(ids))
			.execute();
	}

	public int purgeExpiredUxTelemetryBatch(OffsetDateTime createdBefore, int batchLimit) {
		Integer deleted = Routines.purgeExpiredUxTelemetryEvents(dsl.configuration(), createdBefore, batchLimit);
		return deleted != null ? deleted : 0;
	}

	@Override
	public List<String> findMissingMonthlyPartitions(LocalDate startMonth, int monthsAhead) {
		String[] rawExisting = Routines.listExistingAuditPartitions(dsl.configuration());
		Set<String> existing = rawExisting != null ? new HashSet<>(Arrays.asList(rawExisting)) : Set.of();
		return RetentionPolicy.findMissingPartitionNames(startMonth, monthsAhead, existing);
	}

	@Override
	public List<String> ensureUpcomingMonthlyPartitions(LocalDate startMonth, int monthsAhead) {
		String[] created = Routines.ensureUpcomingMonthlyPartitions(dsl.configuration(), startMonth, monthsAhead);
		return created != null ? List.of(created) : List.of();
	}

	@Override
	public long countDefaultPartitionRows() {
		Long count = Routines.countDefaultPartitionRows(dsl.configuration());
		return count != null ? count : 0L;
	}

	@Override
	public boolean isAppRoleOverprivileged() {
		Boolean overprivileged = Routines.isAppRoleOverprivileged(dsl.configuration());
		return Boolean.TRUE.equals(overprivileged);
	}
}
