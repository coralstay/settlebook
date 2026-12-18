// ---
// title: settlebook-api/maintenance/MaintenanceRetentionWorker
// description: '만료 리프레시 토큰과 발행 완료 아웃박스 행을 제한 배치로 주기 정리하는 운영 유지보수 워커'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-17'
// ---
// [왜] 완료된 아웃박스 행과 만료·폐기된 리프레시 토큰이 무한 누적되어 Cloud SQL 20 GB 디스크 고갈과 인덱스 팽창을 일으키는 장애를 예방한다.
// [동작] 매일 새벽 03:15(Asia/Seoul)에 리프레시 토큰 정리·발행 완료 아웃박스 정리·향후 3개월 월별 파티션 존재 점검을
//   독립 장애 격리 블록으로 실행하며, 삭제 배치는 FOR UPDATE SKIP LOCKED로 다중 파드 경합을 피한다.
// [확인] ProductionResilienceIntegrationTest와 ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 파드 환경에서 동시에 실행되어도 멱등하게 동작하지만 분산 스케줄러 잠금은 별도 도입하지 않았다.

package com.settlebook.api.maintenance;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Periodically purges stale PUBLISHED outbox rows and expired/revoked refresh tokens in bounded batches.
 */
@Slf4j
@Component
public class MaintenanceRetentionWorker {

	private static final int BATCH_LIMIT = 1_000;
	private static final int MAX_BATCHES_PER_RUN = 10;
	private static final long REFRESH_TOKEN_RETENTION_DAYS = 30L;
	private static final long OUTBOX_RETENTION_DAYS = 14L;
	private static final int PARTITION_HORIZON_MONTHS = 3;

	private final MaintenanceRetentionRepository retentionRepository;
	private final TenantTransactionExecutor tenantTx;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	public MaintenanceRetentionWorker(
		MaintenanceRetentionRepository retentionRepository,
		TenantTransactionExecutor tenantTx,
		PlatformTransactionManager transactionManager,
		Clock clock
	) {
		this.retentionRepository = retentionRepository;
		this.tenantTx = tenantTx;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	@Scheduled(cron = "0 15 3 * * *", zone = "Asia/Seoul")
	public void runScheduledRetentionPurge() {
		OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		int purgedTokens = 0;
		int purgedOutbox = 0;
		try {
			purgedTokens = purgeExpiredRefreshTokens(now.minusDays(REFRESH_TOKEN_RETENTION_DAYS));
		} catch (Exception ex) {
			log.error("Expired refresh token purge failed; continuing remaining maintenance steps", ex);
		}
		try {
			purgedOutbox = purgePublishedOutboxEvents(now.minusDays(OUTBOX_RETENTION_DAYS));
		} catch (Exception ex) {
			log.error("Published outbox purge failed; continuing remaining maintenance steps", ex);
		}
		try {
			List<String> missingPartitions = checkUpcomingMonthlyPartitions(now.toLocalDate());
			if (!missingPartitions.isEmpty()) {
				log.warn("Missing upcoming monthly partitions within {} months (run ensure_monthly_partitions as admin): {}",
					PARTITION_HORIZON_MONTHS, missingPartitions);
			}
		} catch (Exception ex) {
			log.warn("Monthly partition horizon check failed: {}", ex.getMessage());
		}
		if (purgedTokens > 0 || purgedOutbox > 0) {
			log.info("Retention purge completed: expiredRefreshTokens={} publishedOutboxEvents={}",
				purgedTokens, purgedOutbox);
		}
	}

	public List<String> checkUpcomingMonthlyPartitions(LocalDate referenceDate) {
		LocalDate monthStart = referenceDate.withDayOfMonth(1);
		List<String> missing = transactionTemplate.execute(
			status -> retentionRepository.findMissingMonthlyPartitions(monthStart, PARTITION_HORIZON_MONTHS)
		);
		return missing != null ? missing : List.of();
	}

	public int purgeExpiredRefreshTokens(OffsetDateTime cutoff) {
		int totalDeleted = 0;
		for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
			Integer deleted = transactionTemplate.execute(
				status -> retentionRepository.purgeExpiredRefreshTokensBatch(cutoff, cutoff, BATCH_LIMIT)
			);
			int count = deleted != null ? deleted : 0;
			totalDeleted += count;
			if (count < BATCH_LIMIT) {
				break;
			}
		}
		return totalDeleted;
	}

	public int purgePublishedOutboxEvents(OffsetDateTime cutoff) {
		int totalDeleted = 0;
		for (UUID tenantId : retentionRepository.findActiveTenantIds()) {
			try {
				for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
					int deleted = tenantTx.executeAsTenant(
						tenantId,
						() -> retentionRepository.purgePublishedOutboxBatch(cutoff, BATCH_LIMIT)
					);
					totalDeleted += deleted;
					if (deleted < BATCH_LIMIT) {
						break;
					}
				}
			} catch (Exception ex) {
				log.warn("Retention purge failed for tenantId={}: {}", tenantId, ex.getMessage());
			}
		}
		return totalDeleted;
	}
}
