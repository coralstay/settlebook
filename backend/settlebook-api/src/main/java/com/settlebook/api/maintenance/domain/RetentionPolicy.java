// ---
// title: settlebook-api/maintenance/domain/RetentionPolicy
// description: '데이터 보존 기간·배치 상한 및 향후 월별 감사 파티션 누락 판정 순수 도메인 정책'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 파일 수가 적은 maintenance 모듈도 DDD 4계층을 동일하게 적용해 보존 일수·배치 상한·월별 파티션
//   기대 명칭 계산을 워커와 jOOQ 어댑터에서 분리된 순수 도메인 정책으로 고정한다.
// [동작] 리프레시 토큰(30일)·아웃박스(14일)·UX 텔레메트리(90일) 기준 시각 계산과
//   향후 3개월 월별 파티션 누락 목록 계산(findMissingPartitionNames)을 순수 함수로 제공한다.
// [확인] MaintenanceRetentionWorkerTest, ProductionResilienceIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 삭제 SQL과 파티션 생성 프로시저 실행은 MaintenanceRetentionPort 구현체(infra)가 수행한다.

package com.settlebook.api.maintenance.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Pure domain retention windows, batch bounds, and monthly audit partition naming rules.
 */
public final class RetentionPolicy {

	public static final int BATCH_LIMIT = 1_000;
	public static final int MAX_BATCHES_PER_RUN = 10;
	public static final long REFRESH_TOKEN_RETENTION_DAYS = 30L;
	public static final long OUTBOX_RETENTION_DAYS = 14L;
	public static final long UX_TELEMETRY_RETENTION_DAYS = 90L;
	public static final int PARTITION_HORIZON_MONTHS = 3;

	public static final List<String> PARTITIONED_AUDIT_TABLES = List.of(
		"raw_delivery_events",
		"ledger_entries",
		"ledger_lines"
	);
	private static final DateTimeFormatter PARTITION_SUFFIX = DateTimeFormatter.ofPattern("yyyy_MM");

	private RetentionPolicy() {
	}

	public static OffsetDateTime refreshTokenCutoff(OffsetDateTime referenceUtcTime) {
		return referenceUtcTime.minusDays(REFRESH_TOKEN_RETENTION_DAYS);
	}

	public static OffsetDateTime outboxCutoff(OffsetDateTime referenceUtcTime) {
		return referenceUtcTime.minusDays(OUTBOX_RETENTION_DAYS);
	}

	public static OffsetDateTime uxTelemetryCutoff(OffsetDateTime referenceUtcTime) {
		return referenceUtcTime.minusDays(UX_TELEMETRY_RETENTION_DAYS);
	}

	public static List<String> findMissingPartitionNames(
		LocalDate startMonth,
		int monthsAhead,
		Set<String> existingPartitionNames
	) {
		List<String> missingPartitions = new ArrayList<>();
		for (int monthOffset = 0; monthOffset <= monthsAhead; monthOffset++) {
			String suffix = startMonth.plusMonths(monthOffset).format(PARTITION_SUFFIX);
			for (String parentTable : PARTITIONED_AUDIT_TABLES) {
				String expectedPartition = parentTable + "_" + suffix;
				if (!existingPartitionNames.contains(expectedPartition)) {
					missingPartitions.add(expectedPartition);
				}
			}
		}
		return List.copyOf(missingPartitions);
	}
}
