// ---
// title: settlebook-api/test/M3HardeningAndEdgeCaseTest
// description: '8개 가상 스레드 아웃박스 동시 릴레이·교차 테넌트 재전송 차단·예외 경로 ProblemDetail·CORS 하드닝 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 다중 워커 동시성 하 FOR UPDATE SKIP LOCKED 정확히 1회 릴레이, RLS 기반 타 테넌트 전표 재전송 공격 차단,
//   비활성 계정·정지 테넌트·손상 JSON·미등록 매장·선취소 충돌의 표준 오류 응답 및 CORS 프리플라이트를 검증한다.
// [동작] 준비: Testcontainers PostgreSQL 17과 임베디드 HTTP ERP 서버에 활성/정지 테넌트·비활성 사용자·10건 이벤트 시드 →
//   실행: 8개 가상 스레드 동시 relayPendingForTenant, 테넌트 B 토큰으로 테넌트 A 전표 재전송, 부정 경로 5종 및 OPTIONS CORS 호출 →
//   단언: 총 발행·ERP 수신 각 10건(잔여 PENDING 0건), 교차 테넌트 404, 부정 경로 401/400/404/409, CORS 허용 헤더 일치 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 워커 크래시 후 아웃박스 가시성 리스(Visibility Lease) 만료 재획득 경로는 ConcurrencyStressIntegrationTest가 별도 검증한다.

package com.settlebook.api;

import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

/**
 * Hardening, concurrency, negative-path, and cross-tenant security tests on real PostgreSQL 17:
 * 1. 8 concurrent virtual-thread workers relaying outbox via FOR UPDATE SKIP LOCKED (exact once, 0 duplicates)
 * 2. Cross-tenant voucher replay attack blocked by PostgreSQL RLS (HTTP 404)
 * 3. Out-of-order cancellation before order completion -> 409 Conflict
 * 4. Malformed JSON (400), unknown store (404), disabled user (401), suspended tenant webhook (401)
 * 5. CORS preflight headers verified for frontend console origin
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class M3HardeningAndEdgeCaseTest {

	private static HttpServer erpServer;
	private static final AtomicInteger ERP_ACCEPTED_COUNT = new AtomicInteger(0);

	@BeforeAll
	static void startErp() throws IOException {
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			exchange.getRequestBody().readAllBytes();
			int seq = ERP_ACCEPTED_COUNT.incrementAndGet();
			byte[] resp = """
				{"externalVoucherNo":"ERP-CONC-%05d","status":"POSTED","totalAmountKrw":20000,"postedAt":"%s"}
				""".formatted(seq, Instant.now()).getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, resp.length);
			exchange.getResponseBody().write(resp);
			exchange.close();
		});
		erpServer.start();
	}

	@AfterAll
	static void stopErp() {
		if (erpServer != null) {
			erpServer.stop(0);
		}
	}

	@DynamicPropertySource
	static void registerErp(DynamicPropertyRegistry registry) {
		registry.add("settlebook.erp.base-url", () -> "http://127.0.0.1:" + erpServer.getAddress().getPort());
	}

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private TenantWebhookSecretRepository secretRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private DSLContext dsl;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Test
	void concurrentOutboxWorkersWithSkipLockedProcessEveryEventWithoutDeadlock() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String storeCode = "CONC-" + suffix;

		seedActiveTenant(tenantId, "CONC_" + suffix, storeCode, "conc-secret", now);

		int eventCount = 10;
		for (int i = 1; i <= eventCount; i++) {
			ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=ok", baeminPayload("evt-c-" + i, "ORDER_COMPLETED", storeCode, "ORD-C-" + i, now));
		}

		int beforeErpCalls = ERP_ACCEPTED_COUNT.get();

		// Launch 8 concurrent virtual threads competing on the same tenant's PENDING outbox rows.
		// Atomic FOR UPDATE SKIP LOCKED + visibility lease must guarantee EXACTLY eventCount relays (0 duplicates).
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Callable<Integer>> tasks = new ArrayList<>();
			for (int w = 0; w < 8; w++) {
				tasks.add(() -> outboxRelayWorker.relayPendingForTenant(tenantId));
			}
			List<Future<Integer>> futures = pool.invokeAll(tasks);
			int totalPublished = 0;
			for (Future<Integer> f : futures) {
				totalPublished += f.get();
			}
			assertThat(totalPublished).isEqualTo(eventCount);
		}
		assertThat(ERP_ACCEPTED_COUNT.get() - beforeErpCalls).isEqualTo(eventCount);

		// All 10 outbox rows must reach PUBLISHED with 0 remaining PENDING
		Integer remainingPending = tenantTx.executeAsTenant(tenantId, () ->
			dsl.selectCount()
				.from(OUTBOX_EVENTS)
				.where(OUTBOX_EVENTS.STATUS.eq("PENDING"))
				.fetchSingle(0, Integer.class)
		);
		assertThat(remainingPending).isEqualTo(0);
	}

	@Test
	void crossTenantVoucherReplayAttackIsBlockedByPostgreSqlRls() throws Exception {
		Instant now = Instant.now();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String sufA = tenantA.toString().substring(0, 8);
		String sufB = tenantB.toString().substring(0, 8);

		seedActiveTenant(tenantA, "TA_" + sufA, "ST-A", "sec-a", now);
		seedActiveTenant(tenantB, "TB_" + sufB, "ST-B", "sec-b", now);

		String adminBEmail = "admin-b-" + sufB + "@brand.test";
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantB, adminBEmail, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now
		));

		var ingested = ingestionService.ingest(tenantA, "BAEMIN_SIM", "v1=ok",
			baeminPayload("evt-a-priv", "ORDER_COMPLETED", "ST-A", "ORD-A-PRIV", now));
		assertThat(ingested.voucherId()).isNotNull();

		String tokenB = login(adminBEmail, "Pass!1234");
		mockMvc.perform(post("/api/v1/vouchers/" + ingested.voucherId() + "/replay")
				.header("Authorization", "Bearer " + tokenB))
			.andExpect(status().isNotFound());
	}

	@Test
	void negativePathsReturnStandardizedProblemDetailResponses() throws Exception {
		Instant now = Instant.now();
		UUID activeTenant = UUID.randomUUID();
		UUID suspendedTenant = UUID.randomUUID();
		String suf = activeTenant.toString().substring(0, 8);
		String activeCode = "NEG_" + suf;
		String suspCode = "SUSP_" + suf;

		seedActiveTenant(activeTenant, activeCode, "NEG-01", "neg-secret", now);
		tenantRepository.saveAndFlush(new TenantEntity(suspendedTenant, suspCode, "Suspended Brand", "SUSPENDED", now, now));
		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), suspendedTenant, "BAEMIN_SIM", "susp-secret", true, now
		));

		String disabledEmail = "disabled-" + suf + "@brand.test";
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), activeTenant, disabledEmail, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", false, now, now
		));

		// 1. Disabled user cannot log in -> 401
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"Pass!1234"}
					""".formatted(disabledEmail)))
			.andExpect(status().isUnauthorized());

		// 2. Suspended tenant webhook -> 401
		sendSigned(suspCode, "susp-secret", baeminPayload("e-susp", "ORDER_COMPLETED", "NEG-01", "O-SUSP", now))
			.andExpect(status().isUnauthorized());

		// 3. Malformed JSON with valid HMAC -> 400 Bad Request with sanitized message (no internal class leakage)
		MvcResult badJsonResult = sendSigned(activeCode, "neg-secret", "{not-valid-json")
			.andExpect(status().isBadRequest())
			.andReturn();
		assertThat(badJsonResult.getResponse().getContentAsString())
			.contains("Malformed JSON request payload")
			.doesNotContain("tools.jackson")
			.doesNotContain("com.settlebook");

		// 3b. OWASP API4: Oversized webhook payload (> 256 KiB) -> 413 Payload Too Large before heap exhaustion
		String hugePayload = "{\"pad\":\"" + "A".repeat(270_000) + "\"}";
		sendSigned(activeCode, "neg-secret", hugePayload)
			.andExpect(status().isPayloadTooLarge());

		// 4. Unknown store code -> 404 Not Found
		sendSigned(activeCode, "neg-secret", baeminPayload("e-nostore", "ORDER_COMPLETED", "NO-SUCH-STORE", "O-404", now))
			.andExpect(status().isNotFound());

		// 5. Out-of-order cancel before original order exists -> 409 Conflict
		sendSigned(activeCode, "neg-secret", baeminPayload("e-ooo-cancel", "ORDER_CANCELLED", "NEG-01", "O-NEVER-EXISTED", now))
			.andExpect(status().isConflict());

		// 6. CORS preflight (X-Settlebook-Cohort allowed) + actual CORS response (X-Settlebook-Revision exposed) & OWASP A05 headers
		mockMvc.perform(options("/api/v1/capabilities")
				.header("Origin", "http://localhost:5173")
				.header("Access-Control-Request-Method", "GET")
				.header("Access-Control-Request-Headers", "Authorization, X-Settlebook-Cohort"))
			.andExpect(status().isOk())
			.andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
			.andExpect(header().string("Access-Control-Allow-Credentials", "true"))
			.andExpect(header().string("Access-Control-Allow-Headers", org.hamcrest.Matchers.containsString("X-Settlebook-Cohort")))
			.andExpect(header().string("X-Content-Type-Options", "nosniff"))
			.andExpect(header().string("X-Frame-Options", "DENY"))
			.andExpect(header().string("Referrer-Policy", "no-referrer"))
			.andExpect(header().exists("Content-Security-Policy"));

		mockMvc.perform(post("/api/v1/auth/logout")
				.header("Origin", "http://localhost:3000"))
			.andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"))
			.andExpect(header().string("Access-Control-Expose-Headers", org.hamcrest.Matchers.containsString("X-Settlebook-Revision")))
			.andExpect(header().string("Access-Control-Expose-Headers", org.hamcrest.Matchers.containsString("Retry-After")));

		// Untrusted cross-origin caller MUST still be rejected with 403 Invalid CORS request
		mockMvc.perform(post("/api/v1/auth/logout")
				.header("Origin", "https://evil.example.com"))
			.andExpect(status().isForbidden())
			.andExpect(content().string("Invalid CORS request"));
	}

	private org.springframework.test.web.servlet.ResultActions sendSigned(String tenantCode, String secret, String payload) throws Exception {
		long ts = Instant.now().getEpochSecond();
		String sig = WebhookHmacSigner.sign(secret, ts, payload.getBytes(StandardCharsets.UTF_8));
		return mockMvc.perform(post("/webhooks/baemin_sim/events")
			.contentType(MediaType.APPLICATION_JSON)
			.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantCode)
			.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(ts))
			.header(WebhookHmacSigner.HEADER_SIGNATURE, sig)
			.content(payload));
	}

	private void seedActiveTenant(UUID tenantId, String tenantCode, String storeCode, String secret, Instant now) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, tenantCode + " Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Store " + storeCode, "123-45-67890", "ACTIVE", now, now)
		));
		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", secret, true, now
		));
		SettlementRuleSpec spec = new SettlementRuleSpec(
			0, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, now.minusSeconds(3600), spec, "seed@brand.test");
	}

	private String baeminPayload(String eventId, String eventType, String storeCode, String orderNo, Instant orderedAt) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "%s",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "%s",
			  "amounts": {
			    "foodAmount": 20000,
			    "deliveryTip": 2000,
			    "baeminCoupon": 0,
			    "brandCoupon": 0,
			    "storeCoupon": 0,
			    "sharedPromoCoupon": 0,
			    "vatExemptAmount": 0
			  }
			}
			""".formatted(eventId, eventType, storeCode, orderNo, orderedAt).trim();
	}

	private String login(String email, String password) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		return objectMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
	}
}
