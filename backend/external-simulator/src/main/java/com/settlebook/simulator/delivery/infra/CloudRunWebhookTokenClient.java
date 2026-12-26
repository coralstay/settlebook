// ---
// title: external-simulator/delivery/infra/CloudRunWebhookTokenClient
// description: '비공개 Cloud Run settlebook-api 웹훅 호출용 OIDC 신원 토큰을 메타데이터 서버에서 조회·캐시하는 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-27'
// ---
// [왜] restrict_internal_run_invoker=true 상용 전환 시 settlebook-api가 roles/run.invoker IAM 신원 토큰을 요구하므로
//   external-simulator의 시뮬레이션 웹훅 전송도 X-Serverless-Authorization OIDC ID 토큰을 자동 부착해야 한다.
// [동작] 대상 URL의 HTTPS 출처를 audience로 추출해 metadata.google.internal에서 OIDC ID 토큰을 조회·만료 전 캐시하며,
//   401/403 응답 시 강제 갱신(forceRefresh) 경로를 제공한다.
// [확인] RestClientWebhookHttpDispatcherTest 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] Google Cloud Run 메타데이터 서버가 존재하는 서버리스 런타임 전용이며, 테스트에서는 모의 메타데이터 엔드포인트로 주입한다.

package com.settlebook.simulator.delivery.infra;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Thread-safe per-audience Cloud Run OIDC Identity Token cache for internal webhook calls.
 */
final class CloudRunWebhookTokenClient {

	private static final String DEFAULT_METADATA_BASE_URL =
		"http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity";
	private static final Pattern JWT_EXP_PATTERN = Pattern.compile("\"exp\"\\s*:\\s*(\\d+)");

	private final HttpClient httpClient;
	private final String metadataBaseUrl;
	private final Map<String, CachedIdentityToken> tokenCacheByAudience = new ConcurrentHashMap<>();
	private final ReentrantLock refreshLock = new ReentrantLock();

	CloudRunWebhookTokenClient() {
		this(
			HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build(),
			DEFAULT_METADATA_BASE_URL
		);
	}

	CloudRunWebhookTokenClient(HttpClient httpClient, String metadataBaseUrl) {
		this.httpClient = httpClient;
		this.metadataBaseUrl = metadataBaseUrl;
	}

	String resolveIdentityToken(String endpointUrl, boolean forceRefresh) throws IOException {
		String audienceOrigin = extractHttpsAudienceOrigin(endpointUrl);
		Instant currentInstant = Instant.now();
		String cachedToken = readCachedToken(audienceOrigin, forceRefresh, currentInstant);
		if (cachedToken != null) {
			return cachedToken;
		}
		refreshLock.lock();
		try {
			Instant lockedInstant = Instant.now();
			String doubleCheckedToken = readCachedToken(audienceOrigin, forceRefresh, lockedInstant);
			if (doubleCheckedToken != null) {
				return doubleCheckedToken;
			}
			String fetchedToken = fetchIdentityTokenFromMetadata(audienceOrigin);
			Instant expiresAt = parseTokenExpiryOrFallback(fetchedToken, lockedInstant);
			tokenCacheByAudience.put(audienceOrigin, new CachedIdentityToken(fetchedToken, expiresAt));
			return fetchedToken;
		} finally {
			refreshLock.unlock();
		}
	}

	private String readCachedToken(String audienceOrigin, boolean forceRefresh, Instant currentInstant) {
		if (forceRefresh) {
			return null;
		}
		CachedIdentityToken cached = tokenCacheByAudience.get(audienceOrigin);
		if (cached != null && currentInstant.isBefore(cached.expiresAt())) {
			return cached.token();
		}
		return null;
	}

	private String fetchIdentityTokenFromMetadata(String audienceOrigin) throws IOException {
		String encodedAudience = URLEncoder.encode(audienceOrigin, StandardCharsets.UTF_8);
		URI metadataUri = URI.create(metadataBaseUrl + "?audience=" + encodedAudience + "&format=full");
		HttpRequest metadataRequest = HttpRequest.newBuilder(metadataUri)
			.timeout(Duration.ofSeconds(2))
			.header("Metadata-Flavor", "Google")
			.GET()
			.build();
		try {
			HttpResponse<String> response = httpClient.send(metadataRequest, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() != 200 || response.body() == null || response.body().isBlank()) {
				throw new IOException("Cloud Run metadata identity token fetch failed with HTTP " + response.statusCode());
			}
			return response.body().trim();
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted while fetching Cloud Run identity token", interruptedException);
		}
	}

	static String extractHttpsAudienceOrigin(String endpointUrl) {
		URI parsedUri = URI.create(endpointUrl.trim());
		String scheme = parsedUri.getScheme();
		String host = parsedUri.getHost();
		if (scheme == null || !scheme.equalsIgnoreCase("https") || host == null || host.isBlank()) {
			throw new IllegalArgumentException(
				"Cloud Run internal IAM webhook auth requires an HTTPS endpoint URL: " + endpointUrl
			);
		}
		int port = parsedUri.getPort();
		boolean isDefaultHttpsPort = port == -1 || port == 443;
		return isDefaultHttpsPort ? "https://" + host : "https://" + host + ":" + port;
	}

	private static Instant parseTokenExpiryOrFallback(String jwtToken, Instant now) {
		try {
			String[] segments = jwtToken.split("\\.");
			if (segments.length >= 2) {
				String payloadJson = new String(Base64.getUrlDecoder().decode(segments[1]), StandardCharsets.UTF_8);
				Matcher expMatcher = JWT_EXP_PATTERN.matcher(payloadJson);
				if (expMatcher.find()) {
					long expEpochSeconds = Long.parseLong(expMatcher.group(1));
					Instant refreshCutoff = Instant.ofEpochSecond(expEpochSeconds).minusSeconds(60);
					if (refreshCutoff.isAfter(now)) {
						return refreshCutoff;
					}
				}
			}
		} catch (IllegalArgumentException ignored) {
			// Fall through to safe short TTL when token is opaque or non-standard in test environments
		}
		return now.plusSeconds(300);
	}

	private record CachedIdentityToken(String token, Instant expiresAt) {
	}
}
