// ---
// title: settlebook-api/test/CachingStrategyIntegrationTest
// description: 'PostgreSQL 18 + Valkey 8 Testcontainers 실구동으로 전 계층 캐싱·Key-Only 풀링·1초 Fail-Fast·마감 월 캐시를 검증하는 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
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
import com.settlebook.api.caching.domain.CacheKeyPolicy;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheLookupResult.CacheHitLayer;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.infra.CacheVersionRepository;
import com.settlebook.api.caching.application.CachingTelemetry;
import com.settlebook.api.caching.domain.CdnTagPurgePort;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.infra.CaffeineLocalCacheStore;
import com.settlebook.api.caching.infra.ValkeySharedKeyValueCacheAdapter;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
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

		// Close period through 2026-01-31 -> closed range becomes eligible for L4a immutable snapshot caching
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

		// Whitespace-padded platformCode normalizes safely without poisoning or crashing cache keys
		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-01-01")
				.param("to", "2026-01-31")
				.param("platformCode", " BAEMIN_SIM ")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("fwd=miss")));

		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-01-01")
				.param("to", "2026-01-31")
				.param("platformCode", "baemin_sim")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Status", containsString("settlebook-l4a; hit")));

		// Open range beyond closedThroughDate still bypasses L4 cache
		mockMvc.perform(get("/api/v1/reports/daily-settlements")
				.param("from", "2026-02-01")
				.param("to", "2026-02-28")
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
	void realValkeyContainerPropagatesKeyOnlyInvalidationAcrossTwoInstancesAndFailsOpenOnOutage() throws Exception {
		try (GenericContainer<?> valkeyContainer = new GenericContainer<>(VALKEY_IMAGE).withExposedPorts(6379)) {
			valkeyContainer.start();
			String valkeyUri = "redis://" + valkeyContainer.getHost() + ":" + valkeyContainer.getMappedPort(6379);
			String channel = "settlebook:test:inv:" + UUID.randomUUID().toString().substring(0, 8);

			try (
				ValkeySharedKeyValueCacheAdapter adapterA = new ValkeySharedKeyValueCacheAdapter(valkeyUri, 150L, channel);
				ValkeySharedKeyValueCacheAdapter adapterB = new ValkeySharedKeyValueCacheAdapter(valkeyUri, 150L, channel)
			) {
				TwoTierCacheService nodeA = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"api-node-a", new CaffeineLocalCacheStore(), adapterA, null, null, null, Clock.systemUTC()
					),
					CachingTelemetry.CachingOptions.defaults()
				);
				TwoTierCacheService nodeB = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"api-node-b", new CaffeineLocalCacheStore(), adapterB, null, null, null, Clock.systemUTC()
					),
					CachingTelemetry.CachingOptions.defaults()
				);

				UUID tenantId = UUID.randomUUID();
				AtomicReference<String> databaseValue = new AtomicReference<>("rule-v1");
				AtomicInteger nodeBDatabaseCalls = new AtomicInteger();

				// 1. Node A loads -> populates L4a(A) + L4b(Valkey)
				CacheLookupResult<String> loadA = nodeA.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "active-rule",
					() -> Optional.of(databaseValue.get()), value -> value, raw -> raw
				);
				assertThat(loadA.hitLayer()).isEqualTo(CacheHitLayer.L6_DATABASE);
				assertThat(loadA.value()).isEqualTo("rule-v1");

				// 2. Node B misses L4a(B), pulls from L4b(Valkey) with 0 DB calls!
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

				// Verify MGET batch pull works directly on L4b Valkey
				String scopedKey = CacheKeyPolicy.buildTenantScopedKey(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "active-rule");
				assertThat(adapterB.getBatch(List.of(scopedKey, "sb:v1:missing"))).containsEntry(scopedKey, "rule-v1");

				// 3. DB updates to rule-v2; Node A emits Key-Only invalidation (0 payload bytes)
				databaseValue.set("rule-v2");
				nodeA.invalidateAfterCommit(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "active-rule");

				// Wait briefly for Valkey Pub/Sub key-only delivery to Node B
				long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
				while (nodeB.totalInvalidationSignalCount() == 0L && System.nanoTime() < deadlineNanos) {
					Thread.sleep(20L);
				}
				assertThat(nodeB.totalInvalidationSignalCount()).isGreaterThanOrEqualTo(1L);
				assertThat(nodeB.recentInvalidationSignals().getFirst().payloadBytes()).isZero();
				assertThat(nodeB.recentInvalidationSignals().getFirst().sourceInstanceId()).isEqualTo("api-node-a");

				// 4. Node B next read triggers Lazy Pull from L6 and gets rule-v2!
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

				// 4b. Wildcard namespace invalidation advances Valkey O(1) generation so peer Node B and cold Node C bypass stale L4b!
				AtomicReference<String> closedMonthData = new AtomicReference<>("jan-closed-v1");
				nodeA.getOrLoad(
					CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId, "2026-01-01:2026-01-31:ALL",
					() -> Optional.of(closedMonthData.get()), value -> value, raw -> raw
				);
				CacheLookupResult<String> closedFromValkeyB = nodeB.getOrLoad(
					CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId, "2026-01-01:2026-01-31:ALL",
					() -> Optional.of("unexpected"), value -> value, raw -> raw
				);
				assertThat(closedFromValkeyB.hitLayer()).isEqualTo(CacheHitLayer.L4B_VALKEY);
				assertThat(closedFromValkeyB.value()).isEqualTo("jan-closed-v1");

				long signalsBeforeWildcard = nodeB.totalInvalidationSignalCount();
				closedMonthData.set("jan-reopened-v2");
				nodeA.invalidateNamespaceAfterCommit(CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId);
				long wildcardDeadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
				while (nodeB.totalInvalidationSignalCount() <= signalsBeforeWildcard && System.nanoTime() < wildcardDeadlineNanos) {
					Thread.sleep(20L);
				}

				CacheLookupResult<String> refreshedOnNodeB = nodeB.getOrLoad(
					CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId, "2026-01-01:2026-01-31:ALL",
					() -> Optional.of(closedMonthData.get()), value -> value, raw -> raw
				);
				assertThat(refreshedOnNodeB.hitLayer()).isEqualTo(CacheHitLayer.L6_DATABASE);
				assertThat(refreshedOnNodeB.value()).isEqualTo("jan-reopened-v2");

				// Cold Node C (never received Pub/Sub) queries Valkey generation and reads v2 from @g1, never stale v1
				try (ValkeySharedKeyValueCacheAdapter adapterC = new ValkeySharedKeyValueCacheAdapter(valkeyUri, 150L, channel)) {
					TwoTierCacheService coldNodeC = new TwoTierCacheService(
						new TwoTierCacheService.CacheRuntimeCollaborators(
							"api-node-c", new CaffeineLocalCacheStore(), adapterC, null, null, null, Clock.systemUTC()
						),
						CachingTelemetry.CachingOptions.defaults()
					);
					CacheLookupResult<String> coldNodeRead = coldNodeC.getOrLoad(
						CacheNamespace.CLOSED_MONTH_SUMMARY, tenantId, "2026-01-01:2026-01-31:ALL",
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
