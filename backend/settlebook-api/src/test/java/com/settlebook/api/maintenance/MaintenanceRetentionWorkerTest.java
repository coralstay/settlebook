// ---
// title: settlebook-api/test/MaintenanceRetentionWorkerTest
// description: '유지보수 워커의 리프레시 토큰 정리·아웃박스 정리·월별 파티션 점검 간 독립 장애 격리 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 매일 새벽 03:15 유지보수 워커에서 리프레시 토큰 정리 중 일시 오류가 발생하더라도 발행 완료 아웃박스 정리와
//   향후 3개월 월별 파티션 존재 점검이 연쇄 생략되지 않아야 한다.
// [동작] 준비: 토큰 정리에 예외를 주입한 모의 MaintenanceRetentionRepository와 즉시 실행 트랜잭션 매니저 구성 →
//   실행: runScheduledRetentionPurge() 호출 → 단언: 예외 미전파, 아웃박스 정리 및 파티션 선행 점검이 모두 정상 호출됨을 확인한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.maintenance.MaintenanceRetentionWorkerTest 실행으로 검증한다.
// [한계] 실제 PostgreSQL pg_inherits 카탈로그와 FOR UPDATE SKIP LOCKED 실행은 ProductionResilienceIntegrationTest가 보완한다.

package com.settlebook.api.maintenance;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class MaintenanceRetentionWorkerTest {

	@Test
	void refreshTokenPurgeFailureDoesNotSkipOutboxPurgeOrPartitionHorizonCheck() {
		MaintenanceRetentionRepository repo = mock(MaintenanceRetentionRepository.class);
		TenantTransactionExecutor tenantTx = mock(TenantTransactionExecutor.class);
		PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
		when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

		Clock clock = Clock.fixed(Instant.parse("2026-12-17T06:00:00Z"), ZoneOffset.UTC);
		MaintenanceRetentionWorker worker = new MaintenanceRetentionWorker(repo, tenantTx, txManager, clock);

		UUID tenantId = UUID.randomUUID();
		when(repo.purgeExpiredRefreshTokensBatch(any(), any(), anyInt()))
			.thenThrow(new RuntimeException("transient lock timeout"));
		when(repo.findActiveTenantIds()).thenReturn(List.of(tenantId));
		when(tenantTx.executeAsTenant(eq(tenantId), any())).thenAnswer(inv -> {
			@SuppressWarnings("unchecked")
			Supplier<Integer> action = inv.getArgument(1);
			return action.get();
		});
		when(repo.purgePublishedOutboxBatch(any(), anyInt())).thenReturn(3);
		when(repo.findMissingMonthlyPartitions(LocalDate.of(2026, 12, 1), 3))
			.thenReturn(List.of("ledger_entries_2030_01"));

		worker.runScheduledRetentionPurge();

		verify(repo).purgePublishedOutboxBatch(any(), eq(1_000));
		verify(repo).findMissingMonthlyPartitions(LocalDate.of(2026, 12, 1), 3);
	}
}
