// ---
// title: settlebook-api/test/MaintenanceRetentionWorkerTest
// description: '유지보수 워커의 리프레시 토큰 정리·아웃박스 정리·월별 파티션 점검 간 독립 장애 격리 및 관리자 컨트롤러 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 스케줄러 또는 서버리스 관리자 유지보수 API(POST /api/v1/admin/maintenance/retention) 실행 중
//   일부 정리 단계가 실패하더라도 나머지 단계와 파티션 점검이 계속 수행되고 구조화된 요약이 반환되어야 한다.
// [동작] 모의 MaintenanceRetentionRepository와 MockMvc로 ① 토큰 정리 예외 시 아웃박스·파티션 점검 지속 및
//   RetentionPurgeSummary 기록, ② 정상 실행 시 MaintenanceController의 200 OK·Cache-Control·JSON 필드를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.maintenance.application.MaintenanceRetentionWorkerTest 실행으로 검증한다.
// [한계] 실제 PostgreSQL pg_inherits 카탈로그와 FOR UPDATE SKIP LOCKED 실행은 ProductionResilienceIntegrationTest가 보완한다.

package com.settlebook.api.maintenance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.maintenance.api.MaintenanceController;
import com.settlebook.api.maintenance.infra.MaintenanceRetentionRepository;
import com.settlebook.api.tenancy.domain.TenantContext;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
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
		when(repo.purgeExpiredUxTelemetryBatch(any(), anyInt())).thenReturn(7);
		when(repo.findMissingMonthlyPartitions(LocalDate.of(2026, 12, 1), 3))
			.thenReturn(List.of("ledger_entries_2030_01"), List.of());
		when(repo.ensureUpcomingMonthlyPartitions(LocalDate.of(2026, 12, 1), 3))
			.thenReturn(List.of("ledger_entries_2030_01"));

		MaintenanceRetentionWorker.RetentionPurgeSummary summary = worker.runRetentionPurgeNow();

		verify(repo).purgePublishedOutboxBatch(any(), eq(1_000));
		verify(repo).purgeExpiredUxTelemetryBatch(any(), eq(1_000));
		verify(repo).ensureUpcomingMonthlyPartitions(LocalDate.of(2026, 12, 1), 3);
		assertThat(summary.purgedExpiredRefreshTokens()).isZero();
		assertThat(summary.purgedPublishedOutboxEvents()).isEqualTo(3);
		assertThat(summary.purgedUxTelemetryEvents()).isEqualTo(7);
		assertThat(summary.missingUpcomingPartitions()).isEmpty();
		assertThat(summary.stepErrors()).containsExactly("refresh_token_purge_failed");
		assertThat(summary.executedAt()).isEqualTo(Instant.parse("2026-12-17T06:00:00Z"));
	}

	@Test
	void maintenanceControllerTriggersRetentionPurgeWithNoStorePrivateHeaders() throws Exception {
		MaintenanceRetentionWorker worker = mock(MaintenanceRetentionWorker.class);
		Instant executedAt = Instant.parse("2026-12-20T03:00:00Z");
		when(worker.runRetentionPurgeNow()).thenReturn(
			new MaintenanceRetentionWorker.RetentionPurgeSummary(12, 45, 9, List.of(), List.of(), executedAt)
		);

		MockMvc mvc = MockMvcBuilders.standaloneSetup(new MaintenanceController(worker)).build();
		mvc.perform(post("/api/v1/admin/maintenance/retention"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("private")))
			.andExpect(jsonPath("$.purgedExpiredRefreshTokens").value(12))
			.andExpect(jsonPath("$.purgedPublishedOutboxEvents").value(45))
			.andExpect(jsonPath("$.purgedUxTelemetryEvents").value(9))
			.andExpect(jsonPath("$.missingUpcomingPartitions").isEmpty())
			.andExpect(jsonPath("$.stepErrors").isEmpty());
	}

	@Test
	void tenantAdminRetentionPurgeIsStrictlyScopedToAuthenticatedTenant() throws Exception {
		MaintenanceRetentionWorker worker = mock(MaintenanceRetentionWorker.class);
		UUID tenantA = UUID.randomUUID();
		Instant executedAt = Instant.parse("2026-12-21T03:00:00Z");
		when(worker.runRetentionPurgeForTenant(tenantA)).thenReturn(
			new MaintenanceRetentionWorker.RetentionPurgeSummary(2, 5, 3, List.of(), List.of(), executedAt)
		);

		TestingAuthenticationToken tenantAdminAuth =
			new TestingAuthenticationToken("admin@tenant-a.test", "n/a", "ROLE_TENANT_ADMIN");
		TenantContext.set(tenantA);
		try {
			MockMvc mvc = MockMvcBuilders.standaloneSetup(new MaintenanceController(worker)).build();
			mvc.perform(post("/api/v1/admin/maintenance/retention").principal(tenantAdminAuth))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.purgedExpiredRefreshTokens").value(2))
				.andExpect(jsonPath("$.purgedPublishedOutboxEvents").value(5));
			verify(worker).runRetentionPurgeForTenant(tenantA);
		} finally {
			TenantContext.clear();
		}
	}
}
