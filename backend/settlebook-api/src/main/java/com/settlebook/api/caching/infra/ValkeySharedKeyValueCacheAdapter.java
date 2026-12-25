// ---
// title: settlebook-api/caching/infra/ValkeySharedKeyValueCacheAdapter
// description: 'Lettuce RESP3 기반 L4b Valkey 공유 캐시·MGET·O(1) 네임스페이스 세대 무효화·50ms 타임아웃·회로 차단기·자동 복구 Pub/Sub 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 다중 인스턴스 스케일아웃(Tier 1 Memorystore for Valkey) 및 Testcontainers 실증 환경에서
//   L4b 공유 캐시 조회(1~3ms), O(1) 세대(generation) 와일드카드 무효화, 기동 장애 이후 Pub/Sub 자동 복구,
//   그리고 장애 시 L6 자동 폴백이 필요하다.
// [동작] 동기화된 연결 복구 락으로 dataConnection과 pubSubConnection을 누수 없이 재연결·재구독하고,
//   50ms 명령 타임아웃·Resilience4j 회로 차단기 하에 GET/MGET/PSETEX/DEL/INCR/PUBLISH를 실행한다.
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
import io.lettuce.core.ScriptOutputType;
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
 * Lettuce-backed Valkey/Redis L4b shared cache and key-only invalidation adapter with 50ms timeout,
 * O(1) generation-versioned invalidation, synchronized connection recovery, and circuit breaker.
 */
@Slf4j
public final class ValkeySharedKeyValueCacheAdapter implements SharedKeyValueCachePort, AutoCloseable {

	private static final String ATOMIC_ADVANCE_GENERATION_LUA =
		"local current = tonumber(redis.call('GET', KEYS[1]) or '0') "
			+ "local floorValue = tonumber(ARGV[1]) "
			+ "local nextValue = current + 1 "
			+ "if nextValue < floorValue then nextValue = floorValue end "
			+ "redis.call('SET', KEYS[1], tostring(nextValue)) "
			+ "return nextValue";

	private final RedisClient redisClient;
	private final String invalidationChannel;
	private final CircuitBreaker circuitBreaker;
	private final Object connectionLock = new Object();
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

	private StatefulRedisConnection<String, String> ensureDataConnected() {
		if (dataConnection != null && dataConnection.isOpen()) {
			return dataConnection;
		}
		synchronized (connectionLock) {
			ensureDataConnectionLocked();
			if (!invalidationListeners.isEmpty()) {
				ensurePubSubConnectionLocked();
			}
			return dataConnection;
		}
	}

	private void connectInitialChannels() {
		try {
			ensureDataConnected();
		} catch (RuntimeException connectError) {
			log.warn("Valkey L4b initial connection deferred (fail-open to L6): {}", connectError.getMessage());
		}
	}

	private void ensureDataConnectionLocked() {
		if (dataConnection == null || !dataConnection.isOpen()) {
			closeQuietly(dataConnection);
			dataConnection = redisClient.connect();
		}
	}

	private void ensurePubSubConnectionLocked() {
		if (pubSubConnection == null || !pubSubConnection.isOpen()) {
			reconnectPubSubLocked();
		}
	}

	private void reconnectPubSubLocked() {
		closeQuietly(pubSubConnection);
		StatefulRedisPubSubConnection<String, String> freshPubSub = redisClient.connectPubSub();
		freshPubSub.addListener(new RedisPubSubAdapter<>() {
			@Override
			public void message(String channel, String message) {
				dispatchWireSignal(channel, message);
			}
		});
		freshPubSub.sync().subscribe(invalidationChannel);
		pubSubConnection = freshPubSub;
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
		return "valkey-lettuce-resp3 (Single-Tier Central Valkey + O(1) Generation)";
	}

	@Override
	public boolean isEnabled() {
		return true;
	}

	@Override
	public boolean isHealthy() {
		boolean dataHealthy = circuitBreaker.getState() != CircuitBreaker.State.OPEN
			&& dataConnection != null
			&& dataConnection.isOpen();
		if (!dataHealthy) {
			return false;
		}
		return invalidationListeners.isEmpty()
			|| (pubSubConnection != null && pubSubConnection.isOpen());
	}

	@Override
	public Optional<String> get(String cacheKey) {
		return circuitBreaker.executeSupplier(() -> {
			StatefulRedisConnection<String, String> connection = ensureDataConnected();
			return Optional.ofNullable(connection.sync().get(cacheKey));
		});
	}

	@Override
	public Map<String, String> getBatch(List<String> cacheKeys) {
		if (cacheKeys == null || cacheKeys.isEmpty()) {
			return Map.of();
		}
		return circuitBreaker.executeSupplier(() -> {
			StatefulRedisConnection<String, String> connection = ensureDataConnected();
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
				StatefulRedisConnection<String, String> connection = ensureDataConnected();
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
				StatefulRedisConnection<String, String> connection = ensureDataConnected();
				connection.sync().del(cacheKey);
			});
		} catch (RuntimeException deleteError) {
			log.debug("Skipped L4b Valkey delete due to fail-open guard: {}", deleteError.getMessage());
		}
	}

	@Override
	public long currentGeneration(String generationKey) {
		return circuitBreaker.executeSupplier(() -> {
			StatefulRedisConnection<String, String> connection = ensureDataConnected();
			String raw = connection.sync().get(generationKey);
			return raw == null ? 0L : Long.parseLong(raw);
		});
	}

	@Override
	public long advanceGeneration(String generationKey, long minimumGeneration) {
		long safeFloor = Math.max(1L, minimumGeneration);
		try {
			return circuitBreaker.executeSupplier(() -> {
				StatefulRedisConnection<String, String> connection = ensureDataConnected();
				Long nextGeneration = connection.sync().eval(
					ATOMIC_ADVANCE_GENERATION_LUA,
					ScriptOutputType.INTEGER,
					new String[] {generationKey},
					Long.toString(safeFloor)
				);
				return nextGeneration == null ? safeFloor : nextGeneration;
			});
		} catch (RuntimeException generationError) {
			log.warn("Skipped L4b Valkey generation advance due to fail-open guard: {}", generationError.getMessage());
			return safeFloor;
		}
	}

	@Override
	public void publishInvalidationKey(CacheInvalidationSignal signal) {
		try {
			circuitBreaker.executeRunnable(() -> {
				StatefulRedisConnection<String, String> connection = ensureDataConnected();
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
			synchronized (connectionLock) {
				try {
					ensurePubSubConnectionLocked();
				} catch (RuntimeException subscribeError) {
					log.warn("Deferred Valkey Pub/Sub subscription: {}", subscribeError.getMessage());
				}
			}
		}
	}

	@Override
	public void close() {
		synchronized (connectionLock) {
			closeQuietly(pubSubConnection);
			closeQuietly(dataConnection);
			pubSubConnection = null;
			dataConnection = null;
		}
		redisClient.shutdown();
	}

	private static void closeQuietly(AutoCloseable closeable) {
		if (closeable == null) {
			return;
		}
		try {
			closeable.close();
		} catch (Exception ignored) {
			// Best-effort cleanup during shutdown or reconnect.
		}
	}
}
