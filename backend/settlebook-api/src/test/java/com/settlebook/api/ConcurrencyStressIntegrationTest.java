// ---
// title: settlebook-api/test/ConcurrencyStressIntegrationTest
// description: '리프레시 토큰 경합·웹훅 폭주·중복 취소·누진 로열티 쓰기 스큐·규칙 버전 경합·전표 동시 발송·아웃박스 임대 만료·다중 테넌트 RLS 풀 경합을 검증하는 9종 멀티스레드 동시성 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-26'
// ---
// [왜] 단일 스레드 테스트로는 발견할 수 없는 교착 상태(Self-Deadlock), 쓰기 스큐(Write Skew), 갱신 손실(Lost Update),
//   중복 원장·중복 역분개, 커넥션 풀 테넌트 누수를 실제 PostgreSQL 18과 Java 가상 스레드 경합으로 검증한다.
// [동작] CountDownLatch 동시 출발 장벽으로 4~20개 가상 스레드를 한꺼번에 투입해 9개 핵심 동시성 경로의 정합성과 무교착을 검증한다.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-14).
// [한계] 단일 JVM 프로세스 내 다중 스레드 경합을 검증하며, 다중 쿠버네티스 파드 간 네트워크 파티션 시나리오는 포함하지 않는다.

package com.settlebook.api;

import static com.settlebook.api.jooq.Tables.ACCOUNTING_VOUCHERS;
import static com.settlebook.api.jooq.Tables.DAILY_STORE_SETTLEMENTS;
import static com.settlebook.api.jooq.Tables.LEDGER_ENTRIES;
import static com.settlebook.api.jooq.Tables.LEDGER_LINES;
import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static com.settlebook.api.jooq.Tables.RAW_DELIVERY_EVENTS;
import static com.settlebook.api.jooq.Tables.STORES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.security.application.AuthService;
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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Exhaustive multi-threaded concurrency stress tests against real PostgreSQL 18 (Testcontainers)
 * covering every concurrent write, lock, idempotency, advisory-lock, lease, and RLS pool-isolation boundary.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ConcurrencyStressIntegrationTest {

	private static HttpServer erpServer;
	private static final ConcurrentHashMap<String, String> erpIdempotencyStore = new ConcurrentHashMap<>();
	private static final AtomicInteger erpUniquePostedCount = new AtomicInteger();
	private static final AtomicBoolean erpForceFailure = new AtomicBoolean(false);
	private static final AtomicInteger erpDelayMs = new AtomicInteger(0);

	@BeforeAll
	static void startErp() throws IOException {
		ObjectMapper mapper = new ObjectMapper();
		erpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		erpServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		erpServer.createContext("/erp/v1/vouchers", exchange -> {
			try {
				int delay = erpDelayMs.get();
				if (delay > 0) {
					Thread.sleep(delay);
				}
				if (erpForceFailure.get()) {
					byte[] err = "{\"error\":\"SIMULATED_503\"}".getBytes(StandardCharsets.UTF_8);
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
				String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
				JsonNode node = mapper.readTree(body);
				String idemKey = node.get("tenantId").asString() + ":" + node.get("idempotencyKey").asString();
				String voucherNo = erpIdempotencyStore.computeIfAbsent(idemKey, k ->
					"ERP-CONC-" + String.format("%06d", erpUniquePostedCount.incrementAndGet())
				);
				String resp = """
					{"externalVoucherNo":"%s","status":"POSTED","totalAmountKrw":22000,"postedAt":"2026-12-14T00:00:00Z"}
					""".formatted(voucherNo);
				byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, bytes.length);
				exchange.getResponseBody().write(bytes);
				exchange.close();
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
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
	static void registerProps(DynamicPropertyRegistry registry) {
		registry.add("settlebook.erp.base-url", () -> "http://127.0.0.1:" + erpServer.getAddress().getPort());
	}

	@BeforeEach
	void resetErpState() {
		erpIdempotencyStore.clear();
		erpUniquePostedCount.set(0);
		erpForceFailure.set(false);
		erpDelayMs.set(0);
		if (accountingErpCircuitBreaker != null) {
			accountingErpCircuitBreaker.reset();
		}
	}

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
	private VoucherDispatchService voucherDispatchService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private ReconciliationService reconciliationService;

	@Autowired
	private CircuitBreaker accountingErpCircuitBreaker;

	@Autowired
	private AuthService authService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private DSLContext dsl;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Test
	void concurrentRefreshTokenReplaySerializesWithoutDeadlockAndRevokesFamily() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		seedTenantWithRule(tenantId, "CRT_" + suf, "CRT-01", flatRule(), now);
		String email = "conc-rt-" + suf + "@brand.test";
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, email, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now
		));

		AuthService.AuthTokens initial = authService.login(email, "Pass!1234");
		int threads = 6;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<AuthService.AuthTokens> winners = Collections.synchronizedList(new ArrayList<>());
		AtomicInteger rejected = new AtomicInteger();

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						winners.add(authService.refresh(initial.refreshToken()));
					} catch (BadCredentialsException expected) {
						rejected.incrementAndGet();
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		// PESSIMISTIC_WRITE serializes concurrent refresh without self-deadlock:
		// exactly 1 thread rotates, remaining 5 detect reuse and revoke the entire session family.
		assertThat(winners).hasSize(1);
		assertThat(rejected.get()).isEqualTo(threads - 1);
		assertThatThrownBy(() -> authService.refresh(winners.getFirst().refreshToken()))
			.isInstanceOf(BadCredentialsException.class);
	}

	@Test
	void concurrentIdenticalWebhookStormIngestsExactlyOnce() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "STM-" + suf;
		seedTenantWithRule(tenantId, "STM_" + suf, storeCode, flatRule(), now);

		String payload = baeminPayload("evt-storm-" + suf, "ORDER_COMPLETED", storeCode, "ORD-STORM-" + suf, now);
		int threads = 8;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<DeliveryEventIngestionService.IngestionOutcome> outcomes = Collections.synchronizedList(new ArrayList<>());

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						outcomes.add(ingestionService.ingest(tenantId, "BAEMIN_SIM", "sig-storm", payload));
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		assertThat(outcomes.stream().filter(o -> "PROCESSED".equals(o.status())).count()).isEqualTo(1L);
		assertThat(outcomes.stream().filter(o -> "DUPLICATE_IGNORED".equals(o.status())).count()).isEqualTo(threads - 1);

		tenantTx.runAsTenant(tenantId, () -> {
			assertThat(dsl.fetchCount(RAW_DELIVERY_EVENTS)).isEqualTo(1);
			assertThat(dsl.fetchCount(NORMALIZED_ORDERS)).isEqualTo(1);
			assertThat(dsl.fetchCount(LEDGER_ENTRIES)).isEqualTo(1);
			assertThat(dsl.fetchCount(ACCOUNTING_VOUCHERS)).isEqualTo(1);
			assertThat(dsl.fetchCount(OUTBOX_EVENTS)).isEqualTo(1);
			var daily = dsl.selectFrom(DAILY_STORE_SETTLEMENTS).fetchSingle();
			assertThat(daily.getOrderCount()).isEqualTo(1);
			assertThat(daily.getGrossSalesKrw()).isEqualTo(20_000L);
		});
	}

	@Test
	void concurrentDuplicateOrderUnderDifferentEventIdsPostsSingleLedger() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "DUP-" + suf;
		seedTenantWithRule(tenantId, "DUP_" + suf, storeCode, flatRule(), now);

		int threads = 6;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<DeliveryEventIngestionService.IngestionOutcome> outcomes = Collections.synchronizedList(new ArrayList<>());

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						// Same externalOrderId, 6 distinct externalEventIds
						String payload = baeminPayload("evt-diff-" + suf + "-" + idx, "ORDER_COMPLETED", storeCode, "ORD-SAME-" + suf, now);
						outcomes.add(ingestionService.ingest(tenantId, "BAEMIN_SIM", "sig-" + idx, payload));
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		assertThat(outcomes.stream().filter(o -> "PROCESSED".equals(o.status())).count()).isEqualTo(1L);
		assertThat(outcomes.stream().filter(o -> "DUPLICATE_IGNORED".equals(o.status())).count()).isEqualTo(threads - 1);

		tenantTx.runAsTenant(tenantId, () -> {
			assertThat(dsl.fetchCount(NORMALIZED_ORDERS)).isEqualTo(1);
			assertThat(dsl.fetchCount(LEDGER_ENTRIES)).isEqualTo(1);
			assertThat(dsl.fetchCount(ACCOUNTING_VOUCHERS)).isEqualTo(1);
		});
	}

	@Test
	void concurrentDuplicateCancellationPostsSingleReversalAndNetsToZero() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "CXL-" + suf;
		String orderId = "ORD-CXL-" + suf;
		seedTenantWithRule(tenantId, "CXL_" + suf, storeCode, flatRule(), now);

		// First ingest original order
		var orig = ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "sig-orig",
			baeminPayload("evt-orig-" + suf, "ORDER_COMPLETED", storeCode, orderId, now)
		);
		assertThat(orig.status()).isEqualTo("PROCESSED");

		// Now hammer 6 simultaneous cancellation webhooks with 6 distinct eventIds for the same order
		int threads = 6;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<DeliveryEventIngestionService.IngestionOutcome> outcomes = Collections.synchronizedList(new ArrayList<>());

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						String payload = baeminPayload("evt-cxl-" + suf + "-" + idx, "ORDER_CANCELLED", storeCode, orderId, now.plusSeconds(60));
						outcomes.add(ingestionService.ingest(tenantId, "BAEMIN_SIM", "sig-cxl-" + idx, payload));
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		assertThat(outcomes.stream().filter(o -> "REVERSED".equals(o.status())).count()).isEqualTo(1L);
		assertThat(outcomes.stream().filter(o -> "DUPLICATE_IGNORED".equals(o.status())).count()).isEqualTo(threads - 1);

		tenantTx.runAsTenant(tenantId, () -> {
			assertThat(dsl.fetchCount(LEDGER_ENTRIES)).isEqualTo(2); // 1 ORIGINAL + 1 REVERSAL
			assertThat(dsl.fetchCount(LEDGER_ENTRIES, LEDGER_ENTRIES.ENTRY_TYPE.eq("REVERSAL"))).isEqualTo(1);
			var daily = dsl.selectFrom(DAILY_STORE_SETTLEMENTS).fetchSingle();
			assertThat(daily.getOrderCount()).isEqualTo(1);
			assertThat(daily.getCancelledCount()).isEqualTo(1);
			assertThat(daily.getGrossSalesKrw()).isEqualTo(0L);
			assertThat(daily.getNetSettlementKrw()).isEqualTo(0L);

			// Every account nets to exactly 0 KRW across ORIGINAL + REVERSAL lines
			Map<String, Long> netByAccount = new java.util.HashMap<>();
			dsl.selectFrom(LEDGER_LINES).fetch().forEach(l -> {
				long signed = "DEBIT".equals(l.getEntrySide()) ? l.getAmountKrw() : -l.getAmountKrw();
				netByAccount.merge(l.getAccountCode(), signed, Long::sum);
			});
			assertThat(netByAccount.values()).allMatch(bal -> bal == 0L);
		});
	}

	@Test
	void concurrentSameStoreOrdersAvoidTieredRoyaltyWriteSkew() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "WSK-" + suf;
		// Progressive tiers: 2% up to 20,000, 3% up to 40,000, 5% above 40,000
		SettlementRuleSpec tieredSpec = new SettlementRuleSpec(
			0, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0, 0L, true,
				List.of(
					new SettlementRuleSpec.RoyaltyTier(20_000L, 200),
					new SettlementRuleSpec.RoyaltyTier(40_000L, 300)
				),
				500
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		seedTenantWithRule(tenantId, "WSK_" + suf, storeCode, tieredSpec, now);

		// 4 concurrent 20,000 KRW orders on the SAME store ->
		// Serialized via stores FOR UPDATE: 20k*2%(400) + 20k*3%(600) + 20k*5%(1000) + 20k*5%(1000) = 3,000 KRW
		int threads = 4;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<DeliveryEventIngestionService.IngestionOutcome>> futures = new ArrayList<>();
			for (int i = 1; i <= threads; i++) {
				int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					go.await(10, TimeUnit.SECONDS);
					return ingestionService.ingest(
						tenantId, "BAEMIN_SIM", "sig-wsk-" + idx,
						baeminPayload("evt-wsk-" + suf + "-" + idx, "ORDER_COMPLETED", storeCode, "ORD-WSK-" + suf + "-" + idx, now)
					);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (var f : futures) {
				assertThat(f.get(15, TimeUnit.SECONDS).status()).isEqualTo("PROCESSED");
			}
		}

		var summary = tenantTx.executeAsTenant(tenantId, () -> dsl.selectFrom(DAILY_STORE_SETTLEMENTS).fetchSingle());
		assertThat(summary.getOrderCount()).isEqualTo(4);
		assertThat(summary.getGrossSalesKrw()).isEqualTo(80_000L);
		assertThat(summary.getRoyaltyFeeKrw()).isEqualTo(3_000L);
	}

	@Test
	void concurrentRuleVersionCreationProducesContiguousVersionsWithoutCollision() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "RV_" + suf, "RuleVer Brand", "ACTIVE", now, now));

		int threads = 5;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<Integer> createdVersions = Collections.synchronizedList(new ArrayList<>());

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						var snap = tenantRuleService.createNewVersion(tenantId, now.plusSeconds(idx), flatRule(), "admin@brand.test");
						createdVersions.add(snap.version());
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		assertThat(createdVersions).containsExactlyInAnyOrder(1, 2, 3, 4, 5);
	}

	@Test
	void concurrentVoucherDispatchNeverDoublePostsOrRegressesSentStatus() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "VCH-" + suf;
		seedTenantWithRule(tenantId, "VCH_" + suf, storeCode, flatRule(), now);

		var ingested = ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "sig-vch",
			baeminPayload("evt-vch-" + suf, "ORDER_COMPLETED", storeCode, "ORD-VCH-" + suf, now)
		);
		UUID voucherId = ingested.voucherId();

		// Add 40ms ERP latency so 6 concurrent dispatch calls genuinely overlap in flight
		erpDelayMs.set(40);
		int threads = 6;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<VoucherDispatchService.DispatchOutcome> outcomes = Collections.synchronizedList(new ArrayList<>());

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						outcomes.add(voucherDispatchService.dispatch(tenantId, voucherId));
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		assertThat(outcomes).hasSize(threads);
		assertThat(outcomes).allMatch(o -> "SENT".equals(o.status()));
		assertThat(erpUniquePostedCount.get()).isEqualTo(1);
		String uniqueNo = outcomes.getFirst().externalVoucherNo();
		assertThat(outcomes).allMatch(o -> uniqueNo.equals(o.externalVoucherNo()));

		// Even if ERP now fails, another dispatch call must short-circuit as SENT and never regress DB state
		erpForceFailure.set(true);
		var afterFailure = voucherDispatchService.dispatch(tenantId, voucherId);
		assertThat(afterFailure.status()).isEqualTo("SENT");
		assertThat(afterFailure.externalVoucherNo()).isEqualTo(uniqueNo);
	}

	@Test
	void outboxVisibilityLeasePreventsPrematureReclaimAndAllowsPostExpiryRecovery() {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "OBX-" + suf;
		seedTenantWithRule(tenantId, "OBX_" + suf, storeCode, flatRule(), now);

		ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "sig-obx",
			baeminPayload("evt-obx-" + suf, "ORDER_COMPLETED", storeCode, "ORD-OBX-" + suf, now)
		);

		// Simulate another worker holding a live 30-second visibility lease
		OffsetDateTime futureLease = OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(30);
		tenantTx.runAsTenant(tenantId, () -> dsl.update(OUTBOX_EVENTS)
			.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, futureLease)
			.execute());

		// Must NOT claim leased row while lease is active
		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(0);

		// Simulate lease expiration (crashed worker) -> next poll must reclaim and publish cleanly
		OffsetDateTime expiredLease = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(5);
		tenantTx.runAsTenant(tenantId, () -> dsl.update(OUTBOX_EVENTS)
			.set(OUTBOX_EVENTS.NEXT_ATTEMPT_AT, expiredLease)
			.execute());

		assertThat(outboxRelayWorker.relayPendingForTenant(tenantId)).isEqualTo(1);
		assertThat(erpUniquePostedCount.get()).isEqualTo(1);

		String status = tenantTx.executeAsTenant(tenantId, () ->
			dsl.select(OUTBOX_EVENTS.STATUS).from(OUTBOX_EVENTS).fetchSingle(OUTBOX_EVENTS.STATUS)
		);
		assertThat(status).isEqualTo("PUBLISHED");
	}

	@Test
	void concurrentCrossTenantRlsStressNeverLeaksAcrossSharedHikariPool() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String suf = tenantA.toString().substring(0, 8);
		seedTenantWithRule(tenantA, "RLSA_" + suf, "A-STORE", flatRule(), now);
		seedTenantWithRule(tenantB, "RLSB_" + suf, "B-STORE", flatRule(), now);

		int perTenantThreads = 10;
		CountDownLatch ready = new CountDownLatch(perTenantThreads * 2);
		CountDownLatch go = new CountDownLatch(1);
		AtomicInteger isolationViolations = new AtomicInteger();

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < perTenantThreads; i++) {
				int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						ingestionService.ingest(
							tenantA, "BAEMIN_SIM", "sig-a-" + idx,
							baeminPayload("evt-a-" + suf + "-" + idx, "ORDER_COMPLETED", "A-STORE", "ORD-A-" + suf + "-" + idx, now)
						);
						List<String> visibleStores = tenantTx.executeAsTenant(tenantA, () ->
							dsl.select(STORES.STORE_CODE).from(STORES).fetch(STORES.STORE_CODE)
						);
						if (!visibleStores.equals(List.of("A-STORE"))) {
							isolationViolations.incrementAndGet();
						}
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						ingestionService.ingest(
							tenantB, "BAEMIN_SIM", "sig-b-" + idx,
							baeminPayload("evt-b-" + suf + "-" + idx, "ORDER_COMPLETED", "B-STORE", "ORD-B-" + suf + "-" + idx, now)
						);
						List<String> visibleStores = tenantTx.executeAsTenant(tenantB, () ->
							dsl.select(STORES.STORE_CODE).from(STORES).fetch(STORES.STORE_CODE)
						);
						if (!visibleStores.equals(List.of("B-STORE"))) {
							isolationViolations.incrementAndGet();
						}
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(30, TimeUnit.SECONDS);
			}
		}

		assertThat(isolationViolations.get()).isEqualTo(0);
		// Verify exact counts per tenant and fail-closed 0 rows without tenant context after heavy pool churn
		assertThat(tenantTx.executeAsTenant(tenantA, () -> dsl.fetchCount(LEDGER_ENTRIES))).isEqualTo(perTenantThreads);
		assertThat(tenantTx.executeAsTenant(tenantB, () -> dsl.fetchCount(LEDGER_ENTRIES))).isEqualTo(perTenantThreads);
		assertThat(tenantTx.executeWithoutTenantContext(() -> dsl.fetchCount(LEDGER_ENTRIES))).isEqualTo(0);
		assertThat(tenantTx.executeWithoutTenantContext(() -> dsl.fetchCount(STORES))).isEqualTo(0);
	}

	@Test
	void concurrentVoucherFailuresPreserveEveryAttemptAndNeverRegressDeadLetterToFailed() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "VFL-" + suf;
		seedTenantWithRule(tenantId, "VFL_" + suf, storeCode, flatRule(), now);

		var ingested = ingestionService.ingest(
			tenantId, "BAEMIN_SIM", "sig-vfl",
			baeminPayload("evt-vfl-" + suf, "ORDER_COMPLETED", storeCode, "ORD-VFL-" + suf, now)
		);
		UUID voucherId = ingested.voucherId();

		// Step A: 3 simultaneous callers on 1 failing voucher coalesce via Single-Flight into 1 ERP failure (never burning 3 attempts at once)
		erpForceFailure.set(true);
		erpDelayMs.set(40);
		int threads = 3;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						voucherDispatchService.dispatch(tenantId, voucherId);
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		var afterCoalesced = tenantTx.executeAsTenant(tenantId, () ->
			dsl.selectFrom(ACCOUNTING_VOUCHERS).where(ACCOUNTING_VOUCHERS.ID.eq(voucherId)).fetchSingle()
		);
		assertThat(afterCoalesced.getAttemptCount()).isEqualTo(1);
		assertThat(afterCoalesced.getStatus()).isEqualTo("FAILED");
		assertThat(accountingErpCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

		// Step B: 2 more failed attempts monotonically advance 1 -> 2 -> 3 (DEAD_LETTER) with 0 lost updates or regressions
		voucherDispatchService.dispatch(tenantId, voucherId);
		voucherDispatchService.dispatch(tenantId, voucherId);
		var row = tenantTx.executeAsTenant(tenantId, () ->
			dsl.selectFrom(ACCOUNTING_VOUCHERS).where(ACCOUNTING_VOUCHERS.ID.eq(voucherId)).fetchSingle()
		);
		assertThat(row.getAttemptCount()).isEqualTo(3);
		assertThat(row.getStatus()).isEqualTo("DEAD_LETTER");
	}

	@Test
	void concurrentBatchReplayRejectsSecondCallerForSameTenantWithConflict() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "BRP-" + suf;
		seedTenantWithRule(tenantId, "BRP_" + suf, storeCode, flatRule(), now);

		for (int i = 1; i <= 2; i++) {
			var res = ingestionService.ingest(
				tenantId, "BAEMIN_SIM", "sig-brp-" + i,
				baeminPayload("evt-brp-" + suf + "-" + i, "ORDER_COMPLETED", storeCode, "ORD-BRP-" + suf + "-" + i, now)
			);
			UUID vid = res.voucherId();
			tenantTx.runAsTenant(tenantId, () -> dsl.update(ACCOUNTING_VOUCHERS)
				.set(ACCOUNTING_VOUCHERS.STATUS, "FAILED")
				.set(ACCOUNTING_VOUCHERS.ATTEMPT_COUNT, 1)
				.where(ACCOUNTING_VOUCHERS.ID.eq(vid))
				.execute());
		}

		erpDelayMs.set(120);
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch go = new CountDownLatch(1);
		AtomicInteger succeeded = new AtomicInteger();
		AtomicInteger rejected = new AtomicInteger();

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						var outcomes = voucherDispatchService.replayFailedAndDeadLetter(tenantId);
						if (outcomes.size() == 2) {
							succeeded.incrementAndGet();
						}
					} catch (IllegalStateException expected) {
						assertThat(expected.getMessage()).contains("already in progress");
						rejected.incrementAndGet();
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		assertThat(succeeded.get()).isEqualTo(1);
		assertThat(rejected.get()).isEqualTo(1);
		assertThat(erpUniquePostedCount.get()).isEqualTo(2);
	}

	@Test
	void concurrentReconciliationOnSameDateRejectsStampedeWhileDifferentDatesRunInParallel() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "RCS-" + suf;
		seedTenantWithRule(tenantId, "RCS_" + suf, storeCode, flatRule(), now);
		LocalDate targetDate = LocalDate.of(2026, 12, 14);
		LocalDate otherDate = LocalDate.of(2026, 12, 15);

		CountDownLatch lockHeld = new CountDownLatch(1);
		CountDownLatch releaseLock = new CountDownLatch(1);

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			// Hold the exact advisory lock for (tenantId, targetDate) to deterministically simulate an in-flight reconciliation
			Future<?> lockHolder = pool.submit(() -> tenantTx.runAsTenant(tenantId, () -> {
				Boolean ok = dsl.fetchValue(
					org.jooq.impl.DSL.field(
						"pg_try_advisory_xact_lock(hashtextextended({0}, 0))",
						Boolean.class,
						org.jooq.impl.DSL.val("reconciliation:" + tenantId + ":" + targetDate)
					)
				);
				assertThat(ok).isTrue();
				lockHeld.countDown();
				try {
					releaseLock.await(10, TimeUnit.SECONDS);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
				}
			}));

			assertThat(lockHeld.await(10, TimeUnit.SECONDS)).isTrue();

			// Same (tenantId, targetDate) MUST fail fast with IllegalStateException (409 Conflict)
			assertThatThrownBy(() -> reconciliationService.runReconciliation(tenantId, targetDate))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("already running");

			// Different businessDate on the SAME tenant MUST still execute freely in parallel
			var otherDay = reconciliationService.runReconciliation(tenantId, otherDate);
			assertThat(otherDay.status()).isEqualTo("MATCHED");

			releaseLock.countDown();
			lockHolder.get(15, TimeUnit.SECONDS);
		}

		// Once lock releases, targetDate reconciliation runs cleanly
		var afterRelease = reconciliationService.runReconciliation(tenantId, targetDate);
		assertThat(afterRelease.status()).isEqualTo("MATCHED");
	}

	@Test
	void duplicateWebhookStormOnSameStoreNeverBlocksHealthyOrdersUnderTieredRoyalty() throws Exception {
		Instant now = Instant.parse("2026-12-14T03:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String storeCode = "MIX-" + suf;
		SettlementRuleSpec tieredSpec = new SettlementRuleSpec(
			0, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.TIERED_PROGRESSIVE,
				0, 0L, true,
				List.of(new SettlementRuleSpec.RoyaltyTier(20_000L, 200)),
				500
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		seedTenantWithRule(tenantId, "MIX_" + suf, storeCode, tieredSpec, now);

		String duplicatePayload = baeminPayload("evt-mix-dup-" + suf, "ORDER_COMPLETED", storeCode, "ORD-MIX-DUP-" + suf, now);
		// Pre-ingest once so all 6 duplicate storm requests hit ON CONFLICT DO NOTHING without ever locking stores
		assertThat(ingestionService.ingest(tenantId, "BAEMIN_SIM", "sig-seed", duplicatePayload).status()).isEqualTo("PROCESSED");

		int dupThreads = 6;
		int freshOrders = 3;
		CountDownLatch ready = new CountDownLatch(dupThreads + freshOrders);
		CountDownLatch go = new CountDownLatch(1);
		AtomicInteger processed = new AtomicInteger();
		AtomicInteger ignored = new AtomicInteger();

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < dupThreads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						var res = ingestionService.ingest(tenantId, "BAEMIN_SIM", "sig-dup", duplicatePayload);
						if ("DUPLICATE_IGNORED".equals(res.status())) {
							ignored.incrementAndGet();
						}
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			for (int i = 1; i <= freshOrders; i++) {
				int idx = i;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						var res = ingestionService.ingest(
							tenantId, "BAEMIN_SIM", "sig-new-" + idx,
							baeminPayload("evt-mix-new-" + suf + "-" + idx, "ORDER_COMPLETED", storeCode, "ORD-MIX-NEW-" + suf + "-" + idx, now)
						);
						if ("PROCESSED".equals(res.status())) {
							processed.incrementAndGet();
						}
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		assertThat(ignored.get()).isEqualTo(dupThreads);
		assertThat(processed.get()).isEqualTo(freshOrders);

		// 1 seed (20k*2%=400) + 3 fresh (3 * 20k*5%=3,000) = 3,400 KRW exact tiered royalty with FOR NO KEY UPDATE
		var summary = tenantTx.executeAsTenant(tenantId, () -> dsl.selectFrom(DAILY_STORE_SETTLEMENTS).fetchSingle());
		assertThat(summary.getOrderCount()).isEqualTo(4);
		assertThat(summary.getGrossSalesKrw()).isEqualTo(80_000L);
		assertThat(summary.getRoyaltyFeeKrw()).isEqualTo(3_400L);
	}

	private void seedTenantWithRule(UUID tenantId, String tenantCode, String storeCode, SettlementRuleSpec spec, Instant now) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, tenantCode + " Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Store " + storeCode, "123-45-67890", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(tenantId, now.minusSeconds(3600), spec, "seed@brand.test");
	}

	private SettlementRuleSpec flatRule() {
		return new SettlementRuleSpec(
			0, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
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
}
