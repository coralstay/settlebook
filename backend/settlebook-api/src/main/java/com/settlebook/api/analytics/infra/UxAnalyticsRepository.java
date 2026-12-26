// ---
// title: settlebook-api/analytics/infra/UxAnalyticsRepository
// description: 'UX 텔레메트리 이벤트의 JPA 불변 쓰기와 SQL/jOOQ 데이터베이스 측 A/B 집계를 수행하는 영속성 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-27'
// ---
// [왜] 원시 텔레메트리 수만 건을 JVM 힙으로 적재하면 동시 리포트 조회 시 메모리 고갈(OOM)과 묵시적 잘림이
//   발생하므로, 데이터베이스(PostgreSQL 18)에서 타입 안전 jOOQ GROUP BY 및 percentile_disc로 집계해야 한다.
// [동작] saveAll()은 JPA로 불변 INSERT를 수행하고, fetchAggregatedReport(AbReportQuerySpec)는 교차 변형 오염 세션을
//   배제한 뒤 변형별 퍼널·p95 Web Vitals·상위 15개 UI 태그·상위 20개 경로 집계만 힙으로 가져온다.
// [확인] ArchitectureBoundaryTest(원시 SQL 금지) 및 UxAnalyticsIntegrationTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.analytics.infra;

import static com.settlebook.api.jooq.Tables.UX_TELEMETRY_EVENTS;

import com.settlebook.api.analytics.application.AbExperimentStatistics;
import com.settlebook.api.analytics.application.UxAnalyticsViews;
import com.settlebook.api.analytics.infra.persistence.UxTelemetryEventEntity;
import com.settlebook.api.analytics.infra.persistence.UxTelemetryEventJpaRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class UxAnalyticsRepository {

	private static final int TOP_ELEMENTS_LIMIT = 15;
	private static final int ROUTE_BREAKDOWN_LIMIT = 20;

	private final UxTelemetryEventJpaRepository jpaRepository;
	private final DSLContext dsl;

	public int saveAll(List<UxTelemetryEventEntity> entities) {
		jpaRepository.saveAll(entities);
		return entities.size();
	}

	public UxAnalyticsViews.UxAbReportView fetchAggregatedReport(AbReportQuerySpec querySpec) {
		Condition validCondition = buildValidSessionCondition(
			querySpec.tenantId(), querySpec.experimentKey(), querySpec.fromInclusive()
		);

		Map<String, Map<String, Long>> p95ByVariantAndVital = fetchVitalPercentiles(validCondition);
		VariantAggregationBundle variantBundle = fetchVariantMetrics(
			validCondition, p95ByVariantAndVital, querySpec.primaryConversionTrackId()
		);
		List<UxAnalyticsViews.TrackedElementSummaryView> topElements = fetchTopElements(validCondition);
		List<UxAnalyticsViews.RouteEngagementView> routeBreakdown = fetchRouteBreakdown(validCondition);

		return AbExperimentStatistics.assembleReport(new AbExperimentStatistics.ReportAssemblyRequest(
			querySpec.experimentKey(),
			querySpec.windowDays(),
			variantBundle.totalEvents(),
			variantBundle.totalSessions(),
			variantBundle.variants(),
			topElements,
			routeBreakdown,
			querySpec.generatedAt(),
			querySpec.controlVariant(),
			querySpec.treatmentVariant(),
			querySpec.expectedTreatmentRolloutPercent()
		));
	}

	private Condition buildValidSessionCondition(UUID tenantId, String experimentKey, OffsetDateTime fromInclusive) {
		Condition baseCondition = UX_TELEMETRY_EVENTS.TENANT_ID.eq(tenantId)
			.and(UX_TELEMETRY_EVENTS.EXPERIMENT_KEY.eq(experimentKey))
			.and(UX_TELEMETRY_EVENTS.CREATED_AT.ge(fromInclusive));

		// Single-pass covering-index semi-join: keeps sessions with exactly 1 distinct variant
		// (and at least 1 EXPERIMENT_EXPOSURE event when exposure tracking is active).
		boolean hasExposureEvents = hasExposureTrackingForWindow(tenantId, experimentKey, fromInclusive);
		var validSessionsAlias = UX_TELEMETRY_EVENTS.as("valid_ux_sessions");
		Condition havingCondition = DSL.countDistinct(validSessionsAlias.EXPERIMENT_VARIANT).eq(1);
		if (hasExposureEvents) {
			havingCondition = havingCondition.and(
				DSL.count().filterWhere(validSessionsAlias.EVENT_TYPE.eq("EXPERIMENT_EXPOSURE")).gt(0)
			);
		}
		var validSessionsSubquery = dsl.select(validSessionsAlias.SESSION_ID)
			.from(validSessionsAlias)
			.where(validSessionsAlias.TENANT_ID.eq(tenantId))
			.and(validSessionsAlias.EXPERIMENT_KEY.eq(experimentKey))
			.and(validSessionsAlias.CREATED_AT.ge(fromInclusive))
			.groupBy(validSessionsAlias.SESSION_ID)
			.having(havingCondition);

		return baseCondition.and(UX_TELEMETRY_EVENTS.SESSION_ID.in(validSessionsSubquery));
	}

	private boolean hasExposureTrackingForWindow(UUID tenantId, String experimentKey, OffsetDateTime fromInclusive) {
		var cleanSessionsAlias = UX_TELEMETRY_EVENTS.as("exposure_check_sessions");
		var exposedCleanSession = dsl.selectOne()
			.from(cleanSessionsAlias)
			.where(cleanSessionsAlias.TENANT_ID.eq(tenantId))
			.and(cleanSessionsAlias.EXPERIMENT_KEY.eq(experimentKey))
			.and(cleanSessionsAlias.CREATED_AT.ge(fromInclusive))
			.groupBy(cleanSessionsAlias.SESSION_ID)
			.having(DSL.countDistinct(cleanSessionsAlias.EXPERIMENT_VARIANT).eq(1)
				.and(DSL.count().filterWhere(cleanSessionsAlias.EVENT_TYPE.eq("EXPERIMENT_EXPOSURE")).gt(0)))
			.limit(1);
		return dsl.fetchExists(exposedCleanSession);
	}

	private Map<String, Map<String, Long>> fetchVitalPercentiles(Condition validCondition) {
		var rows = dsl.select(
				UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT,
				UX_TELEMETRY_EVENTS.VITAL_NAME,
				DSL.percentileDisc(new BigDecimal("0.95"))
					.withinGroupOrderBy(UX_TELEMETRY_EVENTS.VITAL_VALUE_MILLIS)
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCondition)
			.and(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("WEB_VITAL"))
			.and(UX_TELEMETRY_EVENTS.VITAL_NAME.in("LCP", "INP", "CLS"))
			.and(UX_TELEMETRY_EVENTS.VITAL_VALUE_MILLIS.isNotNull())
			.groupBy(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT, UX_TELEMETRY_EVENTS.VITAL_NAME)
			.fetch();

		Map<String, Map<String, Long>> vitalPercentilesByVariant = new HashMap<>();
		for (var vitalRecord : rows) {
			String variantName = vitalRecord.value1();
			String vitalName = vitalRecord.value2();
			BigDecimal p95Millis = vitalRecord.value3();
			if (variantName != null && vitalName != null && p95Millis != null) {
				vitalPercentilesByVariant
					.computeIfAbsent(variantName, ignored -> new HashMap<>())
					.put(vitalName, p95Millis.longValue());
			}
		}
		return vitalPercentilesByVariant;
	}

	private VariantAggregationBundle fetchVariantMetrics(
		Condition validCondition,
		Map<String, Map<String, Long>> p95Map,
		@Nullable String primaryConversionTrackId
	) {
		VariantMetricFields fields = buildVariantMetricFields(primaryConversionTrackId);
		Field<Integer> totalEventsField = DSL.count();
		var records = dsl.select(
				UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT,
				totalEventsField,
				fields.uniqueSessions(),
				fields.assignedExposures(),
				fields.viewedExposures(),
				fields.pageViews(),
				fields.uiClicks(),
				fields.ctaConversions(),
				fields.convertedSessions(),
				fields.scroll25(),
				fields.scroll50(),
				fields.scroll75(),
				fields.scroll100(),
				fields.rageClicks()
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCondition)
			.groupBy(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT)
			.fetch();
		long totalEvents = 0L;
		long totalSessions = 0L;
		List<UxAnalyticsViews.AbVariantMetricsView> variants = new java.util.ArrayList<>(records.size());
		for (var record : records) {
			totalEvents += record.get(totalEventsField);
			UxAnalyticsViews.AbVariantMetricsView metricsView = toVariantMetricsView(record, fields, p95Map);
			totalSessions += metricsView.uniqueSessions();
			variants.add(metricsView);
		}
		return new VariantAggregationBundle(totalEvents, totalSessions, List.copyOf(variants));
	}

	private record VariantAggregationBundle(
		long totalEvents,
		long totalSessions,
		List<UxAnalyticsViews.AbVariantMetricsView> variants
	) {
	}

	private static VariantMetricFields buildVariantMetricFields(@Nullable String primaryConversionTrackId) {
		Condition conversionCondition = UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("CTA_CONVERSION");
		if (primaryConversionTrackId != null && !primaryConversionTrackId.isBlank()) {
			conversionCondition = conversionCondition.and(
				UX_TELEMETRY_EVENTS.TRACK_ID.eq(primaryConversionTrackId.trim())
			);
		}
		return new VariantMetricFields(
			DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID),
			DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID).filterWhere(
				UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("EXPERIMENT_EXPOSURE")
					.and(UX_TELEMETRY_EVENTS.EXPOSURE_STAGE.isNull()
						.or(UX_TELEMETRY_EVENTS.EXPOSURE_STAGE.eq("ASSIGNED")))
			),
			DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID).filterWhere(
				UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("EXPERIMENT_EXPOSURE")
					.and(UX_TELEMETRY_EVENTS.EXPOSURE_STAGE.eq("VIEWED"))
			),
			DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("PAGE_VIEW")),
			DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("UI_CLICK")),
			DSL.count().filterWhere(conversionCondition),
			DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID).filterWhere(conversionCondition),
			scrollMilestoneCountField((short) 25),
			scrollMilestoneCountField((short) 50),
			scrollMilestoneCountField((short) 75),
			scrollMilestoneCountField((short) 100),
			DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("RAGE_CLICK"))
		);
	}

	private static Field<Integer> scrollMilestoneCountField(short minScrollDepth) {
		return DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID).filterWhere(
			UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge(minScrollDepth))
		);
	}

	private static UxAnalyticsViews.AbVariantMetricsView toVariantMetricsView(
		Record record,
		VariantMetricFields fields,
		Map<String, Map<String, Long>> p95Map
	) {
		String variantName = record.get(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT);
		long uniqueSessions = record.get(fields.uniqueSessions());
		long uiClicks = record.get(fields.uiClicks());
		long ctaConversions = record.get(fields.ctaConversions());
		long convertedSessions = record.get(fields.convertedSessions());
		long rageClicks = record.get(fields.rageClicks());
		long clickDenominator = Math.max(1L, uiClicks + ctaConversions + rageClicks);
		Map<String, Long> vitals = p95Map.getOrDefault(variantName, Map.of());

		return new UxAnalyticsViews.AbVariantMetricsView(
			variantName,
			uniqueSessions,
			record.get(fields.assignedExposures()),
			record.get(fields.viewedExposures()),
			record.get(fields.pageViews()),
			uiClicks,
			ctaConversions,
			convertedSessions,
			calculateRatePercent(convertedSessions, uniqueSessions),
			calculateRatePercent(record.get(fields.scroll25()), uniqueSessions),
			calculateRatePercent(record.get(fields.scroll50()), uniqueSessions),
			calculateRatePercent(record.get(fields.scroll75()), uniqueSessions),
			calculateRatePercent(record.get(fields.scroll100()), uniqueSessions),
			rageClicks,
			rageClicks == 0 ? 0.0 : calculateRatePercent(rageClicks, clickDenominator),
			vitals.get("LCP"),
			vitals.get("INP"),
			vitals.get("CLS")
		);
	}

	private List<UxAnalyticsViews.TrackedElementSummaryView> fetchTopElements(Condition validCondition) {
		Field<String> sectionField = DSL.coalesce(UX_TELEMETRY_EVENTS.TRACK_SECTION, DSL.inline("general"));
		var clicksField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.in("UI_CLICK", "CTA_CONVERSION"));
		var rageField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("RAGE_CLICK"));
		var conversionField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("CTA_CONVERSION"));

		return dsl.select(UX_TELEMETRY_EVENTS.TRACK_ID, sectionField, clicksField, rageField, conversionField)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCondition)
			.and(UX_TELEMETRY_EVENTS.TRACK_ID.isNotNull())
			.and(UX_TELEMETRY_EVENTS.TRACK_ID.ne(""))
			.groupBy(UX_TELEMETRY_EVENTS.TRACK_ID, sectionField)
			.orderBy(clicksField.desc(), conversionField.desc(), UX_TELEMETRY_EVENTS.TRACK_ID.asc())
			.limit(TOP_ELEMENTS_LIMIT)
			.fetch(record -> new UxAnalyticsViews.TrackedElementSummaryView(
				record.get(UX_TELEMETRY_EVENTS.TRACK_ID),
				record.get(sectionField),
				record.get(clicksField),
				record.get(rageField),
				record.get(conversionField)
			));
	}

	private List<UxAnalyticsViews.RouteEngagementView> fetchRouteBreakdown(Condition validCondition) {
		var pageViewsField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("PAGE_VIEW"));
		var sessionsField = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID);
		var scroll75Field = scrollMilestoneCountField((short) 75);
		var clicksField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.in("UI_CLICK", "CTA_CONVERSION"));
		var rageField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("RAGE_CLICK"));

		return dsl.select(
				UX_TELEMETRY_EVENTS.ROUTE_PATH, pageViewsField, sessionsField, scroll75Field, clicksField, rageField
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCondition)
			.groupBy(UX_TELEMETRY_EVENTS.ROUTE_PATH)
			.orderBy(pageViewsField.desc(), UX_TELEMETRY_EVENTS.ROUTE_PATH.asc())
			.limit(ROUTE_BREAKDOWN_LIMIT)
			.fetch(record -> {
				long sessions = record.get(sessionsField);
				return new UxAnalyticsViews.RouteEngagementView(
					record.get(UX_TELEMETRY_EVENTS.ROUTE_PATH),
					record.get(pageViewsField),
					sessions,
					calculateRatePercent(record.get(scroll75Field), sessions),
					record.get(clicksField),
					record.get(rageField)
				);
			});
	}

	private static double calculateRatePercent(long numerator, long denominator) {
		if (denominator <= 0) {
			return 0.0;
		}
		return Math.round((((double) numerator / denominator) * 100.0) * 100.0) / 100.0;
	}

	public record AbReportQuerySpec(
		UUID tenantId,
		String experimentKey,
		int windowDays,
		OffsetDateTime fromInclusive,
		Instant generatedAt,
		String controlVariant,
		String treatmentVariant,
		int expectedTreatmentRolloutPercent,
		@Nullable String primaryConversionTrackId
	) {
	}

	private record VariantMetricFields(
		Field<Integer> uniqueSessions,
		Field<Integer> assignedExposures,
		Field<Integer> viewedExposures,
		Field<Integer> pageViews,
		Field<Integer> uiClicks,
		Field<Integer> ctaConversions,
		Field<Integer> convertedSessions,
		Field<Integer> scroll25,
		Field<Integer> scroll50,
		Field<Integer> scroll75,
		Field<Integer> scroll100,
		Field<Integer> rageClicks
	) {
	}
}
