// ---
// title: settlebook-api/analytics/UxAnalyticsService
// description: 'OpenFeature 서버 권위 A/B 변형 귀속·PII 차단 경로 정규화·UX 텔레메트리 저장 및 CSV/JSON A/B 리포트 생성 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 클라이언트가 전송한 UX 태깅 이벤트에서 쿼리스트링·제어문자·위변조된 A/B 변형값을 그대로 신뢰하면
//   개인정보 유입이나 A/B 실험 오염이 발생하므로, 서버 측 OpenFeature 평가 결과로 변형을 권위 있게 확정해야 한다.
// [동작] ingestBatch()는 FeatureFlagService로 활성 OpenFeature A/B 변형을 평가하고 경로를 정규화해
//   TenantTransactionExecutor 행 수준 보안 트랜잭션에 저장한다. generateAbReport()와 exportAbReportCsv()는
//   읽기 전용 RLS 트랜잭션에서 표본을 조회해 AbExperimentStatistics와 CsvCellSanitizer로 리포트를 생성한다.
// [확인] UxAnalyticsIntegrationTest, AbExperimentStatisticsTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 조회 기간은 1~90일, 단일 집계 표본은 최대 50,000건으로 상한을 두어 메모리 사용량을 제한한다.

package com.settlebook.api.analytics;

import com.settlebook.api.domain.analytics.UxTelemetryEventEntity;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.feature.FeatureFlagDefinition;
import com.settlebook.api.feature.FeatureFlagService;
import com.settlebook.api.kernel.CsvCellSanitizer;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UxAnalyticsService {

	public static final String DEFAULT_EXPERIMENT_KEY = FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY;
	public static final int MIN_WINDOW_DAYS = 1;
	public static final int MAX_WINDOW_DAYS = 90;
	private static final Pattern SAFE_SESSION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
	private static final Pattern SAFE_TRACK_TOKEN_PATTERN = Pattern.compile("[^A-Za-z0-9._:/-]");
	private static final Pattern SAFE_ROUTE_CHAR_PATTERN = Pattern.compile("[^A-Za-z0-9._/-]");

	private final UxAnalyticsRepository analyticsRepository;
	private final ExperimentRolloutControlService rolloutControlService;
	private final TenantRepository tenantRepository;
	private final TenantTransactionExecutor tenantTransactionExecutor;
	private final FeatureFlagService featureFlagService;
	private final Clock clock;

	public UxAnalyticsViews.IngestUxTelemetryResponse ingestBatch(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String actorRole,
		@Nullable String cohortHeader,
		UxAnalyticsViews.IngestUxTelemetryRequest ingestRequest
	) {
		// In production, ignore untrusted client cohort headers and derive server-authoritative cohort from (tenantId, actorUserId)
		String authoritativeCohort = featureFlagService.isProduction() && actorUserId != null
			? "user-" + actorUserId
			: FeatureFlagService.sanitizeCohortKey(cohortHeader);
		String cohortId = authoritativeCohort != null ? authoritativeCohort : "tenant:" + tenantId;

		FeatureFlagService.CapabilitiesView capabilities = featureFlagService.resolveFor(tenantId, actorRole, authoritativeCohort);
		String assignedExperimentKey = resolveExperimentKey(ingestRequest.events().getFirst().experimentKey(), capabilities);
		String assignedVariant = capabilities.experiments().getOrDefault(assignedExperimentKey, "control");

		Instant currentInstant = clock.instant();
		List<UxTelemetryEventEntity> telemetryEntities = new ArrayList<>(ingestRequest.events().size());
		for (UxAnalyticsViews.UxTelemetryEventInput eventInput : ingestRequest.events()) {
			String experimentKey = resolveExperimentKey(eventInput.experimentKey(), capabilities);
			String experimentVariant = capabilities.experiments().getOrDefault(experimentKey, "control");
			Short scrollDepthPercent = eventInput.scrollDepthPct() == null ? null : eventInput.scrollDepthPct().shortValue();
			String resolvedExposureStage = "EXPERIMENT_EXPOSURE".equals(eventInput.eventType())
				? (eventInput.exposureStage() == null || eventInput.exposureStage().isBlank()
					? "ASSIGNED"
					: eventInput.exposureStage())
				: null;
			telemetryEntities.add(new UxTelemetryEventEntity(
				UUID.randomUUID(),
				tenantId,
				actorUserId,
				sanitizeToken(eventInput.sessionId(), 64),
				cohortId,
				sanitizeRoutePath(eventInput.routePath()),
				eventInput.eventType(),
				sanitizeNullableToken(eventInput.trackId(), 96),
				sanitizeNullableToken(eventInput.trackSection(), 64),
				sanitizeNullableToken(eventInput.elementRole(), 32),
				scrollDepthPercent,
				eventInput.vitalName(),
				eventInput.vitalValueMillis(),
				experimentKey,
				experimentVariant,
				eventInput.viewportBucket(),
				resolvedExposureStage,
				currentInstant
			));
		}

		int savedCount = tenantTransactionExecutor.executeAsTenant(tenantId, () -> analyticsRepository.saveAll(telemetryEntities));
		return new UxAnalyticsViews.IngestUxTelemetryResponse(savedCount, assignedExperimentKey, assignedVariant);
	}

	public UxAnalyticsViews.UxAbReportView generateAbReport(
		UUID tenantId,
		@Nullable String requestedExperimentKey,
		int requestedWindowDays
	) {
		ExperimentRolloutControlService.ResolvedExperimentMeta resolvedExperiment =
			rolloutControlService.resolveExperimentForTenant(tenantId, requestedExperimentKey);
		int clampedWindowDays = Math.max(MIN_WINDOW_DAYS, Math.min(requestedWindowDays, MAX_WINDOW_DAYS));
		Instant currentInstant = clock.instant();
		OffsetDateTime fromInclusiveUtc = OffsetDateTime.ofInstant(
			currentInstant.minus(clampedWindowDays, ChronoUnit.DAYS),
			ZoneOffset.UTC
		);

		return tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> analyticsRepository.fetchAggregatedReport(
				tenantId,
				resolvedExperiment.experimentKey(),
				clampedWindowDays,
				fromInclusiveUtc,
				currentInstant,
				resolvedExperiment.controlVariant(),
				resolvedExperiment.treatmentVariant(),
				resolvedExperiment.rolloutPercentage(),
				resolvedExperiment.primaryConversionTrackId()
			)
		);
	}

	public List<UxAnalyticsViews.AnalyticsTenantScopeView> listAccessibleTenants(
		boolean isSuperAdmin,
		@Nullable UUID actorTenantId
	) {
		if (isSuperAdmin) {
			return tenantTransactionExecutor.executeSystemTransaction(() -> tenantRepository.findAll().stream()
				.filter(tenant -> "ACTIVE".equals(tenant.getStatus()))
				.map(tenant -> new UxAnalyticsViews.AnalyticsTenantScopeView(
					tenant.getId(),
					tenant.getCode(),
					tenant.getName(),
					tenant.getStatus()
				))
				.toList());
		}
		if (actorTenantId == null) {
			return List.of();
		}
		return tenantTransactionExecutor.executeSystemTransaction(() -> tenantRepository.findById(actorTenantId)
			.map(tenant -> List.of(new UxAnalyticsViews.AnalyticsTenantScopeView(
				tenant.getId(),
				tenant.getCode(),
				tenant.getName(),
				tenant.getStatus()
			)))
			.orElseGet(List::of));
	}

	public UxAnalyticsViews.TenantUxReportBundleView generateTenantReportBundle(
		UUID tenantId,
		int requestedWindowDays
	) {
		int clampedWindowDays = Math.max(MIN_WINDOW_DAYS, Math.min(requestedWindowDays, MAX_WINDOW_DAYS));
		TenantEntity tenant = tenantTransactionExecutor.executeSystemTransaction(
			() -> tenantRepository.findById(tenantId)
				.orElseThrow(() -> new IllegalArgumentException("Unknown tenantId: " + tenantId))
		);
		Instant currentInstant = clock.instant();
		OffsetDateTime fromInclusiveUtc = OffsetDateTime.ofInstant(
			currentInstant.minus(clampedWindowDays, ChronoUnit.DAYS),
			ZoneOffset.UTC
		);

		List<UxAnalyticsViews.TenantAbExperimentView> tenantExperiments = rolloutControlService.listExperiments(tenantId);
		List<UxAnalyticsViews.TenantExperimentReportEntryView> reportEntries = new ArrayList<>(tenantExperiments.size());
		for (UxAnalyticsViews.TenantAbExperimentView experiment : tenantExperiments) {
			UxAnalyticsViews.ExperimentRolloutControlView rolloutControl =
				rolloutControlService.getControl(tenantId, experiment.experimentKey());
			String primaryTrackIdFilter = "TENANT_CUSTOM".equals(experiment.source())
				? experiment.primaryConversionTrackId()
				: null;
			UxAnalyticsViews.UxAbReportView abReport = tenantTransactionExecutor.executeAsTenantReadOnly(
				tenantId,
				() -> analyticsRepository.fetchAggregatedReport(
					tenantId,
					experiment.experimentKey(),
					clampedWindowDays,
					fromInclusiveUtc,
					currentInstant,
					experiment.controlVariant(),
					experiment.treatmentVariant(),
					rolloutControl.rolloutPercentage(),
					primaryTrackIdFilter
				)
			);
			reportEntries.add(new UxAnalyticsViews.TenantExperimentReportEntryView(experiment, rolloutControl, abReport));
		}
		return new UxAnalyticsViews.TenantUxReportBundleView(
			tenant.getId(),
			tenant.getCode(),
			tenant.getName(),
			clampedWindowDays,
			currentInstant,
			reportEntries
		);
	}

	public byte[] exportAbReportCsv(
		UUID tenantId,
		@Nullable String requestedExperimentKey,
		int requestedWindowDays
	) {
		UxAnalyticsViews.UxAbReportView abReport = generateAbReport(tenantId, requestedExperimentKey, requestedWindowDays);
		StringBuilder csvBuilder = new StringBuilder(1024);
		csvBuilder.append(CsvCellSanitizer.UTF8_BOM);
		csvBuilder.append("section,key,variant_or_group,sessions,page_views,clicks,conversions,conversion_rate_pct,scroll_75_rate_pct,rage_clicks,p95_lcp_ms,p95_inp_ms,detail\r\n");

		for (UxAnalyticsViews.AbVariantMetricsView variantMetrics : abReport.variants()) {
			appendCsvRow(
				csvBuilder,
				"VARIANT",
				abReport.experimentKey(),
				variantMetrics.variant(),
				String.valueOf(variantMetrics.uniqueSessions()),
				String.valueOf(variantMetrics.pageViews()),
				String.valueOf(variantMetrics.uiClicks()),
				String.valueOf(variantMetrics.ctaConversions()),
				String.valueOf(variantMetrics.conversionRatePct()),
				String.valueOf(variantMetrics.scrollDepth75RatePct()),
				String.valueOf(variantMetrics.rageClicks()),
				variantMetrics.p95LcpMs() == null ? "" : String.valueOf(variantMetrics.p95LcpMs()),
				variantMetrics.p95InpMs() == null ? "" : String.valueOf(variantMetrics.p95InpMs()),
				"assignedExposures=" + variantMetrics.assignedExposures()
					+ ",viewedExposures=" + variantMetrics.viewedExposures()
					+ ",scroll25=" + variantMetrics.scrollDepth25RatePct() + "%,scroll50=" + variantMetrics.scrollDepth50RatePct()
					+ "%,scroll100=" + variantMetrics.scrollDepth100RatePct() + "%"
			);
		}

		UxAnalyticsViews.AbStatisticalComparisonView statisticalComparison = abReport.comparison();
		appendCsvRow(
			csvBuilder,
			"STAT_TEST",
			abReport.experimentKey(),
			statisticalComparison.controlVariant() + "_vs_" + statisticalComparison.treatmentVariant(),
			String.valueOf(abReport.totalSessions()),
			"",
			"",
			"",
			String.valueOf(statisticalComparison.absoluteLiftPct()),
			"",
			"",
			"",
			"",
			"verdict=" + statisticalComparison.verdict() + ";z=" + statisticalComparison.zScore() + ";p=" + statisticalComparison.pValue()
				+ ";ci95=[" + statisticalComparison.confidenceInterval95LowPct() + "%," + statisticalComparison.confidenceInterval95HighPct() + "%]"
				+ ";srmDetected=" + statisticalComparison.sampleRatioMismatchDetected()
				+ ";srmP=" + statisticalComparison.sampleRatioPValue()
		);

		for (UxAnalyticsViews.TrackedElementSummaryView trackedElement : abReport.topElements()) {
			appendCsvRow(
				csvBuilder,
				"ELEMENT",
				trackedElement.trackId(),
				trackedElement.trackSection(),
				"",
				"",
				String.valueOf(trackedElement.clicks()),
				String.valueOf(trackedElement.conversions()),
				"",
				"",
				String.valueOf(trackedElement.rageClicks()),
				"",
				"",
				""
			);
		}

		for (UxAnalyticsViews.RouteEngagementView routeEngagement : abReport.routeBreakdown()) {
			appendCsvRow(
				csvBuilder,
				"ROUTE",
				routeEngagement.routePath(),
				"all",
				String.valueOf(routeEngagement.uniqueSessions()),
				String.valueOf(routeEngagement.pageViews()),
				String.valueOf(routeEngagement.clicks()),
				"",
				"",
				String.valueOf(routeEngagement.scroll75RatePct()),
				String.valueOf(routeEngagement.rageClicks()),
				"",
				"",
				""
			);
		}
		return csvBuilder.toString().getBytes(StandardCharsets.UTF_8);
	}

	private String resolveExperimentKey(
		@Nullable String candidateExperimentKey,
		FeatureFlagService.CapabilitiesView capabilities
	) {
		if (candidateExperimentKey != null && !candidateExperimentKey.isBlank()) {
			String trimmedKey = candidateExperimentKey.trim();
			if (capabilities.experiments().containsKey(trimmedKey)) {
				return trimmedKey;
			}
		}
		return DEFAULT_EXPERIMENT_KEY;
	}

	static String sanitizeRoutePath(String rawPath) {
		String sanitizedPath = rawPath.trim();
		int querySeparatorIndex = sanitizedPath.indexOf('?');
		if (querySeparatorIndex >= 0) {
			sanitizedPath = sanitizedPath.substring(0, querySeparatorIndex);
		}
		int fragmentSeparatorIndex = sanitizedPath.indexOf('#');
		if (fragmentSeparatorIndex >= 0) {
			sanitizedPath = sanitizedPath.substring(0, fragmentSeparatorIndex);
		}
		sanitizedPath = sanitizedPath.replaceAll("[\\r\\n\\t\\u0000-\\u001F]", "");
		if (sanitizedPath.indexOf('@') >= 0) {
			sanitizedPath = "/";
		}
		sanitizedPath = SAFE_ROUTE_CHAR_PATTERN.matcher(sanitizedPath).replaceAll("-");
		if (sanitizedPath.isEmpty() || !sanitizedPath.startsWith("/")) {
			sanitizedPath = "/" + sanitizedPath;
		}
		return sanitizedPath.length() > 160 ? sanitizedPath.substring(0, 160) : sanitizedPath;
	}

	private static String sanitizeToken(String rawToken, int maxLength) {
		String cleanedToken = rawToken.trim().replaceAll("[\\r\\n\\t\\u0000-\\u001F]", "");
		if (cleanedToken.isEmpty() || !SAFE_SESSION_ID_PATTERN.matcher(cleanedToken).matches()) {
			throw new IllegalArgumentException("sessionId must match ^[A-Za-z0-9._-]{1,64}$");
		}
		return cleanedToken.length() > maxLength ? cleanedToken.substring(0, maxLength) : cleanedToken;
	}

	private static @Nullable String sanitizeNullableToken(@Nullable String rawToken, int maxLength) {
		if (rawToken == null || rawToken.isBlank()) {
			return null;
		}
		String cleanedToken = SAFE_TRACK_TOKEN_PATTERN.matcher(rawToken.trim()).replaceAll("-");
		if (cleanedToken.isEmpty()) {
			return null;
		}
		return cleanedToken.length() > maxLength ? cleanedToken.substring(0, maxLength) : cleanedToken;
	}

	private static void appendCsvRow(StringBuilder csvBuilder, String... cells) {
		for (int columnIndex = 0; columnIndex < cells.length; columnIndex++) {
			if (columnIndex > 0) {
				csvBuilder.append(',');
			}
			csvBuilder.append(CsvCellSanitizer.escapeCell(cells[columnIndex]));
		}
		csvBuilder.append("\r\n");
	}
}
