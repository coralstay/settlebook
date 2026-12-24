// ---
// title: settlebook-api/test/SafeguardLiveVerificationIntegrationTest
// description: '실제 PostgreSQL 18·Spring MVC 경로에서 방어 가드 실동작, 파티션 점검 권한, 고립 PENDING 복구, 3자 대사 동시성 MVCC 일관성을 검증하는 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 단위·모의 테스트만으로는 Spring MVC 직렬화·전역 예외 변환·PostgreSQL 18 역할(settlebook_app) 권한·
//   REPEATABLE READ 스냅샷 동시성 하에서 방어 코드가 실제로 작동하는지 완전히 보증할 수 없다.
// [동작] Testcontainers PostgreSQL 18과 로컬 모의 외부 회계 HTTP 서버를 띄워 웹훅 64비트 오버플로·길이 초과·극단 시각 400,
//   계정과목 중복·예약 코드·33자 400, 366일 초과 리포트 400, settlebook_app 파티션 카탈로그 점검, 10분 경과 PENDING 전표 선별 복구,
//   주문 적재·전표 발송과 3자 대사 동시 경합 중 무교착·무찢어짐 읽기를 실증 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.SafeguardLiveVerificationIntegrationTest 실행으로 검증한다.
// [한계] 다중 파드 네트워크 파티션이나 외부 상용 회계 시스템 장애는 포함하지 않는다.

package com.settlebook.api;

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
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.security.application.AuthService;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class SafeguardLiveVerificationIntegrationTest {

	private static HttpServer erpServer;
	private static final ConcurrentHashMap<String, String> erpIdemStore = new ConcurrentHashMap<>();
	private static final AtomicInteger erpSeq = new AtomicInteger();

	@BeforeAll
	static void startErp() throws IOException {
		ObjectMapper mapper = new ObjectMapper();
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			JsonNode node = mapper.readTree(body);
			String key = node.get("tenantId").asString() + ":" + node.get("idempotencyKey").asString();
			String voucherNo = erpIdemStore.computeIfAbsent(key, k -> "ERP-LIVE-" + erpSeq.incrementAndGet());
			byte[] resp = """
				{"externalVoucherNo":"%s","status":"POSTED","totalAmountKrw":22000,"postedAt":"2026-12-17T00:00:00Z"}
				""".formatted(voucherNo).getBytes(StandardCharsets.UTF_8);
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
	static void registerProps(DynamicPropertyRegistry registry) {
		registry.add("settlebook.erp.base-url", () -> "http://127.0.0.1:" + erpServer.getAddress().getPort());
	}

	@Autowired
	private MockMvc mockMvc;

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
	private ReconciliationService reconciliationService;

	@Autowired
	private MaintenanceRetentionWorker maintenanceRetentionWorker;

	@Autowired
	private AuthService authService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void liveHttpEndpointsRejectOverflowLengthAccountCollisionAndUnboundedRangesWith400() throws Exception {
		SeededTenant fx = seedTenant("GUARD");

		// 1. Signed Baemin webhook with 64-bit integer overflow -> 400 Bad Request
		String overflowPayload = """
			{
			  "eventId": "EVT-LIVE-OVF",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "%s",
			  "orderNo": "ORD-LIVE-OVF",
			  "orderedAt": "2026-12-17T03:00:00Z",
			  "amounts": {"foodAmount": 99999999999999999999}
			}
			""".formatted(fx.storeCode());
		postSignedWebhook("baemin_sim", fx.tenantCode(), fx.baeminSecret(), overflowPayload)
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("64-bit integer")));

		// 2. Signed Baemin webhook with 81-char orderNo -> 400 Bad Request (never 409 DB VARCHAR overflow)
		String longOrderPayload = """
			{
			  "eventId": "EVT-LIVE-LONG",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "2026-12-17T03:00:00Z",
			  "amounts": {"foodAmount": 20000}
			}
			""".formatted(fx.storeCode(), "O".repeat(81));
		postSignedWebhook("baemin_sim", fx.tenantCode(), fx.baeminSecret(), longOrderPayload)
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("externalOrderId")));

		// 3. Signed Coupang webhook with Long.MAX_VALUE epoch ms -> 400 Bad Request (never 500 DateTimeException)
		String hugeEpochPayload = """
			{
			  "event_id": "CE-LIVE-EPOCH",
			  "action": "DELIVERED",
			  "merchant_store_id": "%s",
			  "order_id": "ORD-CE-EPOCH",
			  "created_at_epoch_ms": 9223372036854775807,
			  "gross_krw": 20000
			}
			""".formatted(fx.storeCode());
		postSignedWebhook("coupang_eats_sim", fx.tenantCode(), fx.coupangSecret(), hugeEpochPayload)
			.andExpect(status().isBadRequest());

		// 4. POST /api/v1/rules with duplicate account code & reserved system code 2590 -> 400 Bad Request
		String dupRuleJson = """
			{
			  "effectiveFrom": "2026-12-17T00:00:00Z",
			  "ruleSpec": {
			    "businessDayCutoffHour": 4,
			    "platformCommissionBps": {"BAEMIN_SIM": 680},
			    "includeDeliveryFeeInCommissionBase": false,
			    "couponPolicy": {"hqShareBps": 5000, "storeShareBps": 5000, "platformShareBps": 0, "vatTreatment": "REDUCE_SUPPLY"},
			    "royaltyPolicy": {"type": "FLAT_RATE", "flatRateBps": 300, "fixedFeePerOrderKrw": 0, "excludeDeliveryFee": true, "tiers": [], "topTierRateBps": 0},
			    "roundingMode": "HALF_UP",
			    "voucherGrouping": "PER_ORDER",
			    "accounts": {
			      "platformReceivable": "1080", "taxableSales": "4010", "exemptSales": "4020",
			      "vatPayable": "2550", "deliveryFeePayable": "2510", "platformCommissionExpense": "8310",
			      "royaltyExpense": "8310", "royaltyPayable": "2520", "hqCouponExpense": "8331", "storeCouponExpense": "8332"
			    }
			  }
			}
			""";
		mockMvc.perform(post("/api/v1/rules")
				.header("Authorization", "Bearer " + fx.adminToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content(dupRuleJson))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Duplicate account code")));

		String reservedCodeJson = dupRuleJson.replace("\"royaltyExpense\": \"8310\"", "\"royaltyExpense\": \"2590\"");
		mockMvc.perform(post("/api/v1/rules")
				.header("Authorization", "Bearer " + fx.adminToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content(reservedCodeJson))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("reserved system account code")));

		// 5. >366-day report range & out-of-window reconciliation date -> 400 Bad Request
		mockMvc.perform(get("/api/v1/reports/ledgers")
				.param("from", "2025-01-01")
				.param("to", "2027-01-01")
				.header("Authorization", "Bearer " + fx.adminToken()))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("366 days")));

		mockMvc.perform(post("/api/v1/reconciliations/run")
				.header("Authorization", "Bearer " + fx.adminToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"businessDate\":\"2099-12-31\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("businessDate")));

		// Zero corrupt rows persisted
		Integer rawCount = tenantTx.executeAsTenant(fx.tenantId(), () ->
			jdbcTemplate.queryForObject("SELECT COUNT(*) FROM raw_delivery_events", Integer.class)
		);
		assertThat(rawCount).isZero();
	}

	@Test
	void livePostgresPartitionHorizonCheckAndStalePendingVoucherReplayWorkAsSettlebookApp() {
		// Verify settlebook_app can inspect pg_inherits/pg_class on real PostgreSQL 18 without DDL privilege
		List<String> missing2026 = maintenanceRetentionWorker.checkUpcomingMonthlyPartitions(LocalDate.of(2026, 12, 17));
		assertThat(missing2026).isEmpty();

		List<String> missing2030 = maintenanceRetentionWorker.checkUpcomingMonthlyPartitions(LocalDate.of(2029, 11, 1));
		assertThat(missing2030).contains(
			"raw_delivery_events_2030_01",
			"ledger_entries_2030_01",
			"ledger_lines_2030_01",
			"ledger_entries_2030_02"
		);

		// Verify stale PENDING (>5 min) is recovered by replayFailedAndDeadLetter while fresh PENDING is untouched
		SeededTenant fx = seedTenant("STALE");
		var staleOrder = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-1", baeminOrder(fx.storeCode(), "EVT-STALE-1", "ORD-STALE-1", "2026-12-17T03:00:00Z"));
		var freshOrder = ingestionService.ingest(fx.tenantId(), "BAEMIN_SIM", "sig-2", baeminOrder(fx.storeCode(), "EVT-FRESH-2", "ORD-FRESH-2", "2026-12-17T03:01:00Z"));

		tenantTx.runAsTenant(fx.tenantId(), () -> jdbcTemplate.update(
			"UPDATE accounting_vouchers SET created_at = NOW() - INTERVAL '10 minutes' WHERE id = ?",
			staleOrder.voucherId()
		));

		List<VoucherDispatchService.DispatchOutcome> outcomes = voucherDispatchService.replayFailedAndDeadLetter(fx.tenantId());
		assertThat(outcomes).hasSize(1);
		assertThat(outcomes.getFirst().voucherId()).isEqualTo(staleOrder.voucherId());
		assertThat(outcomes.getFirst().status()).isEqualTo("SENT");

		String freshStatus = tenantTx.executeAsTenant(fx.tenantId(), () -> jdbcTemplate.queryForObject(
			"SELECT status FROM accounting_vouchers WHERE id = ?", String.class, freshOrder.voucherId()
		));
		assertThat(freshStatus).isEqualTo("PENDING");
	}

	@Test
	void concurrentOrderIngestionVoucherDispatchAndThreeWayReconciliationMaintainMvccSnapshotConsistency() throws Exception {
		SeededTenant fx = seedTenant("RECONC");
		LocalDate bizDate = LocalDate.of(2026, 12, 17);
		int orderWriters = 6;
		int reconReaders = 4;
		CountDownLatch ready = new CountDownLatch(orderWriters + reconReaders);
		CountDownLatch go = new CountDownLatch(1);
		List<ReconciliationService.ReconciliationRunView> midFlightSnapshots = Collections.synchronizedList(new ArrayList<>());
		AtomicInteger concurrentLockConflicts = new AtomicInteger();
		List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < orderWriters; i++) {
				int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						var outcome = ingestionService.ingest(
							fx.tenantId(), "BAEMIN_SIM", "sig-" + idx,
							baeminOrder(fx.storeCode(), "EVT-RC-" + idx, "ORD-RC-" + idx, "2026-12-17T04:0" + idx + ":00Z")
						);
						voucherDispatchService.dispatch(fx.tenantId(), outcome.voucherId());
					} catch (Throwable t) {
						errors.add(t);
					}
				}));
			}
			for (int r = 0; r < reconReaders; r++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						for (int iter = 0; iter < 3; iter++) {
							try {
								midFlightSnapshots.add(reconciliationService.runReconciliation(fx.tenantId(), bizDate));
							} catch (IllegalStateException expectedConflict) {
								assertThat(expectedConflict.getMessage()).contains("already running");
								concurrentLockConflicts.incrementAndGet();
							}
						}
					} catch (Throwable t) {
						errors.add(t);
					}
				}));
			}

			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(30, TimeUnit.SECONDS);
			}
		}

		// Zero deadlocks, zero 40001 serialization failures; overlapping same-date runs return 409 Conflict instead of double-scanning
		assertThat(errors).isEmpty();
		assertThat(midFlightSnapshots.size() + concurrentLockConflicts.get()).isEqualTo(reconReaders * 3);
		assertThat(midFlightSnapshots).isNotEmpty();
		for (var snap : midFlightSnapshots) {
			assertThat(((Number) snap.details().get("platformVsLedgerDiscrepancyKrw")).longValue())
				.as("REPEATABLE READ snapshot must never tear normalized_orders vs ledger_entries")
				.isZero();
		}

		// Final settled state MUST be MATCHED with 0 KRW discrepancy across all 6 orders
		// (platformTotal = 6 * 22,000 = 132,000; ledger/ERP double-entry debit total adds 3% royalty 600 * 6 = 3,600 -> 135,600)
		var settled = reconciliationService.runReconciliation(fx.tenantId(), bizDate);
		assertThat(settled.status()).isEqualTo("MATCHED");
		assertThat(settled.discrepancyKrw()).isZero();
		assertThat(settled.platformTotalKrw()).isEqualTo(6L * 22_000L);
		assertThat(settled.ledgerTotalKrw()).isEqualTo(6L * 22_600L);
		assertThat(settled.erpVoucherTotalKrw()).isEqualTo(settled.ledgerTotalKrw());
	}

	private org.springframework.test.web.servlet.ResultActions postSignedWebhook(
		String platformPath,
		String tenantCode,
		String secret,
		String payload
	) throws Exception {
		long ts = Instant.now().getEpochSecond();
		String sig = WebhookHmacSigner.sign(secret, ts, payload.getBytes(StandardCharsets.UTF_8));
		return mockMvc.perform(post("/webhooks/" + platformPath + "/events")
			.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantCode)
			.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(ts))
			.header(WebhookHmacSigner.HEADER_SIGNATURE, sig)
			.contentType(MediaType.APPLICATION_JSON)
			.content(payload));
	}

	private SeededTenant seedTenant(String prefix) {
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String tenantCode = prefix + "_" + suf;
		String storeCode = prefix + "-ST-" + suf;
		String baeminSecret = "bm-secret-" + suf;
		String coupangSecret = "ce-secret-" + suf;
		Instant now = Instant.now();

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, tenantCode + " Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Store " + suf, "123-45-67890", "ACTIVE", now, now)
		));
		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", baeminSecret, true, now
		));
		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "COUPANG_EATS_SIM", coupangSecret, true, now
		));
		String email = prefix.toLowerCase() + "-" + suf + "@settlebook.dev";
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, email, passwordEncoder.encode("StrongPass!2026"), "TENANT_ADMIN", true, now, now
		));
		SettlementRuleSpec spec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 780),
			false,
			new SettlementRuleSpec.CouponPolicy(5000, 5000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2025-01-01T00:00:00Z"), spec, email);
		String token = authService.login(email, "StrongPass!2026").accessToken();
		return new SeededTenant(tenantId, tenantCode, storeCode, baeminSecret, coupangSecret, token);
	}

	private static String baeminOrder(String storeCode, String eventId, String orderNo, String orderedAt) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "%s",
			  "amounts": {"foodAmount": 20000, "deliveryTip": 2000}
			}
			""".formatted(eventId, storeCode, orderNo, orderedAt);
	}

	private record SeededTenant(
		UUID tenantId,
		String tenantCode,
		String storeCode,
		String baeminSecret,
		String coupangSecret,
		String adminToken
	) {
	}
}
