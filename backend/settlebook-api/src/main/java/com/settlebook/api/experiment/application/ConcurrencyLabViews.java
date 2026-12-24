// ---
// title: settlebook-api/experiment/application/ConcurrencyLabViews
// description: '트레이드오프 4축(일관성·처리량·지연 시간·단순성) A/B/C 무게중심 비교 실험과 순수 HTTP 키셋 이력의 불변 DTO 레코드'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 동시성 제어 4축 실험실(/concurrency-lab)이 gRPC 별도 포트 없이 표준 HTTP REST와 OpenAPI 3.1.0 계약만으로
//   실험 1~3의 A/B/C 무게중심 전략을 실제 실행하고 키셋 커서 무한 스크롤 이력을 반환해야 한다.
// [동작] RunConcurrencyLabRequest, FourAxisScoreView, ConcurrencyLabVariantResultView, ConcurrencyLabRunRecordView,
//   ConcurrencyLabHistoryPageView를 Lombok @NonNull, OpenAPI @Schema(REQUIRED), ContractGuards 불변 복사로 캡슐화한다.
// [확인] DtoContractGuardTest, OpenApiContractSnapshotTest, ConcurrencyLabIntegrationTest로 검증한다.
// [한계] 원시 측정값 맵(rawMetrics)은 OpenAPI 스키마 안정성을 위해 문자열 값(Map<String, String>)으로 직렬화한다.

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
 * Immutable OpenAPI contract DTO records for the 4-Axis Concurrency Control Trade-off Lab.
 */
public final class ConcurrencyLabViews {

	public static final Set<String> ALLOWED_EXPERIMENTS = Set.of("EXP1", "EXP2", "EXP3", "ALL");
	public static final Set<String> ALLOWED_SINGLE_EXPERIMENTS = Set.of("EXP1", "EXP2", "EXP3");
	public static final Set<String> ALLOWED_VARIANTS = Set.of("A", "B", "C", "COMPARE_ALL");
	public static final Set<String> ALLOWED_SINGLE_VARIANTS = Set.of("A", "B", "C");
	public static final Set<String> ALLOWED_SIMPLICITY_GRADES = Set.of("HIGH", "MEDIUM", "LOW");

	private ConcurrencyLabViews() {
	}

	public record RunConcurrencyLabRequest(
		@NonNull @NotBlank @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"EXP1", "EXP2", "EXP3", "ALL"}
		) String experimentId,
		@NonNull @NotBlank @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"A", "B", "C", "COMPARE_ALL"}
		) String variant
	) {
		public RunConcurrencyLabRequest {
			ContractGuards.requireNonBlank(experimentId, "experimentId");
			ContractGuards.requireNonBlank(variant, "variant");
			experimentId = ContractGuards.requireAllowed(
				experimentId.trim().toUpperCase(Locale.ROOT),
				ALLOWED_EXPERIMENTS,
				"experimentId"
			);
			variant = ContractGuards.requireAllowed(
				variant.trim().toUpperCase(Locale.ROOT),
				ALLOWED_VARIANTS,
				"variant"
			);
		}
	}

	public record FourAxisScoreView(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean consistencyPassed,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int consistencyViolations,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String consistencySummary,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long throughputOpsPerSec,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String throughputSummary,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long latencyP50Ms,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long latencyP95Ms,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String latencySummary,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"HIGH", "MEDIUM", "LOW"}
		) String simplicityGrade,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String simplicitySummary
	) {
		public FourAxisScoreView {
			ContractGuards.requireNonNegative(consistencyViolations, "consistencyViolations");
			ContractGuards.requireNonBlank(consistencySummary, "consistencySummary");
			ContractGuards.requireNonNegative(throughputOpsPerSec, "throughputOpsPerSec");
			ContractGuards.requireNonBlank(throughputSummary, "throughputSummary");
			ContractGuards.requireNonNegative(latencyP50Ms, "latencyP50Ms");
			ContractGuards.requireNonNegative(latencyP95Ms, "latencyP95Ms");
			ContractGuards.requireNonBlank(latencySummary, "latencySummary");
			simplicityGrade = ContractGuards.requireAllowed(simplicityGrade, ALLOWED_SIMPLICITY_GRADES, "simplicityGrade");
			ContractGuards.requireNonBlank(simplicitySummary, "simplicitySummary");
		}
	}

	public record ConcurrencyLabVariantResultView(
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"EXP1", "EXP2", "EXP3"}
		) String experimentId,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"A", "B", "C"}
		) String variant,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String variantTitle,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String controlStrategy,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String weightFocus,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long durationMs,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FourAxisScoreView axes,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> rawMetrics,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> observations
	) {
		public ConcurrencyLabVariantResultView {
			experimentId = ContractGuards.requireAllowed(experimentId, ALLOWED_SINGLE_EXPERIMENTS, "experimentId");
			variant = ContractGuards.requireAllowed(variant, ALLOWED_SINGLE_VARIANTS, "variant");
			ContractGuards.requireNonBlank(variantTitle, "variantTitle");
			ContractGuards.requireNonBlank(controlStrategy, "controlStrategy");
			ContractGuards.requireNonBlank(weightFocus, "weightFocus");
			ContractGuards.requireNonNegative(durationMs, "durationMs");
			rawMetrics = ContractGuards.immutableMap(rawMetrics, "rawMetrics", false);
			observations = ContractGuards.immutableList(observations, "observations");
			for (String item : observations) {
				ContractGuards.requireNonBlank(item, "observations[]");
			}
		}
	}

	public record ConcurrencyLabRunRecordView(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long seq,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String runId,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"EXP1", "EXP2", "EXP3", "ALL"}
		) String experimentId,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"A", "B", "C", "COMPARE_ALL"}
		) String variant,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant executedAt,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalDurationMs,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ConcurrencyLabVariantResultView> results
	) {
		public ConcurrencyLabRunRecordView {
			ContractGuards.requirePositive(seq, "seq");
			ContractGuards.requireNonBlank(runId, "runId");
			experimentId = ContractGuards.requireAllowed(experimentId, ALLOWED_EXPERIMENTS, "experimentId");
			variant = ContractGuards.requireAllowed(variant, ALLOWED_VARIANTS, "variant");
			ContractGuards.requireNonNegative(totalDurationMs, "totalDurationMs");
			results = ContractGuards.immutableList(results, "results");
		}
	}

	public record ConcurrencyLabHistoryPageView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ConcurrencyLabRunRecordView> items,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasNext,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long nextCursorSeq,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int totalCount
	) {
		public ConcurrencyLabHistoryPageView {
			items = ContractGuards.immutableList(items, "items");
			ContractGuards.requireNonNegative(nextCursorSeq, "nextCursorSeq");
			ContractGuards.requireNonNegative(totalCount, "totalCount");
		}
	}
}
