// ---
// title: settlebook-api/test/PoolSaturationAndForwardedIpIntegrationTest
// description: '실제 HikariCP pool=4·Tomcat RemoteIpValve 환경에서 동시 리프레시 교착 해소, 실풀 고갈 503(API+웹훅), XFF 스푸핑 차단을 실증하는 비정상 경로 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] MockMvc와 합성 예외는 JpaTransactionManager의 CannotCreateTransactionException(실제 HTTP 500),
//   4스레드 리프레시 REQUIRES_NEW 자기 교착, Tomcat RemoteIpValve의 우측 비신뢰 IP 추출을 검증하지 못한다.
// [동작] RANDOM_PORT Tomcat과 HIKARI_MAX_POOL_SIZE=4·connection-timeout=500ms 환경에서
//   (1) 4명 동시 /api/v1/auth/refresh 무교착, (2) 4커넥션 점유 시 API·웹훅 모두 HTTP 503 + Retry-After: 2 반환,
//   (3) 스푸핑된 좌측 X-Forwarded-For 15연타 시 11번째부터 HTTP 429 차단 및 실제 IP 기록을 실측 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests '*PoolSaturationAndForwardedIpIntegrationTest*'로 검증한다.
// [한계] 로컬 루프백 소켓(127.0.0.1)은 internal-proxies에 포함되어 있어 우측 프록시 홉(203.0.113.77)을 실클라이언트 IP로 모사한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.security.application.AuthService;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(
	webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
	properties = {
		"spring.datasource.hikari.maximum-pool-size=4",
		"spring.datasource.hikari.minimum-idle=1",
		"spring.datasource.hikari.connection-timeout=500",
		"settlebook.rate-limit.enabled=true",
		"settlebook.rate-limit.auth-requests-per-minute=6",
		"settlebook.rate-limit.auth-burst-capacity=10"
	}
)
class PoolSaturationAndForwardedIpIntegrationTest {

	@LocalServerPort
	private int serverPort;

	@Autowired
	private DataSource dataSource;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private TenantWebhookSecretRepository webhookSecretRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private AuthService authService;

	@Autowired
	private MeterRegistry meterRegistry;

	@Autowired
	private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

	private final HttpClient httpClient = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(5))
		.build();

	@Test
	void fourConcurrentTokenRefreshesDoNotSelfDeadlockOnFourConnectionPool() throws Exception {
		UUID tenantId = seedTenant("POOL4_REF_" + UUID.randomUUID().toString().substring(0, 8));
		int concurrentUsers = 4;
		List<String> refreshTokens = new ArrayList<>();
		for (int index = 0; index < concurrentUsers; index++) {
			String email = "pool4-refresh-" + index + "-" + UUID.randomUUID().toString().substring(0, 6) + "@settlebook.dev";
			seedUser(tenantId, email, "Pool4!Pass2026");
			AuthService.AuthTokens issued = authService.login(email, "Pool4!Pass2026", null, null, "198.51.100.10", "junit");
			refreshTokens.add(issued.refreshToken());
		}

		CyclicBarrier releaseBarrier = new CyclicBarrier(concurrentUsers);
		try (ExecutorService executor = Executors.newFixedThreadPool(concurrentUsers)) {
			List<Future<AuthService.AuthTokens>> futures = new ArrayList<>();
			for (String refreshToken : refreshTokens) {
				futures.add(executor.submit(() -> {
					releaseBarrier.await(5, TimeUnit.SECONDS);
					return authService.refresh(refreshToken, "198.51.100.10", "junit");
				}));
			}
			for (Future<AuthService.AuthTokens> future : futures) {
				AuthService.AuthTokens rotated = future.get(10, TimeUnit.SECONDS);
				assertThat(rotated.accessToken()).isNotBlank();
				assertThat(rotated.refreshToken()).isNotBlank();
			}
		}
	}

	@Test
	void realHikariPoolExhaustionReturns503WithRetryAfterOnBothApiAndWebhookFilter() throws Exception {
		String tenantCode = "POOL4_SAT_" + UUID.randomUUID().toString().substring(0, 8);
		UUID tenantId = seedTenant(tenantCode);
		String secret = "pool4-webhook-secret-key";
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", secret, true, Instant.now()
		));
		String email = "pool4-sat-" + UUID.randomUUID().toString().substring(0, 6) + "@settlebook.dev";
		seedUser(tenantId, email, "Pool4!Pass2026");
		AuthService.AuthTokens tokens = authService.login(email, "Pool4!Pass2026", null, null, "198.51.100.20", "junit");

		double shedCountBefore = meterRegistry.counter("settlebook.api.shed.total", "reason", "db_saturation_503").count();

		// Exhaust all 4 HikariCP connections deterministically
		List<Connection> heldConnections = new ArrayList<>();
		try {
			for (int slot = 0; slot < 4; slot++) {
				heldConnections.add(dataSource.getConnection());
			}

			// 1. Authenticated API endpoint must return 503 Retry-After: 2 (NOT unhandled 500)
			HttpRequest apiRequest = HttpRequest.newBuilder(
					URI.create("http://127.0.0.1:" + serverPort + "/api/v1/reports/daily-settlements?from=2026-12-01&to=2026-12-26")
				)
				.header("Authorization", "Bearer " + tokens.accessToken())
				.header("X-Forwarded-For", "203.0.113.41")
				.GET()
				.build();
			HttpResponse<String> apiResponse = httpClient.send(apiRequest, HttpResponse.BodyHandlers.ofString());
			assertThat(apiResponse.statusCode()).isEqualTo(503);
			assertThat(apiResponse.headers().firstValue("Retry-After")).contains("2");

			// 2. Webhook servlet filter DB lookup must also shed cleanly with 503 Retry-After: 2 (NOT Tomcat 500)
			String payload = "{\"eventId\":\"evt-sat-1\",\"orderId\":\"ord-sat-1\"}";
			long timestampSeconds = Instant.now().getEpochSecond();
			String signature = WebhookHmacSigner.sign(secret, timestampSeconds, payload.getBytes(StandardCharsets.UTF_8));
			HttpRequest webhookRequest = HttpRequest.newBuilder(
					URI.create("http://127.0.0.1:" + serverPort + "/webhooks/baemin_sim/events")
				)
				.header("Content-Type", "application/json")
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantCode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, Long.toString(timestampSeconds))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, signature)
				.header("X-Forwarded-For", "203.0.113.42")
				.POST(HttpRequest.BodyPublishers.ofString(payload))
				.build();
			HttpResponse<String> webhookResponse = httpClient.send(webhookRequest, HttpResponse.BodyHandlers.ofString());
			assertThat(webhookResponse.statusCode()).isEqualTo(503);
			assertThat(webhookResponse.headers().firstValue("Retry-After")).contains("2");
		} finally {
			for (Connection heldConnection : heldConnections) {
				heldConnection.close();
			}
		}

		double shedCountAfter = meterRegistry.counter("settlebook.api.shed.total", "reason", "db_saturation_503").count();
		assertThat(shedCountAfter).isGreaterThanOrEqualTo(shedCountBefore + 2.0d);
	}

	@Test
	void tomcatRemoteIpValveBlocksLeftmostXForwardedForRateLimitSpoofing() throws Exception {
		int status429Count = 0;
		int statusNon429Count = 0;
		String realClientIpAppendedByFrontProxy = "203.0.113.77";
		String loginBody = "{\"email\":\"nonexistent-xff-probe@settlebook.dev\",\"password\":\"Wrong!Pass2026\"}";

		for (int attempt = 1; attempt <= 15; attempt++) {
			String attackerSpoofedLeftIp = "198.51.100." + attempt;
			HttpRequest loginRequest = HttpRequest.newBuilder(
					URI.create("http://127.0.0.1:" + serverPort + "/api/v1/auth/login")
				)
				.header("Content-Type", "application/json")
				.header("X-Forwarded-For", attackerSpoofedLeftIp + ", " + realClientIpAppendedByFrontProxy)
				.POST(HttpRequest.BodyPublishers.ofString(loginBody))
				.build();
			HttpResponse<String> response = httpClient.send(loginRequest, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() == 429) {
				status429Count++;
			} else {
				statusNon429Count++;
			}
		}

		// Auth burst capacity is 10 (refill = 6/min = 1 token per 10s);
		// attacker rotating leftmost XFF MUST still be rate-limited on attempts 11..15
		assertThat(statusNon429Count).isEqualTo(10);
		assertThat(status429Count).isEqualTo(5);

		// Also verify statutory security_audit_logs records the rightmost proxy-appended IP, never spoofed leftmost IP
		UUID auditTenantId = seedTenant("XFF_AUDIT_" + UUID.randomUUID().toString().substring(0, 8));
		String auditEmail = "xff-audit-" + UUID.randomUUID().toString().substring(0, 8) + "@settlebook.dev";
		String rawPassword = "Valid!Pass2026";
		seedUser(auditTenantId, auditEmail, rawPassword);
		String realAuditClientIp = "203.0.113.88";
		String spoofedAuditClientIp = "198.51.100.99";
		HttpRequest auditLoginRequest = HttpRequest.newBuilder(
				URI.create("http://127.0.0.1:" + serverPort + "/api/v1/auth/login")
			)
			.header("Content-Type", "application/json")
			.header("X-Forwarded-For", spoofedAuditClientIp + ", " + realAuditClientIp)
			.POST(HttpRequest.BodyPublishers.ofString(
				"{\"email\":\"" + auditEmail + "\",\"password\":\"" + rawPassword + "\"}"
			))
			.build();
		HttpResponse<String> auditLoginResponse = httpClient.send(
			auditLoginRequest,
			HttpResponse.BodyHandlers.ofString()
		);
		assertThat(auditLoginResponse.statusCode()).isEqualTo(200);

		Integer realIpAuditCount = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM security_audit_logs WHERE tenant_id = ? AND client_ip = ?",
			Integer.class,
			auditTenantId,
			realAuditClientIp
		);
		Integer spoofedIpAuditCount = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM security_audit_logs WHERE tenant_id = ? AND client_ip = ?",
			Integer.class,
			auditTenantId,
			spoofedAuditClientIp
		);
		assertThat(realIpAuditCount).isGreaterThanOrEqualTo(1);
		assertThat(spoofedIpAuditCount).isEqualTo(0);
	}

	private UUID seedTenant(String tenantCode) {
		UUID tenantId = UUID.randomUUID();
		Instant now = Instant.now();
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, tenantCode, "ACTIVE", now, now));
		return tenantId;
	}

	private void seedUser(UUID tenantId, String email, String rawPassword) {
		Instant now = Instant.now();
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(),
			tenantId,
			email,
			passwordEncoder.encode(rawPassword),
			"TENANT_ADMIN",
			true,
			now,
			now
		));
	}
}
