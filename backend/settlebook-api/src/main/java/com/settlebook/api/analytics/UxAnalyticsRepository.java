// ---
// title: settlebook-api/analytics/UxAnalyticsRepository
// description: 'UX 텔레메트리 이벤트의 JPA 불변 쓰기와 SQL/jOOQ 데이터베이스 측 A/B 집계를 수행하는 영속성 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-23'
// ---
// [왜] 원시 텔레메트리 수만 건을 JVM 힙으로 적재하면 동시 리포트 조회 시 메모리 고갈(OOM)과 묵시적 잘림이
//   발생하므로, 데이터베이스(PostgreSQL 18)에서 타입 안전 jOOQ GROUP BY 및 percentile_disc로 집계해야 한다.
// [동작] saveAll()은 JPA로 불변 INSERT를 수행하고, fetchAggregatedReport()는 교차 변형 오염 세션을 배제한 뒤
//   변형별 퍼널·p95 Web Vitals·상위 15개 UI 태그·상위 20개 경로 집계(총 40행 이하)만 힙으로 가져온다.
// [확인] ArchitectureBoundaryTest(원시 SQL 금지) 및 UxAnalyticsIntegrationTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.analytics;

import static com.settlebook.api.jooq.Tables.UX_TELEMETRY_EVENTS;

import com.settlebook.api.domain.analytics.UxTelemetryEventEntity;
import com.settlebook.api.domain.analytics.UxTelemetryEventJpaRepository;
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
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class UxAnalyticsRepository {

	private static final int TOP_ELEMENTS_LIMIT = 15;
	private static final int ROUTE_BREAKDOWN_LIMIT = 20;

	private final UxTelemetryEventJpaRepository jpaRepository;
	private final DSLContext dsl;

	int saveAll(List<UxTelemetryEventEntity> entities) {
		jpaRepository.saveAll(entities);
		return entities.size();
	}

	UxAnalyticsViews.UxAbReportView fetchAggregatedReport(
		UUID tenantId,
		String experimentKey,
		int windowDays,
		OffsetDateTime fromInclusive,
		Instant generatedAt
	) {
		return fetchAggregatedReport(tenantId, experimentKey, windowDays, fromInclusive, generatedAt, "control", "treatment");
	}

	UxAnalyticsViews.UxAbReportView fetchAggregatedReport(
		UUID tenantId,
		String experimentKey,
		int windowDays,
		OffsetDateTime fromInclusive,
		Instant generatedAt,
		String controlVariant,
		String treatmentVariant
	) {
		return fetchAggregatedReport(
			tenantId,
			experimentKey,
			windowDays,
			fromInclusive,
			generatedAt,
			controlVariant,
			treatmentVariant,
			AbExperimentStatistics.DEFAULT_EXPECTED_ROLLOUT_PERCENT,
			null
		);
	}

	UxAnalyticsViews.UxAbReportView fetchAggregatedReport(
		UUID tenantId,
		String experimentKey,
		int windowDays,
		OffsetDateTime fromInclusive,
		Instant generatedAt,
		String controlVariant,
		String treatmentVariant,
		int expectedTreatmentRolloutPercent,
		@org.jspecify.annotations.Nullable String primaryConversionTrackId
	) {
		Condition baseCondition = UX_TELEMETRY_EVENTS.TENANT_ID.eq(tenantId)
			.and(UX_TELEMETRY_EVENTS.EXPERIMENT_KEY.eq(experimentKey))
			.and(UX_TELEMETRY_EVENTS.CREATED_AT.ge(fromInclusive));

		// Exclude sessions contaminated across multiple variants to preserve two-proportion z-test arm independence
		List<String> contaminatedSessions = dsl.select(UX_TELEMETRY_EVENTS.SESSION_ID)
			.from(UX_TELEMETRY_EVENTS)
			.where(baseCondition)
			.groupBy(UX_TELEMETRY_EVENTS.SESSION_ID)
			.having(DSL.countDistinct(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT).gt(1))
			.fetch(UX_TELEMETRY_EVENTS.SESSION_ID);

		Condition validCondition = contaminatedSessions.isEmpty()
			? baseCondition
			: baseCondition.and(UX_TELEMETRY_EVENTS.SESSION_ID.notIn(contaminatedSessions));

		// When EXPERIMENT_EXPOSURE events are recorded, scope the denominator strictly to exposed sessions (Intent-to-Treat)
		boolean hasExposureEvents = dsl.fetchExists(
			dsl.selectOne()
				.from(UX_TELEMETRY_EVENTS)
				.where(validCondition)
				.and(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("EXPERIMENT_EXPOSURE"))
		);
		if (hasExposureEvents) {
			var exposedSessionsSubquery = dsl.selectDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
				.from(UX_TELEMETRY_EVENTS)
				.where(validCondition)
				.and(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("EXPERIMENT_EXPOSURE"));
			validCondition = validCondition.and(UX_TELEMETRY_EVENTS.SESSION_ID.in(exposedSessionsSubquery));
		}

		var totals = dsl.select(
				DSL.count(),
				DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCondition)
			.fetchSingle();
		long totalEvents = totals.value1();
		long totalSessions = totals.value2();

		Map<String, Map<String, Long>> p95ByVariantAndVital = fetchVitalPercentiles(validCondition);
		List<UxAnalyticsViews.AbVariantMetricsView> variants = fetchVariantMetrics(
			validCondition,
			p95ByVariantAndVital,
			primaryConversionTrackId
		);
		List<UxAnalyticsViews.TrackedElementSummaryView> topElements = fetchTopElements(validCondition);
		List<UxAnalyticsViews.RouteEngagementView> routeBreakdown = fetchRouteBreakdown(validCondition);

		return AbExperimentStatistics.assembleReport(
			experimentKey,
			windowDays,
			totalEvents,
			totalSessions,
			variants,
			topElements,
			routeBreakdown,
			generatedAt,
			controlVariant,
			treatmentVariant,
			expectedTreatmentRolloutPercent
		);
	}

	private Map<String, Map<String, Long>> fetchVitalPercentiles(Condition validCond) {
		var rows = dsl.select(
				UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT,
				UX_TELEMETRY_EVENTS.VITAL_NAME,
				DSL.percentileDisc(new BigDecimal("0.95"))
					.withinGroupOrderBy(UX_TELEMETRY_EVENTS.VITAL_VALUE_MILLIS)
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCond)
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
					.computeIfAbsent(variantName, ignoredVariantName -> new HashMap<>())
					.put(vitalName, p95Millis.longValue());
			}
		}
		return vitalPercentilesByVariant;
	}

	private List<UxAnalyticsViews.AbVariantMetricsView> fetchVariantMetrics(
		Condition validCondition,
		Map<String, Map<String, Long>> p95Map,
		@org.jspecify.annotations.Nullable String primaryConversionTrackId
	) {
		Condition conversionCondition = UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("CTA_CONVERSION");
		if (primaryConversionTrackId != null && !primaryConversionTrackId.isBlank()) {
			conversionCondition = conversionCondition.and(
				UX_TELEMETRY_EVENTS.TRACK_ID.eq(primaryConversionTrackId.trim())
			);
		}
		var uniqueSessionsField = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID);
		var assignedExposuresField = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("EXPERIMENT_EXPOSURE")
				.and(UX_TELEMETRY_EVENTS.EXPOSURE_STAGE.isNull()
					.or(UX_TELEMETRY_EVENTS.EXPOSURE_STAGE.eq("ASSIGNED"))));
		var viewedExposuresField = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("EXPERIMENT_EXPOSURE")
				.and(UX_TELEMETRY_EVENTS.EXPOSURE_STAGE.eq("VIEWED")));
		var pageViewsField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("PAGE_VIEW"));
		var uiClicksField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("UI_CLICK"));
		var ctaConversionsField = DSL.count().filterWhere(conversionCondition);
		var convertedSessionsField = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(conversionCondition);
		var scroll25Field = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 25)));
		var scroll50Field = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 50)));
		var scroll75Field = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 75)));
		var scroll100Field = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 100)));
		var rageClicksField = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("RAGE_CLICK"));

		return dsl.select(
				UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT,
				uniqueSessionsField,
				assignedExposuresField,
				viewedExposuresField,
				pageViewsField,
				uiClicksField,
				ctaConversionsField,
				convertedSessionsField,
				scroll25Field,
				scroll50Field,
				scroll75Field,
				scroll100Field,
				rageClicksField
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCondition)
			.groupBy(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT)
			.fetch(record -> {
				String variantName = record.get(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT);
				long uniqueSessions = record.get(uniqueSessionsField);
				long assignedExposures = record.get(assignedExposuresField);
				long viewedExposures = record.get(viewedExposuresField);
				long pageViews = record.get(pageViewsField);
				long uiClicks = record.get(uiClicksField);
				long ctaConversions = record.get(ctaConversionsField);
				long convertedSessions = record.get(convertedSessionsField);
				long scroll25Count = record.get(scroll25Field);
				long scroll50Count = record.get(scroll50Field);
				long scroll75Count = record.get(scroll75Field);
				long scroll100Count = record.get(scroll100Field);
				long rageClicks = record.get(rageClicksField);
				long clickDenominator = Math.max(1L, uiClicks + ctaConversions + rageClicks);
				Map<String, Long> vitals = p95Map.getOrDefault(variantName, Map.of());
				return new UxAnalyticsViews.AbVariantMetricsView(
					variantName,
					uniqueSessions,
					assignedExposures,
					viewedExposures,
					pageViews,
					uiClicks,
					ctaConversions,
					convertedSessions,
					calculateRatePercent(convertedSessions, uniqueSessions),
					calculateRatePercent(scroll25Count, uniqueSessions),
					calculateRatePercent(scroll50Count, uniqueSessions),
					calculateRatePercent(scroll75Count, uniqueSessions),
					calculateRatePercent(scroll100Count, uniqueSessions),
					rageClicks,
					rageClicks == 0 ? 0.0 : calculateRatePercent(rageClicks, clickDenominator),
					vitals.get("LCP"),
					vitals.get("INP"),
					vitals.get("CLS")
				);
			});
	}

	private List<UxAnalyticsViews.TrackedElementSummaryView> fetchTopElements(Condition validCond) {
		Field<String> sectionField = DSL.coalesce(UX_TELEMETRY_EVENTS.TRACK_SECTION, DSL.inline("general"));
		var clicksF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.in("UI_CLICK", "CTA_CONVERSION"));
		var rageF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("RAGE_CLICK"));
		var convF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("CTA_CONVERSION"));

		return dsl.select(
				UX_TELEMETRY_EVENTS.TRACK_ID,
				sectionField,
				clicksF,
				rageF,
				convF
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCond)
			.and(UX_TELEMETRY_EVENTS.TRACK_ID.isNotNull())
			.and(UX_TELEMETRY_EVENTS.TRACK_ID.ne(""))
			.groupBy(UX_TELEMETRY_EVENTS.TRACK_ID, sectionField)
			.orderBy(clicksF.desc(), convF.desc(), UX_TELEMETRY_EVENTS.TRACK_ID.asc())
			.limit(TOP_ELEMENTS_LIMIT)
			.fetch(record -> new UxAnalyticsViews.TrackedElementSummaryView(
				record.get(UX_TELEMETRY_EVENTS.TRACK_ID),
				record.get(sectionField),
				record.get(clicksF),
				record.get(rageF),
				record.get(convF)
			));
	}

	private List<UxAnalyticsViews.RouteEngagementView> fetchRouteBreakdown(Condition validCond) {
		var pageViewsF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("PAGE_VIEW"));
		var sessionsF = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID);
		var scroll75F = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 75)));
		var clicksF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.in("UI_CLICK", "CTA_CONVERSION"));
		var rageF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("RAGE_CLICK"));

		return dsl.select(
				UX_TELEMETRY_EVENTS.ROUTE_PATH,
				pageViewsF,
				sessionsF,
				scroll75F,
				clicksF,
				rageF
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCond)
			.groupBy(UX_TELEMETRY_EVENTS.ROUTE_PATH)
			.orderBy(pageViewsF.desc(), UX_TELEMETRY_EVENTS.ROUTE_PATH.asc())
			.limit(ROUTE_BREAKDOWN_LIMIT)
			.fetch(record -> {
				long sessions = record.get(sessionsF);
				long scroll75 = record.get(scroll75F);
				return new UxAnalyticsViews.RouteEngagementView(
					record.get(UX_TELEMETRY_EVENTS.ROUTE_PATH),
					record.get(pageViewsF),
					sessions,
					calculateRatePercent(scroll75, sessions),
					record.get(clicksF),
					record.get(rageF)
				);
			});
	}

	private static double calculateRatePercent(long numerator, long denominator) {
		if (denominator <= 0) {
			return 0.0;
		}
		return Math.round((((double) numerator / denominator) * 100.0) * 100.0) / 100.0;
	}
}
