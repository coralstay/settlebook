// ---
// title: settlebook-api/analytics/UxAnalyticsViews
// description: '퍼스트파티 UX 태깅 이벤트 수집 요청과 OpenFeature A/B 실험 통계 리포트 불변 DTO 계약'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 프론트엔드 UX 태깅 SDK와 백엔드 OpenFeature A/B 분석 리포트 콘솔이 OpenAPI 3.1 단일 계약으로
//   엄격히 검증된 불변 요청·응답 레코드를 교환해야 한다.
// [동작] ContractGuards 가드절과 @Schema(requiredMode=REQUIRED)를 갖춘 수집 요청/응답 및 변형별 퍼널·
//   2표본 z-검정 비교·상위 UI 태그·경로별 참여도 리포트 레코드 8종을 정의한다.
// [확인] DtoContractGuardTest, OpenApiContractSnapshotTest, AbExperimentStatisticsTest로 검증한다.
// [한계] 배치 1회 수집 상한은 50건으로 고정해 단일 요청 메모리·DB 쓰기 부하를 제한한다.

package com.settlebook.api.analytics;

import com.settlebook.api.kernel.ContractGuards;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;

public final class UxAnalyticsViews {

	public static final int MAX_BATCH_SIZE = 50;
	public static final long MAX_VITAL_MILLIS = 3_600_000L;
	public static final long MAX_CLS_MILLI = 100_000L;
	public static final Set<String> ALLOWED_EVENT_TYPES = Set.of(
		"PAGE_VIEW",
		"UI_CLICK",
		"SCROLL_DEPTH",
		"WEB_VITAL",
		"RAGE_CLICK",
		"CTA_CONVERSION",
		"EXPERIMENT_EXPOSURE"
	);
	public static final Set<String> ALLOWED_EXPOSURE_STAGES = Set.of("ASSIGNED", "VIEWED");
	public static final int MAX_PAYLOAD_KEYS = 20;
	public static final int MAX_PAYLOAD_KEY_LENGTH = 48;
	public static final int MAX_PAYLOAD_VALUE_LENGTH = 240;
	private static final Pattern SAFE_PAYLOAD_KEY_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_-]{0,47}$");
	public static final Set<String> ALLOWED_VITAL_NAMES = Set.of("LCP", "INP", "CLS", "FCP", "TTFB");
	public static final Set<String> ALLOWED_VIEWPORTS = Set.of("MOBILE", "TABLET", "DESKTOP");
	public static final Set<Integer> ALLOWED_SCROLL_MILESTONES = Set.of(25, 50, 75, 100);
	public static final Set<String> ALLOWED_CONTROL_ACTIONS = Set.of(
		"SET_ROLLOUT", "PROMOTE_TREATMENT", "ROLLBACK_CONTROL", "PAUSE"
	);
	public static final Set<String> ALLOWED_CONTROL_STATUSES = Set.of(
		"RUNNING", "PROMOTED_TREATMENT", "ROLLED_BACK_CONTROL", "PAUSED"
	);
	public static final Set<String> ALLOWED_CONTROL_SOURCES = Set.of("DEFAULT_CONFIG", "TENANT_DB_OVERRIDE");
	public static final Set<String> ALLOWED_EXPERIMENT_STATUSES = Set.of(
		"DRAFT", "RUNNING", "PROMOTED_TREATMENT", "ROLLED_BACK_CONTROL", "PAUSED", "ARCHIVED"
	);
	public static final Set<String> ALLOWED_EXPERIMENT_SOURCES = Set.of("BUILTIN_CATALOG", "TENANT_CUSTOM");
	private static final Pattern SAFE_EXP_KEY_RE = Pattern.compile("^[a-z][a-z0-9_]{2,63}$");
	private static final Pattern SAFE_VARIANT_RE = Pattern.compile("^[a-z][a-z0-9_-]{1,31}$");

	private UxAnalyticsViews() {
	}

	public record UxTelemetryEventInput(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String sessionId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String routePath,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String eventType,
		@Nullable @Schema(nullable = true) String trackId,
		@Nullable @Schema(nullable = true) String trackSection,
		@Nullable @Schema(nullable = true) String elementRole,
		@Nullable @Schema(nullable = true) Integer scrollDepthPct,
		@Nullable @Schema(nullable = true) String vitalName,
		@Nullable @Schema(nullable = true) Long vitalValueMillis,
		@Nullable @Schema(nullable = true) String experimentKey,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String viewportBucket,
		@Nullable @Schema(nullable = true) String exposureStage
	) {
		public UxTelemetryEventInput {
			ContractGuards.requireNonBlank(sessionId, "sessionId");
			ContractGuards.requireMaxLength(sessionId, 64, "sessionId");
			ContractGuards.requireNonBlank(routePath, "routePath");
			ContractGuards.requireMaxLength(routePath, 160, "routePath");
			ContractGuards.requireAllowed(eventType, ALLOWED_EVENT_TYPES, "eventType");
			if (trackId != null && trackId.length() > 96) {
				throw new IllegalArgumentException("trackId length must be <= 96");
			}
			if (trackSection != null && trackSection.length() > 64) {
				throw new IllegalArgumentException("trackSection length must be <= 64");
			}
			if (elementRole != null && elementRole.length() > 32) {
				throw new IllegalArgumentException("elementRole length must be <= 32");
			}
			if (scrollDepthPct != null && !ALLOWED_SCROLL_MILESTONES.contains(scrollDepthPct)) {
				throw new IllegalArgumentException("scrollDepthPct must be one of 25, 50, 75, 100");
			}
			if (vitalName != null) {
				ContractGuards.requireAllowed(vitalName, ALLOWED_VITAL_NAMES, "vitalName");
			}
			if (vitalValueMillis != null) {
				long upperBound = "CLS".equals(vitalName) ? MAX_CLS_MILLI : MAX_VITAL_MILLIS;
				if (vitalValueMillis < 0 || vitalValueMillis > upperBound) {
					throw new IllegalArgumentException("vitalValueMillis must be between 0 and " + upperBound);
				}
			}
			if (experimentKey != null && experimentKey.length() > 64) {
				throw new IllegalArgumentException("experimentKey length must be <= 64");
			}
			ContractGuards.requireAllowed(viewportBucket, ALLOWED_VIEWPORTS, "viewportBucket");
			if (exposureStage != null && !exposureStage.isBlank()) {
				ContractGuards.requireAllowed(exposureStage, ALLOWED_EXPOSURE_STAGES, "exposureStage");
			}
		}

		public UxTelemetryEventInput(
			String sessionId,
			String routePath,
			String eventType,
			@Nullable String trackId,
			@Nullable String trackSection,
			@Nullable String elementRole,
			@Nullable Integer scrollDepthPct,
			@Nullable String vitalName,
			@Nullable Long vitalValueMillis,
			@Nullable String experimentKey,
			String viewportBucket
		) {
			this(
				sessionId,
				routePath,
				eventType,
				trackId,
				trackSection,
				elementRole,
				scrollDepthPct,
				vitalName,
				vitalValueMillis,
				experimentKey,
				viewportBucket,
				null
			);
		}
	}

	public record IngestUxTelemetryRequest(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UxTelemetryEventInput> events
	) {
		public IngestUxTelemetryRequest {
			events = ContractGuards.immutableList(events, "events");
			if (events.isEmpty() || events.size() > MAX_BATCH_SIZE) {
				throw new IllegalArgumentException("events size must be between 1 and " + MAX_BATCH_SIZE);
			}
		}
	}

	public record IngestUxTelemetryResponse(
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int acceptedCount,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String assignedExperimentKey,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String assignedVariant
	) {
		public IngestUxTelemetryResponse {
			ContractGuards.requireNonNegative(acceptedCount, "acceptedCount");
			ContractGuards.requireNonBlank(assignedExperimentKey, "assignedExperimentKey");
			ContractGuards.requireNonBlank(assignedVariant, "assignedVariant");
		}
	}

	public record AbVariantMetricsView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String variant,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long uniqueSessions,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long assignedExposures,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long viewedExposures,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long pageViews,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long uiClicks,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long ctaConversions,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long convertedSessions,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double conversionRatePct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double scrollDepth25RatePct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double scrollDepth50RatePct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double scrollDepth75RatePct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double scrollDepth100RatePct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long rageClicks,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double rageClickRatePct,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long p95LcpMs,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long p95InpMs,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long p95ClsMilli
	) {
		public AbVariantMetricsView {
			ContractGuards.requireNonBlank(variant, "variant");
			ContractGuards.requireNonNegative(uniqueSessions, "uniqueSessions");
			ContractGuards.requireNonNegative(assignedExposures, "assignedExposures");
			ContractGuards.requireNonNegative(viewedExposures, "viewedExposures");
			ContractGuards.requireNonNegative(pageViews, "pageViews");
			ContractGuards.requireNonNegative(uiClicks, "uiClicks");
			ContractGuards.requireNonNegative(ctaConversions, "ctaConversions");
			ContractGuards.requireNonNegative(convertedSessions, "convertedSessions");
			ContractGuards.requireNonNegative(rageClicks, "rageClicks");
		}
	}

	public record AbStatisticalComparisonView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String controlVariant,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String treatmentVariant,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double controlRatePct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double treatmentRatePct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double absoluteLiftPct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double relativeLiftPct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double zScore,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double pValue,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double confidenceInterval95LowPct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double confidenceInterval95HighPct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean statisticallySignificant,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int minSessionsPerVariant,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int expectedTreatmentRolloutPct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double sampleRatioChiSquare,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double sampleRatioPValue,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean sampleRatioMismatchDetected,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String verdict
	) {
		public AbStatisticalComparisonView {
			ContractGuards.requireNonBlank(controlVariant, "controlVariant");
			ContractGuards.requireNonBlank(treatmentVariant, "treatmentVariant");
			ContractGuards.requirePositive(minSessionsPerVariant, "minSessionsPerVariant");
			if (expectedTreatmentRolloutPct < 0 || expectedTreatmentRolloutPct > 100) {
				throw new IllegalArgumentException("expectedTreatmentRolloutPct must be between 0 and 100");
			}
			if (sampleRatioChiSquare < 0.0 || !Double.isFinite(sampleRatioChiSquare)) {
				throw new IllegalArgumentException("sampleRatioChiSquare must be finite and >= 0");
			}
			if (sampleRatioPValue < 0.0 || sampleRatioPValue > 1.0 || !Double.isFinite(sampleRatioPValue)) {
				throw new IllegalArgumentException("sampleRatioPValue must be between 0 and 1");
			}
			ContractGuards.requireNonBlank(verdict, "verdict");
		}
	}

	public record TrackedElementSummaryView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String trackId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String trackSection,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long clicks,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long rageClicks,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long conversions
	) {
		public TrackedElementSummaryView {
			ContractGuards.requireNonBlank(trackId, "trackId");
			ContractGuards.requireNonBlank(trackSection, "trackSection");
			ContractGuards.requireNonNegative(clicks, "clicks");
			ContractGuards.requireNonNegative(rageClicks, "rageClicks");
			ContractGuards.requireNonNegative(conversions, "conversions");
		}
	}

	public record RouteEngagementView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String routePath,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long pageViews,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long uniqueSessions,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) double scroll75RatePct,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long clicks,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long rageClicks
	) {
		public RouteEngagementView {
			ContractGuards.requireNonBlank(routePath, "routePath");
			ContractGuards.requireNonNegative(pageViews, "pageViews");
			ContractGuards.requireNonNegative(uniqueSessions, "uniqueSessions");
			ContractGuards.requireNonNegative(clicks, "clicks");
			ContractGuards.requireNonNegative(rageClicks, "rageClicks");
		}
	}

	public record UxAbReportView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String experimentKey,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int windowDays,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalEvents,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalSessions,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant generatedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<AbVariantMetricsView> variants,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AbStatisticalComparisonView comparison,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TrackedElementSummaryView> topElements,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RouteEngagementView> routeBreakdown
	) {
		public UxAbReportView {
			ContractGuards.requireNonBlank(experimentKey, "experimentKey");
			ContractGuards.requirePositive(windowDays, "windowDays");
			ContractGuards.requireNonNegative(totalEvents, "totalEvents");
			ContractGuards.requireNonNegative(totalSessions, "totalSessions");
			ContractGuards.requireBusinessTimestampWindow(generatedAt, "generatedAt");
			variants = ContractGuards.immutableList(variants, "variants");
			if (comparison == null) {
				throw new IllegalArgumentException("comparison must not be null");
			}
			topElements = ContractGuards.immutableList(topElements, "topElements");
			routeBreakdown = ContractGuards.immutableList(routeBreakdown, "routeBreakdown");
		}
	}

	public record UpdateExperimentRolloutRequest(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String action,
		@Nullable @Schema(nullable = true) Integer rolloutPercentage,
		@Nullable @Schema(nullable = true) String reason
	) {
		public UpdateExperimentRolloutRequest {
			ContractGuards.requireAllowed(action, ALLOWED_CONTROL_ACTIONS, "action");
			if ("SET_ROLLOUT".equals(action)) {
				if (rolloutPercentage == null || rolloutPercentage < 0 || rolloutPercentage > 100) {
					throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100 for SET_ROLLOUT");
				}
			} else if (rolloutPercentage != null && (rolloutPercentage < 0 || rolloutPercentage > 100)) {
				throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100");
			}
			if (reason != null && reason.length() > 240) {
				throw new IllegalArgumentException("reason length must be <= 240");
			}
		}
	}

	public record ExperimentRolloutControlView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String experimentKey,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rolloutPercentage,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String source,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String reason,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String updatedBy,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version
	) {
		public ExperimentRolloutControlView {
			ContractGuards.requireNonBlank(experimentKey, "experimentKey");
			if (rolloutPercentage < 0 || rolloutPercentage > 100) {
				throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100");
			}
			ContractGuards.requireAllowed(status, ALLOWED_CONTROL_STATUSES, "status");
			ContractGuards.requireAllowed(source, ALLOWED_CONTROL_SOURCES, "source");
			if (reason != null && reason.length() > 240) {
				throw new IllegalArgumentException("reason length must be <= 240");
			}
			ContractGuards.requireNonBlank(updatedBy, "updatedBy");
			ContractGuards.requireBusinessTimestampWindow(updatedAt, "updatedAt");
			ContractGuards.requireNonNegative(version, "version");
		}
	}

	public record CreateTenantExperimentRequest(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String experimentKey,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String hypothesis,
		@Nullable @Schema(nullable = true) String targetRoute,
		@Nullable @Schema(nullable = true) String primaryConversionTrackId,
		@Nullable @Schema(nullable = true) String controlVariant,
		@Nullable @Schema(nullable = true) String treatmentVariant,
		@Nullable @Schema(nullable = true) Integer rolloutPercentage,
		@Nullable @Schema(nullable = true) LocalDate expiresAt,
		@Nullable @Schema(nullable = true) Map<String, String> controlPayload,
		@Nullable @Schema(nullable = true) Map<String, String> treatmentPayload
	) {
		public CreateTenantExperimentRequest {
			ContractGuards.requireNonBlank(experimentKey, "experimentKey");
			String normalizedKey = experimentKey.trim();
			if (!SAFE_EXP_KEY_RE.matcher(normalizedKey).matches()) {
				throw new IllegalArgumentException("experimentKey must match ^[a-z][a-z0-9_]{2,63}$");
			}
			ContractGuards.requireNonBlank(name, "name");
			ContractGuards.requireMaxLength(name.trim(), 120, "name");
			ContractGuards.requireNonBlank(hypothesis, "hypothesis");
			ContractGuards.requireMaxLength(hypothesis.trim(), 400, "hypothesis");
			if (targetRoute != null && !targetRoute.isBlank()) {
				String trimmedRoute = targetRoute.trim();
				if (!trimmedRoute.startsWith("/") || trimmedRoute.length() > 160) {
					throw new IllegalArgumentException("targetRoute must start with '/' and be <= 160 chars");
				}
			}
			if (primaryConversionTrackId != null && primaryConversionTrackId.trim().length() > 96) {
				throw new IllegalArgumentException("primaryConversionTrackId length must be <= 96");
			}
			String controlName = (controlVariant == null || controlVariant.isBlank()) ? "control" : controlVariant.trim();
			String treatmentName = (treatmentVariant == null || treatmentVariant.isBlank()) ? "treatment" : treatmentVariant.trim();
			if (!SAFE_VARIANT_RE.matcher(controlName).matches() || !SAFE_VARIANT_RE.matcher(treatmentName).matches()) {
				throw new IllegalArgumentException("controlVariant and treatmentVariant must match ^[a-z][a-z0-9_-]{1,31}$");
			}
			if (controlName.equals(treatmentName)) {
				throw new IllegalArgumentException("controlVariant and treatmentVariant must differ");
			}
			if (rolloutPercentage != null && (rolloutPercentage < 0 || rolloutPercentage > 100)) {
				throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100");
			}
			controlPayload = validateNullablePayloadMap(controlPayload, "controlPayload");
			treatmentPayload = validateNullablePayloadMap(treatmentPayload, "treatmentPayload");
		}
	}

	public record UpdateTenantExperimentRequest(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String hypothesis,
		@Nullable @Schema(nullable = true) String targetRoute,
		@Nullable @Schema(nullable = true) String primaryConversionTrackId,
		@Nullable @Schema(nullable = true) LocalDate expiresAt,
		@Nullable @Schema(nullable = true) Map<String, String> controlPayload,
		@Nullable @Schema(nullable = true) Map<String, String> treatmentPayload
	) {
		public UpdateTenantExperimentRequest {
			ContractGuards.requireNonBlank(name, "name");
			ContractGuards.requireMaxLength(name.trim(), 120, "name");
			ContractGuards.requireNonBlank(hypothesis, "hypothesis");
			ContractGuards.requireMaxLength(hypothesis.trim(), 400, "hypothesis");
			if (targetRoute != null && !targetRoute.isBlank()) {
				String trimmedRoute = targetRoute.trim();
				if (!trimmedRoute.startsWith("/") || trimmedRoute.length() > 160) {
					throw new IllegalArgumentException("targetRoute must start with '/' and be <= 160 chars");
				}
			}
			if (primaryConversionTrackId != null && primaryConversionTrackId.trim().length() > 96) {
				throw new IllegalArgumentException("primaryConversionTrackId length must be <= 96");
			}
			controlPayload = validateNullablePayloadMap(controlPayload, "controlPayload");
			treatmentPayload = validateNullablePayloadMap(treatmentPayload, "treatmentPayload");
		}
	}

	public record ExperimentLifecycleRequest(
		@Nullable @Schema(nullable = true) Integer rolloutPercentage,
		@Nullable @Schema(nullable = true) String reason
	) {
		public ExperimentLifecycleRequest {
			if (rolloutPercentage != null && (rolloutPercentage < 0 || rolloutPercentage > 100)) {
				throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100");
			}
			if (reason != null && reason.length() > 240) {
				throw new IllegalArgumentException("reason length must be <= 240");
			}
		}
	}

	public record TenantAbExperimentView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String experimentKey,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String hypothesis,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String targetRoute,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String primaryConversionTrackId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String controlVariant,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String treatmentVariant,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rolloutPercentage,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String source,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) LocalDate expiresAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> controlPayload,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> treatmentPayload,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String createdBy,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String updatedBy,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version
	) {
		public TenantAbExperimentView {
			if (id == null || tenantId == null) {
				throw new IllegalArgumentException("id and tenantId must not be null");
			}
			ContractGuards.requireNonBlank(experimentKey, "experimentKey");
			ContractGuards.requireNonBlank(name, "name");
			ContractGuards.requireNonBlank(hypothesis, "hypothesis");
			ContractGuards.requireNonBlank(targetRoute, "targetRoute");
			ContractGuards.requireNonBlank(controlVariant, "controlVariant");
			ContractGuards.requireNonBlank(treatmentVariant, "treatmentVariant");
			if (rolloutPercentage < 0 || rolloutPercentage > 100) {
				throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100");
			}
			ContractGuards.requireAllowed(status, ALLOWED_EXPERIMENT_STATUSES, "status");
			ContractGuards.requireAllowed(source, ALLOWED_EXPERIMENT_SOURCES, "source");
			controlPayload = validateRequiredPayloadMap(controlPayload, "controlPayload");
			treatmentPayload = validateRequiredPayloadMap(treatmentPayload, "treatmentPayload");
			ContractGuards.requireNonBlank(createdBy, "createdBy");
			ContractGuards.requireNonBlank(updatedBy, "updatedBy");
			ContractGuards.requireBusinessTimestampWindow(createdAt, "createdAt");
			ContractGuards.requireBusinessTimestampWindow(updatedAt, "updatedAt");
			ContractGuards.requireNonNegative(version, "version");
		}
	}

	private static @Nullable Map<String, String> validateNullablePayloadMap(
		@Nullable Map<String, String> rawPayload,
		String fieldName
	) {
		if (rawPayload == null) {
			return null;
		}
		return validateRequiredPayloadMap(rawPayload, fieldName);
	}

	private static Map<String, String> validateRequiredPayloadMap(
		@Nullable Map<String, String> rawPayload,
		String fieldName
	) {
		if (rawPayload == null) {
			throw new IllegalArgumentException(fieldName + " must not be null");
		}
		if (rawPayload.size() > MAX_PAYLOAD_KEYS) {
			throw new IllegalArgumentException(fieldName + " must have at most " + MAX_PAYLOAD_KEYS + " entries");
		}
		Map<String, String> validatedEntries = new java.util.LinkedHashMap<>(rawPayload.size());
		for (Map.Entry<String, String> entry : rawPayload.entrySet()) {
			String entryKey = entry.getKey();
			String entryValue = entry.getValue();
			if (entryKey == null || !SAFE_PAYLOAD_KEY_PATTERN.matcher(entryKey).matches()
				|| entryKey.length() > MAX_PAYLOAD_KEY_LENGTH) {
				throw new IllegalArgumentException(fieldName + " key must match ^[a-zA-Z][a-zA-Z0-9_-]{0,47}$");
			}
			if (entryValue == null) {
				throw new IllegalArgumentException(fieldName + " value must not be null for key " + entryKey);
			}
			String trimmedValue = entryValue.trim();
			if (trimmedValue.length() > MAX_PAYLOAD_VALUE_LENGTH) {
				throw new IllegalArgumentException(fieldName + " value length must be <= " + MAX_PAYLOAD_VALUE_LENGTH);
			}
			validatedEntries.put(entryKey, trimmedValue);
		}
		return Map.copyOf(validatedEntries);
	}

	public record AnalyticsTenantScopeView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantName,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status
	) {
		public AnalyticsTenantScopeView {
			if (tenantId == null) {
				throw new IllegalArgumentException("tenantId must not be null");
			}
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireNonBlank(tenantName, "tenantName");
			ContractGuards.requireNonBlank(status, "status");
		}
	}

	public record TenantExperimentReportEntryView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TenantAbExperimentView experiment,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExperimentRolloutControlView control,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UxAbReportView report
	) {
		public TenantExperimentReportEntryView {
			if (experiment == null || control == null || report == null) {
				throw new IllegalArgumentException("experiment, control, and report must not be null");
			}
		}
	}

	public record TenantUxReportBundleView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantCode,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String tenantName,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int windowDays,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant generatedAt,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TenantExperimentReportEntryView> experiments
	) {
		public TenantUxReportBundleView {
			if (tenantId == null) {
				throw new IllegalArgumentException("tenantId must not be null");
			}
			ContractGuards.requireNonBlank(tenantCode, "tenantCode");
			ContractGuards.requireNonBlank(tenantName, "tenantName");
			ContractGuards.requirePositive(windowDays, "windowDays");
			ContractGuards.requireBusinessTimestampWindow(generatedAt, "generatedAt");
			experiments = ContractGuards.immutableList(experiments, "experiments");
		}
	}
}
