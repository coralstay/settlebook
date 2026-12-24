// ---
// title: settlebook-api/test/OrderSearchPartialRefundAndCsvIntegrationTest
// description: '배달 주문 검색·1:1 원장/전표 드릴다운·부분 환불(부가세 안분·마감 차단·멱등성·3자 대사 일치) 및 UTF-8 BOM/수식 주입 방어 CSV 내보내기 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 주문 검색 필터·1:1 추적, 부분 환불 시 복식부기 균형·부가세 안분·마감 기간 차단·과환불 차단·웹훅 전액 취소 이중 환불 차단·
//   3자 대사 0원 일치, 그리고 Excel 호환 UTF-8 BOM + OWASP CSV 수식 주입 방어가 실제 PostgreSQL 18과 HTTP API에서 깨지지 않는지 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18 + 임베디드 HTTP ERP에서 테넌트 A·B를 생성하고, 수식 주입 패턴 매장명(=HYPERLINK)을 포함한 주문 적재 후
//   검색·드릴다운·부분 환불·중복 멱등 재호출·마감일 차단(409)·초과 환불 차단(409)·전액 취소 차단·3자 대사 MATCHED·CSV 내보내기·RLS 격리를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.OrderSearchPartialRefundAndCsvIntegrationTest 실행으로 검증한다.
// [한계] CSV 내보내기는 서비스 상한(일별 정산 500건, 원장 2,000전표) 이내의 동기 응답을 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class OrderSearchPartialRefundAndCsvIntegrationTest {

	private static HttpServer erpServer;
	private static final AtomicInteger ERP_SEQ = new AtomicInteger(0);

	@BeforeAll
	static void startErp() throws IOException {
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			exchange.getRequestBody().readAllBytes();
			int n = ERP_SEQ.incrementAndGet();
			byte[] resp = """
				{"externalVoucherNo":"ERP-SLICE2-%05d","status":"POSTED","totalAmountKrw":11000,"postedAt":"%s"}
				""".formatted(n, Instant.now()).getBytes(StandardCharsets.UTF_8);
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
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Test
	void orderDrillDownPartialRefundAndFormulaSafeCsvExportWorkEndToEnd() throws Exception {
		Instant now = Instant.now();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String sufA = tenantA.toString().substring(0, 8);
		String sufB = tenantB.toString().substring(0, 8);
		String adminA = "ord-a-" + sufA + "@brand.test";
		String viewerA = "ord-v-" + sufA + "@brand.test";
		String adminB = "ord-b-" + sufB + "@brand.test";
		String storeCodeA = "ORD-A-" + sufA;
		String storeCodeB = "ORD-B-" + sufB;

		// Include CSV formula-injection payload in store name to verify OWASP neutralization
		seedTenant(tenantA, "ORD_A_" + sufA, storeCodeA, "=HYPERLINK(\"http://evil\",\"강남점\")", adminA, viewerA, now);
		seedTenant(tenantB, "ORD_B_" + sufB, storeCodeB, "홍대점", adminB, null, now);

		String tokenA = login(adminA, "Pass!1234");
		String viewerTokenA = login(viewerA, "Pass!1234");
		String tokenB = login(adminB, "Pass!1234");

		Instant orderTime = Instant.parse("2026-07-10T06:00:00Z");
		ingestionService.ingest(
			tenantA, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-s2-1", "ORDER_COMPLETED", storeCodeA, "BM-ORDER-777", orderTime, 30_000L)
		);
		ingestionService.ingest(
			tenantA, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-s2-2", "ORDER_COMPLETED", storeCodeA, "BM-OTHER-888", orderTime.plusSeconds(60), 20_000L)
		);
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantA)).isEqualTo(2);

		// 1. Order list + externalOrderId substring search
		MvcResult listRes = mockMvc.perform(get("/api/v1/orders")
				.header("Authorization", "Bearer " + viewerTokenA)
				.param("from", "2026-07-10")
				.param("to", "2026-07-10")
				.param("query", "777"))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].externalOrderId").value("BM-ORDER-777"))
			.andExpect(jsonPath("$[0].orderStatus").value("COMPLETED"))
			.andExpect(jsonPath("$[0].netPaymentKrw").value(33000))
			.andReturn();
		String orderId = objectMapper.readTree(listRes.getResponse().getContentAsString()).get(0).get("id").asString();

		// 2. Order 1:1 drill-down returns order + ORIGINAL ledger + SENT voucher
		mockMvc.perform(get("/api/v1/orders/{orderId}", orderId)
				.header("Authorization", "Bearer " + viewerTokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.order.externalOrderId").value("BM-ORDER-777"))
			.andExpect(jsonPath("$.totalRefundedKrw").value(0))
			.andExpect(jsonPath("$.remainingRefundableKrw").value(33000))
			.andExpect(jsonPath("$.ledgerEntries.length()").value(1))
			.andExpect(jsonPath("$.vouchers.length()").value(1))
			.andExpect(jsonPath("$.vouchers[0].status").value("SENT"));

		// 3. RBAC: FINANCE_VIEWER cannot issue partial refund
		mockMvc.perform(post("/api/v1/orders/{orderId}/partial-refund", orderId)
				.header("Authorization", "Bearer " + viewerTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-07-11","refundAmountKrw":11000,"reason":"권한 차단","idempotencyKey":"pref-v-1"}
					"""))
			.andExpect(status().isForbidden());

		// 4. Close period through 2026-07-10 -> partial refund into closed period 2026-07-10 rejected with 409 Conflict
		mockMvc.perform(post("/api/v1/accounting/periods/close")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"closedThroughDate":"2026-07-10","reason":"7월 10일 마감"}
					"""))
			.andExpect(status().isOk());

		mockMvc.perform(post("/api/v1/orders/{orderId}/partial-refund", orderId)
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-07-10","refundAmountKrw":11000,"reason":"마감일 차단 검증","idempotencyKey":"pref-closed-1"}
					"""))
			.andExpect(status().isConflict());

		// 5. Over-refund > netPaymentKrw (33,000) rejected with 409 Conflict
		mockMvc.perform(post("/api/v1/orders/{orderId}/partial-refund", orderId)
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-07-11","refundAmountKrw":40000,"reason":"초과 환불 차단","idempotencyKey":"pref-over-1"}
					"""))
			.andExpect(status().isConflict());

		// 6. Valid partial refund 11,000 KRW on open date 2026-07-11 (VAT 1,000 + Supply 10,000) + idempotent replay
		String prefBody = """
			{"businessDate":"2026-07-11","refundAmountKrw":11000,"reason":"사이드 메뉴 품절 부분 환불","idempotencyKey":"pref-ok-1"}
			""";
		MvcResult prefRes = mockMvc.perform(post("/api/v1/orders/{orderId}/partial-refund", orderId)
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(prefBody))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.duplicateIgnored").value(false))
			.andExpect(jsonPath("$.refundAmountKrw").value(11000))
			.andExpect(jsonPath("$.remainingRefundableKrw").value(22000))
			.andExpect(jsonPath("$.orderStatus").value("PARTIALLY_CANCELLED"))
			.andReturn();
		JsonNode prefJson = objectMapper.readTree(prefRes.getResponse().getContentAsString());

		mockMvc.perform(post("/api/v1/orders/{orderId}/partial-refund", orderId)
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(prefBody))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.duplicateIgnored").value(true))
			.andExpect(jsonPath("$.ledgerEntryId").value(prefJson.get("ledgerEntryId").asString()));

		// 7. Full webhook cancellation after partial refund is blocked to prevent double refund
		assertThatThrownBy(() -> ingestionService.ingest(
			tenantA, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-s2-full-cancel-blocked", "ORDER_CANCELLED", storeCodeA, "BM-ORDER-777", orderTime.plusSeconds(300), 30_000L)
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("partially refunded");

		// 8. Relay partial refund voucher -> BOTH 2026-07-10 (closed) AND 2026-07-11 (partial refund) reconcile MATCHED 0 KRW!
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantA)).isEqualTo(1);

		mockMvc.perform(post("/api/v1/reconciliations/run")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-07-10"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("MATCHED"))
			.andExpect(jsonPath("$.discrepancyKrw").value(0));

		mockMvc.perform(post("/api/v1/reconciliations/run")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-07-11"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("MATCHED"))
			.andExpect(jsonPath("$.discrepancyKrw").value(0))
			.andExpect(jsonPath("$.details.ledgerAdjustmentKrw").value(11000))
			.andExpect(jsonPath("$.details.erpSentAdjustmentKrw").value(11000));

		// 9. Drill-down now shows 2 ledger entries (ORIGINAL + ADJUSTMENT with 3 VAT-split lines) and 2 SENT vouchers
		mockMvc.perform(get("/api/v1/orders/{orderId}", orderId)
				.header("Authorization", "Bearer " + tokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.order.orderStatus").value("PARTIALLY_CANCELLED"))
			.andExpect(jsonPath("$.totalRefundedKrw").value(11000))
			.andExpect(jsonPath("$.remainingRefundableKrw").value(22000))
			.andExpect(jsonPath("$.ledgerEntries.length()").value(2))
			.andExpect(jsonPath("$.ledgerEntries[1].entryType").value("ADJUSTMENT"))
			.andExpect(jsonPath("$.ledgerEntries[1].lines.length()").value(3))
			.andExpect(jsonPath("$.vouchers.length()").value(2));

		// 10. CSV Export (Daily Settlements + Ledgers): UTF-8 BOM + OWASP formula neutralization + RFC 4180 quoting
		MvcResult dailyCsvRes = mockMvc.perform(get("/api/v1/reports/daily-settlements/export.csv")
				.header("Authorization", "Bearer " + viewerTokenA)
				.param("from", "2026-07-10")
				.param("to", "2026-07-11"))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("text/csv")))
			.andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("daily-settlements.csv")))
			.andReturn();
		String dailyCsv = new String(dailyCsvRes.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(dailyCsv).startsWith("\uFEFFbusinessDate,storeCode,storeName");
		assertThat(dailyCsv).contains("\"'=HYPERLINK(\"\"http://evil\"\",\"\"강남점\"\")\"");
		assertThat(dailyCsv).doesNotContain(",\"=HYPERLINK");

		MvcResult ledgerCsvRes = mockMvc.perform(get("/api/v1/reports/ledgers/export.csv")
				.header("Authorization", "Bearer " + viewerTokenA)
				.param("from", "2026-07-10")
				.param("to", "2026-07-11"))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("ledgers.csv")))
			.andReturn();
		String ledgerCsv = new String(ledgerCsvRes.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
		assertThat(ledgerCsv).startsWith("\uFEFFbusinessDate,ledgerEntryId,storeId");
		assertThat(ledgerCsv).contains("ADJUSTMENT");
		assertThat(ledgerCsv).contains("4090");

		// 11. RLS Tenant Isolation: Tenant B sees zero orders and cannot read Tenant A's order detail
		mockMvc.perform(get("/api/v1/orders")
				.header("Authorization", "Bearer " + tokenB))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(0));

		mockMvc.perform(get("/api/v1/orders/{orderId}", orderId)
				.header("Authorization", "Bearer " + tokenB))
			.andExpect(status().isNotFound());
	}

	private void seedTenant(
		UUID tenantId,
		String code,
		String storeCode,
		String storeName,
		String adminEmail,
		String viewerEmail,
		Instant now
	) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, code, "Brand " + code, "ACTIVE", now, now));
		tenantTx.executeAsTenant(tenantId, () -> {
			storeRepository.saveAndFlush(new StoreEntity(
				UUID.randomUUID(), tenantId, storeCode, storeName, "111-11-11111", "ACTIVE", now, now
			));
			userRepository.saveAndFlush(new UserEntity(
				UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now
			));
			if (viewerEmail != null) {
				userRepository.saveAndFlush(new UserEntity(
					UUID.randomUUID(), tenantId, viewerEmail, passwordEncoder.encode("Pass!1234"), "FINANCE_VIEWER", true, now, now
				));
			}
			return null;
		});
		SettlementRuleSpec spec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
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

	private static String baeminOrderJson(
		String eventId,
		String eventType,
		String storeCode,
		String orderId,
		Instant orderedAt,
		long grossKrw
	) {
		return """
			{
			  "eventId":"%s",
			  "eventType":"%s",
			  "storeCode":"%s",
			  "orderNo":"%s",
			  "orderedAt":"%s",
			  "amounts":{
			    "foodAmount":%d,
			    "deliveryTip":3000,
			    "baeminCoupon":0,
			    "brandCoupon":0,
			    "storeCoupon":0,
			    "sharedPromoCoupon":0,
			    "vatExemptAmount":0
			  }
			}
			""".formatted(eventId, eventType, storeCode, orderId, orderedAt, grossKrw);
	}
}
