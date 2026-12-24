// ---
// title: settlebook-api/caching/infra/ValkeySharedKeyValueCacheAdapter
// description: 'Lettuce RESP3 기반 L4b Valkey/Redis 공유 캐시·MGET 배치 풀링·50ms 타임아웃·Resilience4j 회로 차단기·Key-Only Pub/Sub 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 다중 인스턴스 스케일아웃(Tier 1 Memorystore for Valkey) 및 Testcontainers 실증 환경에서
//   L4b 공유 캐시 조회(1~3ms), 키 목록 MGET 배치 풀링, Key-Only 무효화 전파, 그리고 장애 시 L6 자동 폴백이 필요하다.
// [동작] Lettuce RedisClient로 50ms 명령 타임아웃과 Resilience4j 회로 차단기를 강제하며,
//   별도 Pub/Sub 연결로 페이로드 0바이트 무효화 키만 발행·구독한다. 장애 시 예외를 삼키고 L6로 Fail-Open한다.
// [확인] CachingStrategyIntegrationTest(Testcontainers valkey/valkey:8-alpine 2인스턴스 실측 및 장애 폴백)로 검증한다.
// [한계] Tier 0($0 서버리스)에서는 settlebook.cache.l2.provider=none으로 비활성화한다.

package com.settlebook.api.caching.infra;

import com.settlebook.api.caching.domain.CacheInvalidationSignal;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.lettuce.core.KeyValue;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;

/**
 * Lettuce-backed Valkey/Redis L4b shared cache and key-only invalidation adapter with 50ms timeout and circuit breaker.
 */
@Slf4j
public final class ValkeySharedKeyValueCacheAdapter implements SharedKeyValueCachePort, AutoCloseable {

	private final RedisClient redisClient;
	private final String invalidationChannel;
	private final CircuitBreaker circuitBreaker;
	private final List<Consumer<CacheInvalidationSignal>> invalidationListeners = new CopyOnWriteArrayList<>();
	private volatile StatefulRedisConnection<String, String> dataConnection;
	private volatile StatefulRedisPubSubConnection<String, String> pubSubConnection;

	public ValkeySharedKeyValueCacheAdapter(String redisUriString, long commandTimeoutMillis, String invalidationChannel) {
		long clampedTimeoutMillis = Math.clamp(commandTimeoutMillis, 10L, 500L);
		RedisURI redisUri = RedisURI.create(redisUriString);
		redisUri.setTimeout(Duration.ofMillis(clampedTimeoutMillis));
		this.redisClient = RedisClient.create(redisUri);
		this.invalidationChannel = invalidationChannel;
		this.circuitBreaker = CircuitBreaker.of("valkeyCache", CircuitBreakerConfig.custom()
			.slidingWindowSize(6)
			.failureRateThreshold(50.0f)
			.waitDurationInOpenState(Duration.ofSeconds(15))
			.permittedNumberOfCallsInHalfOpenState(2)
			.build());
		connectInitialChannels();
	}

	private void connectInitialChannels() {
		try {
			this.dataConnection = redisClient.connect();
			this.pubSubConnection = redisClient.connectPubSub();
			this.pubSubConnection.addListener(new RedisPubSubAdapter<>() {
				@Override
				public void message(String channel, String message) {
					dispatchWireSignal(channel, message);
				}
			});
			this.pubSubConnection.sync().subscribe(invalidationChannel);
		} catch (RuntimeException connectError) {
			log.warn("Valkey L4b initial connection deferred (fail-open to L6): {}", connectError.getMessage());
		}
	}

	private void dispatchWireSignal(String channel, String wireMessage) {
		if (!invalidationChannel.equals(channel)) {
			return;
		}
		try {
			CacheInvalidationSignal signal = CacheInvalidationSignal.fromWireMessage(wireMessage, "valkey-pubsub");
			for (Consumer<CacheInvalidationSignal> listener : invalidationListeners) {
				listener.accept(signal);
			}
		} catch (RuntimeException parseError) {
			log.warn("Ignored malformed key-only invalidation signal: {}", parseError.getMessage());
		}
	}

	@Override
	public String providerName() {
		return "valkey-lettuce-resp3 (L4b shared VPC + key-only Pub/Sub)";
	}

	@Override
	public boolean isEnabled() {
		return true;
	}

	@Override
	public boolean isHealthy() {
		return circuitBreaker.getState() != CircuitBreaker.State.OPEN
			&& dataConnection != null
			&& dataConnection.isOpen();
	}

	@Override
	public Optional<String> get(String cacheKey) {
		return circuitBreaker.executeSupplier(() -> {
			StatefulRedisConnection<String, String> connection = requireOpenDataConnection();
			return Optional.ofNullable(connection.sync().get(cacheKey));
		});
	}

	@Override
	public Map<String, String> getBatch(List<String> cacheKeys) {
		if (cacheKeys == null || cacheKeys.isEmpty()) {
			return Map.of();
		}
		return circuitBreaker.executeSupplier(() -> {
			StatefulRedisConnection<String, String> connection = requireOpenDataConnection();
			String[] keyArray = cacheKeys.toArray(String[]::new);
			List<KeyValue<String, String>> rawValues = connection.sync().mget(keyArray);
			Map<String, String> matchedValues = new LinkedHashMap<>();
			for (KeyValue<String, String> entry : rawValues) {
				if (entry.hasValue()) {
					matchedValues.put(entry.getKey(), entry.getValue());
				}
			}
			return matchedValues;
		});
	}

	@Override
	public void put(String cacheKey, String serializedValue, Duration ttl) {
		try {
			circuitBreaker.executeRunnable(() -> {
				StatefulRedisConnection<String, String> connection = requireOpenDataConnection();
				long ttlMillis = Math.max(500L, ttl.toMillis());
				connection.sync().psetex(cacheKey, ttlMillis, serializedValue);
			});
		} catch (RuntimeException writeError) {
			log.debug("Skipped L4b Valkey put due to fail-open guard: {}", writeError.getMessage());
		}
	}

	@Override
	public void delete(String cacheKey) {
		try {
			circuitBreaker.executeRunnable(() -> {
				StatefulRedisConnection<String, String> connection = requireOpenDataConnection();
				connection.sync().del(cacheKey);
			});
		} catch (RuntimeException deleteError) {
			log.debug("Skipped L4b Valkey delete due to fail-open guard: {}", deleteError.getMessage());
		}
	}

	@Override
	public void publishInvalidationKey(CacheInvalidationSignal signal) {
		try {
			circuitBreaker.executeRunnable(() -> {
				StatefulRedisConnection<String, String> connection = requireOpenDataConnection();
				connection.sync().publish(invalidationChannel, signal.toWireMessage());
			});
		} catch (RuntimeException publishError) {
			log.warn("Failed to publish key-only invalidation signal to Valkey: {}", publishError.getMessage());
		}
	}

	@Override
	public void subscribeInvalidations(Consumer<CacheInvalidationSignal> listener) {
		if (listener != null) {
			invalidationListeners.add(listener);
		}
	}

	private StatefulRedisConnection<String, String> requireOpenDataConnection() {
		StatefulRedisConnection<String, String> current = dataConnection;
		if (current != null && current.isOpen()) {
			return current;
		}
		StatefulRedisConnection<String, String> reconnected = redisClient.connect();
		this.dataConnection = reconnected;
		return reconnected;
	}

	@Override
	public void close() {
		closeQuietly(pubSubConnection);
		closeQuietly(dataConnection);
		redisClient.shutdown();
	}

	private static void closeQuietly(AutoCloseable closeable) {
		if (closeable == null) {
			return;
		}
		try {
			closeable.close();
		} catch (Exception ignored) {
			// Best-effort cleanup during shutdown.
		}
	}
}
