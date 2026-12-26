// ---
// title: settlebook-api/caching/domain/SharedKeyValueCachePort
// description: 'L4b VPC 공유 분산 캐시(Valkey/Redis)와 Key-Only 무효화 전파를 추상화하는 육각형 포트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] Tier 0($0 서버리스)에서는 유료 Memorystore 없이 동작하고 Tier 1 또는 Testcontainers 검증에서는
//   실제 Valkey 8 / Redis 어댑터를 무코드로 교체할 수 있도록 L4b 분산 캐시 경계를 포트로 분리해야 한다.
// [동작] 단건 조회(get), 다중 키 배치 풀링(getBatch/MGET), 저장(put), 삭제(delete),
//   Key-Only 무효화 발행(publishInvalidationKey) 및 구독(subscribeInvalidations) 계약을 선언한다.
// [확인] CachingStrategyIntegrationTest(Valkey 8 Testcontainers 2인스턴스 실측)로 검증한다.
// [한계] 구현체는 50ms 이하 짧은 타임아웃을 강제하고 장애 시 L6 PostgreSQL 폴백을 허용해야 한다.

package com.settlebook.api.caching.domain;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;

/**
 * Hexagonal port for L4b VPC shared distributed cache (Valkey/Redis) and key-only invalidation bus.
 */
public interface SharedKeyValueCachePort {

	String providerName();

	boolean isEnabled();

	boolean isHealthy();

	Optional<String> get(String cacheKey);

	Map<String, String> getBatch(List<String> cacheKeys);

	void put(String cacheKey, String serializedValue, Duration ttl);

	default void putIfGenerationMatches(
		String generationKey,
		long expectedGeneration,
		String cacheKey,
		String serializedValue,
		Duration ttl
	) {
		put(cacheKey, serializedValue, ttl);
	}

	void delete(String cacheKey);

	default long currentGeneration(String generationKey) {
		return 0L;
	}

	default long advanceGeneration(String generationKey, long minimumGeneration) {
		return Math.max(0L, minimumGeneration);
	}

	default OptionalLong tryAdvanceGeneration(String generationKey, long minimumGeneration) {
		return OptionalLong.of(advanceGeneration(generationKey, minimumGeneration));
	}

	void publishInvalidationKey(CacheInvalidationSignal signal);

	void subscribeInvalidations(Consumer<CacheInvalidationSignal> listener);
}
