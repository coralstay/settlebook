// ---
// title: settlebook-api/caching/infra/ValkeySharedKeyValueCacheAdapter
// description: 'Lettuce RESP3 기반 단일·클러스터 Valkey 8 공유 캐시, 사설 CA TLS, 조건부 세대 적재 및 락 호송 차단 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] Tier 1(단일)/Tier 2(CLUSTER) Memorystore for Valkey에서 사설 CA TLS 신뢰, MOVED/CROSSSLOT 차단,
//   150ms 기본 커맨드 타임아웃·유계 연결 타임아웃·락 호송(Lock Convoy) 방지, 세대 일치 조건부 쓰기로 재기동 오염을 막아야 한다.
// [동작] ValkeyClientFactory로 단일/클러스터 클라이언트와 사설 CA TLS를 구성하고, ReentrantLock tryLock으로
//   재연결 직렬화 대기 폭발을 차단하며, 슬롯별 MGET과 Lua EVAL로 원자 세대 전진·조건부 PSETEX(putIfGenerationMatches)를 수행한다.
// [확인] CachingStrategyIntegrationTest 및 RuntimeResilienceAndValkeyHardeningIntegrationTest로 검증한다.
// [한계] 장애 시 Fail-Open으로 L6 PostgreSQL에 폴백하며, 세대 전진 실패 시 OptionalLong.empty()를 반환해 상위 계층이 복구 시 재동기화한다.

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
import io.lettuce.core.api.sync.RedisKeyCommands;
import io.lettuce.core.api.sync.RedisScriptingCommands;
import io.lettuce.core.api.sync.RedisStringCommands;
import io.lettuce.core.cluster.RedisClusterClient;
import io.lettuce.core.cluster.SlotHash;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Lettuce RESP3 adapter supporting standalone and cluster Valkey 8 with private-CA TLS,
 * bounded reconnect locking, atomic Lua generation bumps, and conditional generation-checked puts.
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

	private static final String CONDITIONAL_PUT_IF_GENERATION_MATCHES_LUA =
		"local current = tonumber(redis.call('GET', KEYS[1]) or '0') "
			+ "if current ~= tonumber(ARGV[1]) then return 0 end "
			+ "redis.call('PSETEX', KEYS[2], tonumber(ARGV[2]), ARGV[3]) "
			+ "return 1";

	private final boolean clusterMode;
	private final long clampedTimeoutMillis;
	private final @Nullable RedisClient standaloneClient;
	private final @Nullable RedisClusterClient clusterClient;
	private final String invalidationChannel;
	private final CircuitBreaker circuitBreaker;
	private final ReentrantLock connectionLock = new ReentrantLock();
	private final List<Consumer<CacheInvalidationSignal>> invalidationListeners = new CopyOnWriteArrayList<>();
	private volatile @Nullable StatefulRedisConnection<String, String> standaloneDataConnection;
	private volatile @Nullable StatefulRedisClusterConnection<String, String> clusterDataConnection;
	private volatile @Nullable StatefulRedisPubSubConnection<String, String> pubSubConnection;

	public ValkeySharedKeyValueCacheAdapter(String redisUriString, long commandTimeoutMillis, String invalidationChannel) {
		this(redisUriString, commandTimeoutMillis, invalidationChannel, false, null);
	}

	public ValkeySharedKeyValueCacheAdapter(
		String redisUriString,
		long commandTimeoutMillis,
		String invalidationChannel,
		boolean clusterMode,
		@Nullable String caCertPem
	) {
		this.clusterMode = clusterMode;
		this.clampedTimeoutMillis = Math.clamp(commandTimeoutMillis, 10L, 500L);
		RedisURI redisUri = ValkeyClientFactory.createRedisUri(redisUriString, this.clampedTimeoutMillis, caCertPem);
		this.standaloneClient = clusterMode
			? null
			: ValkeyClientFactory.createStandaloneClient(redisUri, this.clampedTimeoutMillis, caCertPem);
		this.clusterClient = clusterMode
			? ValkeyClientFactory.createClusterClient(redisUri, this.clampedTimeoutMillis, caCertPem)
			: null;
		this.invalidationChannel = invalidationChannel;
		this.circuitBreaker = CircuitBreaker.of("valkeyCache", CircuitBreakerConfig.custom()
			.slidingWindowSize(60)
			.minimumNumberOfCalls(40)
			.failureRateThreshold(50.0f)
			.waitDurationInOpenState(Duration.ofSeconds(5))
			.permittedNumberOfCallsInHalfOpenState(3)
			.build());
		connectInitialChannels();
	}

	private record ActiveCommands(
		RedisStringCommands<String, String> strings,
		RedisKeyCommands<String, String> keys,
		RedisScriptingCommands<String, String> scripting
	) {
	}

	private ActiveCommands ensureCommandsReady() {
		ActiveCommands existing = currentOpenCommands();
		if (existing != null) {
			return existing;
		}
		boolean locked = acquireConnectionLockWithBound();
		if (!locked) {
			throw new IllegalStateException("Valkey reconnect already in progress; failing open within timeout budget");
		}
		try {
			ActiveCommands rechecked = currentOpenCommands();
			if (rechecked != null) {
				return rechecked;
			}
			reconnectDataConnectionLocked();
			if (!clusterMode && !invalidationListeners.isEmpty()) {
				ensurePubSubConnectionLocked();
			}
			ActiveCommands connected = currentOpenCommands();
			if (connected == null) {
				throw new IllegalStateException("Valkey connection closed immediately after connect");
			}
			return connected;
		} finally {
			connectionLock.unlock();
		}
	}

	private boolean acquireConnectionLockWithBound() {
		try {
			return connectionLock.tryLock(clampedTimeoutMillis, TimeUnit.MILLISECONDS);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private @Nullable ActiveCommands currentOpenCommands() {
		if (clusterMode) {
			StatefulRedisClusterConnection<String, String> conn = clusterDataConnection;
			if (conn != null && conn.isOpen()) {
				var sync = conn.sync();
				return new ActiveCommands(sync, sync, sync);
			}
			return null;
		}
		StatefulRedisConnection<String, String> conn = standaloneDataConnection;
		if (conn != null && conn.isOpen()) {
			var sync = conn.sync();
			return new ActiveCommands(sync, sync, sync);
		}
		return null;
	}

	private void connectInitialChannels() {
		try {
			ensureCommandsReady();
		} catch (RuntimeException connectError) {
			log.warn("Valkey L4b initial connection deferred (fail-open to L6): {}", connectError.getMessage());
		}
	}

	private void reconnectDataConnectionLocked() {
		if (clusterMode && clusterClient != null) {
			closeQuietly(clusterDataConnection);
			clusterDataConnection = clusterClient.connect();
			return;
		}
		if (standaloneClient != null) {
			closeQuietly(standaloneDataConnection);
			standaloneDataConnection = standaloneClient.connect();
		}
	}

	private void ensurePubSubConnectionLocked() {
		if (standaloneClient == null || (pubSubConnection != null && pubSubConnection.isOpen())) {
			return;
		}
		closeQuietly(pubSubConnection);
		StatefulRedisPubSubConnection<String, String> freshPubSub = standaloneClient.connectPubSub();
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
		return clusterMode
			? "valkey-lettuce-resp3 (Single-Tier Central Valkey Cluster + O(1) Generation)"
			: "valkey-lettuce-resp3 (Single-Tier Central Valkey + O(1) Generation)";
	}

	@Override
	public boolean isEnabled() {
		return true;
	}

	@Override
	public boolean isHealthy() {
		boolean dataHealthy = circuitBreaker.getState() != CircuitBreaker.State.OPEN
			&& currentOpenCommands() != null;
		if (!dataHealthy) {
			return false;
		}
		return clusterMode || invalidationListeners.isEmpty()
			|| (pubSubConnection != null && pubSubConnection.isOpen());
	}

	@Override
	public Optional<String> get(String cacheKey) {
		return circuitBreaker.executeSupplier(() -> Optional.ofNullable(ensureCommandsReady().strings().get(cacheKey)));
	}

	@Override
	public Map<String, String> getBatch(List<String> cacheKeys) {
		if (cacheKeys == null || cacheKeys.isEmpty()) {
			return Map.of();
		}
		return circuitBreaker.executeSupplier(() -> fetchBatchKeys(ensureCommandsReady().strings(), cacheKeys));
	}

	private Map<String, String> fetchBatchKeys(RedisStringCommands<String, String> strings, List<String> cacheKeys) {
		if (!clusterMode) {
			return collectMultiGetValues(strings.mget(cacheKeys.toArray(String[]::new)));
		}
		Map<Integer, List<String>> keysBySlot = new LinkedHashMap<>();
		for (String key : cacheKeys) {
			keysBySlot.computeIfAbsent(SlotHash.getSlot(key), ignored -> new ArrayList<>()).add(key);
		}
		Map<String, String> mergedValues = new LinkedHashMap<>();
		for (List<String> sameSlotKeys : keysBySlot.values()) {
			mergedValues.putAll(collectMultiGetValues(strings.mget(sameSlotKeys.toArray(String[]::new))));
		}
		return mergedValues;
	}

	private static Map<String, String> collectMultiGetValues(List<KeyValue<String, String>> rawValues) {
		Map<String, String> matchedValues = new LinkedHashMap<>();
		for (KeyValue<String, String> entry : rawValues) {
			if (entry.hasValue()) {
				matchedValues.put(entry.getKey(), entry.getValue());
			}
		}
		return matchedValues;
	}

	@Override
	public void put(String cacheKey, String serializedValue, Duration ttl) {
		try {
			circuitBreaker.executeRunnable(() -> {
				long ttlMillis = Math.max(500L, ttl.toMillis());
				ensureCommandsReady().strings().psetex(cacheKey, ttlMillis, serializedValue);
			});
		} catch (RuntimeException writeError) {
			log.debug("Skipped L4b Valkey put due to fail-open guard: {}", writeError.getMessage());
		}
	}

	@Override
	public void putIfGenerationMatches(
		String generationKey,
		long expectedGeneration,
		String cacheKey,
		String serializedValue,
		Duration ttl
	) {
		try {
			circuitBreaker.executeRunnable(() -> {
				long ttlMillis = Math.max(500L, ttl.toMillis());
				ensureCommandsReady().scripting().eval(
					CONDITIONAL_PUT_IF_GENERATION_MATCHES_LUA,
					ScriptOutputType.INTEGER,
					new String[] {generationKey, cacheKey},
					Long.toString(expectedGeneration),
					Long.toString(ttlMillis),
					serializedValue
				);
			});
		} catch (RuntimeException writeError) {
			log.debug("Skipped L4b Valkey conditional put due to fail-open guard: {}", writeError.getMessage());
		}
	}

	@Override
	public void delete(String cacheKey) {
		try {
			circuitBreaker.executeRunnable(() -> ensureCommandsReady().keys().del(cacheKey));
		} catch (RuntimeException deleteError) {
			log.debug("Skipped L4b Valkey delete due to fail-open guard: {}", deleteError.getMessage());
		}
	}

	@Override
	public long currentGeneration(String generationKey) {
		return circuitBreaker.executeSupplier(() -> {
			String raw = ensureCommandsReady().strings().get(generationKey);
			return raw == null ? 0L : Long.parseLong(raw);
		});
	}

	@Override
	public long advanceGeneration(String generationKey, long minimumGeneration) {
		long safeFloor = Math.max(1L, minimumGeneration);
		return tryAdvanceGeneration(generationKey, safeFloor).orElse(safeFloor);
	}

	@Override
	public OptionalLong tryAdvanceGeneration(String generationKey, long minimumGeneration) {
		long safeFloor = Math.max(1L, minimumGeneration);
		try {
			Long nextGeneration = circuitBreaker.executeSupplier(() -> ensureCommandsReady().scripting().eval(
				ATOMIC_ADVANCE_GENERATION_LUA,
				ScriptOutputType.INTEGER,
				new String[] {generationKey},
				Long.toString(safeFloor)
			));
			return OptionalLong.of(nextGeneration == null ? safeFloor : nextGeneration);
		} catch (RuntimeException generationError) {
			log.warn("Deferred L4b Valkey generation advance due to fail-open guard: {}", generationError.getMessage());
			return OptionalLong.empty();
		}
	}

	@Override
	public void publishInvalidationKey(CacheInvalidationSignal signal) {
		if (clusterMode) {
			return;
		}
		try {
			circuitBreaker.executeRunnable(() -> {
				ensureCommandsReady();
				if (standaloneDataConnection != null && standaloneDataConnection.isOpen()) {
					standaloneDataConnection.sync().publish(invalidationChannel, signal.toWireMessage());
				}
			});
		} catch (RuntimeException publishError) {
			log.warn("Failed to publish key-only invalidation signal to Valkey: {}", publishError.getMessage());
		}
	}

	@Override
	public void subscribeInvalidations(Consumer<CacheInvalidationSignal> listener) {
		if (clusterMode || listener == null) {
			return;
		}
		invalidationListeners.add(listener);
		if (acquireConnectionLockWithBound()) {
			try {
				ensurePubSubConnectionLocked();
			} catch (RuntimeException subscribeError) {
				log.warn("Deferred Valkey Pub/Sub subscription: {}", subscribeError.getMessage());
			} finally {
				connectionLock.unlock();
			}
		}
	}

	@Override
	public void close() {
		connectionLock.lock();
		try {
			closeQuietly(pubSubConnection);
			closeQuietly(standaloneDataConnection);
			closeQuietly(clusterDataConnection);
			pubSubConnection = null;
			standaloneDataConnection = null;
			clusterDataConnection = null;
		} finally {
			connectionLock.unlock();
		}
		if (standaloneClient != null) {
			standaloneClient.shutdown();
		}
		if (clusterClient != null) {
			clusterClient.shutdown();
		}
	}

	private static void closeQuietly(@Nullable AutoCloseable closeable) {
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
