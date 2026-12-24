// ---
// title: settlebook-api/analytics/infra/AcquisitionRepository
// description: '유입 귀속 JPA 쓰기와 jOOQ 기반 최초 유입(First-Touch) 채널별 로그인 전환 퍼널 SQL 집계 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
// ---
// [왜] 유입 채널별 방문자 수·총 유입 수·로그인 신원 연결 전환율을 자바 힙 적재 없이 PostgreSQL 엔진에서
//   타입 안전 jOOQ SQL로 집계해 대량 트래픽에서도 일정한 메모리로 응답해야 한다.
// [동작] 단건 유입·신원 연결 저장은 Spring Data JPA 리포지토리에 위임하고, fetchFunnelSummary()는
//   DISTINCT ON 기반 최초 유입(First-Touch) 서브쿼리와 visitor_identity_links LEFT JOIN으로 채널별 퍼널을 집계한다.
// [확인] AcquisitionAttributionIntegrationTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 모든 메서드는 반드시 TenantTransactionExecutor 행 수준 보안(RLS) 트랜잭션 내부에서 호출해야 한다.

package com.settlebook.api.analytics.infra;

import static com.settlebook.api.jooq.Tables.ACQUISITION_TOUCHES;
import static com.settlebook.api.jooq.Tables.VISITOR_IDENTITY_LINKS;

import com.settlebook.api.analytics.application.AcquisitionViews;
import com.settlebook.api.analytics.infra.persistence.AcquisitionTouchEntity;
import com.settlebook.api.analytics.infra.persistence.AcquisitionTouchJpaRepository;
import com.settlebook.api.analytics.infra.persistence.VisitorIdentityLinkEntity;
import com.settlebook.api.analytics.infra.persistence.VisitorIdentityLinkJpaRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record6;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AcquisitionRepository {

	private static final int MAX_CHANNEL_ROWS = 30;
	private static final String NONE_LABEL = "(none)";
	private static final String DIRECT_REFERRER_LABEL = "(direct)";

	private final AcquisitionTouchJpaRepository acquisitionTouchJpaRepository;
	private final VisitorIdentityLinkJpaRepository visitorIdentityLinkJpaRepository;
	private final DSLContext dslContext;

	public void saveTouch(AcquisitionTouchEntity acquisitionTouch) {
		acquisitionTouchJpaRepository.saveAndFlush(acquisitionTouch);
	}

	public boolean saveIdentityLinkIfAbsent(VisitorIdentityLinkEntity identityLink) {
		boolean alreadyLinked = visitorIdentityLinkJpaRepository.existsByTenantIdAndAnonymousVisitorIdAndUserId(
			identityLink.getTenantId(),
			identityLink.getAnonymousVisitorId(),
			identityLink.getUserId()
		);
		if (alreadyLinked) {
			return false;
		}
		visitorIdentityLinkJpaRepository.saveAndFlush(identityLink);
		return true;
	}

	public AcquisitionViews.AcquisitionFunnelSummaryView fetchFunnelSummary(
		UUID tenantId,
		int windowDays,
		OffsetDateTime fromInclusiveUtc,
		Instant generatedAt
	) {
		Condition windowCondition = ACQUISITION_TOUCHES.TENANT_ID.eq(tenantId)
			.and(ACQUISITION_TOUCHES.CREATED_AT.ge(fromInclusiveUtc));

		long totalTouches = dslContext.fetchCount(ACQUISITION_TOUCHES, windowCondition);
		if (totalTouches == 0L) {
			return new AcquisitionViews.AcquisitionFunnelSummaryView(
				windowDays, 0L, 0L, 0L, 0.0, generatedAt, List.of()
			);
		}

		Field<String> normalizedCampaignField = DSL.coalesce(ACQUISITION_TOUCHES.UTM_CAMPAIGN, DSL.inline(NONE_LABEL));
		Field<String> normalizedReferrerField = DSL.coalesce(
			ACQUISITION_TOUCHES.REFERRER_HOST, DSL.inline(DIRECT_REFERRER_LABEL)
		);
		Map<ChannelKey, Long> touchCountByChannel = fetchTouchCountsByChannel(
			windowCondition, normalizedCampaignField, normalizedReferrerField
		);
		FirstTouchProjection firstTouch = buildFirstTouchProjection(
			windowCondition, normalizedCampaignField, normalizedReferrerField
		);
		FunnelTotals totals = fetchOverallTotals(firstTouch);
		List<AcquisitionViews.AcquisitionChannelRowView> channels = fetchChannelRows(firstTouch, touchCountByChannel);

		return new AcquisitionViews.AcquisitionFunnelSummaryView(
			windowDays,
			totalTouches,
			totals.uniqueVisitors(),
			totals.stitchedUsers(),
			computeRatePercent(totals.stitchedUsers(), totals.uniqueVisitors()),
			generatedAt,
			channels
		);
	}

	private Map<ChannelKey, Long> fetchTouchCountsByChannel(
		Condition windowCondition,
		Field<String> normalizedCampaignField,
		Field<String> normalizedReferrerField
	) {
		Map<ChannelKey, Long> touchCountByChannel = new HashMap<>();
		dslContext.select(
				ACQUISITION_TOUCHES.UTM_SOURCE,
				ACQUISITION_TOUCHES.UTM_MEDIUM,
				normalizedCampaignField,
				normalizedReferrerField,
				DSL.count()
			)
			.from(ACQUISITION_TOUCHES)
			.where(windowCondition)
			.groupBy(
				ACQUISITION_TOUCHES.UTM_SOURCE,
				ACQUISITION_TOUCHES.UTM_MEDIUM,
				normalizedCampaignField,
				normalizedReferrerField
			)
			.fetch()
			.forEach(record -> touchCountByChannel.put(
				new ChannelKey(record.value1(), record.value2(), record.value3(), record.value4()),
				record.value5().longValue()
			));
		return touchCountByChannel;
	}

	private FirstTouchProjection buildFirstTouchProjection(
		Condition windowCondition,
		Field<String> normalizedCampaignField,
		Field<String> normalizedReferrerField
	) {
		Table<?> table = dslContext
			.selectDistinct(
				ACQUISITION_TOUCHES.TENANT_ID,
				ACQUISITION_TOUCHES.ANONYMOUS_VISITOR_ID,
				ACQUISITION_TOUCHES.UTM_SOURCE,
				ACQUISITION_TOUCHES.UTM_MEDIUM,
				normalizedCampaignField.as("normalized_campaign"),
				normalizedReferrerField.as("normalized_referrer")
			)
			.on(ACQUISITION_TOUCHES.ANONYMOUS_VISITOR_ID)
			.from(ACQUISITION_TOUCHES)
			.where(windowCondition)
			.orderBy(
				ACQUISITION_TOUCHES.ANONYMOUS_VISITOR_ID.asc(),
				ACQUISITION_TOUCHES.CREATED_AT.asc(),
				ACQUISITION_TOUCHES.ID.asc()
			)
			.asTable("first_touch");
		return new FirstTouchProjection(
			table,
			table.field(ACQUISITION_TOUCHES.TENANT_ID),
			table.field(ACQUISITION_TOUCHES.ANONYMOUS_VISITOR_ID),
			table.field(ACQUISITION_TOUCHES.UTM_SOURCE),
			table.field(ACQUISITION_TOUCHES.UTM_MEDIUM),
			table.field("normalized_campaign", String.class),
			table.field("normalized_referrer", String.class)
		);
	}

	private FunnelTotals fetchOverallTotals(FirstTouchProjection firstTouch) {
		var totalsRecord = dslContext.select(
				DSL.countDistinct(firstTouch.visitorId()),
				DSL.countDistinct(VISITOR_IDENTITY_LINKS.USER_ID)
			)
			.from(firstTouch.table())
			.leftJoin(VISITOR_IDENTITY_LINKS)
			.on(VISITOR_IDENTITY_LINKS.TENANT_ID.eq(firstTouch.tenantId())
				.and(VISITOR_IDENTITY_LINKS.ANONYMOUS_VISITOR_ID.eq(firstTouch.visitorId())))
			.fetchOne();
		long uniqueVisitors = totalsRecord == null ? 0L : totalsRecord.value1().longValue();
		long stitchedUsers = totalsRecord == null ? 0L : totalsRecord.value2().longValue();
		return new FunnelTotals(uniqueVisitors, stitchedUsers);
	}

	private List<AcquisitionViews.AcquisitionChannelRowView> fetchChannelRows(
		FirstTouchProjection firstTouch,
		Map<ChannelKey, Long> touchCountByChannel
	) {
		Field<Integer> uniqueVisitorsField = DSL.countDistinct(firstTouch.visitorId());
		Field<Integer> convertedUsersField = DSL.countDistinct(VISITOR_IDENTITY_LINKS.USER_ID);
		List<Record6<String, String, String, String, Integer, Integer>> channelRecords = dslContext
			.select(
				firstTouch.utmSource(),
				firstTouch.utmMedium(),
				firstTouch.utmCampaign(),
				firstTouch.referrerHost(),
				uniqueVisitorsField,
				convertedUsersField
			)
			.from(firstTouch.table())
			.leftJoin(VISITOR_IDENTITY_LINKS)
			.on(VISITOR_IDENTITY_LINKS.TENANT_ID.eq(firstTouch.tenantId())
				.and(VISITOR_IDENTITY_LINKS.ANONYMOUS_VISITOR_ID.eq(firstTouch.visitorId())))
			.groupBy(firstTouch.utmSource(), firstTouch.utmMedium(), firstTouch.utmCampaign(), firstTouch.referrerHost())
			.orderBy(uniqueVisitorsField.desc(), convertedUsersField.desc(), firstTouch.utmSource().asc())
			.limit(MAX_CHANNEL_ROWS)
			.fetch();

		List<AcquisitionViews.AcquisitionChannelRowView> channels = new ArrayList<>(channelRecords.size());
		for (Record6<String, String, String, String, Integer, Integer> row : channelRecords) {
			long uniqueVisitors = row.value5().longValue();
			long convertedUsers = row.value6().longValue();
			long totalTouches = touchCountByChannel.getOrDefault(
				new ChannelKey(row.value1(), row.value2(), row.value3(), row.value4()),
				uniqueVisitors
			);
			channels.add(new AcquisitionViews.AcquisitionChannelRowView(
				row.value1(), row.value2(), row.value3(), row.value4(),
				uniqueVisitors, totalTouches, convertedUsers,
				computeRatePercent(convertedUsers, uniqueVisitors)
			));
		}
		return channels;
	}

	private record FirstTouchProjection(
		Table<?> table,
		Field<UUID> tenantId,
		Field<String> visitorId,
		Field<String> utmSource,
		Field<String> utmMedium,
		Field<String> utmCampaign,
		Field<String> referrerHost
	) {
	}

	private record FunnelTotals(long uniqueVisitors, long stitchedUsers) {
	}

	private static double computeRatePercent(long numerator, long denominator) {
		if (denominator <= 0L) {
			return 0.0;
		}
		return Math.round((numerator * 10_000.0) / denominator) / 100.0;
	}

	private record ChannelKey(String utmSource, String utmMedium, String utmCampaign, String referrerHost) {
	}
}
