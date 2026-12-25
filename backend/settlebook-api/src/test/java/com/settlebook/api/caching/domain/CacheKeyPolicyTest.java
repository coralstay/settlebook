// ---
// title: settlebook-api/test/caching/domain/CacheKeyPolicyTest
// description: '다중 테넌트 Fail-Closed 캐시 키, CDN Cache-Tag, Key-Only 와이어 신호, RFC 9211 헤더 및 로컬 스탬피드 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] Docker 없이 1초 미만으로 테넌트 격리 키 정책(Fail-Closed), Key-Only 무효화 신호 0바이트 규약,
//   RFC 9211 Cache-Status/Server-Timing 포맷, 단일 비행(Single-Flight) 및 Negative Cache를 검증해야 한다.
// [동작] CacheKeyPolicy, CacheInvalidationSignal, CacheLookupResult, TwoTierCacheService(NoOp L4b)를 단위 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests "*CacheKeyPolicyTest*"로 검증한다.
// [한계] 실제 PostgreSQL V21 에포크·RLS 및 Valkey 8 Pub/Sub 전파는 CachingStrategyIntegrationTest가 담당한다.

package com.settlebook.api.caching.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.caching.application.CachingTelemetry;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CacheLookupResult.CacheHitLayer;
import com.settlebook.api.caching.infra.CaffeineLocalCacheStore;
import com.settlebook.api.caching.infra.NoOpSharedKeyValueCacheAdapter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CacheKeyPolicyTest {

	@Test
	void buildTenantScopedKeyEnforcesFailClosedTenantIsolationAndSafeSegments() {
		UUID tenantId = UUID.randomUUID();
		String cacheKey = CacheKeyPolicy.buildTenantScopedKey(
			CacheNamespace.TENANT_UI_PROFILE, tenantId, "profile"
		);
		assertThat(cacheKey).isEqualTo("sb:v1:tenant_ui_profile:" + tenantId + ":profile");

		assertThatThrownBy(() -> CacheKeyPolicy.buildTenantScopedKey(CacheNamespace.TENANT_UI_PROFILE, null, "profile"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Tenant ID");

		assertThatThrownBy(() -> CacheKeyPolicy.buildTenantScopedKey(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "bad key with spaces"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void buildTenantPortalCdnTagNormalizesTenantCodeSafely() {
		assertThat(CacheKeyPolicy.buildTenantPortalCdnTag("CHICKEN_KING")).isEqualTo("tenant-portal-chicken-king");
		assertThatThrownBy(() -> CacheKeyPolicy.buildTenantPortalCdnTag("bad/tag;inject"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void keyOnlyInvalidationSignalRoundTripsWithZeroPayloadBytes() {
		UUID tenantId = UUID.randomUUID();
		Instant emittedAt = Instant.parse("2026-12-24T05:00:00Z");
		CacheInvalidationSignal original = new CacheInvalidationSignal(
			CacheKeyPolicy.SCHEMA_VERSION,
			CacheNamespace.RULE_VERSION_SNAPSHOT,
			tenantId,
			CacheKeyPolicy.buildTenantScopedKey(CacheNamespace.RULE_VERSION_SNAPSHOT, tenantId, "versions-top100"),
			7L,
			"api-node-a",
			"valkey-key-only",
			emittedAt
		);

		assertThat(original.payloadBytes()).isZero();
		String wireMessage = original.toWireMessage();
		assertThat(wireMessage).doesNotContain("{");

		CacheInvalidationSignal decoded = CacheInvalidationSignal.fromWireMessage(wireMessage, "valkey-pubsub");
		assertThat(decoded.schemaVersion()).isEqualTo("v1");
		assertThat(decoded.namespace()).isEqualTo(CacheNamespace.RULE_VERSION_SNAPSHOT);
		assertThat(decoded.tenantId()).isEqualTo(tenantId);
		assertThat(decoded.cacheKey()).isEqualTo(original.cacheKey());
		assertThat(decoded.versionEpoch()).isEqualTo(7L);
		assertThat(decoded.sourceInstanceId()).isEqualTo("api-node-a");
		assertThat(decoded.payloadBytes()).isZero();
	}

	@Test
	void cacheLookupResultFormatsRfc9211AndServerTimingHeaders() {
		CacheLookupResult<String> l4aHit = new CacheLookupResult<>("ok", CacheHitLayer.L4A_CAFFEINE, 25L, 420L);
		assertThat(l4aHit.toRfc9211CacheStatusHeader()).isEqualTo("settlebook-l4a; hit; ttl=25");
		assertThat(l4aHit.toServerTimingHeader()).isEqualTo("l4a-cache;dur=0.42");

		CacheLookupResult<String> bypass = CacheLookupResult.bypassOpenFinancial("live", 8_500L);
		assertThat(bypass.toRfc9211CacheStatusHeader())
			.isEqualTo("settlebook-policy; fwd=bypass; detail=\"open-financial-no-cache\"");
		assertThat(bypass.toServerTimingHeader()).isEqualTo("l6-db;dur=8.50");
	}

	@Test
	void twoTierCacheCoalescesTwentyConcurrentMissesIntoSingleLoaderCallAndSupportsNegativeCache() throws Exception {
		Clock fixedClock = Clock.fixed(Instant.parse("2026-12-24T05:00:00Z"), ZoneOffset.UTC);
		TwoTierCacheService cacheService = new TwoTierCacheService(
			new TwoTierCacheService.CacheRuntimeCollaborators(
				"unit-node-1",
				new CaffeineLocalCacheStore(),
				new NoOpSharedKeyValueCacheAdapter(),
				null,
				null,
				null,
				fixedClock
			),
			CachingTelemetry.CachingOptions.defaults()
		);

		UUID tenantId = UUID.randomUUID();
		AtomicInteger loaderInvocations = new AtomicInteger();
		int concurrency = 20;
		CountDownLatch readyLatch = new CountDownLatch(concurrency);
		CountDownLatch releaseLatch = new CountDownLatch(1);
		List<CacheLookupResult<String>> results = new ArrayList<>();

		try (ExecutorService pool = Executors.newFixedThreadPool(concurrency)) {
			List<Future<CacheLookupResult<String>>> futures = new ArrayList<>();
			for (int index = 0; index < concurrency; index++) {
				futures.add(pool.submit(() -> {
					readyLatch.countDown();
					releaseLatch.await(5, TimeUnit.SECONDS);
					return cacheService.getOrLoad(
						CacheNamespace.TENANT_UI_PROFILE,
						tenantId,
						"profile",
						() -> {
							loaderInvocations.incrementAndGet();
							try {
								Thread.sleep(30L);
							} catch (InterruptedException interrupted) {
								Thread.currentThread().interrupt();
							}
							return Optional.of("profile-v1");
						},
						value -> value,
						raw -> raw
					);
				}));
			}
			assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
			releaseLatch.countDown();
			for (Future<CacheLookupResult<String>> future : futures) {
				results.add(future.get(5, TimeUnit.SECONDS));
			}
		}

		assertThat(loaderInvocations.get()).isEqualTo(1);
		assertThat(results).hasSize(concurrency);
		assertThat(results).allSatisfy(result -> assertThat(result.value()).isEqualTo("profile-v1"));

		// Verify negative cache prevents repeated DB lookups for absent keys within negative TTL
		AtomicInteger absentLoaderCalls = new AtomicInteger();
		UUID otherTenantId = UUID.randomUUID();
		CacheLookupResult<String> firstAbsent = cacheService.getOrLoad(
			CacheNamespace.TENANT_UI_PROFILE,
			otherTenantId,
			"missing-key",
			() -> {
				absentLoaderCalls.incrementAndGet();
				return Optional.empty();
			},
			value -> value,
			raw -> raw
		);
		CacheLookupResult<String> secondAbsent = cacheService.getOrLoad(
			CacheNamespace.TENANT_UI_PROFILE,
			otherTenantId,
			"missing-key",
			() -> {
				absentLoaderCalls.incrementAndGet();
				return Optional.empty();
			},
			value -> value,
			raw -> raw
		);

		assertThat(firstAbsent.value()).isNull();
		assertThat(secondAbsent.value()).isNull();
		assertThat(secondAbsent.hitLayer()).isEqualTo(CacheHitLayer.L4A_CAFFEINE);
		assertThat(absentLoaderCalls.get()).isEqualTo(1);
	}
}
