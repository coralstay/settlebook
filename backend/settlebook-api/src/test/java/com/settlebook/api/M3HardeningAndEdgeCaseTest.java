package com.settlebook.api;

import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.settlebook.api.ingestion.DeliveryEventIngestionService;
import com.settlebook.api.outbox.OutboxRelayWorker;
import com.settlebook.api.security.WebhookHmacSigner;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.service.TenantRuleService;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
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

		// 3. Malformed JSON with valid HMAC -> 400 Bad Request
		sendSigned(activeCode, "neg-secret", "{not-valid-json")
			.andExpect(status().isBadRequest());

		// 4. Unknown store code -> 404 Not Found
		sendSigned(activeCode, "neg-secret", baeminPayload("e-nostore", "ORDER_COMPLETED", "NO-SUCH-STORE", "O-404", now))
			.andExpect(status().isNotFound());

		// 5. Out-of-order cancel before original order exists -> 409 Conflict
		sendSigned(activeCode, "neg-secret", baeminPayload("e-ooo-cancel", "ORDER_CANCELLED", "NEG-01", "O-NEVER-EXISTED", now))
			.andExpect(status().isConflict());

		// 6. CORS preflight for local Vite console origin
		mockMvc.perform(options("/api/v1/auth/login")
				.header("Origin", "http://localhost:5173")
				.header("Access-Control-Request-Method", "POST"))
			.andExpect(status().isOk())
			.andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
			.andExpect(header().string("Access-Control-Allow-Credentials", "true"));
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
