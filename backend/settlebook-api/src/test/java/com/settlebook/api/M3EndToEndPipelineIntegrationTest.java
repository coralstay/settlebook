// ---
// title: settlebook-api/test/M3EndToEndPipelineIntegrationTest
// description: '양대 배달 플랫폼 정규화·중복 멱등성·취소 역분개·ERP 503 서킷 브레이커 복구 M3 종단 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-26'
// ---
// [왜] 배민·쿠팡이츠 상이 스키마 정규화, 3회 중복 웹훅 멱등 무시, 주문 취소 역분개와 일별 정산 0원 상계,
//   외부 ERP 503 장애 시 Resilience4j 서킷 브레이커 개방·자동 복구·실패 전표 일괄 재전송(오차 0원)을 종단 검증한다.
// [동작] 준비: Testcontainers PostgreSQL 17과 로컬 임베디드 HTTP ERP 서버 기동 후 테넌트·규칙·비밀 키 시드 →
//   실행: 배민 3회 중복 + 쿠팡 1회 웹훅·아웃박스 릴레이·취소 웹훅 역분개, 503 장애 하 6건 릴레이·서킷 OPEN 확인·복구 후 replay-failed 호출 →
//   단언: 중복 0건·일별 정산 전 컬럼 0원 상계·4회 호출 후 서킷 OPEN(미허용 2건)·복구 후 6건 SENT 및 원장-ERP 순합계 0원 차이 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] HTTP 429 속도 제한(Retry-After)이나 소켓 읽기 타임아웃 장애 시나리오,
//   그리고 다른 영업일로 넘어간 익일 취소 역분개 집계 검증은 포함하지 않는다.

package com.settlebook.api;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * M3 End-to-End Pipeline Integration Tests on real PostgreSQL 17 + real HTTP external ERP boundary:
 * 1. Dual delivery platform normalization (BAEMIN_SIM nested camelCase + COUPANG_EATS_SIM flat snake_case)
 * 2. 3x duplicate webhook idempotency (zero duplicate ledgers or ERP vouchers)
 * 3. Order cancellation reversal entry + ERP reversal voucher netting to exact 0 KRW
 * 4. External ERP HTTP 503 outage -> Resilience4j CircuitBreaker OPEN -> auto-recovery -> batch replay -> 0 KRW discrepancy
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class M3EndToEndPipelineIntegrationTest {

	private static HttpServer erpServer;
	private static final AtomicBoolean ERP_OUTAGE_503 = new AtomicBoolean(false);
	private static final AtomicInteger ERP_HTTP_CALLS = new AtomicInteger(0);
	private static final ConcurrentHashMap<String, RecordedErpVoucher> ERP_VOUCHERS = new ConcurrentHashMap<>();
	private static final ObjectMapper STATIC_MAPPER = new ObjectMapper();

	@BeforeAll
	static void startEmbeddedErpServer() throws IOException {
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			if (ERP_OUTAGE_503.get()) {
				ERP_HTTP_CALLS.incrementAndGet();
				byte[] err = """
					{"error":"ERP_UNAVAILABLE","message":"Simulated 503 outage"}
					""".getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(503, err.length);
				exchange.getResponseBody().write(err);
				exchange.close();
				return;
			}
			if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
				byte[] emptyLookup = "{\"count\":0,\"vouchers\":[]}".getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, emptyLookup.length);
				exchange.getResponseBody().write(emptyLookup);
				exchange.close();
				return;
			}
			ERP_HTTP_CALLS.incrementAndGet();
			byte[] raw = exchange.getRequestBody().readAllBytes();
			JsonNode req = STATIC_MAPPER.readTree(raw);
			String tenantId = req.get("tenantId").asText();
			String idemKey = req.get("idempotencyKey").asText();
			String entryType = req.get("entryType").asText();
			long debitSum = 0L;
			for (JsonNode line : req.get("lines")) {
				if ("DEBIT".equals(line.get("entrySide").asText())) {
					debitSum += line.get("amountKrw").asLong();
				}
			}
			String compositeKey = tenantId + ":" + idemKey;
			long finalDebit = debitSum;
			RecordedErpVoucher saved = ERP_VOUCHERS.computeIfAbsent(compositeKey, k -> new RecordedErpVoucher(
				"ERP-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
				tenantId,
				idemKey,
				entryType,
				finalDebit
			));

			String respJson = """
				{"externalVoucherNo":"%s","status":"POSTED","totalAmountKrw":%d,"postedAt":"%s"}
				""".formatted(saved.voucherNo(), saved.amountKrw(), Instant.now().toString());
			byte[] respBytes = respJson.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, respBytes.length);
			exchange.getResponseBody().write(respBytes);
			exchange.close();
		});
		erpServer.start();
	}

	@AfterAll
	static void stopEmbeddedErpServer() {
		if (erpServer != null) {
			erpServer.stop(0);
		}
	}

	@DynamicPropertySource
	static void registerErpBaseUrl(DynamicPropertyRegistry registry) {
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
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private VoucherDispatchService voucherDispatchService;

	@Autowired
	private CircuitBreaker accountingErpCircuitBreaker;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private DSLContext dsl;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@BeforeEach
	void resetErpAndCircuitBreaker() {
		ERP_OUTAGE_503.set(false);
		ERP_HTTP_CALLS.set(0);
		ERP_VOUCHERS.clear();
		accountingErpCircuitBreaker.reset();
	}

	@Test
	void dualPlatformNormalizationDuplicateIdempotencyAndCancellationReversal() throws Exception {
		TenantFixture fx = createTenantFixture("M3_NORM");
		Instant orderTime = Instant.parse("2026-12-13T04:00:00Z");

		// 1. BAEMIN_SIM nested camelCase webhook sent 3x (duplicate delivery simulation)
		String baeminPayload = baeminOrderJson("evt-bm-1", "ORDER_COMPLETED", fx.storeCode(), "BM-100", orderTime, 30_000L);
		sendSignedWebhook("baemin_sim", fx.tenantCode(), fx.baeminSecret(), baeminPayload)
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("PROCESSED"));
		sendSignedWebhook("baemin_sim", fx.tenantCode(), fx.baeminSecret(), baeminPayload)
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("DUPLICATE_IGNORED"));
		sendSignedWebhook("baemin_sim", fx.tenantCode(), fx.baeminSecret(), baeminPayload)
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("DUPLICATE_IGNORED"));

		// 2. COUPANG_EATS_SIM flat snake_case webhook
		String coupangPayload = """
			{
			  "event_id": "evt-ce-1",
			  "action": "DELIVERED",
			  "merchant_store_id": "%s",
			  "order_id": "CE-200",
			  "created_at_epoch_ms": %d,
			  "gross_krw": 25000,
			  "rider_fee_krw": 2000,
			  "platform_coupon_krw": 1000,
			  "brand_coupon_krw": 0,
			  "store_coupon_krw": 0,
			  "promo_shared_krw": 1000,
			  "tax_free_krw": 0
			}
			""".formatted(fx.storeCode(), orderTime.toEpochMilli()).trim();
		sendSignedWebhook("coupang_eats_sim", fx.tenantCode(), fx.coupangSecret(), coupangPayload)
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("PROCESSED"));

		// Relay outbox -> dispatches exactly 2 vouchers to external ERP (0 duplicates)
		int relayed = outboxRelayWorker.relayPendingForTenant(fx.tenantId());
		assertThat(relayed).isEqualTo(2);

		List<VoucherDispatchService.VoucherView> vouchers = voucherDispatchService.listVouchers(fx.tenantId(), "SENT", null);
		assertThat(vouchers).hasSize(2);
		assertThat(ERP_VOUCHERS.values().stream().filter(v -> v.tenantId().equals(fx.tenantId().toString())).count())
			.isEqualTo(2);

		// 3. Cancellation webhook for BM-100 -> generates REVERSAL ledger & ERP reversal voucher
		String cancelPayload = baeminOrderJson("evt-bm-1-cancel", "ORDER_CANCELLED", fx.storeCode(), "BM-100", orderTime.plusSeconds(300), 30_000L);
		sendSignedWebhook("baemin_sim", fx.tenantCode(), fx.baeminSecret(), cancelPayload)
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("REVERSED"));

		assertThat(outboxRelayWorker.relayPendingForTenant(fx.tenantId())).isEqualTo(1);

		// Verify net ERP posted total == net Ledger total (exact 0 KRW discrepancy)
		long ledgerNet = computeNetLedgerTotal(fx.tenantId());
		long erpNet = computeNetErpTotal(fx.tenantId());
		assertThat(ledgerNet).isEqualTo(erpNet);
		assertThat(ledgerNet).isGreaterThan(0L);

		// Verify DAILY_STORE_SETTLEMENTS for BAEMIN_SIM (1 completed + 1 cancelled same day) nets to exact 0 KRW across every financial column
		var baeminDaily = tenantTx.executeAsTenant(fx.tenantId(), () ->
			dsl.selectFrom(DAILY_STORE_SETTLEMENTS)
				.where(DAILY_STORE_SETTLEMENTS.PLATFORM_CODE.eq("BAEMIN_SIM"))
				.fetchSingle()
		);
		assertThat(baeminDaily.getOrderCount()).isEqualTo(1);
		assertThat(baeminDaily.getCancelledCount()).isEqualTo(1);
		assertThat(baeminDaily.getGrossSalesKrw()).isEqualTo(0L);
		assertThat(baeminDaily.getPlatformFeeKrw()).isEqualTo(0L);
		assertThat(baeminDaily.getRoyaltyFeeKrw()).isEqualTo(0L);
		assertThat(baeminDaily.getDeliveryFeeKrw()).isEqualTo(0L);
		assertThat(baeminDaily.getCouponHqKrw()).isEqualTo(0L);
		assertThat(baeminDaily.getCouponStoreKrw()).isEqualTo(0L);
		assertThat(baeminDaily.getVatAmountKrw()).isEqualTo(0L);
		assertThat(baeminDaily.getNetSettlementKrw()).isEqualTo(0L);
	}

	@Test
	void erpOutageTripsResilience4jCircuitBreakerAndReplayRecoversZeroWonDiscrepancy() throws Exception {
		TenantFixture fx = createTenantFixture("M3_CHAOS");
		String adminToken = loginAs(fx.adminEmail(), "StrongPass!123");
		Instant baseTime = Instant.parse("2026-12-13T05:00:00Z");

		// 1. Ingest 6 orders via webhooks while ERP is down with HTTP 503
		ERP_OUTAGE_503.set(true);
		for (int i = 1; i <= 6; i++) {
			String payload = baeminOrderJson(
				"evt-chaos-" + i, "ORDER_COMPLETED", fx.storeCode(), "BM-CH-" + i,
				baseTime.plusSeconds(i * 10L), 20_000L + (i * 1_000L)
			);
			sendSignedWebhook("baemin_sim", fx.tenantCode(), fx.baeminSecret(), payload)
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.status").value("PROCESSED"));
		}

		// 2. Relay outbox during 503 outage -> slidingWindowSize=4 trips CircuitBreaker OPEN on call 4,
		// so calls 5 and 6 are short-circuited without hitting the remote ERP HTTP server!
		outboxRelayWorker.relayPendingForTenant(fx.tenantId());

		assertThat(accountingErpCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
		assertThat(ERP_HTTP_CALLS.get()).isEqualTo(4); // Calls 5 & 6 blocked by OPEN circuit breaker!

		// Verify circuit breaker observability endpoint reports OPEN state
		mockMvc.perform(get("/api/v1/vouchers/circuit-breaker")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.state").value("OPEN"))
			.andExpect(jsonPath("$.notPermittedCalls").value(2));

		// All 6 vouchers preserved safely in FAILED state (0 lost)
		Integer failedCount = tenantTx.executeAsTenant(fx.tenantId(), () ->
			dsl.selectCount()
				.from(ACCOUNTING_VOUCHERS)
				.where(ACCOUNTING_VOUCHERS.STATUS.eq("FAILED"))
				.fetchSingle(0, Integer.class)
		);
		assertThat(failedCount).isEqualTo(6);

		// 3. Recover external ERP and wait for CircuitBreaker automatic OPEN -> HALF_OPEN transition
		ERP_OUTAGE_503.set(false);
		long deadlineNanos = System.nanoTime() + java.time.Duration.ofSeconds(3).toNanos();
		while (accountingErpCircuitBreaker.getState() == CircuitBreaker.State.OPEN && System.nanoTime() < deadlineNanos) {
			Thread.sleep(50);
		}
		assertThat(accountingErpCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

		// 4. Replay all failed vouchers via authenticated TENANT_ADMIN endpoint
		mockMvc.perform(post("/api/v1/vouchers/replay-failed")
				.header("Authorization", "Bearer " + adminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(6));

		assertThat(accountingErpCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

		// 5. Verify ALL 6 vouchers are SENT and Ledger total == ERP total (0 KRW discrepancy!)
		List<VoucherDispatchService.VoucherView> sent = voucherDispatchService.listVouchers(fx.tenantId(), "SENT", null);
		assertThat(sent).hasSize(6);
		assertThat(computeNetLedgerTotal(fx.tenantId())).isEqualTo(computeNetErpTotal(fx.tenantId()));
	}

	private long computeNetLedgerTotal(UUID tenantId) {
		return tenantTx.executeAsTenant(tenantId, () -> {
			long orig = dsl.selectFrom(LEDGER_ENTRIES)
				.where(LEDGER_ENTRIES.ENTRY_TYPE.eq("ORIGINAL"))
				.fetch()
				.stream()
				.mapToLong(r -> r.getTotalDebitKrw())
				.sum();
			long rev = dsl.selectFrom(LEDGER_ENTRIES)
				.where(LEDGER_ENTRIES.ENTRY_TYPE.eq("REVERSAL"))
				.fetch()
				.stream()
				.mapToLong(r -> r.getTotalDebitKrw())
				.sum();
			return orig - rev;
		});
	}

	private long computeNetErpTotal(UUID tenantId) {
		String tid = tenantId.toString();
		long orig = ERP_VOUCHERS.values().stream()
			.filter(v -> v.tenantId().equals(tid) && !"REVERSAL".equals(v.entryType()))
			.mapToLong(RecordedErpVoucher::amountKrw)
			.sum();
		long rev = ERP_VOUCHERS.values().stream()
			.filter(v -> v.tenantId().equals(tid) && "REVERSAL".equals(v.entryType()))
			.mapToLong(RecordedErpVoucher::amountKrw)
			.sum();
		return orig - rev;
	}

	private org.springframework.test.web.servlet.ResultActions sendSignedWebhook(
		String platformPath,
		String tenantCode,
		String secret,
		String payload
	) throws Exception {
		long ts = Instant.now().getEpochSecond();
		String sig = WebhookHmacSigner.sign(secret, ts, payload.getBytes(StandardCharsets.UTF_8));
		return mockMvc.perform(post("/webhooks/" + platformPath + "/events")
			.contentType(MediaType.APPLICATION_JSON)
			.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantCode)
			.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(ts))
			.header(WebhookHmacSigner.HEADER_SIGNATURE, sig)
			.content(payload));
	}

	private String baeminOrderJson(
		String eventId,
		String eventType,
		String storeCode,
		String orderNo,
		Instant orderedAt,
		long foodAmount
	) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "%s",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "%s",
			  "amounts": {
			    "foodAmount": %d,
			    "deliveryTip": 3000,
			    "baeminCoupon": 1000,
			    "brandCoupon": 500,
			    "storeCoupon": 500,
			    "sharedPromoCoupon": 0,
			    "vatExemptAmount": 0
			  }
			}
			""".formatted(eventId, eventType, storeCode, orderNo, orderedAt.toString(), foodAmount).trim();
	}

	private String loginAs(String email, String password) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		return objectMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
	}

	private TenantFixture createTenantFixture(String prefix) {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = prefix + "_" + suffix;
		String storeCode = "ST-" + suffix;
		String adminEmail = "ops-" + suffix + "@brand.test";
		String baeminSecret = "secret-bm-" + suffix;
		String coupangSecret = "secret-ce-" + suffix;

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, prefix + " Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Test Store", "888-88-88888", "ACTIVE", now, now)
		));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("StrongPass!123"), "TENANT_ADMIN", true, now, now
		));
		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", baeminSecret, true, now
		));
		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "COUPANG_EATS_SIM", coupangSecret, true, now
		));

		SettlementRuleSpec ruleSpec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), ruleSpec, adminEmail);

		return new TenantFixture(tenantId, tenantCode, storeCode, adminEmail, baeminSecret, coupangSecret);
	}

	private record TenantFixture(
		UUID tenantId,
		String tenantCode,
		String storeCode,
		String adminEmail,
		String baeminSecret,
		String coupangSecret
	) {
	}

	private record RecordedErpVoucher(
		String voucherNo,
		String tenantId,
		String idempotencyKey,
		String entryType,
		long amountKrw
	) {
	}
}
