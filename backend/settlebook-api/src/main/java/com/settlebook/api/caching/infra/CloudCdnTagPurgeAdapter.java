// ---
// title: settlebook-api/caching/infra/CloudCdnTagPurgeAdapter
// description: 'Google Cloud CDN Compute Engine invalidateCache REST API로 검증된 Cache-Tag(최대 10개 배치)만 Key-Only 무효화하는 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] Tier 1 전환 시 테넌트 공개 포털 UI 프로필 수정·배포 직후 페이로드 0바이트의 Cache-Tag 신호만으로
//   실제 Google Cloud CDN 엣지 캐시를 약 10초 내 무효화하되, URL/로그 주입·매 호출 토큰 재발급·배치 연쇄 중단을 방지해야 한다.
// [동작] projectId·urlMapName·hostFilter·Cache-Tag 정규식 검증과 HTTPS 강제, 메타데이터 OAuth2 토큰 메모리 캐싱(expires_in-60s),
//   10개 배치 독립 Fail-Open 전송, 최근 20건 링 버퍼·Micrometer 메트릭·CR/LF 정제 WARN 로그를 수행한다.
// [확인] CloudCdnTagPurgeAdapterTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] Cloud CDN 분산 전파에는 통상 약 10초가 소요되며, 프로젝트당 분당 500회 무효화 할당량 제한을 받는다.

package com.settlebook.api.caching.infra;

import com.settlebook.api.caching.domain.CdnTagPurgePort;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Production Google Cloud CDN Cache-Tag key-only invalidation adapter (validated inputs, cached OAuth2 token, Fail-Open).
 */
@Slf4j
public final class CloudCdnTagPurgeAdapter implements CdnTagPurgePort {

	public static final int MAX_TAGS_PER_CLOUD_CDN_REQUEST = 10;
	private static final int MAX_RECENT_PURGES = 20;
	private static final long TOKEN_REFRESH_MARGIN_SECONDS = 60L;
	private static final String GCP_METADATA_TOKEN_URI =
		"http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token";
	private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(1_500L);
	private static final Duration READ_TIMEOUT = Duration.ofMillis(2_500L);
	private static final Pattern GCP_PROJECT_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{4,29}$");
	private static final Pattern URL_MAP_PATTERN = Pattern.compile("^[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?$");
	private static final Pattern HOST_FILTER_PATTERN = Pattern.compile("^[A-Za-z0-9.*-]{1,253}$");
	private static final Pattern CLOUD_CDN_TAG_PATTERN = Pattern.compile("^[!#-~]{1,120}$");

	public record CloudCdnPurgeProperties(
		String projectId,
		String urlMapName,
		String apiBaseUrl,
		@Nullable String hostFilter
	) {
	}

	private record CachedBearerToken(String tokenValue, Instant refreshBefore) {
	}

	private final RestClient restClient;
	private final URI invalidationEndpoint;
	private final @Nullable String hostFilter;
	private final Supplier<String> bearerTokenSupplier;
	private final Clock clock;
	private final @Nullable MeterRegistry meterRegistry;
	private final Deque<CdnTagPurgeRecord> recentPurgeRing = new ArrayDeque<>();
	private final AtomicLong totalPurges = new AtomicLong();
	private volatile @Nullable CachedBearerToken cachedMetadataToken;

	public CloudCdnTagPurgeAdapter(
		CloudCdnPurgeProperties properties,
		Clock clock,
		@Nullable MeterRegistry meterRegistry
	) {
		RestClient sharedClient = buildBoundedRestClient();
		String validatedBaseUrl = validateBaseUrl(properties.apiBaseUrl(), true);
		this.invalidationEndpoint = buildValidatedEndpoint(validatedBaseUrl, properties.projectId(), properties.urlMapName());
		this.hostFilter = validateHostFilter(properties.hostFilter());
		this.restClient = sharedClient;
		this.clock = clock;
		this.meterRegistry = meterRegistry;
		this.bearerTokenSupplier = () -> getOrRefreshMetadataAccessToken(sharedClient);
	}

	CloudCdnTagPurgeAdapter(
		CloudCdnPurgeProperties properties,
		RestClient restClient,
		Supplier<String> bearerTokenSupplier,
		Clock clock,
		@Nullable MeterRegistry meterRegistry
	) {
		String validatedBaseUrl = validateBaseUrl(properties.apiBaseUrl(), false);
		this.invalidationEndpoint = buildValidatedEndpoint(validatedBaseUrl, properties.projectId(), properties.urlMapName());
		this.hostFilter = validateHostFilter(properties.hostFilter());
		this.restClient = restClient;
		this.bearerTokenSupplier = bearerTokenSupplier;
		this.clock = clock;
		this.meterRegistry = meterRegistry;
	}

	@Override
	public void purgeTags(List<String> cacheTags, String reason) {
		List<String> sanitizedTags = sanitizeTags(cacheTags);
		if (sanitizedTags.isEmpty()) {
			return;
		}
		String normalizedReason = normalizeReason(reason);
		boolean allBatchesSucceeded = dispatchTagBatchesFailOpen(sanitizedTags, normalizedReason);
		String adapterMode = allBatchesSucceeded ? "cloud-cdn-api (ok)" : "cloud-cdn-api (fail-open)";
		appendToRing(new CdnTagPurgeRecord(
			sanitizedTags,
			normalizedReason,
			adapterMode,
			0,
			clock.instant()
		));
		totalPurges.incrementAndGet();
		if (allBatchesSucceeded) {
			recordCounter("settlebook.cache.invalidation.signals.total", "channel", "cloud_cdn_tag");
		}
	}

	private boolean dispatchTagBatchesFailOpen(List<String> sanitizedTags, String normalizedReason) {
		String bearerToken = resolveBearerTokenFailOpen(sanitizedTags, normalizedReason);
		if (bearerToken == null) {
			return false;
		}
		boolean allSucceeded = true;
		for (List<String> tagBatch : partitionTags(sanitizedTags)) {
			if (!sendSingleBatchFailOpen(tagBatch, bearerToken, normalizedReason)) {
				allSucceeded = false;
			}
		}
		return allSucceeded;
	}

	private @Nullable String resolveBearerTokenFailOpen(List<String> sanitizedTags, String normalizedReason) {
		try {
			String token = bearerTokenSupplier.get();
			if (token == null || token.isBlank()) {
				throw new IllegalStateException("Empty GCP OAuth2 bearer token");
			}
			return token;
		} catch (RuntimeException tokenError) {
			logPurgeFailure(normalizedReason, sanitizedTags, tokenError.getMessage());
			return null;
		}
	}

	private boolean sendSingleBatchFailOpen(List<String> tagBatch, String bearerToken, String normalizedReason) {
		try {
			Map<String, Object> requestBody = new LinkedHashMap<>();
			requestBody.put("cacheTags", tagBatch);
			if (hostFilter != null) {
				requestBody.put("host", hostFilter);
			}
			restClient.post()
				.uri(invalidationEndpoint)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.body(requestBody)
				.retrieve()
				.toBodilessEntity();
			return true;
		} catch (RuntimeException purgeError) {
			logPurgeFailure(normalizedReason, tagBatch, purgeError.getMessage());
			return false;
		}
	}

	private void logPurgeFailure(String normalizedReason, List<String> tags, @Nullable String rawErrorMessage) {
		log.warn(
			"CDN Cache-Tag purge failed (fail-open): reason={} tags={} endpoint={} error={}",
			normalizedReason,
			tags,
			invalidationEndpoint,
			stripLineBreaks(rawErrorMessage)
		);
		recordCounter("settlebook.cache.cdn.purge.errors.total", "provider", "cloud_cdn");
	}

	@SuppressWarnings("unchecked")
	private String getOrRefreshMetadataAccessToken(RestClient metadataClient) {
		Instant now = clock.instant();
		CachedBearerToken existing = cachedMetadataToken;
		if (existing != null && now.isBefore(existing.refreshBefore())) {
			return existing.tokenValue();
		}
		Map<String, Object> response = metadataClient.get()
			.uri(GCP_METADATA_TOKEN_URI)
			.header("Metadata-Flavor", "Google")
			.retrieve()
			.body(Map.class);
		Object accessToken = response == null ? null : response.get("access_token");
		if (!(accessToken instanceof String tokenValue) || tokenValue.isBlank()) {
			throw new IllegalStateException("Metadata server response did not contain access_token");
		}
		long expiresInSeconds = response.get("expires_in") instanceof Number numeric ? numeric.longValue() : 300L;
		long cacheSeconds = Math.max(15L, expiresInSeconds - TOKEN_REFRESH_MARGIN_SECONDS);
		cachedMetadataToken = new CachedBearerToken(tokenValue, now.plusSeconds(cacheSeconds));
		return tokenValue;
	}

	private static URI buildValidatedEndpoint(String baseUrl, String projectId, String urlMapName) {
		String trimmedProject = projectId == null ? "" : projectId.trim();
		String trimmedUrlMap = urlMapName == null ? "" : urlMapName.trim();
		if (!GCP_PROJECT_PATTERN.matcher(trimmedProject).matches()) {
			throw new IllegalArgumentException("Invalid GCP projectId for Cloud CDN purge: " + trimmedProject);
		}
		if (!URL_MAP_PATTERN.matcher(trimmedUrlMap).matches()) {
			throw new IllegalArgumentException("Invalid Cloud CDN urlMapName: " + trimmedUrlMap);
		}
		return URI.create(
			baseUrl + "/compute/v1/projects/" + trimmedProject + "/global/urlMaps/" + trimmedUrlMap + "/invalidateCache"
		);
	}

	private static String validateBaseUrl(String rawBaseUrl, boolean requireHttps) {
		String trimmed = rawBaseUrl == null ? "" : rawBaseUrl.trim();
		while (trimmed.endsWith("/")) {
			trimmed = trimmed.substring(0, trimmed.length() - 1);
		}
		boolean validScheme = requireHttps
			? trimmed.startsWith("https://")
			: (trimmed.startsWith("https://") || trimmed.startsWith("http://127.0.0.1"));
		if (!validScheme) {
			throw new IllegalArgumentException("Invalid Cloud CDN apiBaseUrl scheme: " + trimmed);
		}
		return trimmed;
	}

	private static @Nullable String validateHostFilter(@Nullable String rawHostFilter) {
		if (rawHostFilter == null || rawHostFilter.isBlank()) {
			return null;
		}
		String trimmed = rawHostFilter.trim();
		if (!HOST_FILTER_PATTERN.matcher(trimmed).matches()) {
			throw new IllegalArgumentException("Invalid Cloud CDN hostFilter: " + trimmed);
		}
		return trimmed;
	}

	static List<List<String>> partitionTags(List<String> cacheTags) {
		List<List<String>> batches = new ArrayList<>();
		for (int offset = 0; offset < cacheTags.size(); offset += MAX_TAGS_PER_CLOUD_CDN_REQUEST) {
			int end = Math.min(cacheTags.size(), offset + MAX_TAGS_PER_CLOUD_CDN_REQUEST);
			batches.add(List.copyOf(cacheTags.subList(offset, end)));
		}
		return List.copyOf(batches);
	}

	private static List<String> sanitizeTags(@Nullable List<String> cacheTags) {
		if (cacheTags == null || cacheTags.isEmpty()) {
			return List.of();
		}
		return cacheTags.stream()
			.filter(tag -> tag != null && !tag.isBlank())
			.map(String::trim)
			.filter(tag -> !tag.contains(",") && CLOUD_CDN_TAG_PATTERN.matcher(tag).matches())
			.distinct()
			.toList();
	}

	private static String normalizeReason(@Nullable String reason) {
		String cleaned = stripLineBreaks(reason);
		return cleaned.isEmpty() ? "unspecified" : cleaned;
	}

	private static String stripLineBreaks(@Nullable String rawText) {
		return rawText == null ? "" : rawText.replace("\r", " ").replace("\n", " ").trim();
	}

	private static RestClient buildBoundedRestClient() {
		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
		requestFactory.setReadTimeout(READ_TIMEOUT);
		return RestClient.builder().requestFactory(requestFactory).build();
	}

	private void appendToRing(CdnTagPurgeRecord purgeRecord) {
		synchronized (recentPurgeRing) {
			if (recentPurgeRing.size() >= MAX_RECENT_PURGES) {
				recentPurgeRing.removeLast();
			}
			recentPurgeRing.addFirst(purgeRecord);
		}
	}

	private void recordCounter(String metricName, String tagKey, String tagValue) {
		if (meterRegistry != null) {
			meterRegistry.counter(metricName, tagKey, tagValue).increment();
		}
	}

	@Override
	public List<CdnTagPurgeRecord> recentPurges() {
		synchronized (recentPurgeRing) {
			return List.copyOf(recentPurgeRing);
		}
	}

	@Override
	public long totalPurgeCount() {
		return totalPurges.get();
	}
}
