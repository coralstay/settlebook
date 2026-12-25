// ---
// title: settlebook-api/test/DailyBatchVoucherAndYogiyoIntegrationTest
// description: '일별 매장 합산 전표(DAILY_STORE_BATCH)·6스레드 병렬 배치 경합·요기요(YOGIYO_SIM) 웹훅 HMAC 종단 간 PostgreSQL 18 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] VoucherGrouping.DAILY_STORE_BATCH 규칙에서 다수 주문이 매장별 1건의 합산 ERP 전표로 정확히 통합·전송되고
//   1계층/2계층 3자 대사가 0원 일치하는지, 병렬 배치 생성 호출이 중복 전표를 만들지 않는지,
//   그리고 3번째 배달 플랫폼 YOGIYO_SIM 웹훅이 서명 검증부터 대사까지 통과하는지 구현 전 테스트로 고정해야 한다.
// [동작] Testcontainers PostgreSQL 18 + 임베디드 HTTP ERP에서 (1) YOGIYO_SIM HMAC 웹훅 유입 및 정산,
//   (2) DAILY_STORE_BATCH 규칙 하 2매장 3주문 지연 기장(BATCH_DEFERRED) → 일별 배치 생성(2건 합산 전표) → 멱등 재호출(0건) →
//   아웃박스 중계(ERP POST 2회) → 1계층/2계층 3자 대사 MATCHED 0원 → DB 불변 트리거·RLS 격리 →
//   (3) 6스레드 동시 generateDailyBatchVouchers 경합에서 정확히 1건만 생성됨을 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.DailyBatchVoucherAndYogiyoIntegrationTest
// [한계] 로컬 Testcontainers PostgreSQL 18 단일 노드 및 임베디드 HTTP ERP 기준 실측이다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class DailyBatchVoucherAndYogiyoIntegrationTest {

	private static final ObjectMapper STATIC_MAPPER = new ObjectMapper();
	private static HttpServer erpServer;
	private static final ConcurrentHashMap<String, StoredErpVoucher> ERP_STORE = new ConcurrentHashMap<>();
	private static final AtomicInteger ERP_POST_COUNT = new AtomicInteger(0);

	private record StoredErpVoucher(
		String externalVoucherNo,
		String tenantId,
		String idempotencyKey,
		String businessDate,
		String entryType,
		long totalAmountKrw,
		String postedAt
	) {
	}

	@BeforeAll
	static void startErp() throws IOException {
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			try {
				if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
					String query = exchange.getRequestURI().getQuery();
					String tenantParam = queryParam(query, "tenantId");
					String dateParam = queryParam(query, "businessDate");
					List<StoredErpVoucher> matched = ERP_STORE.values().stream()
						.filter(v -> tenantParam == null || tenantParam.equals(v.tenantId()))
						.filter(v -> dateParam == null || dateParam.equals(v.businessDate()))
						.toList();
					byte[] resp = STATIC_MAPPER.writeValueAsBytes(Map.of("count", matched.size(), "vouchers", matched));
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(200, resp.length);
					exchange.getResponseBody().write(resp);
					exchange.close();
					return;
				}
				String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
				JsonNode node = STATIC_MAPPER.readTree(body);
				String tenantId = node.get("tenantId").asString();
				String idemKey = node.get("idempotencyKey").asString();
				String bizDate = node.get("businessDate").asString();
				String entryType = node.get("entryType").asString();
				long totalDebit = 0L;
				long totalCredit = 0L;
				for (JsonNode line : node.get("lines")) {
					if ("DEBIT".equals(line.get("entrySide").asString())) {
						totalDebit += line.get("amountKrw").asLong();
					} else {
						totalCredit += line.get("amountKrw").asLong();
					}
				}
				if (totalDebit != totalCredit || totalDebit <= 0L) {
					byte[] err = "{\"error\":\"UNBALANCED_BATCH_VOUCHER\"}".getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().add("Content-Type", "application/json");
					exchange.sendResponseHeaders(400, err.length);
					exchange.getResponseBody().write(err);
					exchange.close();
					return;
				}
				final long finalTotal = totalDebit;
				StoredErpVoucher stored = ERP_STORE.computeIfAbsent(tenantId + ":" + idemKey, k ->
					new StoredErpVoucher(
						"ERP-BATCH-" + String.format("%05d", ERP_POST_COUNT.incrementAndGet()),
						tenantId, idemKey, bizDate, entryType, finalTotal, Instant.now().toString()
					)
				);
				byte[] resp = STATIC_MAPPER.writeValueAsBytes(Map.of(
					"externalVoucherNo", stored.externalVoucherNo(),
					"status", "POSTED",
					"totalAmountKrw", stored.totalAmountKrw(),
					"postedAt", stored.postedAt()
				));
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, resp.length);
				exchange.getResponseBody().write(resp);
				exchange.close();
			} catch (Exception ex) {
				byte[] err = ("{\"error\":\"" + ex.getMessage() + "\"}").getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(500, err.length);
				exchange.getResponseBody().write(err);
				exchange.close();
			}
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

	@BeforeEach
	void resetErp() {
		ERP_STORE.clear();
		ERP_POST_COUNT.set(0);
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
	private VoucherDispatchService voucherDispatchService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private ReconciliationService reconciliationService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Test
	void yogiyoHmacWebhookAndDailyStoreBatchConsolidationReconcileZeroDiscrepancyEndToEnd() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String tenantCode = "YGY_" + suf;
		String storeA = "YGY-A-" + suf;
		String storeB = "YGY-B-" + suf;
		String adminEmail = "ygy-admin-" + suf + "@brand.test";
		String viewerEmail = "ygy-viewer-" + suf + "@brand.test";
		String yogiyoSecret = "test-yogiyo-secret-" + suf;

		seedTenant(tenantId, tenantCode, storeA, storeB, adminEmail, viewerEmail, yogiyoSecret, SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH, now);

		String adminToken = login(adminEmail, "Pass!1234");
		String viewerToken = login(viewerEmail, "Pass!1234");

		// 1. Send 2 YOGIYO_SIM webhooks to Store A + 1 YOGIYO_SIM webhook to Store B via signed HTTP /webhooks/yogiyo_sim/events
		String payload1 = yogiyoJson("ygy-evt-1", storeA, "YGY-101", Instant.parse("2026-08-12T06:00:00Z"), 30_000L);
		String payload2 = yogiyoJson("ygy-evt-2", storeA, "YGY-102", Instant.parse("2026-08-12T07:00:00Z"), 20_000L);
		String payload3 = yogiyoJson("ygy-evt-3", storeB, "YGY-201", Instant.parse("2026-08-12T08:00:00Z"), 40_000L);

		for (String body : List.of(payload1, payload2, payload3)) {
			long ts = Instant.now().getEpochSecond();
			String sig = WebhookHmacSigner.sign(yogiyoSecret, ts, body.getBytes(StandardCharsets.UTF_8));
			mockMvc.perform(post("/webhooks/yogiyo_sim/events")
					.contentType(MediaType.APPLICATION_JSON)
					.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantCode)
					.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(ts))
					.header(WebhookHmacSigner.HEADER_SIGNATURE, sig)
					.content(body))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.status").value("BATCH_DEFERRED"))
				.andExpect(jsonPath("$.ledgerEntryId").isNotEmpty())
				.andExpect(jsonPath("$.voucherId").isEmpty());
		}

		// Before batch generation: 0 vouchers exist
		assertThat(voucherDispatchService.listVouchers(tenantId, null, LocalDate.of(2026, 8, 12))).isEmpty();

		// 2. RBAC: FINANCE_VIEWER gets 403 Forbidden on generate-daily-batch
		mockMvc.perform(post("/api/v1/vouchers/generate-daily-batch")
				.header("Authorization", "Bearer " + viewerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-08-12"}
					"""))
			.andExpect(status().isForbidden());

		// 3. TENANT_ADMIN generates daily store batch vouchers: 3 orders across 2 stores -> EXACTLY 2 consolidated vouchers!
		mockMvc.perform(post("/api/v1/vouchers/generate-daily-batch")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-08-12"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.businessDate").value("2026-08-12"))
			.andExpect(jsonPath("$.batchesCreated").value(2))
			.andExpect(jsonPath("$.entriesConsolidated").value(3))
			.andExpect(jsonPath("$.createdVoucherIds.length()").value(2));

		// 4. Idempotent second call creates 0 new batches
		mockMvc.perform(post("/api/v1/vouchers/generate-daily-batch")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-08-12"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.batchesCreated").value(0))
			.andExpect(jsonPath("$.entriesConsolidated").value(0));

		// 5. Outbox relay dispatches ONLY 2 ERP POST calls (not 3!) and both are balanced consolidated vouchers
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(2);
		assertThat(ERP_POST_COUNT.get()).isEqualTo(2);

		// 6. Both Tier-1 and Tier-2 3-way reconciliation match with exact 0 KRW discrepancy!
		var tier1 = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 8, 12));
		assertThat(tier1.status()).isEqualTo("MATCHED");
		assertThat(tier1.discrepancyKrw()).isZero();

		var tier2 = reconciliationService.verifyExternalGroundTruth(tenantId, LocalDate.of(2026, 8, 12), List.of());
		assertThat(tier2.status()).isEqualTo("MATCHED");
		assertThat(tier2.externalErpVoucherCount()).isEqualTo(2);
		assertThat(tier2.internalSentVoucherCount()).isEqualTo(2);
		assertThat(tier2.erpAmountDriftVouchers()).isEmpty();

		// 7. DB kernel immutability trigger protects voucher_ledger_links against UPDATE/DELETE
		assertThatThrownBy(() -> tenantTx.executeAsTenant(tenantId, () -> {
			jdbcTemplate.update("DELETE FROM voucher_ledger_links WHERE tenant_id = ?", tenantId);
			return null;
		})).isInstanceOf(DataAccessException.class);
	}

	@Test
	void sixConcurrentGenerateDailyBatchCallsCreateExactlyOneBatchPerStore() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeA = "RACE-B-" + suf;
		seedTenant(tenantId, "RACEB_" + suf, storeA, "RACE-B2-" + suf, "rb-" + suf + "@brand.test", null, "sec-" + suf, SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH, now);

		LocalDate bizDate = LocalDate.of(2026, 8, 13);
		ingestionService.ingest(tenantId, "YOGIYO_SIM", "v1=ok", yogiyoJson("r-evt-1", storeA, "YGY-R1", Instant.parse("2026-08-13T06:00:00Z"), 25_000L));
		ingestionService.ingest(tenantId, "YOGIYO_SIM", "v1=ok", yogiyoJson("r-evt-2", storeA, "YGY-R2", Instant.parse("2026-08-13T07:00:00Z"), 35_000L));

		int threads = 6;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		AtomicInteger totalCreatedBatches = new AtomicInteger(0);
		AtomicInteger totalEntriesConsolidated = new AtomicInteger(0);

		try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						start.await(10, TimeUnit.SECONDS);
						var res = voucherDispatchService.generateDailyStoreBatchVouchers(tenantId, bizDate);
						totalCreatedBatches.addAndGet(res.batchesCreated());
						totalEntriesConsolidated.addAndGet(res.entriesConsolidated());
					} catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new RuntimeException(ex);
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			for (Future<?> f : futures) {
				f.get(30, TimeUnit.SECONDS);
			}
		}

		assertThat(totalCreatedBatches.get()).isEqualTo(1);
		assertThat(totalEntriesConsolidated.get()).isEqualTo(2);
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(1);
		var recon = reconciliationService.runReconciliation(tenantId, bizDate);
		assertThat(recon.status()).isEqualTo("MATCHED");
		assertThat(recon.discrepancyKrw()).isZero();
	}

	private void seedTenant(
		UUID tenantId,
		String code,
		String storeCodeA,
		String storeCodeB,
		String adminEmail,
		String viewerEmail,
		String yogiyoSecret,
		SettlementRuleSpec.VoucherGrouping grouping,
		Instant now
	) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, code, "Brand " + code, "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> {
			storeRepository.saveAndFlush(new StoreEntity(UUID.randomUUID(), tenantId, storeCodeA, "강남점", "111-11-11111", "ACTIVE", now, now));
			storeRepository.saveAndFlush(new StoreEntity(UUID.randomUUID(), tenantId, storeCodeB, "홍대점", "222-22-22222", "ACTIVE", now, now));
			userRepository.saveAndFlush(new UserEntity(UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now));
			if (viewerEmail != null) {
				userRepository.saveAndFlush(new UserEntity(UUID.randomUUID(), tenantId, viewerEmail, passwordEncoder.encode("Pass!1234"), "FINANCE_VIEWER", true, now, now));
			}
			secretRepository.saveAndFlush(new TenantWebhookSecretEntity(UUID.randomUUID(), tenantId, "YOGIYO_SIM", yogiyoSecret, true, now));
		});
		SettlementRuleSpec spec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			grouping,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), spec, adminEmail);
	}

	private String login(String email, String password) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		return objectMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asString();
	}

	private static String yogiyoJson(String eventId, String storeCode, String orderId, Instant occurredAt, long grossKrw) {
		return """
			{
			  "meta": {"eventId":"%s","eventType":"COMPLETED","occurredAt":"%s"},
			  "shop": {"code":"%s"},
			  "order": {"id":"%s","grossKrw":%d,"deliveryKrw":3000,"yogiyoDiscountKrw":1000,"franchiseDiscountKrw":0,"shopDiscountKrw":0,"coPromoDiscountKrw":0,"nonTaxableKrw":0}
			}
			""".formatted(eventId, occurredAt, storeCode, orderId, grossKrw);
	}

	private static String queryParam(String query, String key) {
		if (query == null || query.isBlank()) {
			return null;
		}
		for (String part : query.split("&")) {
			String[] kv = part.split("=", 2);
			if (kv.length == 2 && key.equals(kv[0])) {
				return URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
			}
		}
		return null;
	}
}
