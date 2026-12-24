// ---
// title: settlebook-api/experiment/application/ExperimentViews
// description: '동시성·3자 대사 실측 리포트 조회와 라이브 시나리오 실행 API의 불변 DTO 레코드 모음'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 프론트엔드 실험 리포트·재현 웹페이지와 백엔드 실시간 실험 실행기가 OpenAPI 3.1.0 계약으로
//   필드 단위 1:1 매핑되고 null·공백·허용 시나리오 외 입력을 콤팩트 생성자에서 즉시 차단해야 한다.
// [동작] RunExperimentRequest, ExperimentReportView, ExperimentExecutionView와 하위 뷰 레코드를
//   Lombok @NonNull, OpenAPI @Schema(REQUIRED), ContractGuards 방어적 불변 복사로 캡슐화한다.
// [확인] DtoContractGuardTest, OpenApiContractSnapshotTest, ExperimentLabIntegrationTest로 검증한다.
// [한계] measuredMetrics 값은 실험 유형별 숫자·불리언·문자열을 모두 담기 위해 Object 맵으로 직렬화한다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.kernel.ContractGuards;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.NonNull;

/**
 * Immutable OpenAPI contract DTO records for the Concurrency & 3-Way Reconciliation Experiment Lab.
 */
public final class ExperimentViews {

	public static final Set<String> ALLOWED_SCENARIOS = Set.of("ALL", "C1", "C2", "C3", "R1", "R2", "R3", "R4");
	public static final Set<String> ALLOWED_SINGLE_SCENARIOS = Set.of("C1", "C2", "C3", "R1", "R2", "R3", "R4");
	public static final Set<String> ALLOWED_CATEGORIES = Set.of("CONCURRENCY", "RECONCILIATION");

	private ExperimentViews() {
	}

	public record RunExperimentRequest(
		@NonNull @NotBlank @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String scenario
	) {
		public RunExperimentRequest {
			ContractGuards.requireNonBlank(scenario, "scenario");
			scenario = ContractGuards.requireAllowed(scenario.trim().toUpperCase(Locale.ROOT), ALLOWED_SCENARIOS, "scenario");
		}
	}

	public record MetricComparisonView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String key,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String label,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String baselineValue,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String afterValue,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String deltaText,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean improved
	) {
		public MetricComparisonView {
			ContractGuards.requireNonBlank(key, "key");
			ContractGuards.requireNonBlank(label, "label");
			ContractGuards.requireNonBlank(baselineValue, "baselineValue");
			ContractGuards.requireNonBlank(afterValue, "afterValue");
			ContractGuards.requireNonBlank(deltaText, "deltaText");
		}
	}

	public record ExperimentScenarioReportView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String category,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String problemSummary,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String fixSummary,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String expectedVerdict,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reproCommand,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<MetricComparisonView> metrics
	) {
		public ExperimentScenarioReportView {
			ContractGuards.requireAllowed(id, ALLOWED_SINGLE_SCENARIOS, "id");
			ContractGuards.requireAllowed(category, ALLOWED_CATEGORIES, "category");
			ContractGuards.requireNonBlank(title, "title");
			ContractGuards.requireNonBlank(problemSummary, "problemSummary");
			ContractGuards.requireNonBlank(fixSummary, "fixSummary");
			ContractGuards.requireNonBlank(expectedVerdict, "expectedVerdict");
			ContractGuards.requireNonBlank(reproCommand, "reproCommand");
			metrics = ContractGuards.immutableList(metrics, "metrics");
		}
	}

	public record ArchitecturalLimitView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String scope,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String remainingLimit,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String mitigationPrinciple
	) {
		public ArchitecturalLimitView {
			ContractGuards.requireNonBlank(id, "id");
			ContractGuards.requireNonBlank(title, "title");
			ContractGuards.requireNonBlank(scope, "scope");
			ContractGuards.requireNonBlank(remainingLimit, "remainingLimit");
			ContractGuards.requireNonBlank(mitigationPrinciple, "mitigationPrinciple");
		}
	}

	public record ReproducibleCommandView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String label,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String command,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description
	) {
		public ReproducibleCommandView {
			ContractGuards.requireNonBlank(id, "id");
			ContractGuards.requireNonBlank(label, "label");
			ContractGuards.requireNonBlank(command, "command");
			ContractGuards.requireNonBlank(description, "description");
		}
	}

	public record ExperimentReportView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reportDate,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ExperimentScenarioReportView> scenarios,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ArchitecturalLimitView> architecturalLimits,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReproducibleCommandView> reproducibleCommands
	) {
		public ExperimentReportView {
			ContractGuards.requireNonBlank(reportDate, "reportDate");
			scenarios = ContractGuards.immutableList(scenarios, "scenarios");
			architecturalLimits = ContractGuards.immutableList(architecturalLimits, "architecturalLimits");
			reproducibleCommands = ContractGuards.immutableList(reproducibleCommands, "reproducibleCommands");
		}
	}

	public record ScenarioExecutionResultView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String category,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean passed,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long durationMs,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String summary,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reproCommand,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> measuredMetrics,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> assertions
	) {
		public ScenarioExecutionResultView {
			ContractGuards.requireAllowed(id, ALLOWED_SINGLE_SCENARIOS, "id");
			ContractGuards.requireAllowed(category, ALLOWED_CATEGORIES, "category");
			ContractGuards.requireNonBlank(title, "title");
			ContractGuards.requireNonNegative(durationMs, "durationMs");
			ContractGuards.requireNonBlank(summary, "summary");
			ContractGuards.requireNonBlank(reproCommand, "reproCommand");
			measuredMetrics = ContractGuards.immutableMap(measuredMetrics, "measuredMetrics", false);
			assertions = ContractGuards.immutableList(assertions, "assertions");
			for (String item : assertions) {
				ContractGuards.requireNonBlank(item, "assertions[]");
			}
		}
	}

	public record ExperimentExecutionView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String scenario,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant executedAt,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalDurationMs,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean allPassed,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ScenarioExecutionResultView> results
	) {
		public ExperimentExecutionView {
			ContractGuards.requireAllowed(scenario, ALLOWED_SCENARIOS, "scenario");
			ContractGuards.requireNonNegative(totalDurationMs, "totalDurationMs");
			results = ContractGuards.immutableList(results, "results");
		}
	}
}
