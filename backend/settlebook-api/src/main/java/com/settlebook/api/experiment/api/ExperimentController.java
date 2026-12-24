// ---
// title: settlebook-api/experiment/api/ExperimentController
// description: '동시성·3자 대사 실측 리포트 조회와 라이브 시나리오 재현 실행을 역할 기반 인가로 제공하는 REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 웹 콘솔의 리포트 및 실험 재현 페이지가 정본 Before/After 리포트를 읽고, 관리자 권한으로
//   7개 동시성·3자 대사 시나리오를 실제 서버에서 안전하게 재현 실행할 인가 API 진입점이 필요하다.
// [동작] GET /api/v1/labs/report, POST /api/v1/labs/run과 함께,
//   gRPC 없이 표준 HTTP REST만으로 동시성 제어 4축 비교 실험을 실행·키셋 무한 스크롤 조회하는
//   GET /api/v1/labs/concurrency-lab/runs 및 POST /api/v1/labs/concurrency-lab/run을 제공한다.
// [확인] ExperimentLabIntegrationTest, ConcurrencyLabIntegrationTest, OpenApiContractSnapshotTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 라이브 실행 엔드포인트는 동시 실행 충돌 방지를 위해 서비스 내부 락으로 한 번에 1건씩 직렬 실행한다.

package com.settlebook.api.experiment.api;

import com.settlebook.api.experiment.application.ConcurrencyLabService;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabHistoryPageView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.ConcurrencyLabRunRecordView;
import com.settlebook.api.experiment.application.ConcurrencyLabViews.RunConcurrencyLabRequest;
import com.settlebook.api.experiment.application.ExperimentLabService;
import com.settlebook.api.experiment.application.ExperimentViews.ExperimentExecutionView;
import com.settlebook.api.experiment.application.ExperimentViews.ExperimentReportView;
import com.settlebook.api.experiment.application.ExperimentViews.RunExperimentRequest;
import com.settlebook.api.feature.domain.FeatureKey;
import com.settlebook.api.feature.domain.RequiresFeature;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing the concurrency & 3-way reconciliation reports and the pure-HTTP 4-Axis Concurrency Control Lab.
 */
@RestController
@RequestMapping("/api/v1/labs")
@RequiredArgsConstructor
public class ExperimentController {

	private final ExperimentLabService experimentLabService;
	private final ConcurrencyLabService concurrencyLabService;

	@GetMapping("/report")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ExperimentReportView getReport() {
		return experimentLabService.getReport();
	}

	@PostMapping("/run")
	@RequiresFeature(FeatureKey.CHAOS_SIMULATOR)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ExperimentExecutionView runExperiment(@Valid @RequestBody RunExperimentRequest request) {
		return experimentLabService.runScenario(request.scenario());
	}

	@GetMapping("/concurrency-lab/runs")
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN', 'FINANCE_VIEWER')")
	public ConcurrencyLabHistoryPageView listConcurrencyLabRuns(
		@RequestParam(defaultValue = "0") long cursorSeq,
		@RequestParam(defaultValue = "4") int limit,
		@RequestParam(defaultValue = "ALL") String experimentId
	) {
		return concurrencyLabService.listRuns(cursorSeq, limit, experimentId);
	}

	@PostMapping("/concurrency-lab/run")
	@RequiresFeature(FeatureKey.CHAOS_SIMULATOR)
	@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")
	public ConcurrencyLabRunRecordView runConcurrencyLab(@Valid @RequestBody RunConcurrencyLabRequest request) {
		return concurrencyLabService.runExperiment(request.experimentId(), request.variant());
	}
}
