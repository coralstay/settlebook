// ---
// title: settlebook-api/maintenance/MaintenanceRetentionWorker
// description: '만료 리프레시 토큰과 발행 완료 아웃박스 행을 제한 배치로 주기 정리하는 운영 유지보수 워커'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 완료된 아웃박스 행과 만료·폐기된 리프레시 토큰이 무한 누적되어 Cloud SQL 20 GB 디스크 고갈과 인덱스 팽창을 일으키는 장애를 예방한다.
// [동작] 매일 새벽 03:15(Asia/Seoul)에 짧은 트랜잭션으로 만료 30일 경과 리프레시 토큰과 발행 완료 14일 경과 아웃박스 행을 최대 1,000건 배치씩 정리한다.
// [확인] ProductionResilienceIntegrationTest와 ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 파드 환경에서 동시에 실행되어도 멱등하게 동작하지만 분산 스케줄러 잠금은 별도 도입하지 않았다.

package com.settlebook.api.maintenance;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Periodically purges stale PUBLISHED outbox rows and expired/revoked refresh tokens in bounded batches.
 */
@Component
public class MaintenanceRetentionWorker {

	private static final Logger log = LoggerFactory.getLogger(MaintenanceRetentionWorker.class);
	private static final int BATCH_LIMIT = 1_000;
	private static final int MAX_BATCHES_PER_RUN = 10;
	private static final long REFRESH_TOKEN_RETENTION_DAYS = 30L;
	private static final long OUTBOX_RETENTION_DAYS = 14L;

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
		int purgedTokens = purgeExpiredRefreshTokens(now.minusDays(REFRESH_TOKEN_RETENTION_DAYS));
		int purgedOutbox = purgePublishedOutboxEvents(now.minusDays(OUTBOX_RETENTION_DAYS));
		if (purgedTokens > 0 || purgedOutbox > 0) {
			log.info("Retention purge completed: expiredRefreshTokens={} publishedOutboxEvents={}",
				purgedTokens, purgedOutbox);
		}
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
