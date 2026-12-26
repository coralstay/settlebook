// ---
// title: settlebook-api/caching/infra/CachingConfig
// description: 'L4a Caffeine·L4b Valkey 어댑터·CDN Cache-Tag 무효화 포트를 환경 변수로 조립하는 Spring 설정 클래스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-26'
// ---
// [왜] Tier 0($0 서버리스)에서는 유료 분산 캐시 없이 기동하고, Tier 1(Memorystore for Valkey) 또는
//   로컬 Valkey 컨테이너 환경에서는 설정값 1개(settlebook.cache.l2.provider=valkey)로 L4b를 활성화해야 한다.
// [동작] SharedKeyValueCachePort, CdnTagPurgePort, TwoTierCacheService 빈을 조립해 제공한다.
// [확인] CachingStrategyIntegrationTest 및 SettlebookApiApplicationTests로 검증한다.
// [한계] Valkey URI 변경 시 애플리케이션 재기동이 필요하다.

package com.settlebook.api.caching.infra;

import com.settlebook.api.caching.application.CachingTelemetry;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CdnTagPurgePort;
import com.settlebook.api.caching.domain.LocalCacheStore;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration wiring Settlebook's 2-tier L4 cache and key-only CDN tag purge port.
 */
@Slf4j
@Configuration
public class CachingConfig {

	@Bean
	public SharedKeyValueCachePort sharedKeyValueCachePort(
		@Value("${settlebook.cache.l2.provider:none}") String provider,
		@Value("${settlebook.cache.l2.uri:redis://localhost:6379}") String uri,
		@Value("${settlebook.cache.l2.command-timeout-ms:50}") long commandTimeoutMillis,
		@Value("${settlebook.cache.l2.invalidation-channel:settlebook:cache:inv}") String invalidationChannel,
		@Value("${settlebook.cache.l2.cluster-enabled:false}") boolean clusterEnabled,
		@Value("${settlebook.cache.l2.ca-cert-pem:}") String caCertPem
	) {
		if ("valkey".equals(provider.trim().toLowerCase(Locale.ROOT))) {
			if (uri == null || uri.isBlank()) {
				log.error(
					"settlebook.cache.l2.provider=valkey requires non-blank settlebook.cache.l2.uri; "
						+ "failing open to NoOpSharedKeyValueCacheAdapter"
				);
				return new NoOpSharedKeyValueCacheAdapter();
			}
			return new ValkeySharedKeyValueCacheAdapter(
				uri, commandTimeoutMillis, invalidationChannel, clusterEnabled, caCertPem
			);
		}
		return new NoOpSharedKeyValueCacheAdapter();
	}

	@Bean
	CdnTagPurgePort cdnTagPurgePort(
		@Value("${settlebook.cache.cdn.provider:recording}") String provider,
		@Value("${settlebook.cache.cdn.project-id:}") String projectId,
		@Value("${settlebook.cache.cdn.url-map:}") String urlMapName,
		@Value("${settlebook.cache.cdn.api-base-url:https://compute.googleapis.com}") String apiBaseUrl,
		@Value("${settlebook.cache.cdn.host:}") String hostFilter,
		Clock clock,
		ObjectProvider<MeterRegistry> meterRegistryProvider
	) {
		MeterRegistry meterRegistry = meterRegistryProvider.getIfAvailable();
		String normalizedProvider = provider.trim().toLowerCase(Locale.ROOT);
		if ("cloud_cdn".equals(normalizedProvider)) {
			if (projectId.isBlank() || urlMapName.isBlank()) {
				log.warn(
					"settlebook.cache.cdn.provider=cloud_cdn requires non-blank project-id and url-map; falling back to recording adapter"
				);
			} else {
				return new CloudCdnTagPurgeAdapter(
					new CloudCdnTagPurgeAdapter.CloudCdnPurgeProperties(projectId, urlMapName, apiBaseUrl, hostFilter),
					clock,
					meterRegistry
				);
			}
		}
		return new RecordingCdnTagPurgeAdapter(clock, meterRegistry);
	}

	@Bean
	CachingTelemetry.CachingOptions cachingOptions(
		@Value("${settlebook.cache.epoch-grace-window-ms:2000}") long epochGraceWindowMillis,
		@Value("${settlebook.cache.negative-ttl-ms:2000}") long negativeTtlMillis,
		@Value("${settlebook.cache.jitter-ratio:0.15}") double jitterRatio,
		@Value("${settlebook.cache.follower-wait-timeout-ms:1200}") long followerWaitTimeoutMillis
	) {
		return new CachingTelemetry.CachingOptions(
			epochGraceWindowMillis,
			negativeTtlMillis,
			jitterRatio,
			followerWaitTimeoutMillis
		);
	}

	@Bean
	LocalCacheStore localCacheStore(ObjectProvider<MeterRegistry> meterRegistryProvider) {
		return new CaffeineLocalCacheStore(meterRegistryProvider.getIfAvailable());
	}

	@Bean
	TwoTierCacheService twoTierCacheService(
		LocalCacheStore localCacheStore,
		SharedKeyValueCachePort sharedCachePort,
		ObjectProvider<CacheVersionRepository> cacheVersionRepositoryProvider,
		ObjectProvider<TenantTransactionExecutor> tenantTransactionExecutorProvider,
		ObjectProvider<MeterRegistry> meterRegistryProvider,
		Clock clock,
		CachingTelemetry.CachingOptions cachingOptions
	) {
		String instanceId = "api-" + UUID.randomUUID().toString().substring(0, 8);
		return new TwoTierCacheService(
			new TwoTierCacheService.CacheRuntimeCollaborators(
				instanceId,
				localCacheStore,
				sharedCachePort,
				cacheVersionRepositoryProvider.getIfAvailable(),
				tenantTransactionExecutorProvider.getIfAvailable(),
				meterRegistryProvider.getIfAvailable(),
				clock
			),
			cachingOptions
		);
	}
}
