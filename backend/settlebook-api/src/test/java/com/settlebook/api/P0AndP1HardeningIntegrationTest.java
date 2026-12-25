// ---
// title: settlebook-api/test/P0AndP1HardeningIntegrationTest
// description: '월초 음수 누적 매출 누진 로열티, 테넌트 한정 보존 정리, 부분 환불 정수·혼합 면세·누적 부가세·배달비·교차일 멱등·3자 대사 부호, DAILY_STORE_BATCH 드릴다운, V8 불변 트리거, 세션 즉시 철회 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 코드 감사에서 발견된 P0·P1 결함 7개 축이 실제 PostgreSQL 18(Flyway V1~V8, RLS, 불변 트리거)과
//   HTTP 보안 체인 아래에서 재발하지 않음을 통합 회귀 테스트로 고정해야 한다.
// [동작] Testcontainers PostgreSQL 18 + 임베디드 HTTP ERP에서 ① 월초 음수 누적 매출 누진 주문 수집,
//   ② TENANT_ADMIN 보존 정리 시 타 테넌트 토큰·아웃박스 보호, ③ 혼합 면세·11회 분할 환불 부가세 상한·배달비 분해·
//   교차 영업일 멱등·3자 대사 차감 일치, ④ DAILY_STORE_BATCH 비대표 주문 드릴다운, ⑤ V8 불변 트리거,
//   ⑥ 사용자 비활성화 시 리프레시 토큰 즉시 철회와 이메일 중복 노출 완화를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.P0AndP1HardeningIntegrationTest 실행으로 검증한다.
// [한계] 2인 승인(DUAL_APPROVED) 플래그 활성화 분기는 AccountingPeriodDualApprovalTest에서 별도 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.outbox.OutboxEventEntity;
import com.settlebook.api.domain.outbox.OutboxEventJpaRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.kernel.OutboxStatus;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
import com.settlebook.api.order.application.OrderSearchCriteria;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.reconciliation.application.ReconciliationService;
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
import java.time.temporal.ChronoUnit;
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
class P0AndP1HardeningIntegrationTest {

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
				{"externalVoucherNo":"ERP-HARDEN-%05d","status":"POSTED","totalAmountKrw":10000,"postedAt":"%s"}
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
	private RefreshTokenRepository refreshTokenRepository;

	@Autowired
	private OutboxEventJpaRepository outboxEventJpaRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private OrderService orderService;

	@Autowired
	private VoucherDispatchService voucherDispatchService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private MaintenanceRetentionWorker maintenanceRetentionWorker;

	@Autowired
	private ReconciliationService reconciliationService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void negativeMonthToDateSalesAtMonthStartNeverBreaksTieredProgressiveIngestion() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "MTD-" + suf;
		String adminEmail = "mtd-" + suf + "@brand.test";

		SettlementRuleSpec tieredRule = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0,
				0L,
				true,
				List.of(new SettlementRuleSpec.RoyaltyTier(10_000_000L, 300)),
				500
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		seedTenant(tenantId, "MTD_" + suf, storeCode, adminEmail, tieredRule, now);

		// End-of-month order on 2026-08-31 cancelled on 2026-09-01 -> 2026-09 MTD gross_sales_krw becomes -30,000
		ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-mtd-1", "ORDER_COMPLETED", storeCode, "ORD-MTD-1", Instant.parse("2026-08-31T06:00:00Z"), 30_000L, 3_000L, 0L)
		);
		ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-mtd-2", "ORDER_CANCELLED", storeCode, "ORD-MTD-1", Instant.parse("2026-09-01T06:00:00Z"), 30_000L, 3_000L, 0L)
		);

		// Subsequent September order MUST succeed (clamped MTD = 0) instead of failing HTTP 400
		var nextOrder = ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-mtd-3", "ORDER_COMPLETED", storeCode, "ORD-MTD-2", Instant.parse("2026-09-01T07:00:00Z"), 25_000L, 3_000L, 0L)
		);
		assertThat(nextOrder.status()).isEqualTo("PROCESSED");
		assertThat(nextOrder.ledgerEntryId()).isNotNull();
	}

	@Test
	void tenantAdminRetentionPurgeNeverDeletesOtherTenantsTokensOrOutboxRows() throws Exception {
		Instant now = Instant.now();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String sufA = tenantA.toString().substring(0, 8);
		String sufB = tenantB.toString().substring(0, 8);
		String adminA = "ret-a-" + sufA + "@brand.test";
		String adminB = "ret-b-" + sufB + "@brand.test";

		UUID userA = seedTenant(tenantA, "RET_A_" + sufA, "RA-" + sufA, adminA, flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), now);
		UUID userB = seedTenant(tenantB, "RET_B_" + sufB, "RB-" + sufB, adminB, flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), now);

		Instant stale = now.minus(45, ChronoUnit.DAYS);
		UUID tokenRowA = UUID.randomUUID();
		UUID tokenRowB = UUID.randomUUID();
		refreshTokenRepository.saveAndFlush(new RefreshTokenEntity(
			tokenRowA, userA, tenantA, UUID.randomUUID(), "hash-a-" + sufA, stale.minus(7, ChronoUnit.DAYS), stale
		));
		refreshTokenRepository.saveAndFlush(new RefreshTokenEntity(
			tokenRowB, userB, tenantB, UUID.randomUUID(), "hash-b-" + sufB, stale.minus(7, ChronoUnit.DAYS), stale
		));

		UUID outboxA = UUID.randomUUID();
		UUID outboxB = UUID.randomUUID();
		tenantTx.runAsTenant(tenantA, () -> outboxEventJpaRepository.saveAndFlush(new OutboxEventEntity(
			outboxA, tenantA, "ACCOUNTING_VOUCHER", UUID.randomUUID(), "VOUCHER_CREATED", "t", "{}", OutboxStatus.PUBLISHED.name(), 0, stale, stale, null, stale
		)));
		tenantTx.runAsTenant(tenantB, () -> outboxEventJpaRepository.saveAndFlush(new OutboxEventEntity(
			outboxB, tenantB, "ACCOUNTING_VOUCHER", UUID.randomUUID(), "VOUCHER_CREATED", "t", "{}", OutboxStatus.PUBLISHED.name(), 0, stale, stale, null, stale
		)));

		String jwtA = login(adminA, "Pass!1234");
		mockMvc.perform(post("/api/v1/admin/maintenance/retention")
				.header("Authorization", "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.purgedExpiredRefreshTokens").value(1))
			.andExpect(jsonPath("$.purgedPublishedOutboxEvents").value(1));

		// Tenant A rows purged, Tenant B rows untouched
		assertThat(refreshTokenRepository.findById(tokenRowA)).isEmpty();
		assertThat(refreshTokenRepository.findById(tokenRowB)).isPresent();
		assertThat(tenantTx.executeAsTenant(tenantA, () -> outboxEventJpaRepository.findById(outboxA))).isEmpty();
		assertThat(tenantTx.executeAsTenant(tenantB, () -> outboxEventJpaRepository.findById(outboxB))).isPresent();
	}

	@Test
	void partialRefundEnforcesMixedExemptVatCumulativeCapDeliverySplitCrossDateIdempotencyAndReconSign() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "PR-" + suf;
		String adminEmail = "pr-" + suf + "@brand.test";
		seedTenant(tenantId, "PR_" + suf, storeCode, adminEmail, flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), now);

		// 1. Mixed 50% taxable / 50% exempt order (gross=22,000, vatExempt=11,000, delivery=0 -> original VAT=1,000)
		Instant t1 = Instant.parse("2026-09-10T06:00:00Z");
		ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-mix-1", "ORDER_COMPLETED", storeCode, "ORD-MIX-1", t1, 22_000L, 0L, 11_000L)
		);
		UUID mixedOrderId = orderService.listOrders(
				tenantId, new OrderSearchCriteria(LocalDate.of(2026, 9, 10), LocalDate.of(2026, 9, 10), null, null, null, "ORD-MIX-1", 10)
			)
			.getFirst().id();
		orderService.createPartialRefund(
			tenantId, adminEmail, mixedOrderId,
			new OrderService.CreatePartialRefundCommand(LocalDate.of(2026, 9, 10), 11_000L, "혼합 면세 절반 환불", "mix-1")
		);
		var mixedDetail = orderService.getOrderDetail(tenantId, mixedOrderId);
		long mixedRefundVat = mixedDetail.ledgerEntries().get(1).lines().stream()
			.filter(l -> "2550".equals(l.accountCode()))
			.mapToLong(OrderService.OrderLedgerLineView::amountKrw)
			.sum();
		assertThat(mixedRefundVat).isEqualTo(500L);

		// Cross-date retry with same idempotencyKey returns idempotent duplicate instead of voucher unique 409
		var crossDateRetry = orderService.createPartialRefund(
			tenantId, adminEmail, mixedOrderId,
			new OrderService.CreatePartialRefundCommand(LocalDate.of(2026, 9, 11), 11_000L, "교차일 중복 재시도", "mix-1")
		);
		assertThat(crossDateRetry.duplicateIgnored()).isTrue();
		assertThat(crossDateRetry.businessDate()).isEqualTo(LocalDate.of(2026, 9, 10));

		// Same-day 3-way reconciliation MUST subtract partial refund (-11,000) from all 3 axes (22,000 - 11,000 = 11,000)
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(2);
		var recon = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 9, 10));
		assertThat(recon.status()).isEqualTo("MATCHED");
		assertThat(recon.discrepancyKrw()).isZero();
		assertThat(recon.platformTotalKrw()).isEqualTo(11_000L);
		assertThat(recon.details().get("ledgerPartialRefundKrw")).isEqualTo(11_000L);

		// 2. 11x 1,000 KRW refunds on 11,000 KRW order + 3,000 delivery fee -> cumulative VAT capped at exact 1,000 KRW and delivery split to 2510
		Instant t2 = Instant.parse("2026-09-12T06:00:00Z");
		ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-cap-1", "ORDER_COMPLETED", storeCode, "ORD-CAP-1", t2, 11_000L, 3_000L, 0L)
		);
		UUID capOrderId = orderService.listOrders(
				tenantId, new OrderSearchCriteria(LocalDate.of(2026, 9, 12), LocalDate.of(2026, 9, 12), null, null, null, "ORD-CAP-1", 10)
			)
			.getFirst().id();
		for (int i = 1; i <= 11; i++) {
			orderService.createPartialRefund(
				tenantId, adminEmail, capOrderId,
				new OrderService.CreatePartialRefundCommand(LocalDate.of(2026, 9, 12), 1_000L, "분할 환불 " + i, "cap-" + i)
			);
		}
		var finalDeliveryRefund = orderService.createPartialRefund(
			tenantId, adminEmail, capOrderId,
			new OrderService.CreatePartialRefundCommand(LocalDate.of(2026, 9, 12), 3_000L, "배달비 포함 전액 마감", "cap-del")
		);
		assertThat(finalDeliveryRefund.orderStatus()).isEqualTo("CANCELLED");
		assertThat(finalDeliveryRefund.remainingRefundableKrw()).isZero();

		var capDetail = orderService.getOrderDetail(tenantId, capOrderId);
		long cumulativeRefundVat = capDetail.ledgerEntries().stream()
			.filter(e -> "ADJUSTMENT".equals(e.entryType()))
			.flatMap(e -> e.lines().stream())
			.filter(l -> "2550".equals(l.accountCode()))
			.mapToLong(OrderService.OrderLedgerLineView::amountKrw)
			.sum();
		long cumulativeDeliveryRefund = capDetail.ledgerEntries().stream()
			.filter(e -> "ADJUSTMENT".equals(e.entryType()))
			.flatMap(e -> e.lines().stream())
			.filter(l -> "2510".equals(l.accountCode()))
			.mapToLong(OrderService.OrderLedgerLineView::amountKrw)
			.sum();
		assertThat(cumulativeRefundVat).isEqualTo(1_000L);
		assertThat(cumulativeDeliveryRefund).isEqualTo(3_000L);

		Map<String, Object> dailyRow = tenantTx.executeAsTenant(tenantId, () -> jdbcTemplate.queryForMap(
			"SELECT gross_sales_krw, delivery_fee_krw, vat_amount_krw FROM daily_store_settlements WHERE business_date = DATE '2026-09-12'"
		));
		assertThat(((Number) dailyRow.get("gross_sales_krw")).longValue()).isZero();
		assertThat(((Number) dailyRow.get("delivery_fee_krw")).longValue()).isZero();
		assertThat(((Number) dailyRow.get("vat_amount_krw")).longValue()).isZero();
	}

	@Test
	void dailyStoreBatchOrderDetailReturnsBatchVoucherForBothAnchorAndNonAnchorOrders() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "BAT-" + suf;
		String adminEmail = "bat-" + suf + "@brand.test";
		seedTenant(tenantId, "BAT_" + suf, storeCode, adminEmail, flatRule(SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH), now);

		Instant t = Instant.parse("2026-09-15T06:00:00Z");
		ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-bat-1", "ORDER_COMPLETED", storeCode, "ORD-BAT-1", t, 20_000L, 2_000L, 0L)
		);
		ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-bat-2", "ORDER_COMPLETED", storeCode, "ORD-BAT-2", t.plusSeconds(60), 30_000L, 3_000L, 0L)
		);

		var batchRes = voucherDispatchService.generateDailyStoreBatchVouchers(tenantId, LocalDate.of(2026, 9, 15));
		assertThat(batchRes.batchesCreated()).isEqualTo(1);
		assertThat(batchRes.entriesConsolidated()).isEqualTo(2);

		var orders = orderService.listOrders(
			tenantId, new OrderSearchCriteria(LocalDate.of(2026, 9, 15), LocalDate.of(2026, 9, 15), null, null, null, null, 10)
		);
		assertThat(orders).hasSize(2);

		var detail1 = orderService.getOrderDetail(tenantId, orders.get(0).id());
		var detail2 = orderService.getOrderDetail(tenantId, orders.get(1).id());
		assertThat(detail1.vouchers()).hasSize(1);
		assertThat(detail2.vouchers()).hasSize(1);
		assertThat(detail1.vouchers().getFirst().id()).isEqualTo(detail2.vouchers().getFirst().id());
		long expectedBatchTotal = detail1.ledgerEntries().getFirst().totalDebitKrw()
			+ detail2.ledgerEntries().getFirst().totalDebitKrw();
		assertThat(detail1.vouchers().getFirst().totalAmountKrw()).isEqualTo(expectedBatchTotal);
		assertThat(detail2.vouchers().getFirst().totalAmountKrw()).isEqualTo(expectedBatchTotal);
	}

	@Test
	void immutabilityTriggersSessionRevocationAndGenericDuplicateEmailErrorHold() throws Exception {
		Instant now = Instant.now();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String sufA = tenantA.toString().substring(0, 8);
		String sufB = tenantB.toString().substring(0, 8);
		String adminA = "sec-a-" + sufA + "@brand.test";
		String adminB = "sec-b-" + sufB + "@brand.test";

		seedTenant(tenantA, "SEC_A_" + sufA, "SA-" + sufA, adminA, flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), now);
		seedTenant(tenantB, "SEC_B_" + sufB, "SB-" + sufB, adminB, flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), now);

		// 1. V8 immutability triggers block UPDATE/DELETE on tenant_settlement_rules and reconciliation_runs
		reconciliationService.runReconciliation(tenantA, LocalDate.of(2026, 9, 20));
		assertThatThrownBy(() -> tenantTx.runAsTenant(tenantA, () ->
			jdbcTemplate.update("UPDATE tenant_settlement_rules SET created_by = 'tampered'")
		)).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> tenantTx.runAsTenant(tenantA, () ->
			jdbcTemplate.update("UPDATE reconciliation_runs SET status = 'MISMATCHED'")
		)).isInstanceOf(DataAccessException.class);

		// 2. Disabling a user immediately revokes all active refresh tokens for that user
		String tokenAdminA = login(adminA, "Pass!1234");
		String viewerEmail = "sec-v-" + sufA + "@brand.test";
		MvcResult createdViewer = mockMvc.perform(post("/api/v1/admin/users")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"Viewer!2026","role":"FINANCE_VIEWER"}
					""".formatted(viewerEmail)))
			.andExpect(status().isCreated())
			.andReturn();
		UUID viewerId = UUID.fromString(objectMapper.readTree(createdViewer.getResponse().getContentAsString()).get("id").asString());

		// Login as viewer to mint an active refresh token
		login(viewerEmail, "Viewer!2026");
		long activeBefore = refreshTokenRepository.findAll().stream()
			.filter(t -> viewerId.equals(t.getUserId()) && t.getRevokedAt() == null)
			.count();
		assertThat(activeBefore).isEqualTo(1L);

		mockMvc.perform(patch("/api/v1/admin/users/{id}", viewerId)
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"role":"FINANCE_VIEWER","enabled":false}
					"""))
			.andExpect(status().isOk());

		long activeAfter = refreshTokenRepository.findAll().stream()
			.filter(t -> viewerId.equals(t.getUserId()) && t.getRevokedAt() == null)
			.count();
		assertThat(activeAfter).isZero();

		// 3. Cross-tenant duplicate email error does not echo the other tenant's email address
		MvcResult dupRes = mockMvc.perform(post("/api/v1/admin/users")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"Viewer!2026","role":"FINANCE_VIEWER"}
					""".formatted(adminB)))
			.andExpect(status().isConflict())
			.andReturn();
		assertThat(dupRes.getResponse().getContentAsString())
			.contains("User email is not available")
			.doesNotContain(adminB);
	}

	@Test
	void jwksEndpointPublishesPublicKeysAndV9AutoEnsuresPost2030MonthlyPartitions() throws Exception {
		// 1. Standard RFC 7517 JWKS endpoint is publicly accessible and never leaks private key fields
		MvcResult jwksRes = mockMvc.perform(get("/.well-known/jwks.json"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.keys[0].kty").value("RSA"))
			.andExpect(jsonPath("$.keys[0].kid").isNotEmpty())
			.andReturn();
		String jwksJson = jwksRes.getResponse().getContentAsString();
		assertThat(jwksJson).doesNotContain("\"d\":");

		// 2. V9 SECURITY DEFINER wrapper lets the unprivileged app role auto-create post-2030 monthly partitions
		LocalDate futureRef = LocalDate.of(2030, 6, 15);
		List<String> missingBefore = maintenanceRetentionWorker.checkUpcomingMonthlyPartitions(futureRef);
		assertThat(missingBefore).hasSize(12);

		List<String> created = maintenanceRetentionWorker.ensureUpcomingMonthlyPartitions(futureRef);
		assertThat(created).hasSize(12);
		assertThat(created).contains("ledger_entries_2030_06", "ledger_lines_2030_09", "raw_delivery_events_2030_07");

		List<String> missingAfter = maintenanceRetentionWorker.checkUpcomingMonthlyPartitions(futureRef);
		assertThat(missingAfter).isEmpty();
	}

	private static SettlementRuleSpec flatRule(SettlementRuleSpec.VoucherGrouping grouping) {
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			grouping,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	private UUID seedTenant(
		UUID tenantId,
		String code,
		String storeCode,
		String adminEmail,
		SettlementRuleSpec spec,
		Instant now
	) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, code, "Brand " + code, "ACTIVE", now, now));
		UUID adminId = UUID.randomUUID();
		tenantTx.executeAsTenant(tenantId, () -> {
			storeRepository.saveAndFlush(new StoreEntity(
				UUID.randomUUID(), tenantId, storeCode, "점포 " + storeCode, "111-11-11111", "ACTIVE", now, now
			));
			userRepository.saveAndFlush(new UserEntity(
				adminId, tenantId, adminEmail, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now
			));
			return null;
		});
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), spec, adminEmail);
		return adminId;
	}

	private String login(String email, String password) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
		return node.get("accessToken").asString();
	}

	private static String baeminOrderJson(
		String eventId,
		String eventType,
		String storeCode,
		String orderId,
		Instant orderedAt,
		long grossKrw,
		long deliveryTipKrw,
		long vatExemptKrw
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
			    "deliveryTip":%d,
			    "baeminCoupon":0,
			    "brandCoupon":0,
			    "storeCoupon":0,
			    "sharedPromoCoupon":0,
			    "vatExemptAmount":%d
			  }
			}
			""".formatted(eventId, eventType, storeCode, orderId, orderedAt, grossKrw, deliveryTipKrw, vatExemptKrw);
	}
}
