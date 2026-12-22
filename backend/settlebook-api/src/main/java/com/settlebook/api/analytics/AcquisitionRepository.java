// ---
// title: settlebook-api/analytics/AcquisitionRepository
// description: '유입 귀속 JPA 쓰기와 jOOQ 기반 최초 유입(First-Touch) 채널별 로그인 전환 퍼널 SQL 집계 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 유입 채널별 방문자 수·총 유입 수·로그인 신원 연결 전환율을 자바 힙 적재 없이 PostgreSQL 엔진에서
//   타입 안전 jOOQ SQL로 집계해 대량 트래픽에서도 일정한 메모리로 응답해야 한다.
// [동작] 단건 유입·신원 연결 저장은 Spring Data JPA 리포지토리에 위임하고, fetchFunnelSummary()는
//   DISTINCT ON 기반 최초 유입(First-Touch) 서브쿼리와 visitor_identity_links LEFT JOIN으로 채널별 퍼널을 집계한다.
// [확인] AcquisitionAttributionIntegrationTest 및 ArchitectureBoundaryTest(42규칙)로 검증한다.
// [한계] 모든 메서드는 반드시 TenantTransactionExecutor 행 수준 보안(RLS) 트랜잭션 내부에서 호출해야 한다.

package com.settlebook.api.analytics;

import static com.settlebook.api.jooq.Tables.ACQUISITION_TOUCHES;
import static com.settlebook.api.jooq.Tables.VISITOR_IDENTITY_LINKS;

import com.settlebook.api.domain.analytics.AcquisitionTouchEntity;
import com.settlebook.api.domain.analytics.AcquisitionTouchJpaRepository;
import com.settlebook.api.domain.analytics.VisitorIdentityLinkEntity;
import com.settlebook.api.domain.analytics.VisitorIdentityLinkJpaRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
		var windowCondition = ACQUISITION_TOUCHES.TENANT_ID.eq(tenantId)
			.and(ACQUISITION_TOUCHES.CREATED_AT.ge(fromInclusiveUtc));

		long totalTouches = dslContext.fetchCount(ACQUISITION_TOUCHES, windowCondition);
		if (totalTouches == 0L) {
			return new AcquisitionViews.AcquisitionFunnelSummaryView(
				windowDays,
				0L,
				0L,
				0L,
				0.0,
				generatedAt,
				List.of()
			);
		}

		Field<String> normalizedCampaignField = DSL.coalesce(
			ACQUISITION_TOUCHES.UTM_CAMPAIGN,
			DSL.inline(NONE_LABEL)
		);
		Field<String> normalizedReferrerField = DSL.coalesce(
			ACQUISITION_TOUCHES.REFERRER_HOST,
			DSL.inline(DIRECT_REFERRER_LABEL)
		);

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

		Table<?> firstTouchTable = dslContext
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

		Field<UUID> firstTouchTenantId = firstTouchTable.field(ACQUISITION_TOUCHES.TENANT_ID);
		Field<String> firstTouchVisitorId = firstTouchTable.field(ACQUISITION_TOUCHES.ANONYMOUS_VISITOR_ID);
		Field<String> firstTouchSource = firstTouchTable.field(ACQUISITION_TOUCHES.UTM_SOURCE);
		Field<String> firstTouchMedium = firstTouchTable.field(ACQUISITION_TOUCHES.UTM_MEDIUM);
		Field<String> firstTouchCampaign = firstTouchTable.field("normalized_campaign", String.class);
		Field<String> firstTouchReferrer = firstTouchTable.field("normalized_referrer", String.class);

		Field<Integer> uniqueVisitorsField = DSL.countDistinct(firstTouchVisitorId);
		Field<Integer> convertedUsersField = DSL.countDistinct(VISITOR_IDENTITY_LINKS.USER_ID);

		var totalsRecord = dslContext.select(uniqueVisitorsField, convertedUsersField)
			.from(firstTouchTable)
			.leftJoin(VISITOR_IDENTITY_LINKS)
			.on(VISITOR_IDENTITY_LINKS.TENANT_ID.eq(firstTouchTenantId)
				.and(VISITOR_IDENTITY_LINKS.ANONYMOUS_VISITOR_ID.eq(firstTouchVisitorId)))
			.fetchOne();

		long totalUniqueVisitors = totalsRecord == null ? 0L : totalsRecord.value1().longValue();
		long totalStitchedUsers = totalsRecord == null ? 0L : totalsRecord.value2().longValue();
		double overallConversionRatePercent = computeRatePercent(totalStitchedUsers, totalUniqueVisitors);

		List<Record6<String, String, String, String, Integer, Integer>> channelRecords = dslContext
			.select(
				firstTouchSource,
				firstTouchMedium,
				firstTouchCampaign,
				firstTouchReferrer,
				uniqueVisitorsField,
				convertedUsersField
			)
			.from(firstTouchTable)
			.leftJoin(VISITOR_IDENTITY_LINKS)
			.on(VISITOR_IDENTITY_LINKS.TENANT_ID.eq(firstTouchTenantId)
				.and(VISITOR_IDENTITY_LINKS.ANONYMOUS_VISITOR_ID.eq(firstTouchVisitorId)))
			.groupBy(firstTouchSource, firstTouchMedium, firstTouchCampaign, firstTouchReferrer)
			.orderBy(uniqueVisitorsField.desc(), convertedUsersField.desc(), firstTouchSource.asc())
			.limit(MAX_CHANNEL_ROWS)
			.fetch();

		List<AcquisitionViews.AcquisitionChannelRowView> channels = new ArrayList<>(channelRecords.size());
		for (Record6<String, String, String, String, Integer, Integer> channelRecord : channelRecords) {
			String utmSource = channelRecord.value1();
			String utmMedium = channelRecord.value2();
			String utmCampaign = channelRecord.value3();
			String referrerHost = channelRecord.value4();
			long channelUniqueVisitors = channelRecord.value5().longValue();
			long channelConvertedUsers = channelRecord.value6().longValue();
			long channelTotalTouches = touchCountByChannel.getOrDefault(
				new ChannelKey(utmSource, utmMedium, utmCampaign, referrerHost),
				channelUniqueVisitors
			);
			channels.add(new AcquisitionViews.AcquisitionChannelRowView(
				utmSource,
				utmMedium,
				utmCampaign,
				referrerHost,
				channelUniqueVisitors,
				channelTotalTouches,
				channelConvertedUsers,
				computeRatePercent(channelConvertedUsers, channelUniqueVisitors)
			));
		}

		return new AcquisitionViews.AcquisitionFunnelSummaryView(
			windowDays,
			totalTouches,
			totalUniqueVisitors,
			totalStitchedUsers,
			overallConversionRatePercent,
			generatedAt,
			channels
		);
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
