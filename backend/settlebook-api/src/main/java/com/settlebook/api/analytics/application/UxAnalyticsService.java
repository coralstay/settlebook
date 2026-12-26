// ---
// title: settlebook-api/analytics/application/UxAnalyticsService
// description: 'OpenFeature 서버 권위 A/B 변형 귀속·PII 차단 경로 정규화·UX 텔레메트리 저장 및 CSV/JSON A/B 리포트 생성 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 클라이언트가 전송한 UX 태깅 이벤트에서 쿼리스트링·제어문자·위변조된 A/B 변형값을 그대로 신뢰하면
//   개인정보 유입이나 A/B 실험 오염이 발생하므로, 서버 측 OpenFeature 평가 결과로 변형을 권위 있게 확정해야 한다.
// [동작] ingestBatch()는 FeatureFlagService로 활성 OpenFeature A/B 변형을 평가하고 경로를 정규화해
//   TenantTransactionExecutor 행 수준 보안 트랜잭션에 저장한다. generateAbReport()와 exportAbReportCsv()는
//   읽기 전용 RLS 트랜잭션에서 SQL 집계를 조회해 리포트를 생성한다.
// [확인] UxAnalyticsIntegrationTest, AbExperimentStatisticsTest, ArchitectureBoundaryTest로 검증한다.
// [한계] 조회 기간은 1~90일로 제한하며 CSV 직렬화는 UxAbReportCsvExporter에 위임한다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.analytics.infra.UxAnalyticsRepository;
import com.settlebook.api.analytics.infra.persistence.UxTelemetryEventEntity;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.domain.FeatureFlagDefinition;
import com.settlebook.api.tenancy.domain.TenantDirectoryLookup;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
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
	private final TenantExperimentRegistryService experimentRegistryService;
	private final ExperimentRolloutControlService rolloutControlService;
	private final TenantDirectoryLookup tenantDirectoryLookup;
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
		String authoritativeCohort = resolveAuthoritativeCohort(actorUserId, cohortHeader);
		String cohortId = authoritativeCohort != null ? authoritativeCohort : "tenant:" + tenantId;

		FeatureFlagService.CapabilitiesView capabilities = featureFlagService.resolveFor(tenantId, actorRole, authoritativeCohort);
		String assignedExperimentKey = resolveExperimentKey(ingestRequest.events().getFirst().experimentKey(), capabilities);
		String assignedVariant = capabilities.experiments().getOrDefault(assignedExperimentKey, "control");

		Instant currentInstant = clock.instant();
		List<UxTelemetryEventEntity> telemetryEntities = ingestRequest.events().stream()
			.map(eventInput -> toTelemetryEntity(tenantId, actorUserId, cohortId, capabilities, eventInput, currentInstant))
			.toList();

		int savedCount = tenantTransactionExecutor.executeAsTenant(tenantId, () -> analyticsRepository.saveAll(telemetryEntities));
		return new UxAnalyticsViews.IngestUxTelemetryResponse(savedCount, assignedExperimentKey, assignedVariant);
	}

	public UxAnalyticsViews.UxAbReportView generateAbReport(
		UUID tenantId,
		@Nullable String requestedExperimentKey,
		int requestedWindowDays
	) {
		TenantExperimentRegistryService.ResolvedExperimentMeta resolvedExperiment =
			experimentRegistryService.resolveExperimentForTenant(tenantId, requestedExperimentKey);
		int clampedWindowDays = Math.clamp(requestedWindowDays, MIN_WINDOW_DAYS, MAX_WINDOW_DAYS);
		Instant currentInstant = clock.instant();
		OffsetDateTime fromInclusiveUtc = OffsetDateTime.ofInstant(
			currentInstant.minus(clampedWindowDays, ChronoUnit.DAYS),
			ZoneOffset.UTC
		);
		UxAnalyticsRepository.AbReportQuerySpec querySpec = new UxAnalyticsRepository.AbReportQuerySpec(
			tenantId,
			resolvedExperiment.experimentKey(),
			clampedWindowDays,
			fromInclusiveUtc,
			currentInstant,
			resolvedExperiment.controlVariant(),
			resolvedExperiment.treatmentVariant(),
			resolvedExperiment.rolloutPercentage(),
			resolvedExperiment.primaryConversionTrackId()
		);
		return tenantTransactionExecutor.executeAsTenantRepeatableReadOnly(
			tenantId, () -> analyticsRepository.fetchAggregatedReport(querySpec)
		);
	}

	public List<UxAnalyticsViews.AnalyticsTenantScopeView> listAccessibleTenants(
		boolean isSuperAdmin,
		@Nullable UUID actorTenantId
	) {
		if (isSuperAdmin) {
			return tenantDirectoryLookup.findAllActive().stream()
				.map(UxAnalyticsService::toTenantScopeView)
				.toList();
		}
		if (actorTenantId == null) {
			return List.of();
		}
		return tenantDirectoryLookup.findById(actorTenantId)
			.map(tenantSummary -> List.of(toTenantScopeView(tenantSummary)))
			.orElseGet(List::of);
	}

	public UxAnalyticsViews.TenantUxReportBundleView generateTenantReportBundle(
		UUID tenantId,
		int requestedWindowDays
	) {
		int clampedWindowDays = Math.clamp(requestedWindowDays, MIN_WINDOW_DAYS, MAX_WINDOW_DAYS);
		TenantDirectoryLookup.TenantSummary tenantSummary = tenantDirectoryLookup.findById(tenantId)
			.orElseThrow(() -> new IllegalArgumentException("Unknown tenantId: " + tenantId));
		Instant currentInstant = clock.instant();
		OffsetDateTime fromInclusiveUtc = OffsetDateTime.ofInstant(
			currentInstant.minus(clampedWindowDays, ChronoUnit.DAYS),
			ZoneOffset.UTC
		);

		List<UxAnalyticsViews.TenantAbExperimentView> tenantExperiments = experimentRegistryService.listExperiments(tenantId);
		List<UxAnalyticsViews.TenantExperimentReportEntryView> reportEntries = new ArrayList<>(tenantExperiments.size());
		for (UxAnalyticsViews.TenantAbExperimentView experiment : tenantExperiments) {
			reportEntries.add(buildTenantExperimentReportEntry(
				tenantId, experiment, clampedWindowDays, fromInclusiveUtc, currentInstant
			));
		}
		return new UxAnalyticsViews.TenantUxReportBundleView(
			tenantSummary.id(),
			tenantSummary.code(),
			tenantSummary.name(),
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
		return UxAbReportCsvExporter.format(abReport);
	}

	private UxAnalyticsViews.TenantExperimentReportEntryView buildTenantExperimentReportEntry(
		UUID tenantId,
		UxAnalyticsViews.TenantAbExperimentView experiment,
		int windowDays,
		OffsetDateTime fromInclusiveUtc,
		Instant currentInstant
	) {
		UxAnalyticsViews.ExperimentRolloutControlView rolloutControl =
			rolloutControlService.getControl(tenantId, experiment.experimentKey());
		String primaryTrackIdFilter = "TENANT_CUSTOM".equals(experiment.source())
			? experiment.primaryConversionTrackId()
			: null;
		UxAnalyticsRepository.AbReportQuerySpec querySpec = new UxAnalyticsRepository.AbReportQuerySpec(
			tenantId,
			experiment.experimentKey(),
			windowDays,
			fromInclusiveUtc,
			currentInstant,
			experiment.controlVariant(),
			experiment.treatmentVariant(),
			rolloutControl.rolloutPercentage(),
			primaryTrackIdFilter
		);
		UxAnalyticsViews.UxAbReportView abReport = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId, () -> analyticsRepository.fetchAggregatedReport(querySpec)
		);
		return new UxAnalyticsViews.TenantExperimentReportEntryView(experiment, rolloutControl, abReport);
	}

	private @Nullable String resolveAuthoritativeCohort(@Nullable UUID actorUserId, @Nullable String cohortHeader) {
		if (featureFlagService.isProduction() && actorUserId != null) {
			return "user-" + actorUserId;
		}
		return FeatureFlagService.sanitizeCohortKey(cohortHeader);
	}

	private UxTelemetryEventEntity toTelemetryEntity(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String cohortId,
		FeatureFlagService.CapabilitiesView capabilities,
		UxAnalyticsViews.UxTelemetryEventInput eventInput,
		Instant currentInstant
	) {
		String experimentKey = resolveExperimentKey(eventInput.experimentKey(), capabilities);
		String experimentVariant = capabilities.experiments().getOrDefault(experimentKey, "control");
		Short scrollDepthPercent = eventInput.scrollDepthPct() == null ? null : eventInput.scrollDepthPct().shortValue();
		return new UxTelemetryEventEntity(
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
			resolveExposureStage(eventInput),
			currentInstant
		);
	}

	private static @Nullable String resolveExposureStage(UxAnalyticsViews.UxTelemetryEventInput eventInput) {
		if (!"EXPERIMENT_EXPOSURE".equals(eventInput.eventType())) {
			return null;
		}
		return (eventInput.exposureStage() == null || eventInput.exposureStage().isBlank())
			? "ASSIGNED"
			: eventInput.exposureStage();
	}

	private static UxAnalyticsViews.AnalyticsTenantScopeView toTenantScopeView(
		TenantDirectoryLookup.TenantSummary tenantSummary
	) {
		return new UxAnalyticsViews.AnalyticsTenantScopeView(
			tenantSummary.id(),
			tenantSummary.code(),
			tenantSummary.name(),
			tenantSummary.status()
		);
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
		String sanitizedPath = stripQueryAndFragment(rawPath.trim())
			.replaceAll("[\\r\\n\\t\\u0000-\\u001F]", "");
		if (sanitizedPath.indexOf('@') >= 0) {
			sanitizedPath = "/";
		}
		sanitizedPath = SAFE_ROUTE_CHAR_PATTERN.matcher(sanitizedPath).replaceAll("-");
		if (!sanitizedPath.startsWith("/")) {
			sanitizedPath = "/" + sanitizedPath;
		}
		return sanitizedPath.length() > 160 ? sanitizedPath.substring(0, 160) : sanitizedPath;
	}

	private static String stripQueryAndFragment(String raw) {
		int queryIndex = raw.indexOf('?');
		String withoutQuery = queryIndex >= 0 ? raw.substring(0, queryIndex) : raw;
		int fragmentIndex = withoutQuery.indexOf('#');
		return fragmentIndex >= 0 ? withoutQuery.substring(0, fragmentIndex) : withoutQuery;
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
}
