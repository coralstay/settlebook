// ---
// title: settlebook-api/voucher/infra/CloudRunIdentityTokenProvider
// description: '비공개 Cloud Run 내부 서비스 호출용 OIDC 신원 토큰을 안전하게 검증·캐시·갱신하는 헬퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] Cloud Run 내부 IAM 신원 토큰 발급·만료 파싱·출발지 검증 로직을 ErpClientConfig에서 분리해
//   단일 책임과 순환 복잡도 상한(CC <= 7)을 유지해야 한다.
// [동작] HTTPS 대상 출처를 엄격 검증하고 메타데이터 서버에서 OIDC 토큰을 조회·캐시하며,
//   401/403 응답 시 1회 강제 갱신 후 재시도하는 ClientHttpRequestInterceptor를 생성한다.
// [확인] FailurePointSafeguardTest 및 checkstyleMain으로 검증한다.
// [한계] Google Compute Engine 메타데이터 서버(metadata.google.internal)가 존재하는 Cloud Run 런타임 전용이다.

package com.settlebook.api.voucher.infra;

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
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Thread-safe cached Cloud Run OIDC Identity Token provider and origin-enforcing HTTP interceptor.
 */
final class CloudRunIdentityTokenProvider {

	private static final Pattern JWT_EXP_PATTERN = Pattern.compile("\"exp\"\\s*:\\s*(\\d+)");

	private final HttpClient httpClient;
	private final HttpsOriginTarget originTarget;
	private final URI metadataUri;
	private final ReentrantLock lock = new ReentrantLock();
	private final AtomicReference<CachedIdToken> cache = new AtomicReference<>();

	private CloudRunIdentityTokenProvider(HttpClient httpClient, HttpsOriginTarget originTarget, URI metadataUri) {
		this.httpClient = httpClient;
		this.originTarget = originTarget;
		this.metadataUri = metadataUri;
	}

	static ClientHttpRequestInterceptor createInterceptor(String baseUrl, HttpClient httpClient) {
		HttpsOriginTarget originTarget = parseHttpsOriginTarget(baseUrl);
		URI metadataUri = buildMetadataIdentityUri(originTarget);
		CloudRunIdentityTokenProvider provider = new CloudRunIdentityTokenProvider(httpClient, originTarget, metadataUri);
		return provider::intercept;
	}

	private ClientHttpResponse intercept(
		org.springframework.http.HttpRequest request,
		byte[] body,
		org.springframework.http.client.ClientHttpRequestExecution execution
	) throws IOException {
		assertOriginMatches(request.getURI(), originTarget);
		request.getHeaders().set(HttpHeaders.AUTHORIZATION, "Bearer " + resolveToken(false));
		ClientHttpResponse response = execution.execute(request, body);
		int status = response.getStatusCode().value();
		if (status == 401 || status == 403) {
			response.close();
			request.getHeaders().set(HttpHeaders.AUTHORIZATION, "Bearer " + resolveToken(true));
			return execution.execute(request, body);
		}
		return response;
	}

	private String resolveToken(boolean forceRefresh) throws IOException {
		String cached = tryReadCachedToken(forceRefresh, Instant.now());
		if (cached != null) {
			return cached;
		}
		lock.lock();
		try {
			Instant now = Instant.now();
			String doubleChecked = tryReadCachedToken(forceRefresh, now);
			if (doubleChecked != null) {
				return doubleChecked;
			}
			String freshToken = fetchTokenFromMetadataServer();
			cache.set(new CachedIdToken(freshToken, parseJwtExpirationOrDefault(freshToken, now)));
			return freshToken;
		} finally {
			lock.unlock();
		}
	}

	private String tryReadCachedToken(boolean forceRefresh, Instant now) {
		if (forceRefresh) {
			return null;
		}
		CachedIdToken current = cache.get();
		if (current != null && now.isBefore(current.expiresAt())) {
			return current.token();
		}
		return null;
	}

	private String fetchTokenFromMetadataServer() throws IOException {
		HttpRequest metadataRequest = HttpRequest.newBuilder(metadataUri)
			.timeout(Duration.ofSeconds(2))
			.header("Metadata-Flavor", "Google")
			.GET()
			.build();
		try {
			HttpResponse<String> response = httpClient.send(metadataRequest, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() != 200 || response.body() == null || response.body().isBlank()) {
				throw new IOException("Cloud Run metadata identity token request failed with HTTP " + response.statusCode());
			}
			return response.body().trim();
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted while fetching Cloud Run identity token", interruptedException);
		}
	}

	private static HttpsOriginTarget parseHttpsOriginTarget(String baseUrl) {
		URI target = URI.create(baseUrl.trim());
		boolean isValidHttpsHost = "https".equalsIgnoreCase(target.getScheme())
			&& target.getHost() != null
			&& !target.getHost().isBlank()
			&& target.getUserInfo() == null;
		if (!isValidHttpsHost) {
			throw new IllegalArgumentException(
				"internalIamAuthEnabled requires an https:// ERP baseUrl without userinfo"
			);
		}
		int normalizedPort = target.getPort() == 443 ? -1 : target.getPort();
		return new HttpsOriginTarget(target.getHost(), normalizedPort);
	}

	private static URI buildMetadataIdentityUri(HttpsOriginTarget originTarget) {
		String audience = originTarget.normalizedPort() > 0
			? "https://" + originTarget.host() + ":" + originTarget.normalizedPort()
			: "https://" + originTarget.host();
		return URI.create(
			"http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity?audience="
				+ URLEncoder.encode(audience, StandardCharsets.UTF_8)
				+ "&format=full"
		);
	}

	private static void assertOriginMatches(URI requestUri, HttpsOriginTarget expectedOrigin) throws IOException {
		int requestPort = requestUri.getPort() == 443 ? -1 : requestUri.getPort();
		boolean originMatches = "https".equalsIgnoreCase(requestUri.getScheme())
			&& expectedOrigin.host().equalsIgnoreCase(requestUri.getHost())
			&& requestPort == expectedOrigin.normalizedPort();
		if (!originMatches) {
			throw new IOException("Refusing to attach Cloud Run OIDC identity token to mismatched origin");
		}
	}

	private static Instant parseJwtExpirationOrDefault(String jwt, Instant now) {
		Instant fallback = now.plus(Duration.ofMinutes(45));
		try {
			String[] parts = jwt.split("\\.");
			if (parts.length < 2) {
				return fallback;
			}
			String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
			Matcher matcher = JWT_EXP_PATTERN.matcher(payloadJson);
			if (!matcher.find()) {
				return fallback;
			}
			long expEpochSeconds = Long.parseLong(matcher.group(1));
			Instant safeExpiry = Instant.ofEpochSecond(expEpochSeconds).minusSeconds(60);
			return safeExpiry.isAfter(now) ? safeExpiry : now.plusSeconds(10);
		} catch (IllegalArgumentException exception) {
			return fallback;
		}
	}

	private record CachedIdToken(String token, Instant expiresAt) {
	}

	private record HttpsOriginTarget(String host, int normalizedPort) {
	}
}
