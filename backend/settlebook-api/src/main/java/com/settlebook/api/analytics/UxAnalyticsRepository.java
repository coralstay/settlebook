// ---
// title: settlebook-api/analytics/UxAnalyticsRepository
// description: 'UX 텔레메트리 이벤트의 JPA 불변 쓰기와 SQL/jOOQ 데이터베이스 측 A/B 집계를 수행하는 영속성 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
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
		Condition base = UX_TELEMETRY_EVENTS.TENANT_ID.eq(tenantId)
			.and(UX_TELEMETRY_EVENTS.EXPERIMENT_KEY.eq(experimentKey))
			.and(UX_TELEMETRY_EVENTS.CREATED_AT.ge(fromInclusive));

		// Exclude sessions contaminated across multiple variants to preserve two-proportion z-test arm independence
		List<String> contaminated = dsl.select(UX_TELEMETRY_EVENTS.SESSION_ID)
			.from(UX_TELEMETRY_EVENTS)
			.where(base)
			.groupBy(UX_TELEMETRY_EVENTS.SESSION_ID)
			.having(DSL.countDistinct(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT).gt(1))
			.fetch(UX_TELEMETRY_EVENTS.SESSION_ID);

		Condition validCond = contaminated.isEmpty()
			? base
			: base.and(UX_TELEMETRY_EVENTS.SESSION_ID.notIn(contaminated));

		var totals = dsl.select(
				DSL.count(),
				DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCond)
			.fetchSingle();
		long totalEvents = totals.value1();
		long totalSessions = totals.value2();

		Map<String, Map<String, Long>> p95ByVariantAndVital = fetchVitalPercentiles(validCond);
		List<UxAnalyticsViews.AbVariantMetricsView> variants = fetchVariantMetrics(validCond, p95ByVariantAndVital);
		List<UxAnalyticsViews.TrackedElementSummaryView> topElements = fetchTopElements(validCond);
		List<UxAnalyticsViews.RouteEngagementView> routeBreakdown = fetchRouteBreakdown(validCond);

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
			treatmentVariant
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

		Map<String, Map<String, Long>> result = new HashMap<>();
		for (var r : rows) {
			String variant = r.value1();
			String vital = r.value2();
			BigDecimal p95 = r.value3();
			if (variant != null && vital != null && p95 != null) {
				result.computeIfAbsent(variant, k -> new HashMap<>()).put(vital, p95.longValue());
			}
		}
		return result;
	}

	private List<UxAnalyticsViews.AbVariantMetricsView> fetchVariantMetrics(
		Condition validCond,
		Map<String, Map<String, Long>> p95Map
	) {
		var uniqueSessionsF = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID);
		var pageViewsF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("PAGE_VIEW"));
		var uiClicksF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("UI_CLICK"));
		var ctaConversionsF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("CTA_CONVERSION"));
		var convertedSessionsF = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("CTA_CONVERSION"));
		var s25F = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 25)));
		var s50F = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 50)));
		var s75F = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 75)));
		var s100F = DSL.countDistinct(UX_TELEMETRY_EVENTS.SESSION_ID)
			.filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("SCROLL_DEPTH")
				.and(UX_TELEMETRY_EVENTS.SCROLL_DEPTH_PCT.ge((short) 100)));
		var rageClicksF = DSL.count().filterWhere(UX_TELEMETRY_EVENTS.EVENT_TYPE.eq("RAGE_CLICK"));

		return dsl.select(
				UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT,
				uniqueSessionsF,
				pageViewsF,
				uiClicksF,
				ctaConversionsF,
				convertedSessionsF,
				s25F,
				s50F,
				s75F,
				s100F,
				rageClicksF
			)
			.from(UX_TELEMETRY_EVENTS)
			.where(validCond)
			.groupBy(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT)
			.fetch(r -> {
				String variant = r.get(UX_TELEMETRY_EVENTS.EXPERIMENT_VARIANT);
				long sessions = r.get(uniqueSessionsF);
				long pageViews = r.get(pageViewsF);
				long uiClicks = r.get(uiClicksF);
				long ctaConversions = r.get(ctaConversionsF);
				long convertedSessions = r.get(convertedSessionsF);
				long s25 = r.get(s25F);
				long s50 = r.get(s50F);
				long s75 = r.get(s75F);
				long s100 = r.get(s100F);
				long rageClicks = r.get(rageClicksF);
				long clickDenom = Math.max(1L, uiClicks + ctaConversions + rageClicks);
				Map<String, Long> vitals = p95Map.getOrDefault(variant, Map.of());
				return new UxAnalyticsViews.AbVariantMetricsView(
					variant,
					sessions,
					pageViews,
					uiClicks,
					ctaConversions,
					convertedSessions,
					pct(convertedSessions, sessions),
					pct(s25, sessions),
					pct(s50, sessions),
					pct(s75, sessions),
					pct(s100, sessions),
					rageClicks,
					rageClicks == 0 ? 0.0 : pct(rageClicks, clickDenom),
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
			.fetch(r -> new UxAnalyticsViews.TrackedElementSummaryView(
				r.get(UX_TELEMETRY_EVENTS.TRACK_ID),
				r.get(sectionField),
				r.get(clicksF),
				r.get(rageF),
				r.get(convF)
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
			.fetch(r -> {
				long sessions = r.get(sessionsF);
				long scroll75 = r.get(scroll75F);
				return new UxAnalyticsViews.RouteEngagementView(
					r.get(UX_TELEMETRY_EVENTS.ROUTE_PATH),
					r.get(pageViewsF),
					sessions,
					pct(scroll75, sessions),
					r.get(clicksF),
					r.get(rageF)
				);
			});
	}

	private static double pct(long numerator, long denominator) {
		if (denominator <= 0) {
			return 0.0;
		}
		return Math.round((((double) numerator / denominator) * 100.0) * 100.0) / 100.0;
	}
}
