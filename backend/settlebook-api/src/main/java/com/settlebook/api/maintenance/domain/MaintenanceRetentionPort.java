// ---
// title: settlebook-api/maintenance/domain/MaintenanceRetentionPort
// description: '데이터 보존 배치 삭제와 월별 감사 파티션 점검·생성을 추상화하는 아웃바운드 도메인 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-27'
// ---
// [왜] maintenance.application의 MaintenanceRetentionWorker가 jOOQ 영속 어댑터 구현체에 직접 결합하지 않도록
//   보존 정리 및 파티션 점검 계약을 maintenance.domain 포트로 역전시킨다.
// [동작] 활성 테넌트 조회, 토큰·아웃박스·UX 텔레메트리 배치 삭제, 월별 파티션 누락 조회·자동 생성 계약을 선언한다.
// [확인] MaintenanceRetentionWorkerTest, ProductionResilienceIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 PostgreSQL jOOQ·Routine 구현은 maintenance.infra.MaintenanceRetentionRepository가 제공한다.

package com.settlebook.api.maintenance.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface MaintenanceRetentionPort {

	List<UUID> findActiveTenantIds();

	default List<UUID> findAllTenantIds() {
		return findActiveTenantIds();
	}

	int purgeExpiredRefreshTokensBatch(OffsetDateTime expiredBefore, OffsetDateTime revokedBefore, int batchLimit);

	int purgeExpiredRefreshTokensForTenantBatch(
		UUID tenantId,
		OffsetDateTime expiredBefore,
		OffsetDateTime revokedBefore,
		int batchLimit
	);

	int purgePublishedOutboxBatch(OffsetDateTime publishedBefore, int batchLimit);

	int purgeExpiredUxTelemetryBatch(OffsetDateTime createdBefore, int batchLimit);

	List<String> findMissingMonthlyPartitions(LocalDate startMonth, int monthsAhead);

	List<String> ensureUpcomingMonthlyPartitions(LocalDate startMonth, int monthsAhead);

	default long countDefaultPartitionRows() {
		return 0L;
	}

	default boolean isAppRoleOverprivileged() {
		return false;
	}
}
