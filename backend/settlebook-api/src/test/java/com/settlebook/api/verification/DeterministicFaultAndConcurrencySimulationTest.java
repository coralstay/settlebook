// ---
// title: settlebook-api/test/verification/DeterministicFaultAndConcurrencySimulationTest
// description: '결정론적 시뮬레이션 및 장애·동시성 주입 테스트: 7개 테이블 트랜잭션 중간 예외 원자 롤백·배리어 동기화 웹훅/부분환불 경합·외부 ERP [503, 504-커밋후타임아웃, 200] 재시도 전 조회·Valkey Fail-Open·1/2계층 대사 수렴'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] 정상 흐름 단위 테스트만으로는 트랜잭션 중간 DB 예외, 동일·상이 멱등 키의 동시 웹훅/부분 환불 경합,
//   외부 회계 ERP 503·커밋 후 504 타임아웃(이중 전송 위험), 분산 Valkey 장애가 겹칠 때
//   원장·아웃박스·전표·대사 정합성이 무너지는지 증명할 수 없다.
// [동작] 실제 Testcontainers PostgreSQL 18과 결정론적 장애 스케줄([503, 504-after-commit, 200]) 임베디드 HTTP ERP 서버에서
//   (1) 7개 금융 테이블 플러시 직후 강제 예외 원자 롤백 및 마감 기간 거부 롤백,
//   (2) CyclicBarrier 8스레드 중복 웹훅 + 6스레드 동시 부분 환불 경합,
//   (3) ERP 503 -> 504(커밋 후 타임아웃) -> Read-Before-Retry 복구 + Valkey 장애 Fail-Open + 1·2계층 대사 0원 수렴을 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*DeterministicFaultAndConcurrencySimulationTest*'로 검증한다.
// [한계] 단일 JVM 내 스레드 배리어와 로컬 루프백 임베디드 HTTP 서버 기반 결정론적 스케줄이며 실제 다중 리전 패킷 손실은 범위 밖이다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.accounting.application.AccountingPeriodService;
import com.settlebook.api.caching.application.CachingTelemetry;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CacheInvalidationSignal;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.domain.SharedKeyValueCachePort;
import com.settlebook.api.caching.infra.CacheVersionRepository;
import com.settlebook.api.caching.infra.CaffeineLocalCacheStore;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.ingestion.domain.DailySettlementDelta;
import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import com.settlebook.api.ingestion.domain.NormalizedOrder;
import com.settlebook.api.ingestion.infra.DeliveryEventIngestionRepository;
import com.settlebook.api.ingestion.infra.LedgerPostingRepository;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.reconciliation.application.ExternalReconciliationEvaluator;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationEngine;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DeterministicFaultAndConcurrencySimulationTest {

	private static final ObjectMapper STATIC_MAPPER = new ObjectMapper();
	private static final AtomicInteger ERP_POST_CALL_COUNT = new AtomicInteger(0);
	private static final AtomicInteger ERP_GET_CALL_COUNT = new AtomicInteger(0);
	private static final AtomicInteger ERP_VOUCHER_SEQUENCE = new AtomicInteger(0);
	private static final ConcurrentHashMap<String, StoredMockErpVoucher> ERP_STORED_VOUCHERS = new ConcurrentHashMap<>();
	private static final Instant FIXED_SEED_TIME = Instant.parse("2026-12-01T00:00:00Z");
	private static volatile List<FaultAction> erpPostSchedule = List.of();
	private static HttpServer faultInjectableErpServer;

	private enum FaultAction {
		FAIL_503,
		COMMIT_THEN_504,
		COMMIT_AND_200
	}

	private record StoredMockErpVoucher(
		String externalVoucherNo,
		String tenantId,
		String idempotencyKey,
		String businessDate,
		String entryType,
		long totalAmountKrw,
		Instant postedAt
	) {
	}

	@BeforeAll
	static void startFaultInjectableErpServer() throws IOException {
		faultInjectableErpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		faultInjectableErpServer.createContext("/erp/v1/vouchers", exchange -> {
			if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
				ERP_GET_CALL_COUNT.incrementAndGet();
				handleErpLookup(exchange);
				return;
			}
			int attemptIndex = ERP_POST_CALL_COUNT.getAndIncrement();
			FaultAction action = attemptIndex < erpPostSchedule.size()
				? erpPostSchedule.get(attemptIndex)
				: FaultAction.COMMIT_AND_200;

			byte[] requestBytes = exchange.getRequestBody().readAllBytes();
			JsonNode requestJson = STATIC_MAPPER.readTree(requestBytes);

			if (action == FaultAction.FAIL_503) {
				writeJsonResponse(exchange, 503, "{\"error\":\"ERP_503\",\"message\":\"Deterministic 503 fault\"}");
				return;
			}

			StoredMockErpVoucher stored = commitErpVoucher(requestJson);
			if (action == FaultAction.COMMIT_THEN_504) {
				writeJsonResponse(exchange, 504, "{\"error\":\"ERP_504_AFTER_COMMIT\",\"message\":\"Timeout after commit\"}");
				return;
			}

			String okBody = """
				{"externalVoucherNo":"%s","status":"POSTED","totalAmountKrw":%d,"postedAt":"%s"}
				""".formatted(stored.externalVoucherNo(), stored.totalAmountKrw(), stored.postedAt().toString());
			writeJsonResponse(exchange, 200, okBody);
		});
		faultInjectableErpServer.start();
	}

	private static StoredMockErpVoucher commitErpVoucher(JsonNode requestJson) {
		String tenantId = requestJson.get("tenantId").asText();
		String idempotencyKey = requestJson.get("idempotencyKey").asText();
		String businessDate = requestJson.get("businessDate").asText();
		String entryType = requestJson.get("entryType").asText();
		long debitSumKrw = 0L;
		for (JsonNode lineNode : requestJson.get("lines")) {
			if ("DEBIT".equals(lineNode.get("entrySide").asText())) {
				debitSumKrw += lineNode.get("amountKrw").asLong();
			}
		}
		long finalDebit = debitSumKrw;
		return ERP_STORED_VOUCHERS.computeIfAbsent(tenantId + ":" + idempotencyKey, ignored ->
			new StoredMockErpVoucher(
				"ERP-SIM-DET-" + ERP_VOUCHER_SEQUENCE.incrementAndGet(),
				tenantId,
				idempotencyKey,
				businessDate,
				entryType,
				finalDebit,
				Instant.now()
			)
		);
	}

	private static void handleErpLookup(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
		String rawQuery = exchange.getRequestURI().getRawQuery();
		String filterTenant = extractQueryParam(rawQuery, "tenantId");
		String filterDate = extractQueryParam(rawQuery, "businessDate");
		String filterIdempotencyKey = extractQueryParam(rawQuery, "idempotencyKey");

		List<StoredMockErpVoucher> matched = ERP_STORED_VOUCHERS.values().stream()
			.filter(voucher -> filterTenant == null || filterTenant.equals(voucher.tenantId()))
			.filter(voucher -> filterDate == null || filterDate.equals(voucher.businessDate()))
			.filter(voucher -> filterIdempotencyKey == null || filterIdempotencyKey.equals(voucher.idempotencyKey()))
			.toList();

		StringBuilder json = new StringBuilder();
		json.append("{\"count\":").append(matched.size()).append(",\"vouchers\":[");
		for (int index = 0; index < matched.size(); index++) {
			StoredMockErpVoucher voucher = matched.get(index);
			if (index > 0) {
				json.append(',');
			}
			json.append("""
				{"externalVoucherNo":"%s","tenantId":"%s","idempotencyKey":"%s","businessDate":"%s","entryType":"%s","totalAmountKrw":%d,"postedAt":"%s"}
				""".formatted(
				voucher.externalVoucherNo(),
				voucher.tenantId(),
				voucher.idempotencyKey(),
				voucher.businessDate(),
				voucher.entryType(),
				voucher.totalAmountKrw(),
				voucher.postedAt().toString()
			).trim());
		}
		json.append("]}");
		writeJsonResponse(exchange, 200, json.toString());
	}

	private static String extractQueryParam(String rawQuery, String key) {
		if (rawQuery == null || rawQuery.isBlank()) {
			return null;
		}
		for (String pair : rawQuery.split("&")) {
			String[] parts = pair.split("=", 2);
			if (parts.length == 2 && key.equals(parts[0])) {
				return URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
			}
		}
		return null;
	}

	private static void writeJsonResponse(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
		throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length);
		exchange.getResponseBody().write(bytes);
		exchange.close();
	}

	@AfterAll
	static void stopFaultInjectableErpServer() {
		if (faultInjectableErpServer != null) {
			faultInjectableErpServer.stop(0);
		}
	}

	@DynamicPropertySource
	static void registerProperties(DynamicPropertyRegistry registry) {
		registry.add("settlebook.erp.base-url", () -> "http://127.0.0.1:" + faultInjectableErpServer.getAddress().getPort());
		registry.add("settlebook.erp.circuit-breaker.sliding-window-size", () -> "8");
	}

	@Autowired private TenantRepository tenantRepository;
	@Autowired private StoreRepository storeRepository;
	@Autowired private UserRepository userRepository;
	@Autowired private TenantWebhookSecretRepository webhookSecretRepository;
	@Autowired private PasswordEncoder passwordEncoder;
	@Autowired private TenantRuleService tenantRuleService;
	@Autowired private TenantTransactionExecutor tenantTransactionExecutor;
	@Autowired private DeliveryEventIngestionService ingestionService;
	@Autowired private DeliveryEventIngestionRepository ingestionRepository;
	@Autowired private LedgerPostingRepository ledgerPostingRepository;
	@Autowired private SettlementCalculationEngine calculationEngine;
	@Autowired private AccountingPeriodService accountingPeriodService;
	@Autowired private OrderService orderService;
	@Autowired private VoucherDispatchService voucherDispatchService;
	@Autowired private ReconciliationService reconciliationService;
	@Autowired private CacheVersionRepository cacheVersionRepository;
	@Autowired private CircuitBreaker erpCircuitBreaker;
	@Autowired private JdbcTemplate jdbcTemplate;
	@Autowired private EntityManager entityManager;

	@BeforeEach
	void resetDeterministicFaultHarness() {
		ERP_POST_CALL_COUNT.set(0);
		ERP_GET_CALL_COUNT.set(0);
		ERP_VOUCHER_SEQUENCE.set(0);
		ERP_STORED_VOUCHERS.clear();
		erpPostSchedule = List.of();
		erpCircuitBreaker.reset();
	}

	@Test
	void midTransactionForcedExceptionsRollBackAllSevenFinancialTablesAtomically() {
		TenantFixture fixture = seedTenant("DET_ROLLBACK");
		LocalDate businessDate = LocalDate.of(2026, 12, 20);
		Instant orderedAt = Instant.parse("2026-12-20T04:00:00Z");

		// Part A: Real production failure mid-transaction (raw_delivery_events inserted BEFORE closed-period guard rejects)
		accountingPeriodService.closePeriod(
			fixture.tenantId(), fixture.adminUserId(), fixture.adminEmail(), "TENANT_ADMIN",
			businessDate, "close before fault simulation"
		);
		String closedPeriodPayload = baeminCompletedJson(
			"evt-closed-rb-1", fixture.storeCode(), "ORD-CLOSED-RB-1", orderedAt, 25_000L, 3_000L
		);
		assertThatThrownBy(() -> ingestionService.ingest(fixture.tenantId(), "BAEMIN_SIM", null, closedPeriodPayload))
			.isInstanceOf(IllegalStateException.class);
		assertZeroRowsAcrossAllSevenTables(fixture.tenantId());

		// Part B: Direct 7-table flush followed by forced mid-transaction runtime exception -> exact 0 orphan rows
		SettlementOrderInput orderInput = new SettlementOrderInput(
			"BAEMIN_SIM", "ORD-FORCED-RB-2", orderedAt, 30_000L, 3_000L, 0L, 0L, 0L, 0L, 0L, 0L
		);
		SettlementCalculationResult calculationResult = calculationEngine.calculate(orderInput, fixture.ruleSpec(), 1);
		NormalizedDeliveryCommand command = new NormalizedDeliveryCommand(
			"BAEMIN_SIM", "evt-forced-rb-2", NormalizedDeliveryCommand.EventType.ORDER_COMPLETED,
			fixture.storeCode(), "ORD-FORCED-RB-2", orderedAt, 30_000L, 3_000L, 0L, 0L, 0L, 0L, 0L
		);
		OffsetDateTime now = OffsetDateTime.ofInstant(orderedAt, ZoneOffset.UTC);

		assertThatThrownBy(() -> tenantTransactionExecutor.executeAsTenant(fixture.tenantId(), () -> {
			UUID rawEventId = UUID.randomUUID();
			boolean insertedRaw = ingestionRepository.insertRawEventIdempotently(
				rawEventId, fixture.tenantId(), businessDate, command, null, "{}", now
			);
			assertThat(insertedRaw).isTrue();
			NormalizedOrder order = NormalizedOrder.createCompleted(
				new NormalizedOrder.OrderCreationContext(
					UUID.randomUUID(), fixture.tenantId(), fixture.storeId(), rawEventId, businessDate, now
				),
				command,
				calculationResult
			);
			assertThat(ingestionRepository.insertNormalizedOrderIdempotently(order)).isTrue();
			UUID ledgerEntryId = ledgerPostingRepository.persistLedgerDraft(
				new LedgerPostingRepository.LedgerDraftPostCommand(
					fixture.tenantId(), fixture.storeId(), order.id(), 1, null,
					"ORIG:BAEMIN_SIM:ORD-FORCED-RB-2", calculationResult.ledgerDraft(), now
				)
			);
			ingestionRepository.applyDailySettlementDelta(
				fixture.tenantId(), fixture.storeId(), businessDate, "BAEMIN_SIM",
				DailySettlementDelta.forCompletedOrder(calculationResult), now
			);
			ledgerPostingRepository.persistPendingVoucherAndOutbox(
				fixture.tenantId(), businessDate, ledgerEntryId,
				"VCH:ORIG:BAEMIN_SIM:ORD-FORCED-RB-2", "ERP_SIM", "settlebook.vouchers.created", now
			);
			entityManager.flush();
			// Verify all 7 tables were genuinely written inside the uncommitted transaction before injecting failure
			assertThat(countTenantRows("raw_delivery_events")).isEqualTo(1L);
			assertThat(countTenantRows("normalized_orders")).isEqualTo(1L);
			assertThat(countTenantRows("ledger_entries")).isEqualTo(1L);
			assertThat(countTenantRows("ledger_lines")).isGreaterThanOrEqualTo(2L);
			assertThat(countTenantRows("daily_store_settlements")).isEqualTo(1L);
			assertThat(countTenantRows("accounting_vouchers")).isEqualTo(1L);
			assertThat(countTenantRows("outbox_events")).isEqualTo(1L);

			throw new TransientDataAccessResourceException("Injected mid-transaction DB fault before commit");
		})).isInstanceOf(TransientDataAccessResourceException.class);

		// All 7 tables must have rolled back cleanly to 0 rows
		assertZeroRowsAcrossAllSevenTables(fixture.tenantId());

		// Reopening and re-sending the exact closed-period eventId succeeds (no ghost raw_delivery_events row)
		accountingPeriodService.reopenPeriod(
			fixture.tenantId(), fixture.adminUserId(), fixture.adminEmail(), "TENANT_ADMIN",
			null, "reopen after rollback proof", null
		);
		DeliveryEventIngestionService.IngestionOutcome replayedOutcome =
			ingestionService.ingest(fixture.tenantId(), "BAEMIN_SIM", null, closedPeriodPayload);
		assertThat(replayedOutcome.status()).isEqualTo("PROCESSED");
	}

	@Test
	void barrierSynchronizedDuplicateWebhookAndPartialRefundStormsPreserveLedgerAndProjectionParity() throws Exception {
		TenantFixture fixture = seedTenant("DET_STORM");
		LocalDate businessDate = LocalDate.of(2026, 12, 21);
		Instant orderedAt = Instant.parse("2026-12-21T04:00:00Z");
		String duplicatePayload = baeminCompletedJson(
			"evt-storm-1", fixture.storeCode(), "ORD-STORM-1", orderedAt, 20_000L, 3_000L
		);

		// Stage 1: 8-thread CyclicBarrier duplicate webhook storm
		int webhookThreads = 8;
		CyclicBarrier webhookBarrier = new CyclicBarrier(webhookThreads);
		AtomicInteger newlyProcessedWebhooks = new AtomicInteger(0);
		AtomicInteger duplicateIgnoredWebhooks = new AtomicInteger(0);
		try (ExecutorService executor = Executors.newFixedThreadPool(webhookThreads)) {
			List<Future<Void>> futures = new ArrayList<>();
			for (int threadIndex = 0; threadIndex < webhookThreads; threadIndex++) {
				futures.add(executor.submit(() -> {
					webhookBarrier.await(5, TimeUnit.SECONDS);
					DeliveryEventIngestionService.IngestionOutcome outcome =
						ingestionService.ingest(fixture.tenantId(), "BAEMIN_SIM", null, duplicatePayload);
					if ("DUPLICATE_IGNORED".equals(outcome.status())) {
						duplicateIgnoredWebhooks.incrementAndGet();
					} else {
						newlyProcessedWebhooks.incrementAndGet();
					}
					return null;
				}));
			}
			for (Future<Void> future : futures) {
				future.get(15, TimeUnit.SECONDS);
			}
		}

		assertThat(newlyProcessedWebhooks.get()).isEqualTo(1);
		assertThat(duplicateIgnoredWebhooks.get()).isEqualTo(webhookThreads - 1);

		UUID orderId = tenantTransactionExecutor.executeAsTenantReadOnly(fixture.tenantId(), () -> {
			assertThat(countTenantRows("raw_delivery_events")).isEqualTo(1L);
			assertThat(countTenantRows("normalized_orders")).isEqualTo(1L);
			assertThat(countTenantRows("ledger_entries")).isEqualTo(1L);
			Integer orderCount = jdbcTemplate.queryForObject(
				"SELECT order_count FROM daily_store_settlements", Integer.class
			);
			assertThat(orderCount).isEqualTo(1);
			return jdbcTemplate.queryForObject("SELECT id FROM normalized_orders", UUID.class);
		});
		assertThat(orderId).isNotNull();

		// Stage 2: 6-thread CyclicBarrier concurrent partial refund storm (3 shared-key 5,000 + 3 distinct-key 10,000 on 23,000 net)
		int refundThreads = 6;
		CyclicBarrier refundBarrier = new CyclicBarrier(refundThreads);
		AtomicInteger newlyCreatedShared = new AtomicInteger(0);
		AtomicInteger rejectedOverLimit = new AtomicInteger(0);
		try (ExecutorService executor = Executors.newFixedThreadPool(refundThreads)) {
			List<Future<Void>> futures = new ArrayList<>();
			for (int index = 0; index < refundThreads; index++) {
				boolean isSharedKeyThread = index < 3;
				String idempotencyKey = isSharedKeyThread ? "storm-shared-5k" : "storm-distinct-" + index;
				long refundAmountKrw = isSharedKeyThread ? 5_000L : 10_000L;
				futures.add(executor.submit(() -> {
					refundBarrier.await(5, TimeUnit.SECONDS);
					try {
						OrderService.PartialRefundResultView result = orderService.createPartialRefund(
							fixture.tenantId(),
							fixture.adminEmail(),
							orderId,
							new OrderService.CreatePartialRefundCommand(
								businessDate, refundAmountKrw, "concurrent storm refund", idempotencyKey
							)
						);
						if (isSharedKeyThread && !result.duplicateIgnored()) {
							newlyCreatedShared.incrementAndGet();
						}
					} catch (IllegalStateException expectedOverRefund) {
						assertThat(expectedOverRefund.getMessage()).contains("exceeds remaining refundable amount");
						rejectedOverLimit.incrementAndGet();
					}
					return null;
				}));
			}
			for (Future<Void> future : futures) {
				future.get(15, TimeUnit.SECONDS);
			}
		}

		// Under strict serializable locking on 23,000 KRW net payment, the ONLY two legal outcomes are:
		// (a) shared-5k + one distinct-10k = 15,000 KRW (2 ADJUSTMENTs, 2 distinct-10k rejected), OR
		// (b) two distinct-10k = 20,000 KRW (2 ADJUSTMENTs, shared-5k threads + third distinct-10k rejected).
		assertThat(newlyCreatedShared.get()).isBetween(0, 1);
		long expectedTotalRefundedKrw = newlyCreatedShared.get() == 1 ? 15_000L : 20_000L;
		assertThat(rejectedOverLimit.get()).isGreaterThanOrEqualTo(2);

		tenantTransactionExecutor.executeAsTenantReadOnly(fixture.tenantId(), () -> {
			Long totalRefundedKrw = jdbcTemplate.queryForObject(
				"SELECT COALESCE(SUM(total_debit_krw), 0) FROM ledger_entries WHERE entry_type = 'ADJUSTMENT'",
				Long.class
			);
			assertThat(totalRefundedKrw).isEqualTo(expectedTotalRefundedKrw);

			Long adjustmentCount = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM ledger_entries WHERE entry_type = 'ADJUSTMENT'", Long.class
			);
			assertThat(adjustmentCount).isEqualTo(2L);

			Long sharedKeyLedgerCount = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM ledger_entries WHERE idempotency_key LIKE '%storm-shared-5k'", Long.class
			);
			assertThat(sharedKeyLedgerCount).isEqualTo((long) newlyCreatedShared.get());

			Long refundEventSumKrw = jdbcTemplate.queryForObject(
				"SELECT COALESCE(SUM(refund_amount_krw), 0) FROM order_refund_events", Long.class
			);
			assertThat(refundEventSumKrw).isEqualTo(expectedTotalRefundedKrw);

			String orderStatus = jdbcTemplate.queryForObject(
				"SELECT order_status FROM normalized_orders WHERE id = ?", String.class, orderId
			);
			assertThat(orderStatus).isEqualTo("PARTIALLY_CANCELLED");
			assertThat(countTenantRows("accounting_vouchers")).isEqualTo(3L);
			assertThat(countTenantRows("outbox_events")).isEqualTo(3L);

			Long unbalancedCount = jdbcTemplate.queryForObject(
				"""
				SELECT COUNT(*) FROM ledger_entries e
				WHERE e.total_debit_krw <> e.total_credit_krw
				   OR (SELECT COALESCE(SUM(l.amount_krw), 0) FROM ledger_lines l WHERE l.ledger_entry_id = e.id AND l.entry_side = 'DEBIT')
				   <> (SELECT COALESCE(SUM(l.amount_krw), 0) FROM ledger_lines l WHERE l.ledger_entry_id = e.id AND l.entry_side = 'CREDIT')
				""",
				Long.class
			);
			assertThat(unbalancedCount).isZero();
			return null;
		});

		// Reconciliation must report exact 0 KRW platform-vs-ledger & projection-vs-ledger drift
		ReconciliationService.ReconciliationRunView reconRun =
			reconciliationService.runReconciliation(fixture.tenantId(), businessDate);
		assertThat(reconRun.details().get("platformVsLedgerDiscrepancyKrw")).isEqualTo(0L);
		assertThat(reconRun.details().get("dailySettlementProjectionDiscrepancyKrw")).isEqualTo(0L);
	}

	@Test
	void deterministicErp503And504AfterCommitWithValkeyFailureConvergesToZeroDriftInTier1AndTier2Reconciliation() {
		TenantFixture fixture = seedTenant("DET_ERP_VALKEY");
		LocalDate businessDate = LocalDate.of(2026, 12, 22);
		Instant orderedAt = Instant.parse("2026-12-22T04:00:00Z");

		// Schedule: Attempt 1 -> 503, Attempt 2 -> commits on ERP then returns 504, Attempt 3 -> Read-Before-Retry recovers without POST
		erpPostSchedule = List.of(
			FaultAction.FAIL_503,
			FaultAction.COMMIT_THEN_504,
			FaultAction.COMMIT_AND_200
		);

		String payload = baeminCompletedJson(
			"evt-erp-det-1", fixture.storeCode(), "ORD-ERP-DET-1", orderedAt, 30_000L, 3_000L
		);
		DeliveryEventIngestionService.IngestionOutcome ingestionOutcome =
			ingestionService.ingest(fixture.tenantId(), "BAEMIN_SIM", null, payload);
		assertThat(ingestionOutcome.voucherId()).isNotNull();

		// Attempt 1: 503 -> FAILED, 0 vouchers persisted on ERP
		VoucherDispatchService.DispatchOutcome firstAttempt =
			voucherDispatchService.dispatch(fixture.tenantId(), ingestionOutcome.voucherId());
		assertThat(firstAttempt.status()).isEqualTo("FAILED");
		assertThat(ERP_STORED_VOUCHERS).isEmpty();
		assertThat(ERP_POST_CALL_COUNT.get()).isEqualTo(1);

		// Attempt 2: 504-after-commit -> FAILED locally, 1 voucher silently committed on ERP
		VoucherDispatchService.DispatchOutcome secondAttempt =
			voucherDispatchService.dispatch(fixture.tenantId(), ingestionOutcome.voucherId());
		assertThat(secondAttempt.status()).isEqualTo("FAILED");
		assertThat(ERP_STORED_VOUCHERS).hasSize(1);
		assertThat(ERP_POST_CALL_COUNT.get()).isEqualTo(2);

		// Attempt 3: Read-Before-Retry GET probe discovers ERP-SIM-DET-1 -> SENT WITHOUT a 3rd POST!
		VoucherDispatchService.DispatchOutcome thirdAttempt =
			voucherDispatchService.dispatch(fixture.tenantId(), ingestionOutcome.voucherId());
		assertThat(thirdAttempt.status()).isEqualTo("SENT");
		assertThat(thirdAttempt.externalVoucherNo()).isEqualTo("ERP-SIM-DET-1");
		assertThat(ERP_POST_CALL_COUNT.get()).isEqualTo(2);
		assertThat(ERP_GET_CALL_COUNT.get()).isGreaterThanOrEqualTo(1);
		assertThat(ERP_STORED_VOUCHERS).hasSize(1);

		// Simultaneous Valkey connection-refused fault injection must Fail-Open without breaking DB reads
		TwoTierCacheService failingValkeyCacheService = new TwoTierCacheService(
			new TwoTierCacheService.CacheRuntimeCollaborators(
				"pod-fault-sim",
				new CaffeineLocalCacheStore(new SimpleMeterRegistry()),
				new AlwaysRefusedValkeyPort(),
				cacheVersionRepository,
				tenantTransactionExecutor,
				new SimpleMeterRegistry(),
				Clock.systemUTC()
			),
			new CachingTelemetry.CachingOptions(2_000L, 2_000L, 0.0d, 1_200L)
		);
		CacheLookupResult<String> failOpenLookup = failingValkeyCacheService.getOrLoad(
			CacheNamespace.RULE_VERSION_SNAPSHOT,
			fixture.tenantId(),
			"fault-sim-v1",
			() -> Optional.of("rule-v1-from-postgres"),
			value -> value,
			value -> value
		);
		assertThat(failOpenLookup.value()).isEqualTo("rule-v1-from-postgres");
		assertThat(failOpenLookup.hitLayer()).isEqualTo(CacheLookupResult.CacheHitLayer.L4B_FALLBACK_L6);

		// Tier-1 & Tier-2 External Ground-Truth Reconciliation both converge to MATCHED / 0 KRW drift
		ReconciliationService.ReconciliationRunView tier1 =
			reconciliationService.runReconciliation(fixture.tenantId(), businessDate);
		assertThat(tier1.status()).isEqualTo("MATCHED");
		assertThat(tier1.discrepancyKrw()).isZero();
		assertThat(tier1.details().get("alertable")).isEqualTo(false);

		ExternalReconciliationEvaluator.ExternalGroundTruthReport tier2 =
			reconciliationService.verifyExternalGroundTruth(
				fixture.tenantId(),
				businessDate,
				List.of(new ExternalReconciliationEvaluator.ExternalPlatformOrderItem(
					"BAEMIN_SIM", "ORD-ERP-DET-1", 33_000L
				)),
				fixture.adminEmail()
			);
		assertThat(tier2.status()).isEqualTo("MATCHED");
		assertThat(tier2.alertable()).isFalse();
		assertThat(tier2.missingInExternalErpVouchers()).isEmpty();
		assertThat(tier2.orphanInExternalErpVouchers()).isEmpty();
		assertThat(tier2.erpAmountDriftVouchers()).isEmpty();
	}

	private void assertZeroRowsAcrossAllSevenTables(UUID tenantId) {
		tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			assertThat(countTenantRows("raw_delivery_events")).isZero();
			assertThat(countTenantRows("normalized_orders")).isZero();
			assertThat(countTenantRows("ledger_entries")).isZero();
			assertThat(countTenantRows("ledger_lines")).isZero();
			assertThat(countTenantRows("daily_store_settlements")).isZero();
			assertThat(countTenantRows("accounting_vouchers")).isZero();
			assertThat(countTenantRows("outbox_events")).isZero();
			return null;
		});
	}

	private long countTenantRows(String tableName) {
		Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + tableName, Long.class);
		return count == null ? 0L : count;
	}

	private TenantFixture seedTenant(String prefix) {
		Instant now = FIXED_SEED_TIME;
		UUID tenantId = UUID.randomUUID();
		UUID storeId = UUID.randomUUID();
		UUID adminUserId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = prefix + "_" + suffix;
		String storeCode = "ST-" + suffix;
		String adminEmail = "det-" + suffix + "@brand.test";

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, prefix + " Brand", "ACTIVE", now, now));
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, storeCode, "Fault Sim Store", "777-77-77777", "ACTIVE", now, now)
		));
		userRepository.saveAndFlush(new UserEntity(
			adminUserId, tenantId, adminEmail, passwordEncoder.encode("StrongPass!123"), "TENANT_ADMIN", true, now, now
		));
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", "secret-det-" + suffix, true, now
		));

		SettlementRuleSpec ruleSpec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), ruleSpec, adminEmail);
		return new TenantFixture(tenantId, storeId, adminUserId, storeCode, adminEmail, ruleSpec);
	}

	private static String baeminCompletedJson(
		String eventId,
		String storeCode,
		String orderNo,
		Instant orderedAt,
		long foodAmountKrw,
		long deliveryTipKrw
	) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "%s",
			  "amounts": {
			    "foodAmount": %d,
			    "deliveryTip": %d
			  }
			}
			""".formatted(eventId, storeCode, orderNo, orderedAt.toString(), foodAmountKrw, deliveryTipKrw).trim();
	}

	private record TenantFixture(
		UUID tenantId,
		UUID storeId,
		UUID adminUserId,
		String storeCode,
		String adminEmail,
		SettlementRuleSpec ruleSpec
	) {
	}

	private static final class AlwaysRefusedValkeyPort implements SharedKeyValueCachePort {
		@Override
		public String providerName() {
			return "fault-injected-valkey";
		}

		@Override
		public boolean isEnabled() {
			return true;
		}

		@Override
		public boolean isHealthy() {
			return false;
		}

		@Override
		public Optional<String> get(String cacheKey) {
			throw new IllegalStateException("Connection refused: valkey-primary:6379");
		}

		@Override
		public Map<String, String> getBatch(List<String> cacheKeys) {
			throw new IllegalStateException("Connection refused: valkey-primary:6379");
		}

		@Override
		public void put(String cacheKey, String serializedValue, Duration ttl) {
			throw new IllegalStateException("Connection refused: valkey-primary:6379");
		}

		@Override
		public void delete(String cacheKey) {
			throw new IllegalStateException("Connection refused: valkey-primary:6379");
		}

		@Override
		public void publishInvalidationKey(CacheInvalidationSignal signal) {
			throw new IllegalStateException("Connection refused: valkey-primary:6379");
		}

		@Override
		public void subscribeInvalidations(Consumer<CacheInvalidationSignal> listener) {
			throw new IllegalStateException("Connection refused: valkey-primary:6379");
		}
	}
}
