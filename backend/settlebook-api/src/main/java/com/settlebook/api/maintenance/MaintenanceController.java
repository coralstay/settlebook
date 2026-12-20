// ---
// title: settlebook-api/maintenance/MaintenanceController
// description: '스케줄러가 꺼진 서버리스 환경에서 만료 토큰·완료 아웃박스 정리와 월별 파티션 점검을 수동·주간 호출하는 관리자 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] Cloud Run 스케일-투-제로(settlebook.scheduling.enabled=false) 환경에서는 @Scheduled 유지보수 워커가
//   자동 실행되지 않으므로, 주간 자동화 워크플로와 운영자가 안전하게 보존 정리를 실행할 관리자 API가 필요하다.
// [동작] POST /api/v1/admin/maintenance/retention 요청을 @PreAuthorize(SUPER_ADMIN·TENANT_ADMIN)로 인가한 뒤
//   MaintenanceRetentionWorker.runRetentionPurgeNow()에 위임하고 Cache-Control: no-store, private와 함께 결과를 반환한다.
// [확인] MaintenanceRetentionWorkerTest, WebMvcSliceTest, OpenApiContractSnapshotTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 파티션 누락이 탐지되더라도 DDL(ensure_monthly_partitions)은 비특권 앱 역할이 아닌 관리자 역할로 별도 실행해야 한다.

package com.settlebook.api.maintenance;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administrative endpoint triggering bounded serverless data-retention purges and partition horizon checks.
 */
@RestController
@RequestMapping("/api/v1/admin/maintenance")
@RequiredArgsConstructor
public class MaintenanceController {

	private final MaintenanceRetentionWorker retentionWorker;

	@PostMapping("/retention")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ResponseEntity<MaintenanceRetentionWorker.RetentionPurgeSummary> triggerRetentionPurge() {
		MaintenanceRetentionWorker.RetentionPurgeSummary summary = retentionWorker.runRetentionPurgeNow();
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.body(summary);
	}
}
