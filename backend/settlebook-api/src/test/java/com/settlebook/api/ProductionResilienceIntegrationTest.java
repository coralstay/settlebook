// ---
// title: settlebook-api/test/ProductionResilienceIntegrationTest
// description: '실무 장애 유형(DEFAULT 파티션, 취소 단일 파티션 프루닝, 로그아웃 풀 경합, 아웃박스 독극물 격리, 필터 타임스탬프 오버플로, 만료 배치 정리) 회귀 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] N+1 외에 실제 운영 환경에서 장애로 직결되는 파티션 만료, 전 파티션 순차 스캔, 로그아웃 커넥션 풀 교착, 아웃박스 독극물 차단,
//   서블릿 필터 미처리 500, 장기 테이블 팽창이 회귀하지 않도록 실제 PostgreSQL 18 환경에서 자동 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18에서 DEFAULT 파티션 삽입·균형 트리거, 취소 EXPLAIN 단일 파티션 스캔, 8스레드 동시 로그아웃,
//   손상 아웃박스 행 DEAD_LETTER 격리, 극단 타임스탬프 401 응답, 만료 리프레시 토큰·발행 완료 아웃박스 제한 배치 정리를 검증한다.
// [확인] ./gradlew check 실행으로 모든 시나리오 통과를 검증한다.
// [한계] Google Cloud Pub/Sub 실제 사서함 토픽 IAM 전달과 GKE NEG preStop 드레이닝은 Terraform·실운영 롤아웃에서 별도 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.outbox.domain.VoucherCreatedEvent;
import com.settlebook.api.outbox.domain.VoucherEventPublisher;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.security.application.AuthService;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import com.settlebook.api.voucher.application.VoucherDispatchService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

@Import({TestcontainersConfiguration.class, ProductionResilienceIntegrationTest.StubPublisherConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class ProductionResilienceIntegrationTest {

	@TestConfiguration(proxyBeanMethods = false)
	static class StubPublisherConfig {
		static final List<VoucherCreatedEvent> PUBLISHED = new CopyOnWriteArrayList<>();

		@Bean
		@Primary
		VoucherEventPublisher recordingPublisher() {
			return PUBLISHED::add;
		}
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
	private RefreshTokenRepository refreshTokenRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private MaintenanceRetentionWorker retentionWorker;

	@Autowired
	private AuthService authService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private ReconciliationService reconciliationService;

	@Autowired
	private VoucherDispatchService voucherDispatchService;

	@Autowired
	private CircuitBreaker accountingErpCircuitBreaker;

	@BeforeEach
	void clearPublished() {
		StubPublisherConfig.PUBLISHED.clear();
	}

	private UUID seedTenantWithStoreAndRule(String codePrefix) {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, codePrefix + "_" + tenantId.toString().substring(0, 6), "Resilience Corp", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(new StoreEntity(
			UUID.randomUUID(), tenantId, "ST-RES-01", "강남 복원력점", "220-81-11111", "ACTIVE", now, now
		)));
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
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2025-01-01T00:00:00Z"), spec, "ops@settlebook.dev");
		return tenantId;
	}

	@Test
	void outOfRangeBusinessDatesLandInDefaultPartitionsWithBalanceTriggerEnforced() {
		UUID tenantId = seedTenantWithStoreAndRule("DEF");

		// Far future (2030-06-15) and past (2025-11-15) outside 2026-01..2029-12 monthly partitions
		String futurePayload = """
			{
			  "eventId": "EVT-2030-01",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-2030-01",
			  "orderedAt": "2030-06-15T05:00:00Z",
			  "amounts": {"foodAmount": 30000, "deliveryTip": 3000}
			}
			""";
		String pastPayload = """
			{
			  "eventId": "EVT-2025-01",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-2025-01",
			  "orderedAt": "2025-11-15T05:00:00Z",
			  "amounts": {"foodAmount": 25000, "deliveryTip": 2000}
			}
			""";

		var futureOutcome = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", futurePayload);
		var pastOutcome = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", pastPayload);

		assertThat(futureOutcome.status()).isEqualTo("PROCESSED");
		assertThat(futureOutcome.businessDate()).isEqualTo(LocalDate.of(2030, 6, 15));
		assertThat(pastOutcome.status()).isEqualTo("PROCESSED");
		assertThat(pastOutcome.businessDate()).isEqualTo(LocalDate.of(2025, 11, 15));

		// Deferred double-entry balance trigger MUST still reject unbalanced inserts on ledger_lines_default
		UUID storeId = tenantTx.executeAsTenant(tenantId, () ->
			jdbcTemplate.queryForObject("SELECT id FROM stores WHERE store_code = 'ST-RES-01'", UUID.class)
		);
		assertThatThrownBy(() -> tenantTx.runAsTenant(tenantId, () -> {
			UUID entryId = UUID.randomUUID();
			jdbcTemplate.update(
				"""
				INSERT INTO ledger_entries (id, tenant_id, store_id, business_date, rule_version, entry_type,
				  idempotency_key, total_debit_krw, total_credit_krw, description)
				VALUES (?, ?, ?, DATE '2030-06-15', 1, 'ORIGINAL', ?, 10000, 10000, 'Imbalance probe')
				""",
				entryId, tenantId, storeId, "IMBAL-" + entryId
			);
			jdbcTemplate.update(
				"""
				INSERT INTO ledger_lines (id, tenant_id, ledger_entry_id, business_date, line_no, entry_side,
				  account_code, account_name, amount_krw)
				VALUES (?, ?, ?, DATE '2030-06-15', 1, 'DEBIT', '1080', '미수금', 10000),
				       (?, ?, ?, DATE '2030-06-15', 2, 'CREDIT', '4010', '매출', 9999)
				""",
				UUID.randomUUID(), tenantId, entryId,
				UUID.randomUUID(), tenantId, entryId
			);
		})).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void cancellationLookupPrunesToSingleMonthlyPartitionAndReversesCleanly() {
		UUID tenantId = seedTenantWithStoreAndRule("PRUNE");
		String completePayload = """
			{
			  "eventId": "EVT-PRUNE-COMP-1",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-PRUNE-1",
			  "orderedAt": "2026-12-14T05:00:00Z",
			  "amounts": {"foodAmount": 40000, "deliveryTip": 3000}
			}
			""";
		var comp = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", completePayload);
		assertThat(comp.status()).isEqualTo("PROCESSED");

		UUID orderId = tenantTx.executeAsTenant(tenantId, () ->
			jdbcTemplate.queryForObject(
				"SELECT id FROM normalized_orders WHERE external_order_id = 'ORD-PRUNE-1'",
				UUID.class
			)
		);

		List<String> planLines = tenantTx.executeAsTenant(tenantId, () ->
			jdbcTemplate.queryForList(
				"EXPLAIN SELECT id FROM ledger_entries WHERE business_date = DATE '2026-12-14' AND order_id = ? AND entry_type = 'ORIGINAL'",
				String.class,
				orderId
			)
		);
		String joinedPlan = String.join("\n", planLines);
		assertThat(joinedPlan).contains("ledger_entries_2026_12");
		assertThat(joinedPlan).doesNotContain("ledger_entries_2026_11");
		assertThat(joinedPlan).doesNotContain("ledger_entries_2027_01");
		assertThat(joinedPlan).doesNotContain("ledger_entries_default");

		String cancelPayload = """
			{
			  "eventId": "EVT-PRUNE-CANC-1",
			  "eventType": "ORDER_CANCELLED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-PRUNE-1",
			  "orderedAt": "2026-12-15T06:00:00Z",
			  "amounts": {"foodAmount": 40000, "deliveryTip": 3000}
			}
			""";
		var rev = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", cancelPayload);
		assertThat(rev.status()).isEqualTo("REVERSED");
	}

	@Test
	void malformedOutboxRowIsQuarantinedWithoutBlockingHealthyRowsInSameBatch() {
		UUID tenantId = seedTenantWithStoreAndRule("POISON");
		String completePayload = """
			{
			  "eventId": "EVT-POISON-HEALTHY-1",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-POISON-1",
			  "orderedAt": "2026-12-14T07:00:00Z",
			  "amounts": {"foodAmount": 20000, "deliveryTip": 2000}
			}
			""";
		ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", completePayload);

		// Insert a poison-pill outbox row with an EARLIER created_at so ORDER BY created_at ASC picks it first
		UUID poisonId = UUID.randomUUID();
		OffsetDateTime earlier = OffsetDateTime.now(ZoneOffset.UTC).minusHours(2);
		tenantTx.runAsTenant(tenantId, () -> jdbcTemplate.update(
			"""
			INSERT INTO outbox_events (id, tenant_id, aggregate_type, aggregate_id, event_type, topic_name, payload, status, next_attempt_at, created_at)
			VALUES (?, ?, 'ACCOUNTING_VOUCHER', ?, 'VOUCHER_CREATED', 'settlebook.vouchers.created', '{"corrupted":true}'::jsonb, 'PENDING', ?, ?)
			""",
			poisonId, tenantId, UUID.randomUUID(), earlier, earlier
		));

		int published = outboxRelayWorker.relayPendingForTenant(tenantId);

		assertThat(published).isEqualTo(1);
		assertThat(StubPublisherConfig.PUBLISHED).hasSize(1);

		Map<String, Object> poisonRow = tenantTx.executeAsTenant(tenantId, () ->
			jdbcTemplate.queryForMap("SELECT status, last_error FROM outbox_events WHERE id = ?", poisonId)
		);
		assertThat(poisonRow.get("status")).isEqualTo("DEAD_LETTER");
		assertThat(String.valueOf(poisonRow.get("last_error"))).contains("MALFORMED_OUTBOX_PAYLOAD");
	}

	@Test
	void concurrentLogoutsCompleteWithoutNestedConnectionPoolDeadlock() throws Exception {
		UUID tenantId = seedTenantWithStoreAndRule("LOGOUT");
		Instant now = Instant.now();
		String email = "logout-race-" + tenantId.toString().substring(0, 6) + "@settlebook.dev";
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, email, passwordEncoder.encode("StrongPass!2026"), "TENANT_ADMIN", true, now, now
		));

		List<String> refreshTokens = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			refreshTokens.add(authService.login(email, "StrongPass!2026").refreshToken());
		}

		CountDownLatch ready = new CountDownLatch(8);
		CountDownLatch go = new CountDownLatch(1);
		try (var pool = Executors.newFixedThreadPool(8)) {
			List<Future<?>> futures = new ArrayList<>();
			for (String rawToken : refreshTokens) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(5, TimeUnit.SECONDS);
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
					}
					authService.logout(rawToken);
				}));
			}
			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(10, TimeUnit.SECONDS);
			}
		}

		for (String rawToken : refreshTokens) {
			assertThatThrownBy(() -> authService.refresh(rawToken))
				.isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
		}
	}

	@Test
	void webhookExtremeTimestampHeaderReturnsClean401Not500() throws Exception {
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, "ANY_TENANT")
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, "999999999999999999")
				.header(WebhookHmacSigner.HEADER_SIGNATURE, "v1=deadbeef")
				.content("{}"))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void maintenanceRetentionPurgesOnlyStaleRefreshTokensAndPublishedOutboxRows() {
		UUID tenantId = seedTenantWithStoreAndRule("RETENT");
		Instant now = Instant.now();
		UUID userId = UUID.randomUUID();
		userRepository.saveAndFlush(new UserEntity(
			userId, tenantId, "ret-" + tenantId.toString().substring(0, 6) + "@settlebook.dev",
			passwordEncoder.encode("StrongPass!2026"), "TENANT_ADMIN", true, now, now
		));

		UUID oldTokenId = UUID.randomUUID();
		UUID activeTokenId = UUID.randomUUID();
		refreshTokenRepository.saveAndFlush(new RefreshTokenEntity(
			oldTokenId, userId, tenantId, UUID.randomUUID(), "old-hash-" + oldTokenId.toString().substring(0, 8),
			now.minusSeconds(86400 * 60L), now.minusSeconds(86400 * 45L)
		));
		refreshTokenRepository.saveAndFlush(new RefreshTokenEntity(
			activeTokenId, userId, tenantId, UUID.randomUUID(), "act-hash-" + activeTokenId.toString().substring(0, 8),
			now, now.plusSeconds(86400 * 7L)
		));

		UUID oldOutboxId = UUID.randomUUID();
		UUID recentOutboxId = UUID.randomUUID();
		OffsetDateTime staleTime = OffsetDateTime.now(ZoneOffset.UTC).minusDays(30);
		OffsetDateTime recentTime = OffsetDateTime.now(ZoneOffset.UTC).minusDays(1);
		tenantTx.runAsTenant(tenantId, () -> {
			jdbcTemplate.update(
				"""
				INSERT INTO outbox_events (id, tenant_id, aggregate_type, aggregate_id, event_type, topic_name, payload, status, published_at, next_attempt_at, created_at)
				VALUES (?, ?, 'ACCOUNTING_VOUCHER', ?, 'VOUCHER_CREATED', 'settlebook.vouchers.created', '{}'::jsonb, 'PUBLISHED', ?, ?, ?),
				       (?, ?, 'ACCOUNTING_VOUCHER', ?, 'VOUCHER_CREATED', 'settlebook.vouchers.created', '{}'::jsonb, 'PUBLISHED', ?, ?, ?)
				""",
				oldOutboxId, tenantId, UUID.randomUUID(), staleTime, staleTime, staleTime,
				recentOutboxId, tenantId, UUID.randomUUID(), recentTime, recentTime, recentTime
			);
		});

		OffsetDateTime cutoff = OffsetDateTime.now(ZoneOffset.UTC).minusDays(14);
		int deletedTokens = retentionWorker.purgeExpiredRefreshTokens(cutoff);
		int deletedOutbox = retentionWorker.purgePublishedOutboxEvents(cutoff);

		assertThat(deletedTokens).isGreaterThanOrEqualTo(1);
		assertThat(deletedOutbox).isGreaterThanOrEqualTo(1);
		assertThat(refreshTokenRepository.findById(oldTokenId)).isEmpty();
		assertThat(refreshTokenRepository.findById(activeTokenId)).isPresent();

		Integer remainingOld = tenantTx.executeAsTenant(tenantId, () ->
			jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE id = ?", Integer.class, oldOutboxId)
		);
		Integer remainingRecent = tenantTx.executeAsTenant(tenantId, () ->
			jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE id = ?", Integer.class, recentOutboxId)
		);
		assertThat(remainingOld).isZero();
		assertThat(remainingRecent).isEqualTo(1);
	}

	@Test
	void v5HardeningBlocksChildPartitionBypassLedgerMutationsAndZeroLineOrphanHeaders() {
		UUID tenantId = seedTenantWithStoreAndRule("V5SEC");
		String payload = """
			{
			  "eventId": "EVT-V5-1",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-V5-1",
			  "orderedAt": "2026-12-14T05:00:00Z",
			  "amounts": {"foodAmount": 30000, "deliveryTip": 3000}
			}
			""";
		var outcome = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", payload);
		assertThat(outcome.status()).isEqualTo("PROCESSED");

		// 1. Direct child partition query as settlebook_app MUST be denied (prevents RLS bypass)
		assertThatThrownBy(() -> tenantTx.executeAsTenant(tenantId, () ->
			jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ledger_entries_2026_12", Integer.class)
		)).isInstanceOf(DataAccessException.class);

		// 2. Append-only immutability trigger blocks UPDATE and DELETE on ledger_entries
		assertThatThrownBy(() -> tenantTx.runAsTenant(tenantId, () ->
			jdbcTemplate.update(
				"UPDATE ledger_entries SET description = 'tampered' WHERE id = ? AND business_date = DATE '2026-12-14'",
				outcome.ledgerEntryId()
			)
		)).isInstanceOf(DataIntegrityViolationException.class);

		// 3. Deferred constraint trigger rejects committing a 0-line orphan ledger header
		UUID storeId = tenantTx.executeAsTenant(tenantId, () ->
			jdbcTemplate.queryForObject("SELECT id FROM stores WHERE store_code = 'ST-RES-01'", UUID.class)
		);
		assertThatThrownBy(() -> tenantTx.runAsTenant(tenantId, () -> {
			UUID orphanId = UUID.randomUUID();
			jdbcTemplate.update(
				"""
				INSERT INTO ledger_entries (id, tenant_id, store_id, business_date, rule_version, entry_type,
				  idempotency_key, total_debit_krw, total_credit_krw, description)
				VALUES (?, ?, ?, DATE '2026-12-14', 1, 'ORIGINAL', ?, 10000, 10000, 'Zero-line orphan')
				""",
				orphanId, tenantId, storeId, "ORPHAN-" + orphanId
			);
		})).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void suspendedTenantUsersCannotLoginOrRefreshTokens() {
		UUID tenantId = seedTenantWithStoreAndRule("SUSP");
		Instant now = Instant.now();
		String email = "susp-" + tenantId.toString().substring(0, 6) + "@settlebook.dev";
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, email, passwordEncoder.encode("StrongPass!2026"), "TENANT_ADMIN", true, now, now
		));

		AuthService.AuthTokens issued = authService.login(email, "StrongPass!2026");
		assertThat(issued.accessToken()).isNotBlank();

		jdbcTemplate.update("UPDATE tenants SET status = 'SUSPENDED' WHERE id = ?", tenantId);

		assertThatThrownBy(() -> authService.login(email, "StrongPass!2026"))
			.isInstanceOf(BadCredentialsException.class);
		assertThatThrownBy(() -> authService.refresh(issued.refreshToken()))
			.isInstanceOf(BadCredentialsException.class);
	}

	@Test
	void crossMidnightCancellationMatchesBothDaysInTrueThreeWayReconciliationAndRejectsWrongStore() {
		UUID tenantId = seedTenantWithStoreAndRule("MIDNIGHT");
		Instant now = Instant.now();
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(new StoreEntity(
			UUID.randomUUID(), tenantId, "ST-RES-02", "홍대 복원력점", "220-81-22222", "ACTIVE", now, now
		)));

		var sale = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", """
			{
			  "eventId": "EVT-MID-SALE",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-MID-1",
			  "orderedAt": "2026-12-14T05:00:00Z",
			  "amounts": {"foodAmount": 30000, "deliveryTip": 3000, "brandCoupon": 1000}
			}
			""");
		assertThat(sale.status()).isEqualTo("PROCESSED");

		// Mismatched storeCode on cancellation must be rejected before mutating another store
		assertThatThrownBy(() -> ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", """
			{
			  "eventId": "EVT-MID-WRONG-STORE",
			  "eventType": "ORDER_CANCELLED",
			  "storeCode": "ST-RES-02",
			  "orderNo": "ORD-MID-1",
			  "orderedAt": "2026-12-15T05:00:00Z",
			  "amounts": {"foodAmount": 30000, "deliveryTip": 3000, "brandCoupon": 1000}
			}
			""")).isInstanceOf(IllegalArgumentException.class);

		// Valid next-day cancellation
		var rev = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", """
			{
			  "eventId": "EVT-MID-CANCEL",
			  "eventType": "ORDER_CANCELLED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-MID-1",
			  "orderedAt": "2026-12-15T05:00:00Z",
			  "amounts": {"foodAmount": 30000, "deliveryTip": 3000, "brandCoupon": 1000}
			}
			""");
		assertThat(rev.status()).isEqualTo("REVERSED");

		// Mark both vouchers SENT to isolate reconciliation check
		tenantTx.runAsTenant(tenantId, () -> jdbcTemplate.update(
			"UPDATE accounting_vouchers SET status = 'SENT', external_voucher_no = 'ERP-MID', sent_at = NOW() WHERE id IN (?, ?)",
			sale.voucherId(), rev.voucherId()
		));

		var dayD = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 12, 14));
		var dayDPlus1 = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 12, 15));

		assertThat(dayD.status()).isEqualTo("MATCHED");
		assertThat(dayD.discrepancyKrw()).isZero();
		assertThat(dayD.platformTotalKrw()).isEqualTo(32_000L);
		assertThat(dayD.details().get("ledgerPlatformNetTotalKrw")).isEqualTo(32_000L);

		assertThat(dayDPlus1.status()).isEqualTo("MATCHED");
		assertThat(dayDPlus1.discrepancyKrw()).isZero();
		assertThat(dayDPlus1.platformTotalKrw()).isEqualTo(-32_000L);
		assertThat(dayDPlus1.details().get("ledgerPlatformNetTotalKrw")).isEqualTo(-32_000L);
	}

	@Test
	void circuitBreakerOpenDeferralNeverBurnsVoucherAttemptCountIntoDeadLetter() {
		UUID tenantId = seedTenantWithStoreAndRule("CBDEF");
		var sale = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=test", """
			{
			  "eventId": "EVT-CBDEF-1",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "ST-RES-01",
			  "orderNo": "ORD-CBDEF-1",
			  "orderedAt": "2026-12-14T08:00:00Z",
			  "amounts": {"foodAmount": 25000, "deliveryTip": 2000}
			}
			""");

		accountingErpCircuitBreaker.transitionToOpenState();
		try {
			for (int i = 0; i < 5; i++) {
				var outcome = voucherDispatchService.dispatch(tenantId, sale.voucherId());
				assertThat(outcome.status()).isEqualTo("FAILED");
			}
			Map<String, Object> row = tenantTx.executeAsTenant(tenantId, () ->
				jdbcTemplate.queryForMap("SELECT status, attempt_count FROM accounting_vouchers WHERE id = ?", sale.voucherId())
			);
			assertThat(row.get("status")).isEqualTo("FAILED");
			assertThat(((Number) row.get("attempt_count")).intValue()).isZero();
		} finally {
			accountingErpCircuitBreaker.reset();
		}
	}
}
