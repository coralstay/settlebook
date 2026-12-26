// ---
// title: settlebook-api/maintenance/application/MaintenanceRetentionWorker
// description: '만료 리프레시 토큰과 발행 완료 아웃박스 행을 제한 배치로 주기·수동 정리하는 운영 유지보수 워커'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-27'
// ---
// [왜] 완료된 아웃박스 행과 만료·폐기된 리프레시 토큰이 무한 누적되어 Cloud SQL 20 GB 디스크 고갈과 인덱스 팽창을
//   일으키는 장애를 예방하고, 스케줄링이 비활성화된 Cloud Run 서버리스 환경에서도 관리자 API 호출로 동일 정리를 실행해야 한다.
// [동작] 매일 새벽 03:15(Asia/Seoul) 또는 runRetentionPurgeNow() 수동 호출 시 리프레시 토큰 정리(30일)·발행 완료 아웃박스
//   정리(14일)·향후 3개월 월별 파티션 존재 점검을 독립 장애 격리 블록으로 실행해 RetentionPurgeSummary를 반환한다.
// [확인] MaintenanceRetentionWorkerTest, ProductionResilienceIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 다중 인스턴스 환경에서 동시에 실행되어도 FOR UPDATE SKIP LOCKED로 멱등하게 동작하지만 분산 스케줄러 잠금은 별도 도입하지 않았다.

package com.settlebook.api.maintenance.application;

import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.maintenance.domain.MaintenanceRetentionPort;
import com.settlebook.api.maintenance.domain.RetentionPolicy;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntSupplier;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Periodically or on-demand purges stale PUBLISHED outbox rows and expired/revoked refresh tokens in bounded batches.
 */
@Slf4j
@Component
public class MaintenanceRetentionWorker {

	private final MaintenanceRetentionPort retentionPort;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;
	private final MeterRegistry meterRegistry;

	public MaintenanceRetentionWorker(
		MaintenanceRetentionPort retentionPort,
		TenantTransactionExecutor tenantTransactionExecutor,
		PlatformTransactionManager transactionManager,
		Clock clock
	) {
		this(retentionPort, tenantTransactionExecutor, transactionManager, clock, new SimpleMeterRegistry());
	}

	@Autowired
	public MaintenanceRetentionWorker(
		MaintenanceRetentionPort retentionPort,
		TenantTransactionExecutor tenantTransactionExecutor,
		PlatformTransactionManager transactionManager,
		Clock clock,
		MeterRegistry meterRegistry
	) {
		this.retentionPort = retentionPort;
		this.tenantTransactionExecutor = tenantTransactionExecutor;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.clock = clock;
		this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
	}

	@Scheduled(cron = "0 15 3 * * *", zone = "Asia/Seoul")
	public void runScheduledRetentionPurge() {
		runRetentionPurgeNow();
	}

	public RetentionPurgeSummary runRetentionPurgeNow() {
		return executeRetentionPurge(null);
	}

	public RetentionPurgeSummary runRetentionPurgeForTenant(@NonNull UUID tenantId) {
		return executeRetentionPurge(tenantId);
	}

	private RetentionPurgeSummary executeRetentionPurge(UUID scopedTenantId) {
		Instant currentInstant = clock.instant();
		OffsetDateTime currentUtcTime = OffsetDateTime.ofInstant(currentInstant, ZoneOffset.UTC);
		List<String> stepErrors = new ArrayList<>();

		int purgedRefreshTokens = executePurgeStep(
			"refresh_tokens",
			"refresh_token_purge_failed",
			"Expired refresh token purge failed; continuing remaining maintenance steps",
			stepErrors,
			() -> runScopedRefreshTokenPurge(scopedTenantId, RetentionPolicy.refreshTokenCutoff(currentUtcTime))
		);
		int purgedOutboxEvents = executePurgeStep(
			"outbox_events",
			"outbox_purge_failed",
			"Published outbox purge failed; continuing remaining maintenance steps",
			stepErrors,
			() -> runScopedOutboxPurge(scopedTenantId, RetentionPolicy.outboxCutoff(currentUtcTime))
		);
		int purgedUxTelemetryEvents = executePurgeStep(
			"ux_telemetry_events",
			"ux_telemetry_purge_failed",
			"UX telemetry retention purge failed; continuing remaining maintenance steps",
			stepErrors,
			() -> runScopedUxTelemetryPurge(scopedTenantId, RetentionPolicy.uxTelemetryCutoff(currentUtcTime))
		);

		List<String> missingPartitions = reconcileUpcomingMonthlyPartitions(currentUtcTime.toLocalDate(), stepErrors);
		logPurgeSummaryIfNonZero(scopedTenantId, purgedRefreshTokens, purgedOutboxEvents, purgedUxTelemetryEvents);
		return new RetentionPurgeSummary(
			purgedRefreshTokens,
			purgedOutboxEvents,
			purgedUxTelemetryEvents,
			missingPartitions,
			stepErrors,
			currentInstant
		);
	}

	private int runScopedRefreshTokenPurge(UUID scopedTenantId, OffsetDateTime cutoff) {
		return scopedTenantId == null
			? purgeExpiredRefreshTokens(cutoff)
			: purgeExpiredRefreshTokensForTenant(scopedTenantId, cutoff);
	}

	private int runScopedOutboxPurge(UUID scopedTenantId, OffsetDateTime cutoff) {
		return scopedTenantId == null
			? purgePublishedOutboxEvents(cutoff)
			: purgePublishedOutboxEventsForTenant(scopedTenantId, cutoff);
	}

	private int runScopedUxTelemetryPurge(UUID scopedTenantId, OffsetDateTime cutoff) {
		return scopedTenantId == null
			? purgeExpiredUxTelemetryEvents(cutoff)
			: purgeExpiredUxTelemetryEventsForTenant(scopedTenantId, cutoff);
	}

	private void logPurgeSummaryIfNonZero(
		UUID scopedTenantId,
		int purgedRefreshTokens,
		int purgedOutboxEvents,
		int purgedUxTelemetryEvents
	) {
		if (purgedRefreshTokens + purgedOutboxEvents + purgedUxTelemetryEvents == 0) {
			return;
		}
		log.info(
			"Retention purge completed: tenantScope={} expiredRefreshTokens={} publishedOutboxEvents={} expiredUxTelemetryEvents={}",
			scopedTenantId != null ? scopedTenantId : "ALL",
			purgedRefreshTokens,
			purgedOutboxEvents,
			purgedUxTelemetryEvents
		);
	}

	private int executePurgeStep(
		String metricTargetTag,
		String errorCode,
		String failureLogMessage,
		List<String> stepErrors,
		IntSupplier purgeAction
	) {
		try {
			int purgedCount = purgeAction.getAsInt();
			if (purgedCount > 0) {
				meterRegistry.counter("settlebook.maintenance.purged.total", "target", metricTargetTag).increment(purgedCount);
			}
			return purgedCount;
		} catch (Exception exception) {
			log.error(failureLogMessage, exception);
			stepErrors.add(errorCode);
			meterRegistry.counter("settlebook.maintenance.errors.total", "step", metricTargetTag).increment();
			return 0;
		}
	}

	private List<String> reconcileUpcomingMonthlyPartitions(LocalDate referenceDate, List<String> stepErrors) {
		try {
			List<String> missingPartitions = checkUpcomingMonthlyPartitions(referenceDate);
			if (!missingPartitions.isEmpty()) {
				missingPartitions = tryAutoEnsureMonthlyPartitions(referenceDate, missingPartitions, stepErrors);
			}
			if (!missingPartitions.isEmpty()) {
				log.warn(
					"Missing upcoming monthly partitions within {} months after auto-ensure attempt: {}",
					RetentionPolicy.PARTITION_HORIZON_MONTHS,
					missingPartitions
				);
			}
			long defaultPartitionRows = countDefaultPartitionRows();
			if (defaultPartitionRows > 0L) {
				log.error(
					"DEFAULT audit partition contains {} rows; manual partition split required before affected month rollover",
					defaultPartitionRows
				);
				meterRegistry.counter("settlebook.maintenance.default_partition.alert.total").increment();
			}
			if (isAppRoleOverprivileged()) {
				log.error(
					"Database role settlebook_app retains elevated privileges (CREATEDB/CREATEROLE/cloudsqlsuperuser); revoke immediately"
				);
				meterRegistry.counter("settlebook.maintenance.role_privilege.alert.total").increment();
			}
			return missingPartitions;
		} catch (Exception exception) {
			log.warn("Monthly partition horizon check failed: {}", exception.getMessage());
			stepErrors.add("partition_horizon_check_failed");
			meterRegistry.counter("settlebook.maintenance.errors.total", "step", "partition_check").increment();
			return List.of();
		}
	}

	public long countDefaultPartitionRows() {
		Long rowCount = transactionTemplate.execute(status -> retentionPort.countDefaultPartitionRows());
		return rowCount != null ? rowCount : 0L;
	}

	public boolean isAppRoleOverprivileged() {
		Boolean result = transactionTemplate.execute(status -> retentionPort.isAppRoleOverprivileged());
		return Boolean.TRUE.equals(result);
	}

	private List<String> tryAutoEnsureMonthlyPartitions(
		LocalDate referenceDate,
		List<String> missingPartitions,
		List<String> stepErrors
	) {
		try {
			List<String> createdPartitions = ensureUpcomingMonthlyPartitions(referenceDate);
			if (!createdPartitions.isEmpty()) {
				log.info("Auto-created upcoming monthly partitions: {}", createdPartitions);
				meterRegistry.counter("settlebook.maintenance.partitions.created.total").increment(createdPartitions.size());
			}
			return checkUpcomingMonthlyPartitions(referenceDate);
		} catch (Exception partitionCreationException) {
			log.warn(
				"Automatic monthly partition creation failed for missing partitions {}: {}",
				missingPartitions,
				partitionCreationException.getMessage()
			);
			stepErrors.add("partition_auto_ensure_failed");
			meterRegistry.counter("settlebook.maintenance.errors.total", "step", "partition_auto_ensure").increment();
			return missingPartitions;
		}
	}

	public List<String> checkUpcomingMonthlyPartitions(LocalDate referenceDate) {
		LocalDate monthStart = referenceDate.withDayOfMonth(1);
		List<String> missing = transactionTemplate.execute(
			status -> retentionPort.findMissingMonthlyPartitions(monthStart, RetentionPolicy.PARTITION_HORIZON_MONTHS)
		);
		return missing != null ? missing : List.of();
	}

	public List<String> ensureUpcomingMonthlyPartitions(LocalDate referenceDate) {
		LocalDate monthStart = referenceDate.withDayOfMonth(1);
		List<String> created = transactionTemplate.execute(
			status -> retentionPort.ensureUpcomingMonthlyPartitions(monthStart, RetentionPolicy.PARTITION_HORIZON_MONTHS)
		);
		return created != null ? created : List.of();
	}

	public int purgeExpiredRefreshTokens(OffsetDateTime cutoff) {
		int totalDeleted = 0;
		for (int i = 0; i < RetentionPolicy.MAX_BATCHES_PER_RUN; i++) {
			Integer deleted = transactionTemplate.execute(
				status -> retentionPort.purgeExpiredRefreshTokensBatch(cutoff, cutoff, RetentionPolicy.BATCH_LIMIT)
			);
			int count = deleted != null ? deleted : 0;
			totalDeleted += count;
			if (count < RetentionPolicy.BATCH_LIMIT) {
				break;
			}
		}
		return totalDeleted;
	}

	public int purgeExpiredRefreshTokensForTenant(@NonNull UUID tenantId, OffsetDateTime cutoff) {
		int totalDeleted = 0;
		for (int i = 0; i < RetentionPolicy.MAX_BATCHES_PER_RUN; i++) {
			Integer deleted = transactionTemplate.execute(
				status -> retentionPort.purgeExpiredRefreshTokensForTenantBatch(
					tenantId, cutoff, cutoff, RetentionPolicy.BATCH_LIMIT
				)
			);
			int count = deleted != null ? deleted : 0;
			totalDeleted += count;
			if (count < RetentionPolicy.BATCH_LIMIT) {
				break;
			}
		}
		return totalDeleted;
	}

	public int purgePublishedOutboxEvents(OffsetDateTime cutoff) {
		int totalDeleted = 0;
		for (UUID tenantId : retentionPort.findAllTenantIds()) {
			try {
				totalDeleted += purgePublishedOutboxEventsForTenant(tenantId, cutoff);
			} catch (Exception exception) {
				log.warn("Retention purge failed for tenantId={}: {}", tenantId, exception.getMessage());
			}
		}
		return totalDeleted;
	}

	public int purgePublishedOutboxEventsForTenant(@NonNull UUID tenantId, OffsetDateTime cutoff) {
		int totalDeleted = 0;
		for (int batchIndex = 0; batchIndex < RetentionPolicy.MAX_BATCHES_PER_RUN; batchIndex++) {
			int deleted = tenantTransactionExecutor.executeAsTenant(
				tenantId,
				() -> retentionPort.purgePublishedOutboxBatch(cutoff, RetentionPolicy.BATCH_LIMIT)
			);
			totalDeleted += deleted;
			if (deleted < RetentionPolicy.BATCH_LIMIT) {
				break;
			}
		}
		return totalDeleted;
	}

	public int purgeExpiredUxTelemetryEvents(OffsetDateTime cutoff) {
		int totalDeleted = 0;
		for (UUID tenantId : retentionPort.findAllTenantIds()) {
			try {
				totalDeleted += purgeExpiredUxTelemetryEventsForTenant(tenantId, cutoff);
			} catch (Exception exception) {
				log.warn("UX telemetry retention purge failed for tenantId={}: {}", tenantId, exception.getMessage());
			}
		}
		return totalDeleted;
	}

	public int purgeExpiredUxTelemetryEventsForTenant(@NonNull UUID tenantId, OffsetDateTime cutoff) {
		int totalDeleted = 0;
		for (int batchIndex = 0; batchIndex < RetentionPolicy.MAX_BATCHES_PER_RUN; batchIndex++) {
			int deleted = tenantTransactionExecutor.executeAsTenant(
				tenantId,
				() -> retentionPort.purgeExpiredUxTelemetryBatch(cutoff, RetentionPolicy.BATCH_LIMIT)
			);
			totalDeleted += deleted;
			if (deleted < RetentionPolicy.BATCH_LIMIT) {
				break;
			}
		}
		return totalDeleted;
	}

	public record RetentionPurgeSummary(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int purgedExpiredRefreshTokens,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int purgedPublishedOutboxEvents,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int purgedUxTelemetryEvents,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> missingUpcomingPartitions,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> stepErrors,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant executedAt
	) {
		public RetentionPurgeSummary {
			ContractGuards.requireNonNegative(purgedExpiredRefreshTokens, "purgedExpiredRefreshTokens");
			ContractGuards.requireNonNegative(purgedPublishedOutboxEvents, "purgedPublishedOutboxEvents");
			ContractGuards.requireNonNegative(purgedUxTelemetryEvents, "purgedUxTelemetryEvents");
			missingUpcomingPartitions = ContractGuards.immutableList(missingUpcomingPartitions, "missingUpcomingPartitions");
			stepErrors = ContractGuards.immutableList(stepErrors, "stepErrors");
		}
	}
}
