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
	private static final Pattern SAFE_SESSION_ID_RE = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
	private static final Pattern SAFE_TRACK_TOKEN_RE = Pattern.compile("[^A-Za-z0-9._:/-]");
	private static final Pattern SAFE_ROUTE_CHAR_RE = Pattern.compile("[^A-Za-z0-9._/-]");

	private final UxAnalyticsRepository analyticsRepository;
	private final ExperimentRolloutControlService rolloutControlService;
	private final TenantRepository tenantRepository;
	private final TenantTransactionExecutor tenantTx;
	private final FeatureFlagService featureFlagService;
	private final Clock clock;

	public UxAnalyticsViews.IngestUxTelemetryResponse ingestBatch(
		UUID tenantId,
		@Nullable UUID actorUserId,
		String role,
		@Nullable String cohortHeader,
		UxAnalyticsViews.IngestUxTelemetryRequest request
	) {
		// In production, ignore untrusted client cohort headers and derive server-authoritative cohort from (tenantId, actorUserId)
		String authoritativeCohort = featureFlagService.isProduction() && actorUserId != null
			? "user-" + actorUserId
			: FeatureFlagService.sanitizeCohortKey(cohortHeader);
		String cohortId = authoritativeCohort != null ? authoritativeCohort : "tenant:" + tenantId;

		FeatureFlagService.CapabilitiesView capabilities = featureFlagService.resolveFor(tenantId, role, authoritativeCohort);
		String assignedExperimentKey = resolveExperimentKey(request.events().getFirst().experimentKey(), capabilities);
		String assignedVariant = capabilities.experiments().getOrDefault(assignedExperimentKey, "control");

		Instant now = clock.instant();
		List<UxTelemetryEventEntity> entities = new ArrayList<>(request.events().size());
		for (UxAnalyticsViews.UxTelemetryEventInput input : request.events()) {
			String expKey = resolveExperimentKey(input.experimentKey(), capabilities);
			String expVariant = capabilities.experiments().getOrDefault(expKey, "control");
			Short scrollDepth = input.scrollDepthPct() == null ? null : input.scrollDepthPct().shortValue();
			entities.add(new UxTelemetryEventEntity(
				UUID.randomUUID(),
				tenantId,
				actorUserId,
				sanitizeToken(input.sessionId(), 64),
				cohortId,
				sanitizeRoutePath(input.routePath()),
				input.eventType(),
				sanitizeNullableToken(input.trackId(), 96),
				sanitizeNullableToken(input.trackSection(), 64),
				sanitizeNullableToken(input.elementRole(), 32),
				scrollDepth,
				input.vitalName(),
				input.vitalValueMillis(),
				expKey,
				expVariant,
				input.viewportBucket(),
				now
			));
		}

		int saved = tenantTx.executeAsTenant(tenantId, () -> analyticsRepository.saveAll(entities));
		return new UxAnalyticsViews.IngestUxTelemetryResponse(saved, assignedExperimentKey, assignedVariant);
	}

	public UxAnalyticsViews.UxAbReportView generateAbReport(
		UUID tenantId,
		@Nullable String requestedExperimentKey,
		int requestedWindowDays
	) {
		ExperimentRolloutControlService.ResolvedExperimentMeta meta =
			rolloutControlService.resolveExperimentForTenant(tenantId, requestedExperimentKey);
		int windowDays = Math.max(MIN_WINDOW_DAYS, Math.min(requestedWindowDays, MAX_WINDOW_DAYS));
		Instant now = clock.instant();
		OffsetDateTime fromInclusive = OffsetDateTime.ofInstant(now.minus(windowDays, ChronoUnit.DAYS), ZoneOffset.UTC);

		return tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> analyticsRepository.fetchAggregatedReport(
				tenantId,
				meta.experimentKey(),
				windowDays,
				fromInclusive,
				now,
				meta.controlVariant(),
				meta.treatmentVariant()
			)
		);
	}

	public List<UxAnalyticsViews.AnalyticsTenantScopeView> listAccessibleTenants(
		boolean superAdmin,
		@Nullable UUID actorTenantId
	) {
		if (superAdmin) {
			return tenantTx.executeSystemTransaction(() -> tenantRepository.findAll().stream()
				.filter(t -> "ACTIVE".equals(t.getStatus()))
				.map(t -> new UxAnalyticsViews.AnalyticsTenantScopeView(t.getId(), t.getCode(), t.getName(), t.getStatus()))
				.toList());
		}
		if (actorTenantId == null) {
			return List.of();
		}
		return tenantTx.executeSystemTransaction(() -> tenantRepository.findById(actorTenantId)
			.map(t -> List.of(new UxAnalyticsViews.AnalyticsTenantScopeView(t.getId(), t.getCode(), t.getName(), t.getStatus())))
			.orElseGet(List::of));
	}

	public UxAnalyticsViews.TenantUxReportBundleView generateTenantReportBundle(
		UUID tenantId,
		int requestedWindowDays
	) {
		int windowDays = Math.max(MIN_WINDOW_DAYS, Math.min(requestedWindowDays, MAX_WINDOW_DAYS));
		TenantEntity tenant = tenantTx.executeSystemTransaction(
			() -> tenantRepository.findById(tenantId)
				.orElseThrow(() -> new IllegalArgumentException("Unknown tenantId: " + tenantId))
		);
		Instant now = clock.instant();
		OffsetDateTime fromInclusive = OffsetDateTime.ofInstant(now.minus(windowDays, ChronoUnit.DAYS), ZoneOffset.UTC);

		List<UxAnalyticsViews.TenantAbExperimentView> experiments = rolloutControlService.listExperiments(tenantId);
		List<UxAnalyticsViews.TenantExperimentReportEntryView> entries = new ArrayList<>(experiments.size());
		for (UxAnalyticsViews.TenantAbExperimentView exp : experiments) {
			UxAnalyticsViews.ExperimentRolloutControlView control = rolloutControlService.getControl(tenantId, exp.experimentKey());
			UxAnalyticsViews.UxAbReportView report = tenantTx.executeAsTenantReadOnly(
				tenantId,
				() -> analyticsRepository.fetchAggregatedReport(
					tenantId,
					exp.experimentKey(),
					windowDays,
					fromInclusive,
					now,
					exp.controlVariant(),
					exp.treatmentVariant()
				)
			);
			entries.add(new UxAnalyticsViews.TenantExperimentReportEntryView(exp, control, report));
		}
		return new UxAnalyticsViews.TenantUxReportBundleView(
			tenant.getId(),
			tenant.getCode(),
			tenant.getName(),
			windowDays,
			now,
			entries
		);
	}

	public byte[] exportAbReportCsv(
		UUID tenantId,
		@Nullable String requestedExperimentKey,
		int requestedWindowDays
	) {
		UxAnalyticsViews.UxAbReportView report = generateAbReport(tenantId, requestedExperimentKey, requestedWindowDays);
		StringBuilder sb = new StringBuilder(1024);
		sb.append(CsvCellSanitizer.UTF8_BOM);
		sb.append("section,key,variant_or_group,sessions,page_views,clicks,conversions,conversion_rate_pct,scroll_75_rate_pct,rage_clicks,p95_lcp_ms,p95_inp_ms,detail\r\n");

		for (UxAnalyticsViews.AbVariantMetricsView v : report.variants()) {
			appendCsvRow(
				sb,
				"VARIANT",
				report.experimentKey(),
				v.variant(),
				String.valueOf(v.uniqueSessions()),
				String.valueOf(v.pageViews()),
				String.valueOf(v.uiClicks()),
				String.valueOf(v.ctaConversions()),
				String.valueOf(v.conversionRatePct()),
				String.valueOf(v.scrollDepth75RatePct()),
				String.valueOf(v.rageClicks()),
				v.p95LcpMs() == null ? "" : String.valueOf(v.p95LcpMs()),
				v.p95InpMs() == null ? "" : String.valueOf(v.p95InpMs()),
				"scroll25=" + v.scrollDepth25RatePct() + "%,scroll50=" + v.scrollDepth50RatePct()
					+ "%,scroll100=" + v.scrollDepth100RatePct() + "%"
			);
		}

		UxAnalyticsViews.AbStatisticalComparisonView cmp = report.comparison();
		appendCsvRow(
			sb,
			"STAT_TEST",
			report.experimentKey(),
			cmp.controlVariant() + "_vs_" + cmp.treatmentVariant(),
			String.valueOf(report.totalSessions()),
			"",
			"",
			"",
			String.valueOf(cmp.absoluteLiftPct()),
			"",
			"",
			"",
			"",
			"verdict=" + cmp.verdict() + ";z=" + cmp.zScore() + ";p=" + cmp.pValue()
				+ ";ci95=[" + cmp.confidenceInterval95LowPct() + "%," + cmp.confidenceInterval95HighPct() + "%]"
		);

		for (UxAnalyticsViews.TrackedElementSummaryView elem : report.topElements()) {
			appendCsvRow(
				sb,
				"ELEMENT",
				elem.trackId(),
				elem.trackSection(),
				"",
				"",
				String.valueOf(elem.clicks()),
				String.valueOf(elem.conversions()),
				"",
				"",
				String.valueOf(elem.rageClicks()),
				"",
				"",
				""
			);
		}

		for (UxAnalyticsViews.RouteEngagementView route : report.routeBreakdown()) {
			appendCsvRow(
				sb,
				"ROUTE",
				route.routePath(),
				"all",
				String.valueOf(route.uniqueSessions()),
				String.valueOf(route.pageViews()),
				String.valueOf(route.clicks()),
				"",
				"",
				String.valueOf(route.scroll75RatePct()),
				String.valueOf(route.rageClicks()),
				"",
				"",
				""
			);
		}
		return sb.toString().getBytes(StandardCharsets.UTF_8);
	}

	private String resolveExperimentKey(
		@Nullable String candidate,
		FeatureFlagService.CapabilitiesView capabilities
	) {
		if (candidate != null && !candidate.isBlank()) {
			String trimmed = candidate.trim();
			if (capabilities.experiments().containsKey(trimmed)) {
				return trimmed;
			}
		}
		return DEFAULT_EXPERIMENT_KEY;
	}

	static String sanitizeRoutePath(String rawPath) {
		String trimmed = rawPath.trim();
		int qIdx = trimmed.indexOf('?');
		if (qIdx >= 0) {
			trimmed = trimmed.substring(0, qIdx);
		}
		int hashIdx = trimmed.indexOf('#');
		if (hashIdx >= 0) {
			trimmed = trimmed.substring(0, hashIdx);
		}
		trimmed = trimmed.replaceAll("[\\r\\n\\t\\u0000-\\u001F]", "");
		if (trimmed.indexOf('@') >= 0) {
			trimmed = "/";
		}
		trimmed = SAFE_ROUTE_CHAR_RE.matcher(trimmed).replaceAll("-");
		if (trimmed.isEmpty() || !trimmed.startsWith("/")) {
			trimmed = "/" + trimmed;
		}
		return trimmed.length() > 160 ? trimmed.substring(0, 160) : trimmed;
	}

	private static String sanitizeToken(String raw, int maxLength) {
		String cleaned = raw.trim().replaceAll("[\\r\\n\\t\\u0000-\\u001F]", "");
		if (cleaned.isEmpty() || !SAFE_SESSION_ID_RE.matcher(cleaned).matches()) {
			throw new IllegalArgumentException("sessionId must match ^[A-Za-z0-9._-]{1,64}$");
		}
		return cleaned.length() > maxLength ? cleaned.substring(0, maxLength) : cleaned;
	}

	private static @Nullable String sanitizeNullableToken(@Nullable String raw, int maxLength) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String cleaned = SAFE_TRACK_TOKEN_RE.matcher(raw.trim()).replaceAll("-");
		if (cleaned.isEmpty()) {
			return null;
		}
		return cleaned.length() > maxLength ? cleaned.substring(0, maxLength) : cleaned;
	}

	private static void appendCsvRow(StringBuilder sb, String... cells) {
		for (int i = 0; i < cells.length; i++) {
			if (i > 0) {
				sb.append(',');
			}
			sb.append(CsvCellSanitizer.escapeCell(cells[i]));
		}
		sb.append("\r\n");
	}
}
