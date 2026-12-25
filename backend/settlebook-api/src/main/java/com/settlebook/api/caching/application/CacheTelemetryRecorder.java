// ---
// title: settlebook-api/caching/application/CacheTelemetryRecorder
// description: '캐시 적중률 5분 슬라이딩 윈도·제거 원인 3분해·무효화 링 버퍼·Micrometer 계측 및 분당 1회 저하 WARN 로거'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] TwoTierCacheService에서 캐시 오케스트레이션과 관측·계측·경보 로깅 책임을 분리해
//   파일 크기와 인지 부하를 Checkstyle 기준(<=480줄·CC<=7) 이내로 유지해야 한다.
// [동작] SlidingWindowCacheTracker, 단일 비행 병합 카운터, 최근 20건 Key-Only 무효화 링 버퍼,
//   Micrometer 카운터 및 네임스페이스별 분당 1회 저하 WARN 로그를 일관되게 기록·스냅샷한다.
// [확인] CacheHitRatioHealthEvaluatorTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 최근 무효화 링 버퍼는 프로세스 메모리 내 최근 20건만 보관한다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.application.CachingTelemetry.NamespaceTelemetrySnapshot;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.HealthAssessment;
import com.settlebook.api.caching.domain.CacheInvalidationSignal;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.LocalCacheStore;
import com.settlebook.api.caching.domain.LocalCacheStore.LocalCacheStats;
import com.settlebook.api.caching.domain.SlidingWindowCacheTracker;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Cohesive telemetry, sliding-window hit-ratio tracking, invalidation ring buffer, and rate-limited degradation logger.
 */
@Slf4j
final class CacheTelemetryRecorder {

	private static final int MAX_RECENT_SIGNALS = 20;

	private final LocalCacheStore localCacheStore;
	private final @Nullable MeterRegistry meterRegistry;
	private final Clock clock;
	private final SlidingWindowCacheTracker slidingWindowTracker;
	private final Map<CacheNamespace, AtomicLong> coalescedCounters = new EnumMap<>(CacheNamespace.class);
	private final Map<CacheNamespace, AtomicLong> lastDegradedAlertMinute = new EnumMap<>(CacheNamespace.class);
	private final Deque<CacheInvalidationSignal> recentInvalidationRing = new ArrayDeque<>();
	private final AtomicLong totalInvalidationSignals = new AtomicLong();

	CacheTelemetryRecorder(
		LocalCacheStore localCacheStore,
		@Nullable MeterRegistry meterRegistry,
		Clock clock
	) {
		this.localCacheStore = localCacheStore;
		this.meterRegistry = meterRegistry;
		this.clock = clock;
		this.slidingWindowTracker = new SlidingWindowCacheTracker(clock);
		for (CacheNamespace namespace : CacheNamespace.values()) {
			coalescedCounters.put(namespace, new AtomicLong());
			lastDegradedAlertMinute.put(namespace, new AtomicLong(-1L));
		}
		this.localCacheStore.registerRemovalObserver(this.slidingWindowTracker::recordRemoval);
	}

	void recordLocalHit(CacheNamespace namespace) {
		slidingWindowTracker.recordHit(namespace);
		recordRequestMetric("l4a", "hit", namespace);
	}

	void recordSharedHit(CacheNamespace namespace) {
		slidingWindowTracker.recordHit(namespace);
		recordRequestMetric("l4b", "hit", namespace);
	}

	void recordSharedMiss(CacheNamespace namespace) {
		recordRequestMetric("l4b", "miss", namespace);
	}

	void recordSharedFallback(CacheNamespace namespace) {
		incrementCounter("settlebook.cache.l4b.fallback.total", "namespace", namespace.namespaceKey());
	}

	void recordCoalescedHit(CacheNamespace namespace) {
		coalescedCounters.get(namespace).incrementAndGet();
		slidingWindowTracker.recordHit(namespace);
		incrementCounter("settlebook.cache.stampede.coalesced.total", "namespace", namespace.namespaceKey());
	}

	void recordDatabaseMiss(CacheNamespace namespace) {
		slidingWindowTracker.recordMiss(namespace);
		recordRequestMetric("l4a", "miss", namespace);
		logIfHitRatioDegraded(namespace);
	}

	void recordExpiredRemoval(CacheNamespace namespace) {
		slidingWindowTracker.recordRemoval(namespace, LocalCacheStore.RemovalCategory.EXPIRED);
	}

	void recordInvalidationSignal(CacheInvalidationSignal signal) {
		synchronized (recentInvalidationRing) {
			if (recentInvalidationRing.size() >= MAX_RECENT_SIGNALS) {
				recentInvalidationRing.removeLast();
			}
			recentInvalidationRing.addFirst(signal);
		}
		totalInvalidationSignals.incrementAndGet();
		incrementCounter("settlebook.cache.invalidation.signals.total", "channel", signal.channel());
	}

	long totalInvalidationSignalCount() {
		return totalInvalidationSignals.get();
	}

	List<CacheInvalidationSignal> recentInvalidationSignals() {
		synchronized (recentInvalidationRing) {
			return List.copyOf(recentInvalidationRing);
		}
	}

	List<NamespaceTelemetrySnapshot> snapshotAllNamespaces() {
		return Arrays.stream(CacheNamespace.values()).map(this::snapshotNamespace).toList();
	}

	void resetForTesting() {
		slidingWindowTracker.resetAll();
	}

	private NamespaceTelemetrySnapshot snapshotNamespace(CacheNamespace namespace) {
		LocalCacheStats localStats = localCacheStore.stats(namespace);
		HealthAssessment assessment = CacheHitRatioHealthEvaluator.evaluate(
			namespace,
			slidingWindowTracker.snapshot(namespace)
		);
		return new NamespaceTelemetrySnapshot(
			namespace,
			localStats.estimatedSize(),
			localStats.hitCount(),
			localStats.missCount(),
			localStats.hitRatePercent(),
			assessment.windowHitRatePercent(),
			assessment.windowRequestCount(),
			assessment.targetHitRatePercent(),
			localStats.evictionCount(),
			localStats.expiredRemovalCount(),
			localStats.sizeEvictionCount(),
			localStats.explicitInvalidationCount(),
			coalescedCounters.get(namespace).get(),
			namespace.baseTtlSeconds(),
			namespace.maxEntries(),
			namespace.isImmutableSnapshot(),
			assessment.status(),
			assessment.recommendedAction()
		);
	}

	private void logIfHitRatioDegraded(CacheNamespace namespace) {
		HealthAssessment assessment = CacheHitRatioHealthEvaluator.evaluate(
			namespace,
			slidingWindowTracker.snapshot(namespace)
		);
		if (!assessment.status().isDegraded()) {
			return;
		}
		long currentMinute = clock.instant().getEpochSecond() / 60L;
		AtomicLong lastLogged = lastDegradedAlertMinute.get(namespace);
		if (lastLogged.getAndSet(currentMinute) != currentMinute) {
			log.warn(
				"Cache hit ratio degraded: namespace={} status={} windowHitRate={}% target={}% windowRequests={} action={}",
				namespace.namespaceKey(),
				assessment.status().name(),
				assessment.windowHitRatePercent(),
				assessment.targetHitRatePercent(),
				assessment.windowRequestCount(),
				assessment.recommendedAction()
			);
			incrementCounter("settlebook.cache.hitratio.degraded.total", "namespace", namespace.namespaceKey());
		}
	}

	private void recordRequestMetric(String tier, String outcome, CacheNamespace namespace) {
		if (meterRegistry != null) {
			meterRegistry.counter(
				"settlebook.cache.requests.total", "tier", tier, "result", outcome, "namespace", namespace.namespaceKey()
			).increment();
		}
	}

	private void incrementCounter(String metricName, String tagKey, String tagValue) {
		if (meterRegistry != null) {
			meterRegistry.counter(metricName, tagKey, tagValue).increment();
		}
	}
}
