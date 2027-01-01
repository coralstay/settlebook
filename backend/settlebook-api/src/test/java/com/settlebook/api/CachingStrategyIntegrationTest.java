// ---
// title: settlebook-api/test/CachingStrategyIntegrationTest
// description: 'PostgreSQL 18 + Valkey 8 Testcontainers 실구동으로 전 계층 캐싱·Key-Only 풀링·1초 Fail-Fast·마감 월 캐시를 검증하는 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2027-01-01'
// ---
// [왜] 설계한 6계층 캐싱 전략(보안 헤더, 다중 테넌트 격리, 마감 월 캐시 vs 열린 금액 우회, Valkey Key-Only 무효화+풀링,
//   20스레드 스탬피드 단일 비행, Valkey 장애 시 L6 폴백, 1,000ms 읽기 타임아웃 Fail-Fast 503, afterCommit 롤백 안전성)이
//   실제 PostgreSQL 18과 Valkey 8 컨테이너에서 정확히 동작함을 실증해야 한다.
// [동작] TestcontainersConfiguration(PostgreSQL 18)과 GenericContainer(valkey/valkey:8-alpine)를 기동해
//   HTTP 헤더, 2인스턴스 Key-Only Pub/Sub 전파, MGET 배치 풀링, 장애 폴백, pg_sleep(2) 1초 차단,
//   CDN Cache-Tag 무효화 기록 및 /api/v1/labs/caching/{telemetry,benchmark} API를 종단간 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests "*CachingStrategyIntegrationTest*"로 검증한다.
// [한계] 실제 클라우드 CDN(Google Cloud CDN/Cloudflare) 원격 엣지 퍼지는 Tier 0 무과금 경계로 RecordingCdnTagPurgeAdapter로 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.analytics.application.TenantExperimentRegistryService;
import com.settlebook.api.analytics.application.UxAnalyticsViews;
import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheLookupResult.CacheHitLayer;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.infra.CacheVersionRepository;
import com.settlebook.api.caching.application.CachingTelemetry;
import com.settlebook.api.caching.application.CachingTelemetry.CacheRuntimeMode;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CdnTagPurgePort;
import com.settlebook.api.caching.infra.CaffeineLocalCacheStore;
import com.settlebook.api.caching.infra.ValkeySharedKeyValueCacheAdapter;
import com.settlebook.api.config.GlobalExceptionHandler;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.CoalescedReadTimeoutException;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "settlebook.caching.benchmark-enabled-in-prod=true")
class CachingStrategyIntegrationTest {

	private static final DockerImageName VALKEY_IMAGE = DockerImageName.parse("valkey/valkey:8-alpine");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private TenantTransactionExecutor tenantTransactionExecutor;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private AccountingPeriodService accountingPeriodService;

	@Autowired
	private TwoTierCacheService twoTierCacheService;

	@Autowired
	private CacheVersionRepository cacheVersionRepository;

	@Autowired
	private CdnTagPurgePort cdnTagPurgePort;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private DataSource dataSource;

	@Autowired
	private TenantExperimentRegistryService tenantExperimentRegistryService;

	@Test
	void financialEndpointsEmitStrictNoStoreAndPublicEndpointsEmitCdnCacheTagAndJwks304() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
		String tenantCode = "CACHE_" + suffix;
		String adminEmail = "cache-admin-" + suffix.toLowerCase(java.util.Locale.ROOT) + "@brand.test";

		seedTenantAndAdmin(tenantId, tenantCode, adminEmail, now);
		String adminToken = loginAndGetAccessToken(adminEmail, "CachePass!2026");

		// 1. Public JWKS emits CDN-Cache-Control, Cache-Tag, strong ETag, and 304 Not Modified on If-None-Match
		MvcResult jwksResult = mockMvc.perform(get("/.well-known/jwks.json"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("public")))
			.andExpect(header().string("CDN-Cache-Control", containsString("max-age=300")))
			.andExpect(header().string("Cache-Tag", "public-jwks"))
			.andExpect(header().exists(HttpHeaders.ETAG))
			.andReturn();
		String jwksEtag = jwksResult.getResponse().getHeader(HttpHeaders.ETAG);
		mockMvc.perform(get("/.well-known/jwks.json").header(HttpHeaders.IF_NONE_MATCH, jwksEtag))
			.andExpect(status().isNotModified())
			.andExpect(header().string(HttpHeaders.ETAG, jwksEtag));

		// 2. Public tenant portal emits SWR + CDN-Cache-Control + tenant Cache-Tag
		String expectedTag = CacheKeyPolicy.buildTenantPortalCdnTag(tenantCode);
		mockMvc.perform(get("/api/v1/public/tenants/{code}", tenantCode))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("stale-while-revalidate=60")))
			.andExpect(header().string("CDN-Cache-Control", containsString("max-age=300")))
			.andExpect(header().string("Cache-Tag", containsString(expectedTag)));

		// 3. Updating Tenant UI Profile emits a key-only (0 payload bytes) CDN Cache-Tag purge record
		long purgesBefore = cdnTagPurgePort.totalPurgeCount();
		mockMvc.perform(put("/api/v1/admin/ui-profile")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "displayName": "Cache Verified Brand",
					  "brandAccentToken": "emerald",
					  "landingHeadline": "Verified Caching Portal",
					  "landingSubheadline": "Key-Only CDN Purge Test",
					  "defaultHomeRoute": "/",
					  "featureEntitlements": {}
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string("CDN-Cache-Control", "no-store"));

		assertThat(cdnTagPurgePort.totalPurgeCount()).isEqualTo(purgesBefore + 1L);
		assertThat(cdnTagPurgePort.recentPurges().getFirst().cacheTags()).contains(expectedTag);
		assertThat(cdnTagPurgePort.recentPurges().getFirst().payloadBytes()).isZero();

		// 4. Rules GET hits L6 on cold miss, L4a on second read, and stays strictly private no-store + CDN no-store
		tenantRuleService.createNewVersion(tenantId, now.minusSeconds(3600), buildRuleSpec(680), adminEmail);
		twoTierCacheService.clearAllLocalCachesForTesting();

		mockMvc.perform(get("/api/v1/rules").header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("private")))
			.andExpect(header().string("CDN-Cache-Control", "no-store"))
			.andExpect(header().string("Cache-Status", containsString("fwd=miss")))
			.andExpect(header().string("Server-Timing", containsString("l6-db")));

		mockMvc.perform(get("/api/v1/rules").header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("settlebook-l4a; hit")))
			.andExpect(header().string("Server-Timing", containsString("l4a-cache")));

		// 5. Publishing rule v2 invalidates afterCommit and triggers fresh miss -> v2 immediately visible
		tenantRuleService.createNewVersion(tenantId, now, buildRuleSpec(880), adminEmail);
		mockMvc.perform(get("/api/v1/rules").header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("fwd=miss")))
			.andExpect(jsonPath("$[0].version").value(2));
	}

	@Test
	void closedMonthSummaryCachesOnlyClosedPeriodsAndInvalidatesImmediatelyOnReopen() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String adminEmail = "period-cache-" + suffix + "@brand.test";
		UUID adminUserId = seedTenantAndAdmin(tenantId, "PERIOD_" + suffix, adminEmail, now);
		String adminToken = loginAndGetAccessToken(adminEmail, "CachePass!2026");

		// Open period -> MUST bypass L4 cache completely
		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-01-01")
				.param("to", "2026-01-31")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string("CDN-Cache-Control", "no-store"))
			.andExpect(header().string("Cache-Status", containsString("open-financial-no-cache")));

		// Close period through 2026-01-31 -> whole closed month (month:2026-01) is cached once
		accountingPeriodService.closePeriod(
			tenantId, adminUserId, adminEmail, "TENANT_ADMIN", LocalDate.of(2026, 1, 31), "Jan close"
		);

		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-01-01")
				.param("to", "2026-01-31")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("fwd=miss")));

		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-01-01")
				.param("to", "2026-01-31")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("settlebook-l4a; hit")));

		// Arbitrary sub-ranges and platform filters inside closed Jan 2026 reuse the SAME fixed month:2026-01 key!
		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-01-05")
				.param("to", "2026-01-12")
				.param("platformCode", " BAEMIN_SIM ")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("settlebook-l4a; hit")));

		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-01-10")
				.param("to", "2026-01-20")
				.param("platformCode", "baemin_sim")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("settlebook-l4a; hit")));

		// Partially closed month (close through mid-Feb) MUST still bypass open financial cache!
		accountingPeriodService.closePeriod(
			tenantId, adminUserId, adminEmail, "TENANT_ADMIN", LocalDate.of(2026, 2, 15), "Mid-Feb close"
		);
		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-02-01")
				.param("to", "2026-02-15")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("open-financial-no-cache")));

		// Open range beyond closedThroughDate still bypasses L4 cache
		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-03-01")
				.param("to", "2026-03-31")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("open-financial-no-cache")));

		// Reopen period -> AccountingPeriodChangedEvent invalidates CLOSED_MONTH_SUMMARY immediately
		accountingPeriodService.reopenPeriod(
			tenantId, adminUserId, adminEmail, "TENANT_ADMIN", null, "Reopen for audit", null
		);

		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-01-01")
				.param("to", "2026-01-31")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("open-financial-no-cache")));
	}

	@Test
	void realValkeyContainerOperatesAsSingleTierAuthorityWithZeroLocalHeapZeroStaleWindowAndFailOpen() throws Exception {
		try (GenericContainer<?> valkeyContainer = new GenericContainer<>(VALKEY_IMAGE).withExposedPorts(6379)) {
			valkeyContainer.start();
			String valkeyUri = "redis://" + valkeyContainer.getHost() + ":" + valkeyContainer.getMappedPort(6379);
			String channel = "settlebook:test:inv:" + UUID.randomUUID().toString().substring(0, 8);

			try (
				ValkeySharedKeyValueCacheAdapter adapterA = new ValkeySharedKeyValueCacheAdapter(valkeyUri, 150L, channel);
				ValkeySharedKeyValueCacheAdapter adapterB = new ValkeySharedKeyValueCacheAdapter(valkeyUri, 150L, channel)
			) {
				CaffeineLocalCacheStore localStoreA = new CaffeineLocalCacheStore();
				CaffeineLocalCacheStore localStoreB = new CaffeineLocalCacheStore();
				TwoTierCacheService nodeA = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"api-node-a", localStoreA, adapterA, null, null, null, Clock.systemUTC()
					),
					CachingTelemetry.CachingOptions.defaults()
				);
				TwoTierCacheService nodeB = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"api-node-b", localStoreB, adapterB, null, null, null, Clock.systemUTC()
					),
					CachingTelemetry.CachingOptions.defaults()
				);
				assertThat(nodeA.runtimeMode()).isEqualTo(CacheRuntimeMode.SINGLE_TIER_CENTRAL_VALKEY);
				assertThat(nodeB.runtimeMode()).isEqualTo(CacheRuntimeMode.SINGLE_TIER_CENTRAL_VALKEY);

				UUID tenantId = UUID.randomUUID();
				AtomicReference<String> databaseValue = new AtomicReference<>("rule-v1");
				AtomicInteger nodeBDatabaseCalls = new AtomicInteger();

				// 1. Node A loads -> populates ONLY Central Valkey (0 entries in local L4a heap!)
				CacheLookupResult<String> loadA = nodeA.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "active-rule",
					() -> Optional.of(databaseValue.get()), value -> value, raw -> raw
				);
				assertThat(loadA.hitLayer()).isEqualTo(CacheHitLayer.L6_DATABASE);
				assertThat(loadA.value()).isEqualTo("rule-v1");
				assertThat(localStoreA.stats(CacheNamespace.RULE_VERSION_SNAPSHOT).estimatedSize()).isZero();

				// 2. Node B reads directly from Central Valkey with 0 DB calls and 0 local L4a entries
				CacheLookupResult<String> pullB = nodeB.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "active-rule",
					() -> {
						nodeBDatabaseCalls.incrementAndGet();
						return Optional.of(databaseValue.get());
					},
					value -> value, raw -> raw
				);
				assertThat(pullB.hitLayer()).isEqualTo(CacheHitLayer.L4B_VALKEY);
				assertThat(pullB.value()).isEqualTo("rule-v1");
				assertThat(nodeBDatabaseCalls.get()).isZero();
				assertThat(localStoreB.stats(CacheNamespace.RULE_VERSION_SNAPSHOT).estimatedSize()).isZero();

				// Verify MGET batch pull works directly on Central Valkey (using tenant cluster hash-tag slot key)
				String scopedKey = CacheKeyPolicy.toClusterSlotHashTaggedKey(
					CacheKeyPolicy.buildTenantScopedKey(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "active-rule"),
					tenantId
				);
				assertThat(adapterB.getBatch(List.of(scopedKey, "sb:v1:missing"))).containsEntry(scopedKey, "rule-v1");

				// 3. DB updates to rule-v2; Node A advances generation atomically via Lua (0ms stale, immune to read-write race!)
				databaseValue.set("rule-v2");
				nodeA.invalidateAfterCommit(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "active-rule");
				assertThat(nodeA.recentInvalidationSignals().getFirst().channel()).isEqualTo("valkey-direct-gen");
				assertThat(nodeA.recentInvalidationSignals().getFirst().payloadBytes()).isZero();

				// 4. Node B next read IMMEDIATELY sees miss (0ms stale window!) and loads rule-v2 from L6
				CacheLookupResult<String> freshPullB = nodeB.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "active-rule",
					() -> {
						nodeBDatabaseCalls.incrementAndGet();
						return Optional.of(databaseValue.get());
					},
					value -> value, raw -> raw
				);
				assertThat(freshPullB.hitLayer()).isEqualTo(CacheHitLayer.L6_DATABASE);
				assertThat(freshPullB.value()).isEqualTo("rule-v2");
				assertThat(nodeBDatabaseCalls.get()).isEqualTo(1);

				// 4a. Concurrent Read-Write race on single-key TENANT_UI_PROFILE must NEVER poison Valkey with stale v1
				AtomicReference<String> uiProfileDbValue = new AtomicReference<>("profile-v1");
				CountDownLatch slowReaderObservedOldValue = new CountDownLatch(1);
				CountDownLatch writerCommittedNewValue = new CountDownLatch(1);
				try (ExecutorService raceExecutor = Executors.newSingleThreadExecutor()) {
					Future<CacheLookupResult<String>> slowReadFuture = raceExecutor.submit(() -> nodeA.getOrLoad(
						CacheNamespace.TENANT_UI_PROFILE, tenantId, "profile",
						() -> {
							String staleSnapshot = uiProfileDbValue.get();
							slowReaderObservedOldValue.countDown();
							try {
								writerCommittedNewValue.await(5, TimeUnit.SECONDS);
							} catch (InterruptedException interrupted) {
								Thread.currentThread().interrupt();
							}
							return Optional.of(staleSnapshot);
						},
						value -> value, raw -> raw
					));
					assertThat(slowReaderObservedOldValue.await(5, TimeUnit.SECONDS)).isTrue();
					uiProfileDbValue.set("profile-v2");
					nodeB.invalidateAfterCommit(CacheNamespace.TENANT_UI_PROFILE, tenantId, "profile");
					writerCommittedNewValue.countDown();
					assertThat(slowReadFuture.get(5, TimeUnit.SECONDS).value()).isEqualTo("profile-v1");
				}
				CacheLookupResult<String> postRaceRead = nodeB.getOrLoad(
					CacheNamespace.TENANT_UI_PROFILE, tenantId, "profile",
					() -> Optional.of(uiProfileDbValue.get()),
					value -> value, raw -> raw
				);
				assertThat(postRaceRead.hitLayer()).isEqualTo(CacheHitLayer.L6_DATABASE);
				assertThat(postRaceRead.value()).isEqualTo("profile-v2");

				// 4b. Wildcard namespace invalidation advances Valkey O(1) generation: Node B & cold Node C bypass stale immediately (0ms wait!)
				AtomicReference<String> closedMonthData = new AtomicReference<>("jan-closed-v1");
				nodeA.getOrLoad(
					CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId, "month:2026-01",
					() -> Optional.of(closedMonthData.get()), value -> value, raw -> raw
				);
				CacheLookupResult<String> closedFromValkeyB = nodeB.getOrLoad(
					CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId, "month:2026-01",
					() -> Optional.of("unexpected"), value -> value, raw -> raw
				);
				assertThat(closedFromValkeyB.hitLayer()).isEqualTo(CacheHitLayer.L4B_VALKEY);
				assertThat(closedFromValkeyB.value()).isEqualTo("jan-closed-v1");

				closedMonthData.set("jan-reopened-v2");
				nodeA.invalidateNamespaceAfterCommit(CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId);

				CacheLookupResult<String> refreshedOnNodeB = nodeB.getOrLoad(
					CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId, "month:2026-01",
					() -> Optional.of(closedMonthData.get()), value -> value, raw -> raw
				);
				assertThat(refreshedOnNodeB.hitLayer()).isEqualTo(CacheHitLayer.L6_DATABASE);
				assertThat(refreshedOnNodeB.value()).isEqualTo("jan-reopened-v2");

				try (ValkeySharedKeyValueCacheAdapter adapterC = new ValkeySharedKeyValueCacheAdapter(valkeyUri, 150L, channel)) {
					TwoTierCacheService coldNodeC = new TwoTierCacheService(
						new TwoTierCacheService.CacheRuntimeCollaborators(
							"api-node-c", new CaffeineLocalCacheStore(), adapterC, null, null, null, Clock.systemUTC()
						),
						CachingTelemetry.CachingOptions.defaults()
					);
					CacheLookupResult<String> coldNodeRead = coldNodeC.getOrLoad(
						CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId, "month:2026-01",
						() -> Optional.of("unexpected"), value -> value, raw -> raw
					);
					assertThat(coldNodeRead.hitLayer()).isEqualTo(CacheHitLayer.L4B_VALKEY);
					assertThat(coldNodeRead.value()).isEqualTo("jan-reopened-v2");
				}

				// 5. Stop Valkey container -> Node A must fail-open to L6 (L4B_FALLBACK_L6) without throwing!
				valkeyContainer.stop();
				CacheLookupResult<String> fallbackResult = nodeA.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "after-outage",
					() -> Optional.of("db-survived-outage"), value -> value, raw -> raw
				);
				assertThat(fallbackResult.value()).isEqualTo("db-survived-outage");
				assertThat(fallbackResult.hitLayer()).isEqualTo(CacheHitLayer.L4B_FALLBACK_L6);
				assertThat(nodeA.snapshotFallthroughSummary().localHeapWeightBytes()).isZero();
			}
		}
	}

	@Test
	void readOnlyTransactionEnforcesOneSecondStatementTimeoutFailFastAndAfterCommitProtectsRollback() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "TOUT_" + suffix, "Timeout Brand", "ACTIVE", now, now));

		// 1. pg_sleep(2) inside executeAsTenantReadOnly MUST fail fast in ~1,000ms (well under 2,000ms ceiling!)
		long startNanos = System.nanoTime();
		assertThatThrownBy(() -> tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> jdbcTemplate.queryForObject("SELECT pg_sleep(2)", Object.class)
		)).isInstanceOf(QueryTimeoutException.class);
		long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
		assertThat(elapsedMillis).isBetween(800L, 1_850L);

		// 2. Rolled-back transaction calling invalidateAfterCommit MUST NOT increment V21 epoch or evict cache
		long initialEpoch = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> cacheVersionRepository.findEpoch(tenantId, CacheNamespace.TENANT_UI_PROFILE)
		);
		assertThatThrownBy(() -> tenantTransactionExecutor.runAsTenant(tenantId, () -> {
			twoTierCacheService.invalidateAfterCommit(CacheNamespace.TENANT_UI_PROFILE, tenantId, "rollback-check");
			throw new IllegalStateException("Intentional rollback");
		})).isInstanceOf(IllegalStateException.class);

		long epochAfterRollback = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> cacheVersionRepository.findEpoch(tenantId, CacheNamespace.TENANT_UI_PROFILE)
		);
		assertThat(epochAfterRollback).isEqualTo(initialEpoch);

		// 3. Committed transaction increments V21 epoch atomically
		tenantTransactionExecutor.runAsTenant(tenantId, () ->
			twoTierCacheService.invalidateAfterCommit(CacheNamespace.TENANT_UI_PROFILE, tenantId, "commit-check")
		);
		long epochAfterCommit = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> cacheVersionRepository.findEpoch(tenantId, CacheNamespace.TENANT_UI_PROFILE)
		);
		assertThat(epochAfterCommit).isEqualTo(initialEpoch + 1L);
	}

	@Test
	void cachingLabTelemetryAndBenchmarksVerifyStampedeKeyOnlyPullAndOpenFinancialBypass() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String adminEmail = "lab-cache-" + suffix + "@brand.test";
		seedTenantAndAdmin(tenantId, "CLAB_" + suffix, adminEmail, now);
		String adminToken = loginAndGetAccessToken(adminEmail, "CachePass!2026");

		mockMvc.perform(get("/api/v1/labs/caching/telemetry")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string("CDN-Cache-Control", "no-store"))
			.andExpect(jsonPath("$.readStatementTimeoutMillis").value(1000))
			.andExpect(jsonPath("$.worstCaseWarmCeilingMillis").value(2000))
			.andExpect(jsonPath("$.controlPlane.cacheMode").value("SINGLE_TIER_LOCAL_CAFFEINE"))
			.andExpect(jsonPath("$.controlPlane.followerWaitTimeoutMillis").value(1200))
			.andExpect(jsonPath("$.controlPlane.localHeapMaxWeightBytes").value(33554432))
			.andExpect(jsonPath("$.controlPlane.maxSingleEntryBytes").value(524288))
			.andExpect(jsonPath("$.controlPlane.dbMaxConnections").isNumber())
			.andExpect(jsonPath("$.namespaces.length()").value(4))
			.andExpect(jsonPath("$.databaseBufferStats.blocksHit").isNumber());

		mockMvc.perform(post("/api/v1/labs/caching/benchmark")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"scenario":"STAMPEDE_SINGLE_FLIGHT","concurrency":20}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalRequests").value(20))
			.andExpect(jsonPath("$.databaseLoaderCalls").value(1))
			.andExpect(jsonPath("$.l4aHitCount").value(19))
			.andExpect(jsonPath("$.invalidationPayloadBytes").value(0))
			.andExpect(jsonPath("$.withinTwoSecondCeiling").value(true));

		mockMvc.perform(post("/api/v1/labs/caching/benchmark")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"scenario":"KEY_ONLY_PULL_CYCLE"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalRequests").value(4))
			.andExpect(jsonPath("$.databaseLoaderCalls").value(2))
			.andExpect(jsonPath("$.l4aHitCount").value(2))
			.andExpect(jsonPath("$.invalidationPayloadBytes").value(0));

		mockMvc.perform(post("/api/v1/labs/caching/benchmark")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"scenario":"OPEN_FINANCIAL_BYPASS","concurrency":5}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.bypassOpenFinancialCount").value(5))
			.andExpect(jsonPath("$.l4aHitCount").value(0))
			.andExpect(jsonPath("$.withinTwoSecondCeiling").value(true));

		// Cross-tenant telemetry privacy: second TENANT_ADMIN must never see first tenant's UUID or portal CDN tag
		UUID otherTenantId = UUID.randomUUID();
		String otherSuffix = otherTenantId.toString().substring(0, 8);
		String otherAdminEmail = "other-lab-" + otherSuffix + "@brand.test";
		seedTenantAndAdmin(otherTenantId, "OTHER_" + otherSuffix, otherAdminEmail, now);
		String otherToken = loginAndGetAccessToken(otherAdminEmail, "CachePass!2026");

		cdnTagPurgePort.purgeTags(List.of("tenant-portal-clab-" + suffix), "cross_tenant_privacy_probe");
		MvcResult otherTelemetry = mockMvc.perform(get("/api/v1/labs/caching/telemetry")
				.header("Authorization", "Bearer " + otherToken))
			.andExpect(status().isOk())
			.andReturn();
		String otherTelemetryBody = otherTelemetry.getResponse().getContentAsString();
		assertThat(otherTelemetryBody).doesNotContain(tenantId.toString());
		assertThat(otherTelemetryBody).doesNotContain("tenant-portal-clab-" + suffix);
	}

	@Test
	void coalescedReadTimeoutExceptionMapsToHttp503RetryAfterAndRecordsShedMetric() throws Exception {
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
		beanFactory.addBean("meterRegistry", registry);
		ObjectProvider<MeterRegistry> registryProvider = beanFactory.getBeanProvider(MeterRegistry.class);
		MockMvc standaloneMvc = MockMvcBuilders.standaloneSetup(new TimeoutProbeController())
			.setControllerAdvice(new GlobalExceptionHandler(null, registryProvider))
			.build();

		standaloneMvc.perform(get("/test/coalesced-timeout"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
			.andExpect(jsonPath("$.status").value(503))
			.andExpect(jsonPath("$.title").value("Service Temporarily Unavailable"));

		assertThat(registry.counter("settlebook.api.shed.total", "reason", "coalesced_timeout_503").count())
			.isEqualTo(1.0d);
		assertThat(registry.counter("settlebook.api.errors.total", "category", "db_saturation").count())
			.isEqualTo(1.0d);

		standaloneMvc.perform(get("/test/connection-timeout"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
			.andExpect(jsonPath("$.status").value(503));
		assertThat(registry.counter("settlebook.api.shed.total", "reason", "db_saturation_503").count())
			.isEqualTo(1.0d);

		// Verify HikariCP connection-timeout (1,000ms) + read statement_timeout (1,000ms) <= 2,000ms Warm ceiling
		assertThat(dataSource.isWrapperFor(HikariDataSource.class)).isTrue();
		HikariDataSource hikariDataSource = dataSource.unwrap(HikariDataSource.class);
		assertThat(hikariDataSource.getConnectionTimeout()).isLessThanOrEqualTo(1_000L);
		assertThat(hikariDataSource.getConnectionTimeout() + tenantTransactionExecutor.readStatementTimeoutMillis())
			.isLessThanOrEqualTo(2_000L);
	}

	@Test
	void tenantExperimentRegistryRoutesCachingThroughUnifiedTwoTierCacheAuthority() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String adminEmail = "exp-cache-" + suffix + "@brand.test";
		UUID adminUserId = seedTenantAndAdmin(tenantId, "EXPC_" + suffix, adminEmail, now);

		twoTierCacheService.clearAllLocalCachesForTesting();
		assertThat(tenantExperimentRegistryService.findActiveExperimentsForTenant(tenantId)).isEmpty();
		assertThat(tenantExperimentRegistryService.findActiveExperimentsForTenant(tenantId)).isEmpty();

		long abCacheHitsBeforeMutation = twoTierCacheService.snapshotAllNamespaces().stream()
			.filter(snapshot -> snapshot.namespace() == CacheNamespace.AB_ROLLOUT_OVERRIDE)
			.findFirst()
			.orElseThrow()
			.hitCount();
		assertThat(abCacheHitsBeforeMutation).isGreaterThanOrEqualTo(1L);

		tenantExperimentRegistryService.createExperiment(
			tenantId,
			adminUserId,
			adminEmail,
			"TENANT_ADMIN",
			new UxAnalyticsViews.CreateTenantExperimentRequest(
				"exp_unified_" + suffix,
				"Unified Cache Experiment",
				"Verify unified TwoTierCacheService invalidation after commit",
				"/orders",
				"orders_cta_click",
				"control",
				"treatment",
				50,
				LocalDate.now().plusDays(14),
				Map.of("headline", "Control"),
				Map.of("headline", "Treatment")
			)
		);

		assertThat(tenantExperimentRegistryService.findActiveExperimentsForTenant(tenantId))
			.extracting(descriptor -> descriptor.experimentKey())
			.contains("exp_unified_" + suffix);
	}

	@RestController
	private static final class TimeoutProbeController {
		@GetMapping("/test/coalesced-timeout")
		String triggerTimeout() {
			throw new CoalescedReadTimeoutException(1_200L, "open_financial_read");
		}

		@GetMapping("/test/connection-timeout")
		String triggerConnectionTimeout() {
			throw new CannotGetJdbcConnectionException("Simulated HikariCP 1000ms connection-timeout");
		}
	}

	private UUID seedTenantAndAdmin(UUID tenantId, String tenantCode, String adminEmail, Instant now) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "Cache Brand " + tenantCode, "ACTIVE", now, now));
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, "ST-1", "Main Store", "123-45-67890", "ACTIVE", now, now)
		));
		UUID userId = UUID.randomUUID();
		userRepository.saveAndFlush(new UserEntity(
			userId, tenantId, adminEmail, passwordEncoder.encode("CachePass!2026"), "TENANT_ADMIN", true, now, now
		));
		return userId;
	}

	private String loginAndGetAccessToken(String email, String password) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
	}

	private static SettlementRuleSpec buildRuleSpec(int baeminCommissionBps) {
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", baeminCommissionBps, "COUPANG_EATS_SIM", 980),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}
}
