// ---
// title: settlebook-api/caching/application/CacheTelemetryRecorder
// description: '단일 계층 캐시 폴스루 비율(cache_fallthrough_ratio)·5분 슬라이딩 윈도·제거 원인 3분해·무효화 링 버퍼·Micrometer 계측기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] TwoTierCacheService에서 캐시 오케스트레이션과 관측·계측·경보 로깅 책임을 분리하고,
//   Tier 0 로컬 Caffeine과 Tier 1 중앙 Valkey 단일 계층 모드 모두에서 플릿 합산 가능한
//   cache_fallthrough_ratio(L6 폴스루 비율)와 네임스페이스별 5분 슬라이딩 윈도 통계를 일관되게 기록해야 한다.
// [동작] 네임스페이스별 누적 히트/미스, 5분 슬라이딩 윈도, 단일 비행 병합 카운터, 최근 20건 무효화 링 버퍼,
//   Micrometer(settlebook.cache.requests.total · settlebook.cache.fallthrough.total) 및 분당 1회 저하 WARN을 기록한다.
// [확인] CacheHitRatioHealthEvaluatorTest 및 CachingStrategyIntegrationTest로 검증한다.
// [한계] 최근 무효화 링 버퍼는 프로세스 메모리 내 최근 20건만 보관한다.

package com.settlebook.api.caching.application;

import com.settlebook.api.caching.application.CachingTelemetry.CacheFallthroughSummary;
import com.settlebook.api.caching.application.CachingTelemetry.CacheRuntimeMode;
import com.settlebook.api.caching.application.CachingTelemetry.NamespaceTelemetrySnapshot;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.HealthAssessment;
import com.settlebook.api.caching.domain.CacheHitRatioHealthEvaluator.WindowMetrics;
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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Cohesive telemetry, fleet-aggregatable fallthrough ratio tracking, invalidation ring buffer, and degradation logger.
 */
@Slf4j
final class CacheTelemetryRecorder {

	private static final int MAX_RECENT_SIGNALS = 20;
	private static final double FALLTHROUGH_WARNING_PERCENT = 25.0d;

	private final LocalCacheStore localCacheStore;
	private final CacheRuntimeMode runtimeMode;
	private final String modeTag;
	private final long followerWaitTimeoutMillis;
	private final @Nullable MeterRegistry meterRegistry;
	private final Clock clock;
	private final SlidingWindowCacheTracker slidingWindowTracker;
	private final Map<CacheNamespace, AtomicLong> cumulativeHitCounters = new EnumMap<>(CacheNamespace.class);
	private final Map<CacheNamespace, AtomicLong> cumulativeMissCounters = new EnumMap<>(CacheNamespace.class);
	private final Map<CacheNamespace, AtomicLong> coalescedCounters = new EnumMap<>(CacheNamespace.class);
	private final AtomicLong lastFallthroughAlertMinute = new AtomicLong(-1L);
	private final Deque<CacheInvalidationSignal> recentInvalidationRing = new ArrayDeque<>();
	private final AtomicLong totalInvalidationSignals = new AtomicLong();

	CacheTelemetryRecorder(
		LocalCacheStore localCacheStore,
		CacheRuntimeMode runtimeMode,
		long followerWaitTimeoutMillis,
		@Nullable MeterRegistry meterRegistry,
		Clock clock
	) {
		this.localCacheStore = localCacheStore;
		this.runtimeMode = runtimeMode;
		this.modeTag = runtimeMode.name().toLowerCase(Locale.ROOT);
		this.followerWaitTimeoutMillis = followerWaitTimeoutMillis;
		this.meterRegistry = meterRegistry;
		this.clock = clock;
		this.slidingWindowTracker = new SlidingWindowCacheTracker(clock);
		for (CacheNamespace namespace : CacheNamespace.values()) {
			cumulativeHitCounters.put(namespace, new AtomicLong());
			cumulativeMissCounters.put(namespace, new AtomicLong());
			coalescedCounters.put(namespace, new AtomicLong());
		}
		this.localCacheStore.registerRemovalObserver(this.slidingWindowTracker::recordRemoval);
	}

	void recordLocalHit(CacheNamespace namespace) {
		cumulativeHitCounters.get(namespace).incrementAndGet();
		slidingWindowTracker.recordHit(namespace);
		recordRequestMetric("l4a", "hit", namespace);
	}

	void recordSharedHit(CacheNamespace namespace) {
		cumulativeHitCounters.get(namespace).incrementAndGet();
		slidingWindowTracker.recordHit(namespace);
		recordRequestMetric("l4b", "hit", namespace);
	}

	void recordSharedMiss(CacheNamespace namespace) {
		recordRequestMetric("l4b", "miss", namespace);
	}

	void recordSharedFallback(CacheNamespace namespace) {
		incrementCounter("settlebook.cache.l4b.fallback.total", "namespace", namespace.namespaceKey());
	}

	void recordOversizedBypass(CacheNamespace namespace, String tier) {
		if (meterRegistry != null) {
			meterRegistry.counter(
				"settlebook.cache.oversized.bypass.total",
				"namespace", namespace.namespaceKey(),
				"tier", tier
			).increment();
		}
	}

	void recordCoalescedHit(CacheNamespace namespace) {
		cumulativeHitCounters.get(namespace).incrementAndGet();
		coalescedCounters.get(namespace).incrementAndGet();
		slidingWindowTracker.recordHit(namespace);
		String activeTier = runtimeMode == CacheRuntimeMode.SINGLE_TIER_CENTRAL_VALKEY ? "l4b" : "l4a";
		recordRequestMetric(activeTier, "hit", namespace);
		incrementCounter("settlebook.cache.stampede.coalesced.total", "namespace", namespace.namespaceKey());
	}

	void recordDatabaseMiss(CacheNamespace namespace, boolean valkeyFallback) {
		cumulativeMissCounters.get(namespace).incrementAndGet();
		slidingWindowTracker.recordMiss(namespace);
		String activeTier = runtimeMode == CacheRuntimeMode.SINGLE_TIER_CENTRAL_VALKEY ? "l4b" : "l4a";
		if (runtimeMode == CacheRuntimeMode.SINGLE_TIER_LOCAL_CAFFEINE) {
			recordRequestMetric(activeTier, "miss", namespace);
		}
		recordFallthroughMetric(namespace, valkeyFallback ? "valkey_fallback" : "cache_miss");
		logIfFallthroughElevated();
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

	CacheFallthroughSummary snapshotFallthroughSummary() {
		long totalWindowHits = 0L;
		long totalWindowMisses = 0L;
		long localHeapWeightBytes = 0L;
		for (CacheNamespace namespace : CacheNamespace.values()) {
			WindowMetrics windowMetrics = slidingWindowTracker.snapshot(namespace);
			totalWindowHits += windowMetrics.hitCount();
			totalWindowMisses += windowMetrics.missCount();
			localHeapWeightBytes += localCacheStore.stats(namespace).estimatedWeightBytes();
		}
		long totalWindowRequests = totalWindowHits + totalWindowMisses;
		double fallthroughRatioPercent = totalWindowRequests == 0L
			? 0.0d
			: Math.round(((double) totalWindowMisses / (double) totalWindowRequests) * 10_000.0d) / 100.0d;
		return new CacheFallthroughSummary(
			runtimeMode,
			fallthroughRatioPercent,
			totalWindowMisses,
			totalWindowRequests,
			localHeapWeightBytes,
			CacheNamespace.TOTAL_LOCAL_HEAP_WEIGHT_CAP_BYTES,
			CacheNamespace.MAX_SINGLE_ENTRY_BYTES,
			followerWaitTimeoutMillis
		);
	}

	void resetForTesting() {
		slidingWindowTracker.resetAll();
		for (CacheNamespace namespace : CacheNamespace.values()) {
			cumulativeHitCounters.get(namespace).set(0L);
			cumulativeMissCounters.get(namespace).set(0L);
		}
	}

	private NamespaceTelemetrySnapshot snapshotNamespace(CacheNamespace namespace) {
		LocalCacheStats localStats = localCacheStore.stats(namespace);
		HealthAssessment assessment = CacheHitRatioHealthEvaluator.evaluate(
			namespace,
			slidingWindowTracker.snapshot(namespace)
		);
		long cumulativeHits = cumulativeHitCounters.get(namespace).get();
		long cumulativeMisses = cumulativeMissCounters.get(namespace).get();
		long cumulativeTotal = cumulativeHits + cumulativeMisses;
		double cumulativeHitRate = cumulativeTotal == 0L
			? 0.0d
			: Math.round(((double) cumulativeHits / (double) cumulativeTotal) * 10_000.0d) / 100.0d;
		return new NamespaceTelemetrySnapshot(
			namespace,
			localStats.estimatedSize(),
			cumulativeHits,
			cumulativeMisses,
			cumulativeHitRate,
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

	private void logIfFallthroughElevated() {
		CacheFallthroughSummary summary = snapshotFallthroughSummary();
		if (summary.windowRequestCount() < CacheHitRatioHealthEvaluator.MIN_WINDOW_REQUESTS_FOR_EVALUATION
			|| summary.fallthroughRatioPercent() <= FALLTHROUGH_WARNING_PERCENT) {
			return;
		}
		long currentMinute = clock.instant().getEpochSecond() / 60L;
		if (lastFallthroughAlertMinute.getAndSet(currentMinute) != currentMinute) {
			log.warn(
				"Cache fallthrough ratio elevated: mode={} fallthroughRatio={}% fallthroughs={} requests={}",
				runtimeMode.name(),
				summary.fallthroughRatioPercent(),
				summary.windowFallthroughCount(),
				summary.windowRequestCount()
			);
			incrementCounter("settlebook.cache.fallthrough.degraded.total", "mode", modeTag);
		}
	}

	private void recordRequestMetric(String tier, String outcome, CacheNamespace namespace) {
		if (meterRegistry != null) {
			meterRegistry.counter(
				"settlebook.cache.requests.total",
				"mode", modeTag,
				"tier", tier,
				"result", outcome,
				"namespace", namespace.namespaceKey()
			).increment();
		}
	}

	private void recordFallthroughMetric(CacheNamespace namespace, String reason) {
		if (meterRegistry != null) {
			meterRegistry.counter(
				"settlebook.cache.fallthrough.total",
				"mode", modeTag,
				"namespace", namespace.namespaceKey(),
				"reason", reason
			).increment();
		}
	}

	private void incrementCounter(String metricName, String tagKey, String tagValue) {
		if (meterRegistry != null) {
			meterRegistry.counter(metricName, tagKey, tagValue).increment();
		}
	}
}
