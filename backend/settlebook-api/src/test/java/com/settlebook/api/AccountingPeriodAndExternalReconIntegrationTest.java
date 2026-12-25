// ---
// title: settlebook-api/test/AccountingPeriodAndExternalReconIntegrationTest
// description: '회계 기간 마감·해제, 지연 취소 개방일 역분개, 단독 운영자 수동 ADJUSTMENT 분개, 2계층 외부 차집합 영속화·불변 트리거·행 수준 보안 격리 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 회계 기간 마감 후 과거 원장이 변조되지 않고 지연 취소가 개방 영업일로 정확히 기장되는지, 수동 보정 전표(ADJUSTMENT)가
//   플랫폼 3자 대사 오탐 없이 ERP와 1:1 일치하는지, 2계층 외부 정본 대사 차집합이 DB에 불변 감사 저장되며 행 수준 보안으로 격리되는지
//   실제 PostgreSQL 18 + 임베디드 HTTP ERP 환경에서 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18 + 임베디드 HTTP ERP를 기동하고 테넌트 A·B 및 역할별 계정을 생성한 뒤,
//   마감 잠금·차단(409)·지연 취소 자동 개방일 라우팅·수동 보정 멱등성·1계층/2계층 대사 영속화·DB 트리거 불변성·RLS 격리·RBAC을 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.AccountingPeriodAndExternalReconIntegrationTest 실행으로 검증한다.
// [한계] 2인 승인(DUAL_APPROVED) 분기는 OpenFeature 기본값(false) 아래 단독 운영자 모드를 기본 실측하며, 듀얼 승인 차단은 단위·서비스 레벨에서 추가 확장 가능하다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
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
class AccountingPeriodAndExternalReconIntegrationTest {

	private static final ObjectMapper STATIC_MAPPER = new ObjectMapper();
	private static HttpServer erpServer;
	private static final ConcurrentHashMap<String, StoredErpVoucher> ERP_STORE = new ConcurrentHashMap<>();
	private static final AtomicInteger ERP_SEQ = new AtomicInteger(0);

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
					String idemParam = queryParam(query, "idempotencyKey");
					List<StoredErpVoucher> matched = ERP_STORE.values().stream()
						.filter(v -> tenantParam == null || tenantParam.equals(v.tenantId()))
						.filter(v -> dateParam == null || dateParam.equals(v.businessDate()))
						.filter(v -> idemParam == null || idemParam.equals(v.idempotencyKey()))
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
				for (JsonNode line : node.get("lines")) {
					if ("DEBIT".equals(line.get("entrySide").asString())) {
						totalDebit += line.get("amountKrw").asLong();
					}
				}
				final long finalTotal = totalDebit;
				StoredErpVoucher stored = ERP_STORE.computeIfAbsent(tenantId + ":" + idemKey, k ->
					new StoredErpVoucher(
						"ERP-SLICE1-" + String.format("%05d", ERP_SEQ.incrementAndGet()),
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
	void clearErpStore() {
		ERP_STORE.clear();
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
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Test
	void accountingPeriodCloseLateCancelRoutingSoloAdjustmentAndExternalDiffPersistenceWorkEndToEnd() throws Exception {
		Instant now = Instant.now();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String sufA = tenantA.toString().substring(0, 8);
		String sufB = tenantB.toString().substring(0, 8);
		String adminA = "acc-a-" + sufA + "@brand.test";
		String viewerA = "viewer-a-" + sufA + "@brand.test";
		String adminB = "acc-b-" + sufB + "@brand.test";
		String storeCodeA = "ACC-A-" + sufA;
		String storeCodeB = "ACC-B-" + sufB;

		UUID storeIdA = seedTenant(tenantA, "ACC_A_" + sufA, storeCodeA, adminA, viewerA, now);
		seedTenant(tenantB, "ACC_B_" + sufB, storeCodeB, adminB, null, now);

		String tokenA = login(adminA, "Pass!1234");
		String viewerTokenA = login(viewerA, "Pass!1234");
		String tokenB = login(adminB, "Pass!1234");

		// 1. Ingest a completed order on 2026-06-15 and dispatch voucher
		Instant orderTime = Instant.parse("2026-06-15T06:00:00Z");
		var completed = ingestionService.ingest(
			tenantA, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-orig-1", "ORDER_COMPLETED", storeCodeA, "ORD-CLOSE-1", orderTime, 30_000L)
		);
		assertThat(completed.status()).isEqualTo("PROCESSED");
		assertThat(completed.businessDate()).isEqualTo(LocalDate.of(2026, 6, 15));
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantA)).isEqualTo(1);

		// 2. Initial period status: open, solo self-approved mode
		mockMvc.perform(get("/api/v1/accounting/periods")
				.header("Authorization", "Bearer " + viewerTokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.closedThroughDate").isEmpty())
			.andExpect(jsonPath("$.soloApprovalMode").value(true))
			.andExpect(jsonPath("$.approvalMode").value("SOLO_SELF_APPROVED"))
			.andExpect(jsonPath("$.recentEvents.length()").value(0));

		// 3. RBAC: FINANCE_VIEWER cannot close period or create adjustment
		mockMvc.perform(post("/api/v1/accounting/periods/close")
				.header("Authorization", "Bearer " + viewerTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"closedThroughDate":"2026-06-15","reason":"시도 차단"}
					"""))
			.andExpect(status().isForbidden());

		// 4. TENANT_ADMIN closes accounting period through 2026-06-15
		mockMvc.perform(post("/api/v1/accounting/periods/close")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"closedThroughDate":"2026-06-15","reason":"2026년 6월 중순 마감 확정"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.action").value("CLOSED"))
			.andExpect(jsonPath("$.closedThroughDate").value("2026-06-15"))
			.andExpect(jsonPath("$.approvalMode").value("SOLO_SELF_APPROVED"))
			.andExpect(jsonPath("$.actorEmail").value(adminA));

		// 5. Completed order arriving into closed period is blocked (409 / IllegalStateException)
		assertThatThrownBy(() -> ingestionService.ingest(
			tenantA, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-blocked-orig", "ORDER_COMPLETED", storeCodeA, "ORD-BLOCKED-1", orderTime, 25_000L)
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("closed through 2026-06-15");

		// 6. Manual adjustment into closed period is rejected with 409 Conflict
		mockMvc.perform(post("/api/v1/accounting/adjustments")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "storeId":"%s",
					  "businessDate":"2026-06-15",
					  "debitAccountCode":"1080",
					  "debitAccountName":"외상매출금(플랫폼)",
					  "creditAccountCode":"4010",
					  "creditAccountName":"과세매출",
					  "amountKrw":5000,
					  "reason":"마감일 기장 차단 검증",
					  "idempotencyKey":"adj-closed-blocked"
					}
					""".formatted(storeIdA)))
			.andExpect(status().isConflict());

		// 7. Late cancellation with timestamp on closed date (2026-06-15) automatically routes to 2026-06-16!
		var lateCancel = ingestionService.ingest(
			tenantA, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-late-cancel-1", "ORDER_CANCELLED", storeCodeA, "ORD-CLOSE-1", orderTime.plusSeconds(600), 30_000L)
		);
		assertThat(lateCancel.status()).isEqualTo("REVERSED");
		assertThat(lateCancel.businessDate()).isEqualTo(LocalDate.of(2026, 6, 16));

		// 8. Solo-admin manual ADJUSTMENT on open date 2026-06-16 touching platform account 1080 + idempotent retry
		String adjBody = """
			{
			  "storeId":"%s",
			  "businessDate":"2026-06-16",
			  "debitAccountCode":"1080",
			  "debitAccountName":"외상매출금(플랫폼)",
			  "creditAccountCode":"4010",
			  "creditAccountName":"과세매출",
			  "amountKrw":12000,
			  "reason":"배달앱 정산 프로모션 정정 보정",
			  "idempotencyKey":"adj-open-001"
			}
			""".formatted(storeIdA);

		MvcResult firstAdj = mockMvc.perform(post("/api/v1/accounting/adjustments")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(adjBody))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.duplicateIgnored").value(false))
			.andExpect(jsonPath("$.amountKrw").value(12000))
			.andExpect(jsonPath("$.approvalMode").value("SOLO_SELF_APPROVED"))
			.andReturn();
		JsonNode firstAdjJson = objectMapper.readTree(firstAdj.getResponse().getContentAsString());

		mockMvc.perform(post("/api/v1/accounting/adjustments")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(adjBody))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.duplicateIgnored").value(true))
			.andExpect(jsonPath("$.ledgerEntryId").value(firstAdjJson.get("ledgerEntryId").asString()))
			.andExpect(jsonPath("$.voucherId").value(firstAdjJson.get("voucherId").asString()));

		// Relay both 2026-06-16 vouchers (late cancel reversal + manual adjustment) to ERP
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantA)).isEqualTo(2);

		// 9. Tier-1 reconciliation on CLOSED 2026-06-15 remains MATCHED 0 KRW, AND OPEN 2026-06-16 is MATCHED 0 KRW!
		mockMvc.perform(post("/api/v1/reconciliations/run")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-06-15"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("MATCHED"))
			.andExpect(jsonPath("$.discrepancyKrw").value(0));

		mockMvc.perform(post("/api/v1/reconciliations/run")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-06-16"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("MATCHED"))
			.andExpect(jsonPath("$.discrepancyKrw").value(0))
			.andExpect(jsonPath("$.details.ledgerAdjustmentKrw").value(12000))
			.andExpect(jsonPath("$.details.erpSentAdjustmentKrw").value(12000));

		// 10. 2-tier external ground-truth verification (MISMATCHED with missing platform order) persists immutable diff
		mockMvc.perform(post("/api/v1/reconciliations/verify-external")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "businessDate":"2026-06-15",
					  "externalPlatformOrders":[
					    {"platformCode":"BAEMIN_SIM","externalOrderId":"ORD-CLOSE-1","netPaymentKrw":30000},
					    {"platformCode":"BAEMIN_SIM","externalOrderId":"ORD-MISSING-EXT","netPaymentKrw":18000}
					  ]
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("MISMATCHED"))
			.andExpect(jsonPath("$.alertable").value(true))
			.andExpect(jsonPath("$.missingInSettlebookOrders[0]").value("BAEMIN_SIM:ORD-MISSING-EXT"));

		// Verify persisted external history readable by viewer and admin
		mockMvc.perform(get("/api/v1/reconciliations/external-history")
				.header("Authorization", "Bearer " + viewerTokenA)
				.param("from", "2026-06-15")
				.param("to", "2026-06-15"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].status").value("MISMATCHED"))
			.andExpect(jsonPath("$[0].missingInSettlebookCount").value(1))
			.andExpect(jsonPath("$[0].executedByEmail").value(adminA));

		// 11. Reopen accounting period fully with mandatory reason
		mockMvc.perform(post("/api/v1/accounting/periods/reopen")
				.header("Authorization", "Bearer " + tokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"newClosedThroughDate":null,"reason":"정산 재검토 위해 마감 임시 해제"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.action").value("REOPENED"))
			.andExpect(jsonPath("$.closedThroughDate").isEmpty())
			.andExpect(jsonPath("$.previousClosedThroughDate").value("2026-06-15"));

		mockMvc.perform(get("/api/v1/accounting/periods")
				.header("Authorization", "Bearer " + tokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.closedThroughDate").isEmpty())
			.andExpect(jsonPath("$.recentEvents.length()").value(2));

		// 12. RLS Tenant Isolation: Tenant B sees ZERO accounting_periods and ZERO external_reconciliation_diffs of Tenant A
		mockMvc.perform(get("/api/v1/accounting/periods")
				.header("Authorization", "Bearer " + tokenB))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.closedThroughDate").isEmpty())
			.andExpect(jsonPath("$.recentEvents.length()").value(0));

		mockMvc.perform(get("/api/v1/reconciliations/external-history")
				.header("Authorization", "Bearer " + tokenB))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(0));

		// 13. DB kernel immutability trigger rejects UPDATE and DELETE on accounting_periods and external_reconciliation_diffs
		assertThatThrownBy(() -> tenantTx.executeAsTenant(tenantA, () -> {
			jdbcTemplate.update("UPDATE accounting_periods SET reason = 'tampered' WHERE tenant_id = ?", tenantA);
			return null;
		})).isInstanceOf(DataAccessException.class);

		assertThatThrownBy(() -> tenantTx.executeAsTenant(tenantA, () -> {
			jdbcTemplate.update("DELETE FROM accounting_periods WHERE tenant_id = ?", tenantA);
			return null;
		})).isInstanceOf(DataAccessException.class);

		assertThatThrownBy(() -> tenantTx.executeAsTenant(tenantA, () -> {
			jdbcTemplate.update("UPDATE external_reconciliation_diffs SET status = 'MATCHED' WHERE tenant_id = ?", tenantA);
			return null;
		})).isInstanceOf(DataAccessException.class);

		assertThatThrownBy(() -> tenantTx.executeAsTenant(tenantA, () -> {
			jdbcTemplate.update("DELETE FROM external_reconciliation_diffs WHERE tenant_id = ?", tenantA);
			return null;
		})).isInstanceOf(DataAccessException.class);
	}

	private UUID seedTenant(
		UUID tenantId,
		String code,
		String storeCode,
		String adminEmail,
		String viewerEmail,
		Instant now
	) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, code, "Brand " + code, "ACTIVE", now, now));
		UUID storeId = UUID.randomUUID();
		tenantTx.executeAsTenant(tenantId, () -> {
			storeRepository.saveAndFlush(new StoreEntity(
				storeId, tenantId, storeCode, "강남점", "111-11-11111", "ACTIVE", now, now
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
		return storeId;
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
