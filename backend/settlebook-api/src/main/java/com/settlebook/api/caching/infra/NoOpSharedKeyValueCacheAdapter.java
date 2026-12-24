// ---
// title: settlebook-api/caching/infra/NoOpSharedKeyValueCacheAdapter
// description: 'Tier 0($0 서버리스) 환경에서 유료 Valkey/Redis 없이 L4a+L6 모드로 동작하는 기본 비활성 L4b 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-24'
// ---
// [왜] 월 $10 비용 가드레일 안에서 외부 분산 캐시 인프라 없이도 동일한 TwoTierCacheService 코드가
//   깨끗하게 기동·동작해야 한다.
// [동작] 모든 조회에 빈 응답을 반환하고 쓰기·발행·구독을 안전한 no-op으로 처리한다.
// [확인] TwoTierCacheService 단위·통합 테스트로 검증한다.
// [한계] 다중 Cloud Run 인스턴스 간 동기화는 V21 cache_versions 경량 버전 키에 의존한다.

package com.settlebook.api.caching.infra;

import com.settlebook.api.caching.domain.CacheInvalidationSignal;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Default Tier 0 ($0 serverless) no-op L4b adapter used when settlebook.cache.l2.provider=none.
 */
public final class NoOpSharedKeyValueCacheAdapter implements SharedKeyValueCachePort {

	@Override
	public String providerName() {
		return "none (Tier 0 $0 — L4a Caffeine + V21 cache_versions)";
	}

	@Override
	public boolean isEnabled() {
		return false;
	}

	@Override
	public boolean isHealthy() {
		return true;
	}

	@Override
	public Optional<String> get(String cacheKey) {
		return Optional.empty();
	}

	@Override
	public Map<String, String> getBatch(List<String> cacheKeys) {
		return Map.of();
	}

	@Override
	public void put(String cacheKey, String serializedValue, Duration ttl) {
		// Intentionally no-op in Tier 0 ($0 serverless) mode.
	}

	@Override
	public void delete(String cacheKey) {
		// Intentionally no-op in Tier 0 ($0 serverless) mode.
	}

	@Override
	public void publishInvalidationKey(CacheInvalidationSignal signal) {
		// Intentionally no-op in Tier 0 ($0 serverless) mode.
	}

	@Override
	public void subscribeInvalidations(Consumer<CacheInvalidationSignal> listener) {
		// Intentionally no-op in Tier 0 ($0 serverless) mode.
	}
}
