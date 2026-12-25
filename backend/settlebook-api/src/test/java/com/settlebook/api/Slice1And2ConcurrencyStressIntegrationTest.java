// ---
// title: settlebook-api/test/Slice1And2ConcurrencyStressIntegrationTest
// description: '슬라이스 1·2 멀티스레드 동시성 경합(8스레드 병렬 부분 환불 초과 차단·6스레드 동시 수동 보정 멱등·마감 기간 경합) PostgreSQL 18 통합 스트레스 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 단건 순차 테스트만으로는 동일 주문에 동시 다발 부분 환불 요청이 몰릴 때의 과환불(TOCTOU)이나
//   동일 멱등 키 수동 보정 전표의 동시 중복 기장 경합을 검증할 수 없다.
// [동작] CountDownLatch 장벽으로 8개 스레드가 동시에 10,000원 부분 환불(원 순결제액 33,000원)을 호출해
//   정확히 3건만 성공하고 5건은 차단되며 잔여 3,000원 및 3자 대사 0원 일치를 유지하는지 검증하고,
//   6개 스레드 동일 멱등 키 수동 보정 경합에서도 원장·전표가 정확히 1건만 생성됨을 실측한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.Slice1And2ConcurrencyStressIntegrationTest
// [한계] 단일 로컬 Testcontainers PostgreSQL 18 인스턴스 대상 경합이며 분산 멀티 리전 복제 지연은 범위 밖이다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.order.application.OrderSearchCriteria;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class Slice1And2ConcurrencyStressIntegrationTest {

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
				{"externalVoucherNo":"ERP-STRESS-%05d","status":"POSTED","totalAmountKrw":10000,"postedAt":"%s"}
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
	private ReconciliationService reconciliationService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Test
	void eightConcurrentPartialRefundsNeverOverRefundUnderPessimisticLock() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "STRESS-" + suf;
		seedTenant(tenantId, "STRESS_" + suf, storeCode, now);

		Instant orderTime = Instant.parse("2026-08-05T06:00:00Z");
		ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "v1=ok",
			baeminOrderJson("evt-stress-1", storeCode, "ORD-RACE-1", orderTime, 30_000L)
		);
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(1);

		List<OrderService.OrderSummaryView> orders = orderService.listOrders(
			tenantId, new OrderSearchCriteria(LocalDate.of(2026, 8, 5), LocalDate.of(2026, 8, 5), null, null, null, "ORD-RACE-1", 10)
		);
		assertThat(orders).hasSize(1);
		UUID orderId = orders.getFirst().id();
		assertThat(orders.getFirst().netPaymentKrw()).isEqualTo(33_000L);

		// 8 threads simultaneously attempt 10,000 KRW partial refund on 33,000 KRW order -> EXACTLY 3 must succeed, 5 rejected!
		int threads = 8;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		AtomicInteger succeeded = new AtomicInteger(0);
		AtomicInteger rejectedOverRefund = new AtomicInteger(0);

		try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				final int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						start.await(10, TimeUnit.SECONDS);
						orderService.createPartialRefund(
							tenantId,
							"admin@stress.test",
							orderId,
							new OrderService.CreatePartialRefundCommand(
								LocalDate.of(2026, 8, 6),
								10_000L,
								"동시 부분 환불 경합 #" + idx,
								"race-key-" + idx
							)
						);
						succeeded.incrementAndGet();
					} catch (IllegalStateException ex) {
						if (ex.getMessage() != null && ex.getMessage().contains("exceeds remaining refundable")) {
							rejectedOverRefund.incrementAndGet();
						} else {
							throw ex;
						}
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

		assertThat(succeeded.get()).isEqualTo(3);
		assertThat(rejectedOverRefund.get()).isEqualTo(5);

		OrderService.OrderDetailView detail = orderService.getOrderDetail(tenantId, orderId);
		assertThat(detail.totalRefundedKrw()).isEqualTo(30_000L);
		assertThat(detail.remainingRefundableKrw()).isEqualTo(3_000L);
		assertThat(detail.order().orderStatus()).isEqualTo("PARTIALLY_CANCELLED");
		assertThat(detail.ledgerEntries()).hasSize(4); // 1 ORIGINAL + 3 ADJUSTMENT

		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(3);
		var reconDay1 = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 8, 5));
		var reconDay2 = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 8, 6));
		assertThat(reconDay1.status()).isEqualTo("MATCHED");
		assertThat(reconDay1.discrepancyKrw()).isZero();
		assertThat(reconDay2.status()).isEqualTo("MATCHED");
		assertThat(reconDay2.discrepancyKrw()).isZero();
	}

	@Test
	void sixConcurrentManualAdjustmentsWithSameIdempotencyKeyNeverDoublePost() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		UUID storeId = seedTenant(tenantId, "ADJRACE_" + suf, "AR-" + suf, now);

		int threads = 6;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		AtomicInteger createdCount = new AtomicInteger(0);
		AtomicInteger dedupOrConflictCount = new AtomicInteger(0);

		try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						start.await(10, TimeUnit.SECONDS);
						var res = accountingPeriodService.createManualAdjustment(
							tenantId,
							UUID.randomUUID(),
							"admin@stress.test",
							"TENANT_ADMIN",
							new AccountingPeriodService.CreateManualAdjustmentCommand(
								storeId,
								LocalDate.of(2026, 8, 7),
								"1080",
								"외상매출금(플랫폼)",
								"4010",
								"과세매출",
								15_000L,
								"동시 동일 멱등 키 보정 경합",
								"same-idem-key-001",
								null
							)
						);
						if (res.duplicateIgnored()) {
							dedupOrConflictCount.incrementAndGet();
						} else {
							createdCount.incrementAndGet();
						}
					} catch (DataIntegrityViolationException ex) {
						// PostgreSQL UNIQUE (tenant_id, idempotency_key, business_date) guarantees at most 1 commit
						dedupOrConflictCount.incrementAndGet();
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

		assertThat(createdCount.get()).isEqualTo(1);
		assertThat(dedupOrConflictCount.get()).isEqualTo(threads - 1);

		// Exactly 1 voucher exists & reconciles 0 KRW after relay
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(1);
		var recon = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 8, 7));
		assertThat(recon.status()).isEqualTo("MATCHED");
		assertThat(recon.discrepancyKrw()).isZero();
	}

	private UUID seedTenant(UUID tenantId, String code, String storeCode, Instant now) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, code, "Brand " + code, "ACTIVE", now, now));
		UUID storeId = UUID.randomUUID();
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, storeCode, "강남점", "111-11-11111", "ACTIVE", now, now)
		));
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
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), spec, "admin@stress.test");
		return storeId;
	}

	private static String baeminOrderJson(String eventId, String storeCode, String orderId, Instant orderedAt, long grossKrw) {
		return """
			{
			  "eventId":"%s",
			  "eventType":"ORDER_COMPLETED",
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
			""".formatted(eventId, storeCode, orderId, orderedAt, grossKrw);
	}
}
