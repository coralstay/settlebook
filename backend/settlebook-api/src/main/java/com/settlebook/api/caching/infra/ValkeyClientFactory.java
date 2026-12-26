// ---
// title: settlebook-api/caching/infra/ValkeyClientFactory
// description: 'Valkey 단일/클러스터 클라이언트, SocketOptions 연결 타임아웃 및 Google 관리형 사설 CA TLS 신뢰 저장소 생성기'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] 기본 Lettuce RedisClient는 연결 타임아웃이 10초이고 JVM 기본 cacerts만 신뢰하며 CLUSTER 모드 MOVED 리다이렉트를
//   처리하지 못해 실제 Google Cloud Memorystore for Valkey(SERVER_AUTHENTICATION 사설 CA · Tier 2 CLUSTER)에서 100% 실패한다.
// [동작] commandTimeoutMillis 기반 짧은 TCP 연결 타임아웃(SocketOptions), 선택적 사설 CA PEM 인메모리 TrustManagerFactory
//   (SslVerifyMode.CA), 그리고 단일 RedisClient 또는 토폴로지 자동 갱신 RedisClusterClient를 생성한다.
// [확인] ValkeyResilienceAndSecurityIntegrationTest(사설 CA TLS·클러스터 모드·연결 타임아웃 재현 테스트)로 검증한다.
// [한계] 사설 CA PEM 변경 시 애플리케이션 재기동이 필요하며, mTLS 클라이언트 인증서는 추후 확장 대상이다.

package com.settlebook.api.caching.infra;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.SslOptions;
import io.lettuce.core.SslVerifyMode;
import io.lettuce.core.cluster.ClusterClientOptions;
import io.lettuce.core.cluster.ClusterTopologyRefreshOptions;
import io.lettuce.core.cluster.RedisClusterClient;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.Collection;
import javax.net.ssl.TrustManagerFactory;
import org.jspecify.annotations.Nullable;

/**
 * Factory configuring Lettuce standalone or cluster clients with tight connect timeouts and optional private-CA TLS.
 */
final class ValkeyClientFactory {

	private static final long MIN_CONNECT_TIMEOUT_MILLIS = 100L;
	private static final long MAX_CONNECT_TIMEOUT_MILLIS = 1_000L;
	private static final long TOPOLOGY_REFRESH_PERIOD_SECONDS = 30L;

	private ValkeyClientFactory() {
	}

	static RedisURI createRedisUri(String redisUriString, long clampedCommandTimeoutMillis, @Nullable String caCertPem) {
		RedisURI redisUri = RedisURI.create(redisUriString.trim());
		redisUri.setTimeout(Duration.ofMillis(clampedCommandTimeoutMillis));
		if (hasCustomCaCert(caCertPem) && redisUri.isSsl()) {
			// Memorystore Private Service Connect endpoints connect via private IP without matching DNS SAN.
			redisUri.setVerifyPeer(SslVerifyMode.CA);
		}
		return redisUri;
	}

	static RedisClient createStandaloneClient(
		RedisURI redisUri,
		long clampedCommandTimeoutMillis,
		@Nullable String caCertPem
	) {
		RedisClient client = RedisClient.create(redisUri);
		ClientOptions.Builder optionsBuilder = ClientOptions.builder()
			.socketOptions(buildSocketOptions(clampedCommandTimeoutMillis));
		if (hasCustomCaCert(caCertPem)) {
			optionsBuilder.sslOptions(buildCustomCaSslOptions(caCertPem));
		}
		client.setOptions(optionsBuilder.build());
		return client;
	}

	static RedisClusterClient createClusterClient(
		RedisURI redisUri,
		long clampedCommandTimeoutMillis,
		@Nullable String caCertPem
	) {
		RedisClusterClient clusterClient = RedisClusterClient.create(redisUri);
		ClusterTopologyRefreshOptions topologyOptions = ClusterTopologyRefreshOptions.builder()
			.enablePeriodicRefresh(Duration.ofSeconds(TOPOLOGY_REFRESH_PERIOD_SECONDS))
			.enableAllAdaptiveRefreshTriggers()
			.build();
		ClusterClientOptions.Builder optionsBuilder = ClusterClientOptions.builder()
			.topologyRefreshOptions(topologyOptions)
			.socketOptions(buildSocketOptions(clampedCommandTimeoutMillis));
		if (hasCustomCaCert(caCertPem)) {
			optionsBuilder.sslOptions(buildCustomCaSslOptions(caCertPem));
		}
		clusterClient.setOptions(optionsBuilder.build());
		return clusterClient;
	}

	private static SocketOptions buildSocketOptions(long clampedCommandTimeoutMillis) {
		long connectTimeoutMillis = Math.clamp(
			clampedCommandTimeoutMillis * 4L,
			MIN_CONNECT_TIMEOUT_MILLIS,
			MAX_CONNECT_TIMEOUT_MILLIS
		);
		return SocketOptions.builder()
			.connectTimeout(Duration.ofMillis(connectTimeoutMillis))
			.build();
	}

	private static SslOptions buildCustomCaSslOptions(String caCertPem) {
		try {
			TrustManagerFactory trustManagerFactory = buildTrustManagerFactory(caCertPem);
			return SslOptions.builder()
				.jdkSslProvider()
				.trustManager(trustManagerFactory)
				.build();
		} catch (GeneralSecurityException | java.io.IOException sslConfigError) {
			throw new IllegalStateException("Failed to initialize Valkey private CA truststore", sslConfigError);
		}
	}

	private static TrustManagerFactory buildTrustManagerFactory(String caCertPem)
		throws GeneralSecurityException, java.io.IOException {
		String normalizedPem = caCertPem.replace("\\n", "\n").trim();
		CertificateFactory certificateFactory = CertificateFactory.getInstance("X.509");
		Collection<? extends Certificate> certificates;
		try (ByteArrayInputStream inputStream = new ByteArrayInputStream(
			normalizedPem.getBytes(StandardCharsets.UTF_8)
		)) {
			certificates = certificateFactory.generateCertificates(inputStream);
		}
		if (certificates.isEmpty()) {
			throw new IllegalArgumentException("Valkey CA certificate PEM contains zero X.509 certificates");
		}
		KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
		keyStore.load(null, null);
		int certIndex = 0;
		for (Certificate certificate : certificates) {
			keyStore.setCertificateEntry("valkey-ca-" + certIndex++, certificate);
		}
		TrustManagerFactory trustManagerFactory = TrustManagerFactory.getInstance(
			TrustManagerFactory.getDefaultAlgorithm()
		);
		trustManagerFactory.init(keyStore);
		return trustManagerFactory;
	}

	private static boolean hasCustomCaCert(@Nullable String caCertPem) {
		return caCertPem != null && !caCertPem.isBlank();
	}
}
