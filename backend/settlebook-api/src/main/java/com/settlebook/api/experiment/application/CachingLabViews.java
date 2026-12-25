// ---
// title: settlebook-api/experiment/application/CachingLabViews
// description: '전 계층 캐싱 전략 관측(/api/v1/labs/caching/telemetry) 및 라이브 벤치마크(/benchmark) 불변 DTO 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] /labs/caching 콘솔과 OpenAPI 3.1 계약에서 L4a Caffeine·L4b Valkey·L6 PostgreSQL 버퍼 히트율·
//   Key-Only 무효화 이력·동시성 스탬피드 실측 결과를 타입 안전하게 교환해야 한다.
// [동작] CachingTelemetryView, RunCacheBenchmarkRequest, CacheBenchmarkResultView 및 하위 스냅샷 레코드를 제공한다.
// [확인] CachingStrategyIntegrationTest, OpenApiContractSnapshotTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실시간 벤치마크는 일회성 격리 키를 사용해 운영 정산 데이터나 기존 규칙 캐시를 오염시키지 않는다.

package com.settlebook.api.experiment.application;

import com.settlebook.api.kernel.ContractGuards;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Immutable OpenAPI 3.1 DTO records for the Caching Strategy Engineering Lab (/api/v1/labs/caching).
 */
public final class CachingLabViews {

	public static final String SCENARIO_STAMPEDE = "STAMPEDE_SINGLE_FLIGHT";
	public static final String SCENARIO_KEY_ONLY_PULL = "KEY_ONLY_PULL_CYCLE";
	public static final String SCENARIO_OPEN_FINANCIAL_BYPASS = "OPEN_FINANCIAL_BYPASS";
	public static final Set<String> ALLOWED_SCENARIOS = Set.of(
		SCENARIO_STAMPEDE,
		SCENARIO_KEY_ONLY_PULL,
		SCENARIO_OPEN_FINANCIAL_BYPASS
	);

	private CachingLabViews() {
	}

	public record NamespaceStatsView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String namespaceKey,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long estimatedSize,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long hitCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long missCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double hitRatePercent,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double windowHitRatePercent,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long windowRequestCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double targetHitRatePercent,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long evictionCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long expiredRemovalCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long sizeEvictionCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long explicitInvalidationCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long stampedeCoalescedCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long baseTtlSeconds,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long maxEntries,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean immutableSnapshot,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {
				"LOW_VOLUME",
				"HEALTHY",
				"DEGRADED_TTL_EXPIRY",
				"DEGRADED_CAPACITY_THRASH",
				"DEGRADED_INVALIDATION_CHURN",
				"DEGRADED_COLD_OR_HIGH_CARDINALITY"
			}
		) String healthStatus,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String recommendedAction
	) {
	}

	public record InvalidationSignalView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String schemaVersion,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String namespaceKey,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String cacheKey,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long versionEpoch,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String sourceInstanceId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String channel,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int payloadBytes,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime emittedAt
	) {
	}

	public record CdnPurgeView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> cacheTags,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String adapterMode,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int payloadBytes,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime emittedAt
	) {
	}

	public record DatabaseBufferStatsView(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long blocksHit,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long blocksRead,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double bufferHitRatioPercent,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int activeBackends
	) {
	}

	public record ControlPlaneMetricsView(
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"SINGLE_TIER_LOCAL_CAFFEINE", "SINGLE_TIER_CENTRAL_VALKEY"}
		) String cacheMode,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double cacheFallthroughRatioPercent,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long cacheFallthroughWindowCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long cacheableWindowRequestCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double dbSaturationPercent,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int dbMaxConnections,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double shedRatePercent,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long shedRequestCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "10") long followerWaitTimeoutMillis,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long localHeapWeightBytes,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") long localHeapMaxWeightBytes,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int maxSingleEntryBytes
	) {
	}

	public record CachingTelemetryView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String instanceId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String l4bProvider,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean l4bEnabled,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean l4bHealthy,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "100") long readStatementTimeoutMillis,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String bestCaseTargetSummary,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "100") long worstCaseWarmCeilingMillis,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalInvalidationSignals,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long totalCdnTagPurges,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") long openFinancialCoalescedReads,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ControlPlaneMetricsView controlPlane,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<NamespaceStatsView> namespaces,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<InvalidationSignalView> recentInvalidations,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CdnPurgeView> recentCdnPurges,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) DatabaseBufferStatsView databaseBufferStats,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime capturedAt
	) {
	}

	public record RunCacheBenchmarkRequest(
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {SCENARIO_STAMPEDE, SCENARIO_KEY_ONLY_PULL, SCENARIO_OPEN_FINANCIAL_BYPASS}
		) String scenario,
		@Nullable @Schema(nullable = true, minimum = "2", maximum = "32") Integer concurrency,
		@Nullable @Schema(nullable = true) UUID tenantId
	) {
		public RunCacheBenchmarkRequest {
			ContractGuards.requireAllowed(scenario, ALLOWED_SCENARIOS, "scenario");
		}
	}

	public record CacheBenchmarkResultView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String scenario,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int concurrency,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") int totalRequests,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int databaseLoaderCalls,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int l4aHitCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int l4bHitCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int l6DatabaseCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int bypassOpenFinancialCount,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int invalidationPayloadBytes,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double bestLatencyMillis,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double medianLatencyMillis,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double p95LatencyMillis,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double worstLatencyMillis,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean withinTwoSecondCeiling,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String verdictSummary,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime executedAt
	) {
	}
}
