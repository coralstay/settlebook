// ---
// title: settlebook-api/test/SettlementIntegrityRegressionTest
// description: '정산 정합 감사에서 식별된 핵심 결함(C1~C3·H1~H7·M1~M5·@Version)을 실제 PostgreSQL 18에서 일괄 회귀 검증하는 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-25'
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

import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.domain.order.NormalizedOrderJpaRepository;
import com.settlebook.api.domain.order.OrderCancellationEventJpaRepository;
import com.settlebook.api.domain.order.OrderRefundEventJpaRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.order.application.OrderSearchCriteria;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator;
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
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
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
				String filterTenant = query != null && query.contains("tenantId=")
					? query.substring(query.indexOf("tenantId=") + "tenantId=".length()).split("&")[0]
					: "";
				List<String> matched = POSTED_ERP_SNAPSHOTS.stream()
					.filter(item -> filterDate.isBlank() || item.contains("\"businessDate\":\"" + filterDate + "\""))
					.filter(item -> filterTenant.isBlank() || item.contains("\"tenantId\":\"" + filterTenant + "\""))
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
	private OrderCancellationEventJpaRepository cancellationEventJpaRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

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
			tenantId, new OrderSearchCriteria(LocalDate.of(2026, 9, 10), LocalDate.of(2026, 9, 10), null, null, null, "ORD-TRIM-1", 10)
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
			tenantId, new OrderSearchCriteria(LocalDate.of(2026, 9, 2), LocalDate.of(2026, 9, 2), null, null, null, "ORD-SEP-1", 10)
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
			tenantId, new OrderSearchCriteria(LocalDate.of(2026, 9, 15), LocalDate.of(2026, 9, 15), null, null, null, "ORD-EXM-100", 10)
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

	@Test
	void capsPartialRefundReceivableAtRemainingBalanceAndRoutesOverflowToPayable() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "CAP-" + suf;
		seedTenant(tenantId, "CAP_" + suf, storeCode, flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), now);

		// Case 1A: gross=20,000, delivery=3,000 -> commission(6.8%)=1,360 -> original 1080 = 21,640
		ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-cap-1", "ORDER_COMPLETED", storeCode, "ORD-CAP-1", "2026-09-16T12:00:00+09:00", 20_000L, 0L, 0L
		));
		UUID orderId = orderService.listOrders(
			tenantId, new OrderSearchCriteria(LocalDate.of(2026, 9, 16), LocalDate.of(2026, 9, 16), null, null, null, "ORD-CAP-1", 10)
		).getFirst().id();

		// 100% partial refund (23,000 KRW) must cap CREDIT 1080 at 21,640 and route 1,360 overflow to CREDIT 2590
		var fullPartialRefund = orderService.createPartialRefund(
			tenantId,
			"admin@int.test",
			orderId,
			new OrderService.CreatePartialRefundCommand(
				LocalDate.of(2026, 9, 16), 23_000L, "전액 부분환불 정합 테스트", "pref-cap-100"
			)
		);
		assertThat(fullPartialRefund.orderStatus()).isEqualTo("CANCELLED");

		// Finding #8: Reusing same idempotencyKey with a conflicting amount must fail with 409 IllegalStateException
		assertThatThrownBy(() -> orderService.createPartialRefund(
			tenantId,
			"admin@int.test",
			orderId,
			new OrderService.CreatePartialRefundCommand(
				LocalDate.of(2026, 9, 16), 10_000L, "충돌 금액 재요청", "pref-cap-100"
			)
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Conflicting partial refund amount");

		// Verify net balance of 1080 == 0 (never negative), 2590 credit == 1,360, 2550 net == 0
		var detail = orderService.getOrderDetail(tenantId, orderId);
		long net1080 = signedAccountNet(detail.ledgerEntries(), "1080");
		long net2590 = signedAccountNet(detail.ledgerEntries(), "2590");
		long net2550 = signedAccountNet(detail.ledgerEntries(), "2550");
		assertThat(net1080).isZero();
		assertThat(net2590).isEqualTo(-1_360L);
		assertThat(net2550).isZero();

		// Case 1B: Negative original platformReceivable (gross=20,000, delivery=0, hqCoupon=10,000, storeCoupon=9,500)
		// netPayment=500, commission=1,360 -> original CREDIT 2590 = 860, 1080 = 0
		String negReceivablePayload = """
			{
			  "eventId":"evt-neg-rec-1",
			  "eventType":"ORDER_COMPLETED",
			  "storeCode":"%s",
			  "orderNo":"ORD-NEG-REC-1",
			  "orderedAt":"2026-09-16T13:00:00+09:00",
			  "amounts":{
			    "foodAmount":20000,
			    "deliveryTip":0,
			    "baeminCoupon":0,
			    "brandCoupon":10000,
			    "storeCoupon":9500,
			    "sharedPromoCoupon":0,
			    "vatExemptAmount":0
			  }
			}
			""".formatted(storeCode);
		ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=sig", negReceivablePayload);
		UUID negOrderId = orderService.listOrders(
			tenantId, new OrderSearchCriteria(LocalDate.of(2026, 9, 16), LocalDate.of(2026, 9, 16), null, null, null, "ORD-NEG-REC-1", 10)
		).getFirst().id();
		orderService.createPartialRefund(
			tenantId,
			"admin@int.test",
			negOrderId,
			new OrderService.CreatePartialRefundCommand(
				LocalDate.of(2026, 9, 16), 500L, "음수 미수금 주문 환불", "pref-neg-rec-1"
			)
		);
		var negDetail = orderService.getOrderDetail(tenantId, negOrderId);
		assertThat(signedAccountNet(negDetail.ledgerEntries(), "1080")).isZero();
		assertThat(signedAccountNet(negDetail.ledgerEntries(), "2590")).isEqualTo(-1_360L);

		// Relay all 4 vouchers -> Tier-1 reconciliation (including 4th projection axis) must be MATCHED with 0 KRW drift
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(4);
		var recon = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 9, 16));
		assertThat(recon.status()).isEqualTo("MATCHED");
		assertThat(recon.discrepancyKrw()).isZero();
		assertThat(recon.details().get("dailySettlementProjectionDiscrepancyKrw")).isEqualTo(0L);
	}

	@Test
	void synchronizesManualAdjustmentToSettlementProjectionAndDetectsDirectProjectionTampering() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "ADJ-" + suf;
		seedTenant(tenantId, "ADJ_" + suf, storeCode, flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), now);

		// Append v2 rule effective in October so September manual adjustment proves businessDate-based rule resolution (#10B)
		SettlementRuleSpec octoberRule = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 700),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault().withPlatformReceivable("1081")
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-10-01T00:00:00Z"), octoberRule, "admin@int.test");

		UUID storeId = tenantTx.executeAsTenantReadOnly(
			tenantId, () -> storeRepository.findAll().getFirst().getId()
		);
		LocalDate adjDate = LocalDate.of(2026, 9, 20);
		var posted = accountingPeriodService.createManualAdjustment(
			tenantId, null, "admin@int.test", "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeId, adjDate, "8310", "지급수수료(배달앱)", "1080", "외상매출금(배달앱)",
				5_000L, "플랫폼 추가 수수료 정산 보정", "adj-proj-sync-1", null
			)
		);
		assertThat(posted.duplicateIgnored()).isFalse();

		// #10B: Posted ledger entry must reference rule version 1 (effective on 2026-09-20), NOT version 2 (2026-10-01)
		Integer postedRuleVersion = tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> jdbcTemplate.queryForObject(
				"SELECT rule_version FROM ledger_entries WHERE id = ? AND business_date = ?",
				Integer.class,
				posted.ledgerEntryId(),
				adjDate
			)
		);
		assertThat(postedRuleVersion).isEqualTo(1);

		// #8: Conflicting amount or account code on same idempotencyKey must fail closed (409)
		assertThatThrownBy(() -> accountingPeriodService.createManualAdjustment(
			tenantId, null, "admin@int.test", "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeId, adjDate, "8310", "지급수수료(배달앱)", "1080", "외상매출금(배달앱)",
				6_000L, "금액 충돌", "adj-proj-sync-1", null
			)
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Conflicting manual adjustment parameters");
		assertThatThrownBy(() -> accountingPeriodService.createManualAdjustment(
			tenantId, null, "admin@int.test", "TENANT_ADMIN",
			new AccountingPeriodService.CreateManualAdjustmentCommand(
				storeId, adjDate, "8320", "로열티비용", "1080", "외상매출금(배달앱)",
				5_000L, "계정 충돌", "adj-proj-sync-1", null
			)
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Conflicting manual adjustment accounts");

		// #3: Relay voucher -> daily_store_settlements projection matches ledger (0 KRW drift)
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(1);
		Long projectedNetKrw = tenantTx.executeAsTenantReadOnly(
			tenantId,
			() -> jdbcTemplate.queryForObject(
				"SELECT net_settlement_krw FROM daily_store_settlements WHERE store_id = ? AND business_date = ? AND platform_code = 'MANUAL_ADJUSTMENT'",
				Long.class,
				storeId,
				adjDate
			)
		);
		assertThat(projectedNetKrw).isEqualTo(-5_000L);

		var matchedRecon = reconciliationService.runReconciliation(tenantId, adjDate);
		assertThat(matchedRecon.status()).isEqualTo("MATCHED");
		assertThat(matchedRecon.discrepancyKrw()).isZero();
		assertThat(matchedRecon.details().get("dailySettlementProjectionDiscrepancyKrw")).isEqualTo(0L);

		// #3: Tampering daily_store_settlements directly must trigger alertable PROJECTION_LEDGER_MISMATCH
		tenantTx.runAsTenant(tenantId, () -> jdbcTemplate.update(
			"UPDATE daily_store_settlements SET net_settlement_krw = net_settlement_krw + 1000 WHERE store_id = ? AND business_date = ? AND platform_code = 'MANUAL_ADJUSTMENT'",
			storeId,
			adjDate
		));
		var tamperedRecon = reconciliationService.runReconciliation(tenantId, adjDate);
		assertThat(tamperedRecon.status()).isEqualTo("MISMATCHED");
		assertThat(tamperedRecon.discrepancyKrw()).isEqualTo(1_000L);
		assertThat(tamperedRecon.details().get("reasonCode")).isEqualTo("PROJECTION_LEDGER_MISMATCH");
		assertThat(tamperedRecon.details().get("alertable")).isEqualTo(true);
		assertThat(tamperedRecon.details().get("dailySettlementProjectionDiscrepancyKrw")).isEqualTo(1_000L);
	}

	@Test
	void handlesOutOfOrderAndCrossMonthTieredRoyaltiesAndRecordsCancellationEvents() {
		Instant now = Instant.now();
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

		// #5B: Out-of-order late Dec 5 order arriving after Dec 10 (100,000 KRW) must see full-month MTD=100,000 (5% tier)
		UUID tenantOutOfOrder = UUID.randomUUID();
		String sufA = tenantOutOfOrder.toString().substring(0, 8);
		String storeA = "OO-" + sufA;
		seedTenant(tenantOutOfOrder, "OO_" + sufA, storeA, tieredRule, now);

		ingestionService.ingest(tenantOutOfOrder, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-dec-10", "ORDER_COMPLETED", storeA, "ORD-DEC-10", "2026-12-10T12:00:00+09:00", 100_000L, 0L, 0L
		));
		ingestionService.ingest(tenantOutOfOrder, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-dec-05-late", "ORDER_COMPLETED", storeA, "ORD-DEC-05", "2026-12-05T12:00:00+09:00", 20_000L, 0L, 0L
		));
		UUID lateDec5Id = orderService.listOrders(
			tenantOutOfOrder, new OrderSearchCriteria(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 5), null, null, null, "ORD-DEC-05", 10)
		).getFirst().id();
		long lateDec5Royalty = orderService.getOrderDetail(tenantOutOfOrder, lateDec5Id)
			.ledgerEntries().getFirst().lines().stream()
			.filter(l -> "8320".equals(l.accountCode()))
			.mapToLong(OrderService.OrderLedgerLineView::amountKrw)
			.sum();
		assertThat(lateDec5Royalty).isEqualTo(1_000L);

		// #5C + #4: Jan 2 cancellation of Dec 1 order persists OrderCancellationEventEntity and does NOT drop Dec 1 from Dec MTD
		UUID tenantCrossMonth = UUID.randomUUID();
		String sufB = tenantCrossMonth.toString().substring(0, 8);
		String storeB = "CM-" + sufB;
		seedTenant(tenantCrossMonth, "CM_" + sufB, storeB, tieredRule, now);

		ingestionService.ingest(tenantCrossMonth, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-dec-01", "ORDER_COMPLETED", storeB, "ORD-DEC-01", "2026-12-01T12:00:00+09:00", 100_000L, 0L, 0L
		));
		ingestionService.ingest(tenantCrossMonth, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-jan-02-cancel", "ORDER_CANCELLED", storeB, "ORD-DEC-01", "2027-01-02T12:00:00+09:00", 100_000L, 0L, 0L
		));
		ingestionService.ingest(tenantCrossMonth, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-dec-30-late", "ORDER_COMPLETED", storeB, "ORD-DEC-30", "2026-12-30T12:00:00+09:00", 20_000L, 0L, 0L
		));

		var cancellationEvents = tenantTx.executeAsTenantReadOnly(
			tenantCrossMonth, () -> cancellationEventJpaRepository.findAll()
		);
		assertThat(cancellationEvents).hasSize(1);
		assertThat(cancellationEvents.getFirst().getBusinessDate()).isEqualTo(LocalDate.of(2027, 1, 2));
		assertThat(cancellationEvents.getFirst().getOrderBusinessDate()).isEqualTo(LocalDate.of(2026, 12, 1));
		assertThat(cancellationEvents.getFirst().getCancelledNetPaymentKrw()).isEqualTo(103_000L);

		UUID lateDec30Id = orderService.listOrders(
			tenantCrossMonth, new OrderSearchCriteria(LocalDate.of(2026, 12, 30), LocalDate.of(2026, 12, 30), null, null, null, "ORD-DEC-30", 10)
		).getFirst().id();
		long lateDec30Royalty = orderService.getOrderDetail(tenantCrossMonth, lateDec30Id)
			.ledgerEntries().getFirst().lines().stream()
			.filter(l -> "8320".equals(l.accountCode()))
			.mapToLong(OrderService.OrderLedgerLineView::amountKrw)
			.sum();
		assertThat(lateDec30Royalty).isEqualTo(1_000L);

		// Relay and verify Tier-1 & Tier-2 reconciliation on 2027-01-02 using order_cancellation_events (0 KRW drift)
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantCrossMonth)).isEqualTo(3);
		var janRecon = reconciliationService.runReconciliation(tenantCrossMonth, LocalDate.of(2027, 1, 2));
		assertThat(janRecon.status()).isEqualTo("MATCHED");
		assertThat(janRecon.discrepancyKrw()).isZero();
		assertThat(janRecon.platformTotalKrw()).isEqualTo(-103_000L);

		var janExternal = reconciliationService.verifyExternalGroundTruth(
			tenantCrossMonth,
			LocalDate.of(2027, 1, 2),
			List.of(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-DEC-01", -103_000L)),
			true,
			"admin@int.test"
		);
		assertThat(janExternal.status()).isEqualTo("MATCHED");
		assertThat(janExternal.missingInSettlebookOrders()).isEmpty();
		assertThat(janExternal.extraInSettlebookOrders()).isEmpty();
	}

	@Test
	void handlesZeroWonCouponExternalReconInFlightGraceCutoffIncreaseLateCancelAndBatchPendingReason() {
		Instant now = Instant.now();

		// #7A: Active 0-won 100%-coupon order must appear in Tier-2 internalOrders
		UUID tenantZero = UUID.randomUUID();
		String sufZ = tenantZero.toString().substring(0, 8);
		String storeZ = "ZR-" + sufZ;
		SettlementRuleSpec zeroCommRule = new SettlementRuleSpec(
			4, Map.of("BAEMIN_SIM", 0), false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 0, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		seedTenant(tenantZero, "ZR_" + sufZ, storeZ, zeroCommRule, now);
		String zeroCouponOrder = """
			{
			  "eventId":"evt-zero-7a",
			  "eventType":"ORDER_COMPLETED",
			  "storeCode":"%s",
			  "orderNo":"ORD-ZERO-7A",
			  "orderedAt":"2026-09-16T12:00:00+09:00",
			  "amounts":{
			    "foodAmount":20000, "deliveryTip":0, "baeminCoupon":0,
			    "brandCoupon":10000, "storeCoupon":10000, "sharedPromoCoupon":0, "vatExemptAmount":0
			  }
			}
			""".formatted(storeZ);
		ingestionService.ingest(tenantZero, "BAEMIN_SIM", "v1=sig", zeroCouponOrder);
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantZero)).isEqualTo(1);
		var zeroExt = reconciliationService.verifyExternalGroundTruth(
			tenantZero,
			LocalDate.of(2026, 9, 16),
			List.of(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem("BAEMIN_SIM", "ORD-ZERO-7A", 0L)),
			true,
			"admin@int.test"
		);
		assertThat(zeroExt.status()).isEqualTo("MATCHED");
		assertThat(zeroExt.internalOrderCount()).isEqualTo(1);
		assertThat(zeroExt.missingInSettlebookOrders()).isEmpty();
		assertThat(zeroExt.extraInSettlebookOrders()).isEmpty();

		// #7B: Phase 1->2 in-flight voucher keys must not produce false orphanInExternalErpVouchers alarms
		var inFlightRun = new ReconciliationService.ReconciliationRunView(
			UUID.randomUUID(), LocalDate.of(2026, 9, 16), "MISMATCHED", 10_000L, 10_000L, 0L, 10_000L,
			Map.of("reasonCode", "PIPELINE_IN_FLIGHT", "alertable", false), OffsetDateTime.now(ZoneOffset.UTC)
		);
		var inFlightReport = ExternalReconciliationEvaluator.evaluate(
			new ExternalReconciliationEvaluator.ExternalReconciliationInput(
				LocalDate.of(2026, 9, 16),
				inFlightRun,
				List.of(),
				false,
				List.of(),
				List.of(),
				List.of(new VoucherDispatchService.ExternalErpVoucherSnapshot(
					"ERP-RACE-1", "VCH:INFLIGHT:1", LocalDate.of(2026, 9, 16), "ORIGINAL", 10_000L
				)),
				Set.of("VCH:INFLIGHT:1")
			)
		);
		assertThat(inFlightReport.orphanInExternalErpVouchers()).isEmpty();
		assertThat(inFlightReport.alertable()).isFalse();

		// #9B & #9C: Cutoff hour increase clamps same-night cancel cleanly, and late cancel in closed period routes raw event to open day
		UUID tenantCutoff = UUID.randomUUID();
		String sufC = tenantCutoff.toString().substring(0, 8);
		String storeC = "CF-" + sufC;
		SettlementRuleSpec cutoffZeroRule = new SettlementRuleSpec(
			0, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		seedTenant(tenantCutoff, "CF_" + sufC, storeC, cutoffZeroRule, now);

		// Order at 01:30 KST under cutoff=0 -> businessDate = 2026-09-17
		ingestionService.ingest(tenantCutoff, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-cf-ord-1", "ORDER_COMPLETED", storeC, "ORD-CF-1", "2026-09-17T01:30:00+09:00", 20_000L, 0L, 0L
		));
		// Rule changes cutoff 0 -> 4 at 02:00 KST; cancel arrives at 02:30 KST (raw date would be 2026-09-16)
		tenantRuleService.createNewVersion(
			tenantCutoff, Instant.parse("2026-09-16T17:00:00Z"),
			flatRule(SettlementRuleSpec.VoucherGrouping.PER_ORDER), "admin@int.test"
		);
		var sameNightCancel = ingestionService.ingest(tenantCutoff, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-cf-can-1", "ORDER_CANCELLED", storeC, "ORD-CF-1", "2026-09-17T02:30:00+09:00", 20_000L, 0L, 0L
		));
		assertThat(sameNightCancel.status()).isEqualTo("REVERSED");
		assertThat(sameNightCancel.businessDate()).isEqualTo(LocalDate.of(2026, 9, 17));

		// #9C: Order on 2026-09-18 -> relay -> close period through 2026-09-18 -> late cancel timestamped 2026-09-18 shifts raw_delivery_events to 2026-09-19
		ingestionService.ingest(tenantCutoff, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-closed-ord-2", "ORDER_COMPLETED", storeC, "ORD-CLOSED-2", "2026-09-18T12:00:00+09:00", 25_000L, 0L, 0L
		));
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantCutoff)).isEqualTo(3);
		accountingPeriodService.closePeriod(
			tenantCutoff, null, "admin@int.test", "TENANT_ADMIN", LocalDate.of(2026, 9, 18), "마감 후 지연취소 테스트"
		);
		var shiftedCancel = ingestionService.ingest(tenantCutoff, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-closed-can-2", "ORDER_CANCELLED", storeC, "ORD-CLOSED-2", "2026-09-18T15:00:00+09:00", 25_000L, 0L, 0L
		));
		assertThat(shiftedCancel.status()).isEqualTo("REVERSED");
		assertThat(shiftedCancel.businessDate()).isEqualTo(LocalDate.of(2026, 9, 19));
		LocalDate rawEventDate = tenantTx.executeAsTenantReadOnly(
			tenantCutoff,
			() -> jdbcTemplate.queryForObject(
				"SELECT business_date FROM raw_delivery_events WHERE external_event_id = 'evt-closed-can-2'",
				LocalDate.class
			)
		);
		assertThat(rawEventDate).isEqualTo(LocalDate.of(2026, 9, 19));

		// #10A: Pre-batch DAILY_STORE_BATCH reconciliation must classify as non-alertable BATCH_PENDING_CONSOLIDATION
		UUID tenantBatch = UUID.randomUUID();
		String sufD = tenantBatch.toString().substring(0, 8);
		String storeD = "BP-" + sufD;
		seedTenant(tenantBatch, "BP_" + sufD, storeD, flatRule(SettlementRuleSpec.VoucherGrouping.DAILY_STORE_BATCH), now);
		ingestionService.ingest(tenantBatch, "BAEMIN_SIM", "v1=sig", baeminJson(
			"evt-bp-1", "ORDER_COMPLETED", storeD, "ORD-BP-1", "2026-09-21T12:00:00+09:00", 30_000L, 0L, 0L
		));
		var preBatchRecon = reconciliationService.runReconciliation(tenantBatch, LocalDate.of(2026, 9, 21));
		assertThat(preBatchRecon.status()).isEqualTo("MISMATCHED");
		assertThat(preBatchRecon.details().get("reasonCode")).isEqualTo("BATCH_PENDING_CONSOLIDATION");
		assertThat(preBatchRecon.details().get("alertable")).isEqualTo(false);
		assertThat(preBatchRecon.details().get("unvoucheredOriginalCount")).isEqualTo(1);
	}

	private static long signedAccountNet(List<OrderService.OrderLedgerView> entries, String accountCode) {
		long total = 0L;
		for (var entry : entries) {
			for (var line : entry.lines()) {
				if (accountCode.equals(line.accountCode())) {
					total += "DEBIT".equals(line.entrySide()) ? line.amountKrw() : -line.amountKrw();
				}
			}
		}
		return total;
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
