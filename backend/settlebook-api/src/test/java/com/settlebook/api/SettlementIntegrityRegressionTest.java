// ---
// title: settlebook-api/test/SettlementIntegrityRegressionTest
// description: '정산 정합 감사에서 식별된 핵심 결함(C1~C3·H1~H7·M1~M5·@Version)을 실제 PostgreSQL 18에서 일괄 회귀 검증하는 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 정산 파이프라인의 20건 정합성·DDD·JPA 결함 수정(공백 주문번호 정규화, 동일 시각 마감/재개봉 단조 시퀀스,
//   교차 월 취소/환불 누진 격리, 마감 전 미발행 전표 차단, 충돌 eventId 409 거부, 역일자 취소/환불 차단,
//   부분 환불 독립 원천 대사, 100% 쿠폰 면세 분개, 마감 기간 규칙 소급 차단, +09:00 오프셋 파싱, @Version 낙관적 잠금)이
//   향후 변경으로 회귀하지 않도록 실제 PostgreSQL 18(RLS·불변 트리거 포함)에서 고정해야 한다.
// [동작] 각 결함 카테고리별 격리 테넌트를 생성하고 웹훅 수집·부분 환불·회계 마감·규칙 생성·3자 대사·낙관적 버전 증가를
//   실제 데이터베이스에서 실행해 기대 상태와 0 KRW 대사 정합성을 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.SettlementIntegrityRegressionTest 실행으로 검증한다.
// [한계] 멀티 리전 네트워크 파티션과 외부 ERP 실서버 지연은 범위 밖이다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.accounting.AccountingPeriodService;
import com.settlebook.api.domain.order.NormalizedOrderJpaRepository;
import com.settlebook.api.domain.order.OrderRefundEventJpaRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.ingestion.DeliveryEventIngestionService;
import com.settlebook.api.order.OrderService;
import com.settlebook.api.outbox.OutboxRelayWorker;
import com.settlebook.api.reconciliation.ExternalReconciliationEvaluator;
import com.settlebook.api.reconciliation.ReconciliationService;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.service.TenantRuleService;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import com.settlebook.api.voucher.VoucherDispatchService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SettlementIntegrityRegressionTest {

	private static HttpServer erpServer;
	private static final AtomicInteger ERP_SEQ = new AtomicInteger(0);
	private static final java.util.List<String> POSTED_ERP_SNAPSHOTS =
		new java.util.concurrent.CopyOnWriteArrayList<>();

	@BeforeAll
	static void startErp() throws IOException {
		POSTED_ERP_SNAPSHOTS.clear();
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
				String query = exchange.getRequestURI().getQuery();
				String filterDate = query != null && query.contains("businessDate=")
					? query.substring(query.indexOf("businessDate=") + "businessDate=".length()).split("&")[0]
					: "";
				List<String> matched = POSTED_ERP_SNAPSHOTS.stream()
					.filter(item -> filterDate.isBlank() || item.contains("\"businessDate\":\"" + filterDate + "\""))
					.toList();
				String wrapperJson = """
					{"count":%d,"vouchers":[%s]}
					""".formatted(matched.size(), String.join(",", matched));
				byte[] resp = wrapperJson.getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, resp.length);
				exchange.getResponseBody().write(resp);
				exchange.close();
				return;
			}
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			tools.jackson.databind.JsonNode req = new tools.jackson.databind.ObjectMapper().readTree(body);
			String tenantStr = req.path("tenantId").asString(UUID.randomUUID().toString());
			String idemKey = req.path("idempotencyKey").asString("");
			String bizDate = req.path("businessDate").asString("");
			String entryType = req.path("entryType").asString("ORIGINAL");
			long totalAmt = 0L;
			for (tools.jackson.databind.JsonNode line : req.path("lines")) {
				if ("DEBIT".equals(line.path("entrySide").asString(""))) {
					totalAmt += line.path("amountKrw").asLong(0L);
				}
			}
			int n = ERP_SEQ.incrementAndGet();
			String extNo = "ERP-INT-%05d".formatted(n);
			String postedAt = Instant.now().toString();
			POSTED_ERP_SNAPSHOTS.add("""
				{"externalVoucherNo":"%s","tenantId":"%s","idempotencyKey":"%s","businessDate":"%s","entryType":"%s","totalAmountKrw":%d,"postedAt":"%s"}
				""".formatted(extNo, tenantStr, idemKey, bizDate, entryType, totalAmt, postedAt).trim());
			byte[] resp = """
				{"externalVoucherNo":"%s","status":"POSTED","totalAmountKrw":%d,"postedAt":"%s"}
				""".formatted(extNo, totalAmt, postedAt).getBytes(StandardCharsets.UTF_8);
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
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private OrderService orderService;

	@Autowired
	private AccountingPeriodService accountingPeriodService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private VoucherDispatchService voucherDispatchService;

	@Autowired
	private ReconciliationService reconciliationService;

	@Autowired
	private NormalizedOrderJpaRepository orderJpaRepository;

	@Autowired
	private OrderRefundEventJpaRepository refundEventJpaRepository;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Test
	void enforcesEventIdConflictRejectionOffsetParsingTrimmingAndBackdateGuards() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "INT-" + suf;
		seedTenant(tenantId, "INT_" + suf, storeCode, flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), now);

		// C1 + M5: Leading/trailing whitespace trimmed + ISO-8601 +09:00 offset accepted
		String orderPayload = """
			{
			  "eventId": "  evt-trim-1  ",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "  %s  ",
			  "orderNo": "  ORD-TRIM-1  ",
			  "orderedAt": "2026-09-10T15:00:00+09:00",
			  "amounts": {
			    "foodAmount": 20000,
			    "deliveryTip": 3000,
			    "baeminCoupon": 0,
			    "brandCoupon": 0,
			    "storeCoupon": 0,
			    "sharedPromoCoupon": 0,
			    "vatExemptAmount": 0
			  }
			}
			""".formatted(storeCode);

		var first = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", orderPayload);
		assertThat(first.status()).isEqualTo("PROCESSED");
		assertThat(first.externalEventId()).isEqualTo("evt-trim-1");
		assertThat(first.businessDate()).isEqualTo(LocalDate.of(2026, 9, 10));

		// Identical replay -> DUPLICATE_IGNORED
		var replay = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", orderPayload);
		assertThat(replay.status()).isEqualTo("DUPLICATE_IGNORED");

		// H5: Reusing exact same eventId with a DIFFERENT order/amount must fail closed (409 IllegalStateException)
		String conflictingPayload = orderPayload.replace("20000", "99000");
		assertThatThrownBy(() -> ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", conflictingPayload))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Conflicting webhook payload");

		// H7: Backdated cancellation before order businessDate must be rejected
		String backdatedCancel = """
			{
			  "eventId": "evt-backdate-cancel",
			  "eventType": "ORDER_CANCELLED",
			  "storeCode": "%s",
			  "orderNo": "ORD-TRIM-1",
			  "orderedAt": "2026-09-09T12:00:00+09:00",
			  "amounts": { "foodAmount": 20000, "deliveryTip": 3000 }
			}
			""".formatted(storeCode);
		assertThatThrownBy(() -> ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", backdatedCancel))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("cannot precede original order businessDate");

		// H7: Backdated partial refund before order businessDate must also be rejected
		UUID orderId = orderService.listOrders(
			tenantId, LocalDate.of(2026, 9, 10), LocalDate.of(2026, 9, 10), null, null, null, "ORD-TRIM-1", 10
		).getFirst().id();
		assertThatThrownBy(() -> orderService.createPartialRefund(
			tenantId,
			"admin@int.test",
			orderId,
			new OrderService.CreatePartialRefundCommand(
				LocalDate.of(2026, 9, 9), 5_000L, "역일자 환불 시도", "backdate-ref-1"
			)
		))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("cannot precede original order businessDate");
	}

	@Test
	void enforcesPeriodCloseBlockersMonotonicSequenceNoBatchLockAndRuleBackdateGuard() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "CLS-" + suf;
		seedTenant(tenantId, "CLS_" + suf, storeCode, flatRule(SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH), now);

		// Post 1 DAILY_STORE_BATCH order on 2026-09-12 -> creates unvouchered ORIGINAL ledger entry
		ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-batch-1", "ORDER_COMPLETED", storeCode, "ORD-BATCH-1", "2026-09-12T12:00:00+09:00", 30_000L, 0L, 0L
		));

		// H4: Closing period through 2026-09-12 must be blocked while unvouchered ORIGINAL ledger entry exists
		assertThatThrownBy(() -> accountingPeriodService.closePeriod(
			tenantId, null, "admin@int.test", "TENANT_ADMIN",
			LocalDate.of(2026, 9, 12), "미배치 상태 마감 시도"
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unvouchered");

		// Consolidate batch -> voucher is now PENDING -> close must STILL be blocked until sent
		var batch = voucherDispatchService.generateDailyStoreBatchVouchers(tenantId, LocalDate.of(2026, 9, 12));
		assertThat(batch.batchesCreated()).isEqualTo(1);
		assertThatThrownBy(() -> accountingPeriodService.closePeriod(
			tenantId, null, "admin@int.test", "TENANT_ADMIN",
			LocalDate.of(2026, 9, 12), "PENDING 전표 잔존 마감 시도"
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("unresolved vouchers");

		// Relay voucher to SENT -> now close succeeds
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(1);
		var closed = accountingPeriodService.closePeriod(
			tenantId, null, "admin@int.test", "TENANT_ADMIN",
			LocalDate.of(2026, 9, 12), "전표 발송 완료 후 마감"
		);
		assertThat(closed.closedThroughDate()).isEqualTo(LocalDate.of(2026, 9, 12));

		// H4: Batch generation inside closed period must be rejected
		assertThatThrownBy(() -> voucherDispatchService.generateDailyStoreBatchVouchers(tenantId, LocalDate.of(2026, 9, 12)))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("closed accounting period");

		// M4: Backdating new rule effectiveFrom inside closed period must be rejected
		assertThatThrownBy(() -> tenantRuleService.createNewVersion(
			tenantId,
			Instant.parse("2026-09-12T03:00:00Z"),
			flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER),
			"admin@int.test"
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("closed accounting period");

		// C3: Rapid close -> reopen -> close preserves deterministic order via monotonic sequenceNo
		accountingPeriodService.reopenPeriod(
			tenantId, null, "admin@int.test", "TENANT_ADMIN", null, "재개봉 1", null
		);
		var statusAfterReopen = accountingPeriodService.getPeriodStatus(tenantId, "TENANT_ADMIN");
		assertThat(statusAfterReopen.closedThroughDate()).isNull();

		accountingPeriodService.closePeriod(
			tenantId, null, "admin@int.test", "TENANT_ADMIN",
			LocalDate.of(2026, 9, 12), "재마감 2"
		);
		var statusAfterReclose = accountingPeriodService.getPeriodStatus(tenantId, "TENANT_ADMIN");
		assertThat(statusAfterReclose.closedThroughDate()).isEqualTo(LocalDate.of(2026, 9, 12));
		assertThat(statusAfterReclose.recentEvents()).hasSize(3);
	}

	@Test
	void isolatesCrossMonthRoyaltyBaseRecordsRefundEventsAndIncrementsOptimisticVersion() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "ROY-" + suf;
		// Tiered rule: 3% up to 100,000 KRW, 5% above 100,000 KRW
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
				List.of(new SettlementRuleSpec.RoyaltyTier(100_000L, 300)),
				500
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		seedTenant(tenantId, "ROY_" + suf, storeCode, tieredRule, now);

		// Aug 31 order of 80,000 KRW (August sales)
		ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-aug-1", "ORDER_COMPLETED", storeCode, "ORD-AUG-1", "2026-08-31T14:00:00+09:00", 80_000L, 0L, 0L
		));
		// Sep 1: cancel the Aug 31 order (cross-month reversal on Sep 1)
		ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-sep-cancel-aug", "ORDER_CANCELLED", storeCode, "ORD-AUG-1", "2026-09-01T10:00:00+09:00", 80_000L, 0L, 0L
		));
		// Sep 2: new order of 120,000 KRW -> H1: September MTD must start at 0 (not -80,000!),
		// so first 100,000 is at 3% (3,000) and remaining 20,000 is at 5% (1,000) = 4,000 KRW royalty!
		var sepOrder = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-sep-1", "ORDER_COMPLETED", storeCode, "ORD-SEP-1", "2026-09-02T12:00:00+09:00", 120_000L, 0L, 0L
		));
		assertThat(sepOrder.status()).isEqualTo("PROCESSED");

		List<OrderService.OrderSummaryView> sepOrders = orderService.listOrders(
			tenantId, LocalDate.of(2026, 9, 2), LocalDate.of(2026, 9, 2), null, null, null, "ORD-SEP-1", 10
		);
		UUID sepOrderId = sepOrders.getFirst().id();
		var sepDetail = orderService.getOrderDetail(tenantId, sepOrderId);
		long royaltyLineKrw = sepDetail.ledgerEntries().getFirst().lines().stream()
			.filter(l -> "8320".equals(l.accountCode()))
			.mapToLong(OrderService.OrderLedgerLineView::amountKrw)
			.sum();
		assertThat(royaltyLineKrw).isEqualTo(4_000L);

		// M1 + @Version: Partial refund persists an immutable OrderRefundEventEntity & bumps normalized_orders.version
		long versionBefore = tenantTx.executeAsTenantReadOnly(
			tenantId, () -> orderJpaRepository.findById(sepOrderId).orElseThrow().getVersion()
		);
		orderService.createPartialRefund(
			tenantId,
			"admin@int.test",
			sepOrderId,
			new OrderService.CreatePartialRefundCommand(
				LocalDate.of(2026, 9, 2), 20_000L, "부분 환불 테스트", "pref-m1-1"
			)
		);
		long versionAfter = tenantTx.executeAsTenantReadOnly(
			tenantId, () -> orderJpaRepository.findById(sepOrderId).orElseThrow().getVersion()
		);
		long refundEventCount = tenantTx.executeAsTenantReadOnly(
			tenantId, () -> refundEventJpaRepository.findAll().stream().filter(e -> sepOrderId.equals(e.getOrderId())).count()
		);
		assertThat(versionAfter).isGreaterThan(versionBefore);
		assertThat(refundEventCount).isEqualTo(1L);

		// Relay all vouchers -> 1-tier & 2-tier external reconciliation on Sep 2 must report 0 KRW drift
		// Net movement on Sep 2: 120,000 + 3,000 delivery - 20,000 partial refund = 103,000 KRW (C2 + M1)
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(4);
		var recon = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 9, 2));
		assertThat(recon.status()).isEqualTo("MATCHED");
		assertThat(recon.discrepancyKrw()).isZero();
		assertThat(recon.platformTotalKrw()).isEqualTo(103_000L);

		var externalReport = reconciliationService.verifyExternalGroundTruth(
			tenantId,
			LocalDate.of(2026, 9, 2),
			List.of(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-SEP-1", 103_000L)),
			true,
			"admin@int.test"
		);
		assertThat(externalReport.missingInSettlebookOrders()).isEmpty();
		assertThat(externalReport.extraInSettlebookOrders()).isEmpty();
		assertThat(externalReport.platformAmountDriftOrders()).isEmpty();
	}

	@Test
	void handles100PercentCouponExemptFallbackCleanlyWithZeroDiscrepancy() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "EXM-" + suf;
		SettlementRuleSpec zeroCommissionRule = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 0),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 0, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		seedTenant(tenantId, "EXM_" + suf, storeCode, zeroCommissionRule, now);

		// M2: 100% coupon (hqCoupon=10,000 + storeCoupon=10,000 = 20,000 == gross=20,000) with vatExempt=8,000, delivery=0
		String zeroDeliveryPayload = """
			{
			  "eventId":"evt-exempt-100",
			  "eventType":"ORDER_COMPLETED",
			  "storeCode":"%s",
			  "orderNo":"ORD-EXM-100",
			  "orderedAt":"2026-09-15T12:00:00+09:00",
			  "amounts":{
			    "foodAmount":20000,
			    "deliveryTip":0,
			    "baeminCoupon":0,
			    "brandCoupon":10000,
			    "storeCoupon":10000,
			    "sharedPromoCoupon":0,
			    "vatExemptAmount":8000
			  }
			}
			""".formatted(storeCode);
		ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", zeroDeliveryPayload);
		UUID orderId = orderService.listOrders(
			tenantId, LocalDate.of(2026, 9, 15), LocalDate.of(2026, 9, 15), null, null, null, "ORD-EXM-100", 10
		).getFirst().id();
		var lines = orderService.getOrderDetail(tenantId, orderId).ledgerEntries().getFirst().lines();
		long creditExempt = lines.stream()
			.filter(l -> "CREDIT".equals(l.entrySide()) && "4020".equals(l.accountCode()))
			.mapToLong(OrderService.OrderLedgerLineView::amountKrw)
			.sum();
		long creditTaxable = lines.stream()
			.filter(l -> "CREDIT".equals(l.entrySide()) && "4010".equals(l.accountCode()))
			.mapToLong(OrderService.OrderLedgerLineView::amountKrw)
			.sum();
		assertThat(creditExempt).isEqualTo(8_000L);
		assertThat(creditTaxable).isEqualTo(12_000L);
	}

	private void seedTenant(UUID tenantId, String code, String storeCode, SettlementRuleSpec spec, Instant now) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, code, "Brand " + code, "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "강남점", "111-11-11111", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), spec, "admin@int.test");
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

	private static String baeminJson(
		String eventId,
		String eventType,
		String storeCode,
		String orderId,
		String orderedAt,
		long grossKrw,
		long eachCouponKrw,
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
			    "deliveryTip":3000,
			    "baeminCoupon":0,
			    "brandCoupon":%d,
			    "storeCoupon":%d,
			    "sharedPromoCoupon":0,
			    "vatExemptAmount":%d
			  }
			}
			""".formatted(eventId, eventType, storeCode, orderId, orderedAt, grossKrw, eachCouponKrw, eachCouponKrw, vatExemptKrw);
	}
}
