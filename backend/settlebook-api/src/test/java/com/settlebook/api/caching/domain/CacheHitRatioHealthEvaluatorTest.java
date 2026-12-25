// ---
// title: settlebook-api/test/caching/domain/CacheHitRatioHealthEvaluatorTest
// description: '5분 슬라이딩 윈도 적중률 버킷 만료, 6단계 건강 판정(LOW_VOLUME/HEALTHY/DEGRADED_*) 및 Caffeine 제거 원인 3분해 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 누적 카운터 착시를 막는 5분 슬라이딩 윈도 롤오버, 최소 50건 오경보 억제, 4종 저하 원인 분류,
//   그리고 CaffeineLocalCacheStore의 EXPIRED/SIZE/EXPLICIT 동기 카운터 정확도를 밀리초 단위로 고정 검증해야 한다.
// [동작] 가변 Clock으로 6분 경과 시 과거 히트 소거를 확인하고, 6개 HealthStatus 분기와 Caffeine 제거 원인 카운터를 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests "*CacheHitRatioHealthEvaluatorTest*"
// [한계] 실제 HTTP 응답 및 Cloud Monitoring 로그 수집은 CachingStrategyIntegrationTest와 Terraform 테스트가 보완한다.

package com.settlebook.api.caching.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.HealthAssessment;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.HealthStatus;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.WindowMetrics;
import com.settlebook.api.caching.domain.LocalCacheStore.LocalCacheEntry;
import com.settlebook.api.caching.domain.LocalCacheStore.LocalCacheStats;
import com.settlebook.api.caching.infra.CaffeineLocalCacheStore;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class CacheHitRatioHealthEvaluatorTest {

	@Test
	void evaluatesAllSixHealthStatesDeterministically() {
		HealthAssessment lowVolume = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT,
			new WindowMetrics(10, 39, 0, 0, 0)
		);
		assertThat(lowVolume.status()).isEqualTo(HealthStatus.LOW_VOLUME);
		assertThat(lowVolume.status().isDegraded()).isFalse();

		HealthAssessment healthy = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT,
			new WindowMetrics(92, 8, 2, 0, 0)
		);
		assertThat(healthy.status()).isEqualTo(HealthStatus.HEALTHY);
		assertThat(healthy.windowHitRatePercent()).isEqualTo(92.0d);

		HealthAssessment capacityThrash = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.RULE_VERSION_SNAPSHOT,
			new WindowMetrics(30, 70, 5, 45, 2)
		);
		assertThat(capacityThrash.status()).isEqualTo(HealthStatus.DEGRADED_CAPACITY_THRASH);
		assertThat(capacityThrash.status().isDegraded()).isTrue();

		HealthAssessment invalidationChurn = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.TENANT_UI_PROFILE,
			new WindowMetrics(20, 80, 4, 0, 60)
		);
		assertThat(invalidationChurn.status()).isEqualTo(HealthStatus.DEGRADED_INVALIDATION_CHURN);

		HealthAssessment ttlExpiry = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.TENANT_UI_PROFILE,
			new WindowMetrics(25, 75, 40, 0, 2)
		);
		assertThat(ttlExpiry.status()).isEqualTo(HealthStatus.DEGRADED_TTL_EXPIRY);

		HealthAssessment coldOrCardinality = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.CLOSED_MONTH_SUMMARY,
			new WindowMetrics(10, 90, 0, 0, 0)
		);
		assertThat(coldOrCardinality.status()).isEqualTo(HealthStatus.DEGRADED_COLD_OR_HIGH_CARDINALITY);

		// Proportional thresholds prevent single removal from overriding true root cause
		HealthAssessment singleSizeNoiseDoesNotOverrideCold = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.CLOSED_MONTH_SUMMARY,
			new WindowMetrics(0, 10_000, 0, 1, 0)
		);
		assertThat(singleSizeNoiseDoesNotOverrideCold.status())
			.isEqualTo(HealthStatus.DEGRADED_COLD_OR_HIGH_CARDINALITY);

		HealthAssessment dominantInvalidationBeatsOneExpiry = CacheHitRatioHealthEvaluator.evaluate(
			CacheNamespace.TENANT_UI_PROFILE,
			new WindowMetrics(50, 50, 1, 0, 45)
		);
		assertThat(dominantInvalidationBeatsOneExpiry.status())
			.isEqualTo(HealthStatus.DEGRADED_INVALIDATION_CHURN);
	}

	@Test
	void slidingWindowDropsOldMinutesAfterFiveMinutesToEliminateCumulativeBlindness() {
		MutableClock mutableClock = new MutableClock(Instant.parse("2026-12-25T05:00:00Z"));
		SlidingWindowCacheTracker tracker = new SlidingWindowCacheTracker(mutableClock);

		for (int index = 0; index < 100; index++) {
			tracker.recordHit(CacheNamespace.RULE_VERSION_SNAPSHOT);
		}
		assertThat(tracker.snapshot(CacheNamespace.RULE_VERSION_SNAPSHOT).hitRatePercent()).isEqualTo(100.0d);

		// Advance 6 minutes -> old 100 hits fall out of the 5-minute sliding window
		mutableClock.advance(Duration.ofMinutes(6));
		for (int index = 0; index < 60; index++) {
			tracker.recordMiss(CacheNamespace.RULE_VERSION_SNAPSHOT);
		}
		for (int index = 0; index < 20; index++) {
			tracker.recordRemoval(CacheNamespace.RULE_VERSION_SNAPSHOT, LocalCacheStore.RemovalCategory.EXPIRED);
		}

		WindowMetrics metrics = tracker.snapshot(CacheNamespace.RULE_VERSION_SNAPSHOT);
		assertThat(metrics.hitCount()).isZero();
		assertThat(metrics.missCount()).isEqualTo(60L);
		assertThat(metrics.hitRatePercent()).isZero();
		assertThat(CacheHitRatioHealthEvaluator.evaluate(CacheNamespace.RULE_VERSION_SNAPSHOT, metrics).status())
			.isEqualTo(HealthStatus.DEGRADED_TTL_EXPIRY);
	}

	@Test
	void caffeineStoreSeparatesExplicitInvalidationsAndMicrometerEvictionCauses() {
		SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
		CaffeineLocalCacheStore store = new CaffeineLocalCacheStore(meterRegistry);
		long futureExpiry = System.nanoTime() + Duration.ofMinutes(5).toNanos();

		store.put(CacheNamespace.TENANT_UI_PROFILE, "k1", new LocalCacheEntry("v1", true, 1L, futureExpiry));
		store.put(CacheNamespace.TENANT_UI_PROFILE, "k2", new LocalCacheEntry("v2", true, 1L, futureExpiry));
		store.invalidate(CacheNamespace.TENANT_UI_PROFILE, "k1");

		LocalCacheStats stats = store.stats(CacheNamespace.TENANT_UI_PROFILE);
		assertThat(stats.explicitInvalidationCount()).isEqualTo(1L);
		assertThat(stats.sizeEvictionCount()).isZero();
		assertThat(meterRegistry.counter(
			"settlebook.cache.evictions.total",
			"namespace", "tenant_ui_profile",
			"cause", "explicit"
		).count()).isEqualTo(1.0d);
	}

	@Test
	void caffeineStoreEnforcesByteWeightCapAndSkipsEntriesExceedingSingleEntryLimit() {
		SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
		CaffeineLocalCacheStore store = new CaffeineLocalCacheStore(
			meterRegistry,
			Map.of(CacheNamespace.CLOSED_MONTH_SUMMARY, 2_048L),
			1_024
		);
		long futureExpiry = System.nanoTime() + Duration.ofMinutes(5).toNanos();

		// 1. Oversized single entry (> 1,024 bytes) MUST be bypassed rather than evicting healthy entries
		store.put(
			CacheNamespace.CLOSED_MONTH_SUMMARY,
			"oversized-key",
			new LocalCacheEntry("x".repeat(2_000), true, 1L, futureExpiry, 2_000)
		);
		assertThat(store.getIfPresent(CacheNamespace.CLOSED_MONTH_SUMMARY, "oversized-key")).isNull();
		LocalCacheStats afterBypassStats = store.stats(CacheNamespace.CLOSED_MONTH_SUMMARY);
		assertThat(afterBypassStats.oversizedBypassCount()).isEqualTo(1L);
		assertThat(meterRegistry.counter(
			"settlebook.cache.oversized.bypass.total",
			"namespace", "closed_month_summary",
			"tier", "l4a"
		).count()).isEqualTo(1.0d);

		// 2. Weight-bounded insertions trigger SIZE eviction strictly below the 2,048-byte ceiling
		for (int index = 0; index < 8; index++) {
			store.put(
				CacheNamespace.CLOSED_MONTH_SUMMARY,
				"month-" + index,
				new LocalCacheEntry("payload-" + index, true, 1L, futureExpiry, 700)
			);
		}
		LocalCacheStats afterWeightStats = store.stats(CacheNamespace.CLOSED_MONTH_SUMMARY);
		assertThat(afterWeightStats.estimatedWeightBytes()).isLessThanOrEqualTo(2_048L);
		assertThat(afterWeightStats.sizeEvictionCount()).isGreaterThan(0L);
	}

	private static final class MutableClock extends Clock {
		private final AtomicReference<Instant> currentInstant;

		private MutableClock(Instant initialInstant) {
			this.currentInstant = new AtomicReference<>(initialInstant);
		}

		private void advance(Duration duration) {
			currentInstant.updateAndGet(instant -> instant.plus(duration));
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return currentInstant.get();
		}
	}
}
