// ---
// title: settlebook-api/maintenance/api/MaintenanceController
// description: '스케줄러가 꺼진 서버리스 환경에서 만료 토큰·완료 아웃박스 정리와 월별 파티션 점검을 수동·주간 호출하는 관리자 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 스케줄러가 꺼진 서버리스 환경에서 만료 토큰·완료 아웃박스 정리와 월별 파티션 점검을 수동·주간 호출하는 관리자 API가 필요하며,
//   TENANT_ADMIN은 반드시 자기 테넌트 데이터만 정리하고 SUPER_ADMIN만 전역 정리를 수행해야 테넌트 경계가 유지된다.
// [동작] POST /api/v1/admin/maintenance/retention 요청을 @PreAuthorize(SUPER_ADMIN·TENANT_ADMIN)로 인가한 뒤
//   SUPER_ADMIN이면 전역 정리(runRetentionPurgeNow), TENANT_ADMIN이면 TenantContext 기준 테넌트 한정 정리(runRetentionPurgeForTenant)를
//   호출하고 Cache-Control: no-store, private와 함께 결과를 반환한다.
// [확인] MaintenanceRetentionWorkerTest, WebMvcSliceTest, OpenApiContractSnapshotTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 파티션 누락이 탐지되더라도 DDL(ensure_monthly_partitions)은 비특권 앱 역할이 아닌 관리자 역할로 별도 실행해야 한다.

package com.settlebook.api.maintenance.api;

import com.settlebook.api.audit.application.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
import com.settlebook.api.tenancy.application.AuthenticatedActorResolver;
import com.settlebook.api.tenancy.domain.TenantContext;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administrative endpoint triggering bounded serverless data-retention purges and partition horizon checks.
 */
@RestController
@RequestMapping("/api/v1/admin/maintenance")
public class MaintenanceController {

	private final MaintenanceRetentionWorker retentionWorker;
	private final @Nullable ObjectProvider<SecurityAuditService> securityAuditServiceProvider;

	public MaintenanceController(MaintenanceRetentionWorker retentionWorker) {
		this(retentionWorker, null);
	}

	@Autowired
	public MaintenanceController(
		MaintenanceRetentionWorker retentionWorker,
		@Nullable ObjectProvider<SecurityAuditService> securityAuditServiceProvider
	) {
		this.retentionWorker = retentionWorker;
		this.securityAuditServiceProvider = securityAuditServiceProvider;
	}

	@PostMapping("/retention")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<MaintenanceRetentionWorker.RetentionPurgeSummary> triggerRetentionPurge(
		Authentication authentication
	) {
		UUID scopedTenantId = resolvePurgeScopeTenantId(authentication);
		MaintenanceRetentionWorker.RetentionPurgeSummary summary = scopedTenantId != null
			? retentionWorker.runRetentionPurgeForTenant(scopedTenantId)
			: retentionWorker.runRetentionPurgeNow();
		recordPurgeAuditEvent(scopedTenantId, summary);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(summary);
	}

	private static @Nullable UUID resolvePurgeScopeTenantId(@Nullable Authentication authentication) {
		if (AuthenticatedActorResolver.isSuperAdmin(authentication)) {
			return null;
		}
		if (authentication != null) {
			return TenantContext.require();
		}
		return TenantContext.get().orElse(null);
	}

	private void recordPurgeAuditEvent(
		@Nullable UUID scopedTenantId,
		MaintenanceRetentionWorker.RetentionPurgeSummary summary
	) {
		SecurityAuditService auditService = securityAuditServiceProvider != null
			? securityAuditServiceProvider.getIfAvailable()
			: null;
		if (auditService == null) {
			return;
		}
		String outcome = summary.stepErrors().isEmpty()
			? SecurityAuditService.OUTCOME_SUCCESS
			: SecurityAuditService.OUTCOME_FAILURE;
		auditService.recordCommitted(scopedTenantId, AuditEventCommand.of(
			SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL,
			"RETENTION_PURGE_TRIGGERED",
			"MAINTENANCE",
			scopedTenantId != null ? scopedTenantId.toString() : "GLOBAL",
			outcome,
			"purgedTokens=" + summary.purgedExpiredRefreshTokens()
				+ ",purgedOutbox=" + summary.purgedPublishedOutboxEvents()
				+ ",purgedUxTelemetry=" + summary.purgedUxTelemetryEvents()
				+ ",missingPartitions=" + summary.missingUpcomingPartitions().size()
		));
	}
}
