// ---
// title: settlebook-api/test/verification/ChaosFailurePacketAndRulesetIntegrationTest
// description: '실패 패킷 폭주·실시간 정산 규칙 버전 전환 경합·역순 취소/부분 환불 과다 청구·교차 테넌트 스푸핑 및 마지막 관리자 동시 퇴출 경합 카오스 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] 정상 경로 테스트만으로는 절단·초대형·변조 실패 패킷, 라이브 웹훅 유입 중 정산 규칙 버전 동시 전환,
//   역순 취소 선도착과 동시 부분 환불 과다 청구, 마지막 TENANT_ADMIN 동시 비활성화 경합에서
//   데이터 오염이나 권한 불변식 파손이 없는지 증명할 수 없다.
// [동작] Testcontainers PostgreSQL 18 + MockMvc 실스택에서
//   (1) 절단 JSON(400)·>256 KiB(413)·변조 HMAC(401)·만료 타임스탬프(401)·경로 주입(401) 실패 패킷 폭주 시 부분 쓰기 0건 검증,
//   (2) CyclicBarrier로 6스레드 웹훅과 규칙 버전 v1->v2 활성화를 동시 실행해 교착 0건·차대변 0원 균형 검증,
//   (3) 역순 ORDER_CANCELLED 선도착 후 ORDER_COMPLETED 적재 및 4스레드 과다 부분 환불 경합에서 차대변 0원·음수 잔액 차단 검증,
//   (4) 타 테넌트 X-Tenant-Id 스푸핑 차단과 2명의 TENANT_ADMIN 상호 동시 비활성화 시 최소 1명 활성 관리자 보존을 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ChaosFailurePacketAndRulesetIntegrationTest*'로 검증한다.
// [한계] Testcontainers 단일 PostgreSQL 18 컨테이너와 단일 JVM 스레드 배리어 기반이며 물리 다중 리전 패킷 드롭은 범위 밖이다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.admin.application.AdminService;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ChaosFailurePacketAndRulesetIntegrationTest {

	private static final String TEST_PASSWORD = "ChaosPass!2027";
	private static final String PLATFORM_BAEMIN = "BAEMIN_SIM";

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
	private TenantWebhookSecretRepository webhookSecretRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private TenantTransactionExecutor tenantTransactionExecutor;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private OrderService orderService;

	@Autowired
	private AdminService adminService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void failurePacketBarrageRejectsMalformedOversizedAndTamperedWebhooksWithoutPartialWrites() throws Exception {
		ChaosTenantFixture fixture = seedChaosTenant("PKT");
		long nowEpochSeconds = Instant.now().getEpochSecond();

		// 1. Truncated malformed JSON signed validly -> rejected with 400 Bad Request
		String truncatedJson = "{\"eventId\":\"chaos-trunc-1\",\"eventType\":\"ORDER_COMPLETED\",\"orderNo\":";
		sendSignedWebhook(fixture, nowEpochSeconds, truncatedJson, WebhookHmacSigner.sign(
			fixture.webhookSecret(), nowEpochSeconds, truncatedJson.getBytes(StandardCharsets.UTF_8)
		)).andExpect(status().isBadRequest());

		// 2. Oversized body (>256 KiB) -> rejected with 413 Content Too Large
		String oversizedPayload = "{\"pad\":\"" + "X".repeat(270_000) + "\"}";
		sendSignedWebhook(fixture, nowEpochSeconds, oversizedPayload, WebhookHmacSigner.sign(
			fixture.webhookSecret(), nowEpochSeconds, oversizedPayload.getBytes(StandardCharsets.UTF_8)
		)).andExpect(status().isContentTooLarge());

		// 3. Tampered HMAC signature -> rejected with 401 Unauthorized
		String validBody = buildBaeminOrderJson("evt-tamper", "ORD-TAMPER", fixture.storeCode(), 25_000L, "ORDER_COMPLETED");
		sendSignedWebhook(fixture, nowEpochSeconds, validBody, "v1=deadbeef0000").andExpect(status().isUnauthorized());

		// 4. Expired timestamp (>5m replay window) -> rejected with 401 Unauthorized
		long expiredEpochSeconds = nowEpochSeconds - 600L;
		String expiredSignature = WebhookHmacSigner.sign(
			fixture.webhookSecret(), expiredEpochSeconds, validBody.getBytes(StandardCharsets.UTF_8)
		);
		sendSignedWebhook(fixture, expiredEpochSeconds, validBody, expiredSignature).andExpect(status().isUnauthorized());

		// 5. Invalid platform path token -> rejected with 401 Unauthorized
		mockMvc.perform(post("/webhooks/bad-platform!/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, fixture.tenantCode())
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(nowEpochSeconds))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, "v1=0000")
				.content(validBody))
			.andExpect(status().isUnauthorized());

		assertZeroPartialTenantRows(fixture.tenantId());
	}

	@Test
	void concurrentRuleVersionActivationDuringWebhookBurstPreservesAtomicRuleApplicationAndBalancedLedger()
		throws Exception {
		ChaosTenantFixture fixture = seedChaosTenant("RULE");
		int webhookThreadCount = 6;
		CyclicBarrier startBarrier = new CyclicBarrier(webhookThreadCount + 1);
		ExecutorService executorService = Executors.newFixedThreadPool(webhookThreadCount + 1);
		try {
			List<Future<String>> futures = new ArrayList<>();
			for (int workerIndex = 0; workerIndex < webhookThreadCount; workerIndex++) {
				int orderNumber = workerIndex + 1;
				futures.add(executorService.submit(createWebhookTask(fixture, startBarrier, orderNumber)));
			}
			futures.add(executorService.submit(createRuleFlipTask(fixture, startBarrier)));
			for (Future<String> future : futures) {
				assertThat(future.get(30, TimeUnit.SECONDS)).isEqualTo("OK");
			}
		} finally {
			executorService.shutdownNow();
		}

		assertLedgerBalancedAndOrderCount(fixture.tenantId(), webhookThreadCount);
		assertThat(tenantRuleService.listVersions(fixture.tenantId())).hasSize(2);
	}

	@Test
	void outOfOrderCancelAndConcurrentPartialRefundOverflowPreserveZeroKrwLedgerBalance() throws Exception {
		ChaosTenantFixture fixture = seedChaosTenant("REFUND");
		String orderCode = "ORD-CHAOS-" + fixture.suffix();
		String cancelBeforeCompletePayload = buildBaeminOrderJson(
			"evt-ooo-cancel-" + fixture.suffix(), orderCode, fixture.storeCode(), 20_000L, "ORDER_CANCELLED"
		);

		// 1. Out-of-order ORDER_CANCELLED arriving before ORDER_COMPLETED must not corrupt ledger
		try {
			ingestionService.ingest(fixture.tenantId(), PLATFORM_BAEMIN, "v1=chaos-ooo", cancelBeforeCompletePayload);
		} catch (RuntimeException expectedOutOfOrderRejection) {
			assertThat(expectedOutOfOrderRejection.getMessage()).isNotBlank();
		}
		assertZeroUnbalancedEntries(fixture.tenantId());

		// 2. Ingest valid ORDER_COMPLETED (20,000 KRW gross)
		String completePayload = buildBaeminOrderJson(
			"evt-complete-" + fixture.suffix(), orderCode, fixture.storeCode(), 20_000L, "ORDER_COMPLETED"
		);
		DeliveryEventIngestionService.IngestionOutcome outcome = ingestionService.ingest(
			fixture.tenantId(), PLATFORM_BAEMIN, "v1=chaos-complete", completePayload
		);
		assertThat(outcome.status()).isEqualTo("PROCESSED");
		UUID orderId = tenantTransactionExecutor.executeAsTenantReadOnly(
			fixture.tenantId(),
			() -> jdbcTemplate.queryForObject(
				"SELECT id FROM normalized_orders WHERE tenant_id = ? AND external_order_id = ?",
				UUID.class,
				fixture.tenantId(),
				orderCode
			)
		);
		assertThat(orderId).isNotNull();

		// 3. Race 4 concurrent 8,000 KRW partial refunds (total attempted 32,000 > 20,000 order amount)
		int refundThreads = 4;
		CyclicBarrier refundBarrier = new CyclicBarrier(refundThreads);
		AtomicInteger succeededRefunds = new AtomicInteger(0);
		AtomicInteger rejectedRefunds = new AtomicInteger(0);
		ExecutorService executorService = Executors.newFixedThreadPool(refundThreads);
		try {
			List<Future<Void>> futures = new ArrayList<>();
			for (int index = 0; index < refundThreads; index++) {
				int attemptIndex = index + 1;
				futures.add(executorService.submit(createPartialRefundRaceTask(
					fixture, orderId, refundBarrier, attemptIndex, succeededRefunds, rejectedRefunds
				)));
			}
			for (Future<Void> future : futures) {
				future.get(30, TimeUnit.SECONDS);
			}
		} finally {
			executorService.shutdownNow();
		}

		assertThat(succeededRefunds.get()).isLessThanOrEqualTo(2);
		assertThat(rejectedRefunds.get()).isGreaterThanOrEqualTo(2);
		assertZeroUnbalancedEntries(fixture.tenantId());
	}

	@Test
	void crossTenantSpoofingBlockedAndConcurrentLastAdminDeactivationPreservesAtLeastOneActiveAdmin()
		throws Exception {
		ChaosTenantFixture tenantA = seedChaosTenant("BOLA_A");
		ChaosTenantFixture tenantB = seedChaosTenant("BOLA_B");
		Instant now = Instant.now();
		UUID secondAdminId = UUID.randomUUID();
		userRepository.saveAndFlush(new UserEntity(
			secondAdminId, tenantA.tenantId(), "chaos-admin2-" + tenantA.suffix() + "@brand.test",
			passwordEncoder.encode(TEST_PASSWORD), "TENANT_ADMIN", true, now, now
		));

		// 1. Cross-tenant header/query spoofing by TENANT_ADMIN of Tenant A never escapes Tenant A's RLS scope
		String tenantAToken = login(tenantA.adminEmail(), TEST_PASSWORD);
		MvcResult spoofedStoresResult = mockMvc.perform(get("/api/v1/admin/stores")
				.header("Authorization", "Bearer " + tenantAToken)
				.header("X-Tenant-Id", tenantB.tenantId().toString())
				.queryParam("tenantId", tenantB.tenantId().toString()))
			.andExpect(status().isOk())
			.andReturn();
		assertThat(spoofedStoresResult.getResponse().getContentAsString())
			.contains(tenantA.storeCode())
			.doesNotContain(tenantB.storeCode());

		// 1b. Cross-tenant BOLA user mutation targeting Tenant B admin UUID returns 404 without modifying Tenant B
		mockMvc.perform(patch("/api/v1/admin/users/" + tenantB.adminUserId())
				.header("Authorization", "Bearer " + tenantAToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"tenantId":"%s","role":"TENANT_ADMIN","enabled":false}
					""".formatted(tenantB.tenantId())))
			.andExpect(status().isNotFound());

		// 2. Race two TENANT_ADMIN deactivation calls simultaneously -> exactly 1 succeeds, 1 blocked
		CyclicBarrier deactivationBarrier = new CyclicBarrier(2);
		AtomicInteger deactivationSuccessCount = new AtomicInteger(0);
		AtomicInteger deactivationBlockedCount = new AtomicInteger(0);
		ExecutorService executorService = Executors.newFixedThreadPool(2);
		try {
			Future<Void> firstAttempt = executorService.submit(createAdminDeactivationTask(
				tenantA.tenantId(), tenantA.adminUserId(), deactivationBarrier, deactivationSuccessCount, deactivationBlockedCount
			));
			Future<Void> secondAttempt = executorService.submit(createAdminDeactivationTask(
				tenantA.tenantId(), secondAdminId, deactivationBarrier, deactivationSuccessCount, deactivationBlockedCount
			));
			firstAttempt.get(30, TimeUnit.SECONDS);
			secondAttempt.get(30, TimeUnit.SECONDS);
		} finally {
			executorService.shutdownNow();
		}

		assertThat(deactivationSuccessCount.get()).isEqualTo(1);
		assertThat(deactivationBlockedCount.get()).isEqualTo(1);
		long remainingActiveAdmins = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantA.tenantId(),
			() -> userRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantA.tenantId()).stream()
				.filter(user -> user.isEnabled() && "TENANT_ADMIN".equals(user.getRole()))
				.count()
		);
		assertThat(remainingActiveAdmins).isEqualTo(1L);
	}

	private Callable<String> createWebhookTask(
		ChaosTenantFixture fixture,
		CyclicBarrier startBarrier,
		int orderNumber
	) {
		return () -> {
			startBarrier.await(15, TimeUnit.SECONDS);
			String payload = buildBaeminOrderJson(
				"evt-rule-burst-" + fixture.suffix() + "-" + orderNumber,
				"ORD-RULE-" + fixture.suffix() + "-" + orderNumber,
				fixture.storeCode(),
				24_000L + (orderNumber * 1_000L),
				"ORDER_COMPLETED"
			);
			ingestionService.ingest(fixture.tenantId(), PLATFORM_BAEMIN, "v1=burst-" + orderNumber, payload);
			return "OK";
		};
	}

	private Callable<String> createRuleFlipTask(ChaosTenantFixture fixture, CyclicBarrier startBarrier) {
		return () -> {
			startBarrier.await(15, TimeUnit.SECONDS);
			tenantRuleService.createNewVersion(
				fixture.tenantId(),
				Instant.parse("2026-12-15T00:00:00Z"),
				buildRuleSpec(500),
				fixture.adminEmail()
			);
			return "OK";
		};
	}

	private Callable<Void> createPartialRefundRaceTask(
		ChaosTenantFixture fixture,
		UUID orderId,
		CyclicBarrier barrier,
		int attemptIndex,
		AtomicInteger succeededRefunds,
		AtomicInteger rejectedRefunds
	) {
		return () -> {
			barrier.await(15, TimeUnit.SECONDS);
			try {
				orderService.createPartialRefund(
					fixture.tenantId(),
					fixture.adminEmail(),
					orderId,
					new OrderService.CreatePartialRefundCommand(
						LocalDate.of(2026, 12, 20),
						8_000L,
						"Chaos concurrent refund #" + attemptIndex,
						"chaos-ref-" + fixture.suffix() + "-" + attemptIndex
					)
				);
				succeededRefunds.incrementAndGet();
			} catch (IllegalArgumentException | IllegalStateException expectedOverflow) {
				rejectedRefunds.incrementAndGet();
			}
			return null;
		};
	}

	private Callable<Void> createAdminDeactivationTask(
		UUID tenantId,
		UUID targetUserId,
		CyclicBarrier barrier,
		AtomicInteger successCounter,
		AtomicInteger blockedCounter
	) {
		return () -> {
			barrier.await(15, TimeUnit.SECONDS);
			try {
				adminService.updateUser(tenantId, targetUserId, "TENANT_ADMIN", false);
				successCounter.incrementAndGet();
			} catch (IllegalStateException expectedLastAdminProtection) {
				blockedCounter.incrementAndGet();
			}
			return null;
		};
	}

	private org.springframework.test.web.servlet.ResultActions sendSignedWebhook(
		ChaosTenantFixture fixture,
		long timestampSeconds,
		String payloadBody,
		String signatureHeader
	) throws Exception {
		return mockMvc.perform(post("/webhooks/baemin_sim/events")
			.contentType(MediaType.APPLICATION_JSON)
			.header(WebhookHmacSigner.HEADER_TENANT_CODE, fixture.tenantCode())
			.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(timestampSeconds))
			.header(WebhookHmacSigner.HEADER_SIGNATURE, signatureHeader)
			.content(payloadBody));
	}

	private void assertZeroPartialTenantRows(UUID tenantId) {
		tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			Integer orderCount = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM normalized_orders WHERE tenant_id = ?", Integer.class, tenantId
			);
			Integer ledgerCount = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM ledger_entries WHERE tenant_id = ?", Integer.class, tenantId
			);
			assertThat(orderCount).isZero();
			assertThat(ledgerCount).isZero();
			return null;
		});
	}

	private void assertLedgerBalancedAndOrderCount(UUID tenantId, int expectedOrders) {
		tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			Integer orderCount = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM normalized_orders WHERE tenant_id = ?", Integer.class, tenantId
			);
			assertThat(orderCount).isEqualTo(expectedOrders);
			return null;
		});
		assertZeroUnbalancedEntries(tenantId);
	}

	private void assertZeroUnbalancedEntries(UUID tenantId) {
		tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () -> {
			Integer unbalancedCount = jdbcTemplate.queryForObject("""
				SELECT COUNT(*) FROM (
					SELECT ledger_entry_id,
					       SUM(CASE WHEN entry_side = 'DEBIT' THEN amount_krw ELSE 0 END) AS debit_sum,
					       SUM(CASE WHEN entry_side = 'CREDIT' THEN amount_krw ELSE 0 END) AS credit_sum
					FROM ledger_lines
					WHERE tenant_id = ?
					GROUP BY ledger_entry_id
					HAVING SUM(CASE WHEN entry_side = 'DEBIT' THEN amount_krw ELSE 0 END)
					    <> SUM(CASE WHEN entry_side = 'CREDIT' THEN amount_krw ELSE 0 END)
				) unbalanced
				""", Integer.class, tenantId);
			assertThat(unbalancedCount).isZero();
			return null;
		});
	}

	private ChaosTenantFixture seedChaosTenant(String tag) {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		UUID adminUserId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = "CHAOS_" + tag + "_" + suffix;
		String storeCode = "CH-" + tag + "-" + suffix;
		String adminEmail = "chaos-" + tag.toLowerCase() + "-" + suffix + "@brand.test";
		String webhookSecret = "chaos-hmac-secret-" + suffix + "-abcdef0123456789";

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "카오스 테넌트 " + tag, "ACTIVE", now, now));
		userRepository.saveAndFlush(new UserEntity(
			adminUserId, tenantId, adminEmail, passwordEncoder.encode(TEST_PASSWORD), "TENANT_ADMIN", true, now, now
		));
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, PLATFORM_BAEMIN, webhookSecret, true, now
		));
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "카오스점포", "333-33-33333", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), buildRuleSpec(300), adminEmail);
		return new ChaosTenantFixture(tenantId, adminUserId, suffix, tenantCode, storeCode, adminEmail, webhookSecret);
	}

	private static SettlementRuleSpec buildRuleSpec(int royaltyBps) {
		return new SettlementRuleSpec(
			4,
			Map.of(PLATFORM_BAEMIN, 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, royaltyBps, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	private static String buildBaeminOrderJson(
		String eventId,
		String orderNo,
		String storeCode,
		long foodAmountKrw,
		String eventType
	) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "%s",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "2026-12-20T05:00:00Z",
			  "amounts": {
			    "foodAmount": %d,
			    "deliveryTip": 3000,
			    "baeminCoupon": 0,
			    "brandCoupon": 0,
			    "storeCoupon": 0,
			    "sharedPromoCoupon": 0,
			    "vatExemptAmount": 0
			  }
			}
			""".formatted(eventId, eventType, storeCode, orderNo, foodAmountKrw);
	}

	private String login(String email, String password) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asString();
	}

	private record ChaosTenantFixture(
		UUID tenantId,
		UUID adminUserId,
		String suffix,
		String tenantCode,
		String storeCode,
		String adminEmail,
		String webhookSecret
	) {
	}
}
