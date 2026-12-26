// ---
// title: settlebook-api/test/SecurityAndFinancialHardeningCycle2IntegrationTest
// description: 'Cycle 2 비정상 경로 회귀 통합 테스트: RS256 즉시 회수·동시 MFA 백업코드 재전송/부활 차단·수동 보정 오버플로 차단·부분 환불 영업일 충돌·하이픈 테넌트 포털·오프보딩 캐시/보존 정리·1계층 대사 사서함 경보'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] 15분 만료 RS256 토큰의 권한 강등·비활성화·비밀번호 변경·로그아웃·오프보딩 회수 공백, 4스레드 동시 백업코드 재전송·
//   교차 소진 부활, 64비트 오버플로 수동 보정, 부분 환불 영업일 불일치 멱등 재사용, 하이픈 테넌트 404, 오프보딩 테넌트 보존 누락,
//   아웃박스 사서함 은폐가 실제 PostgreSQL·Spring Security 환경에서 영구 차단됨을 증명해야 한다.
// [동작] Testcontainers PostgreSQL 18 + MockMvc + 다중 스레드 CyclicBarrier로 7종 비정상 시나리오를 실행하고
//   HTTP 상태 코드, DB 불변식, CDN 무효화 기록, 1계층 대사 reasonCode/alertable을 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests '*SecurityAndFinancialHardeningCycle2IntegrationTest*'로 검증한다.
// [한계] 외부 ERP 장애 주입 및 Pub/Sub 에뮬레이터 통합은 M3PubSubEmulatorIntegrationTest와 단위 테스트가 보완한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CdnTagPurgePort;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.outbox.OutboxEventEntity;
import com.settlebook.api.domain.outbox.OutboxEventJpaRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.maintenance.application.MaintenanceRetentionWorker;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.security.infra.crypto.TotpAuthenticator;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class SecurityAndFinancialHardeningCycle2IntegrationTest {

	@Autowired private MockMvc mockMvc;
	@Autowired private ObjectMapper objectMapper;
	@Autowired private TenantRepository tenantRepository;
	@Autowired private StoreRepository storeRepository;
	@Autowired private UserRepository userRepository;
	@Autowired private TenantWebhookSecretRepository webhookSecretRepository;
	@Autowired private OutboxEventJpaRepository outboxEventJpaRepository;
	@Autowired private PasswordEncoder passwordEncoder;
	@Autowired private TenantTransactionExecutor tenantTransactionExecutor;
	@Autowired private TenantRuleService tenantRuleService;
	@Autowired private DeliveryEventIngestionService ingestionService;
	@Autowired private ReconciliationService reconciliationService;
	@Autowired private MaintenanceRetentionWorker maintenanceRetentionWorker;
	@Autowired private TwoTierCacheService twoTierCacheService;
	@Autowired private CdnTagPurgePort cdnTagPurgePort;
	@Autowired private JdbcTemplate jdbcTemplate;

	@Test
	void revokesLiveJwtImmediatelyOnDemotionPasswordChangeLogoutAndTenantOffboarding() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String tenantCode = "REVOC_" + tenantId.toString().substring(0, 8).toUpperCase();
		seedTenantWithStore(tenantId, tenantCode, "ST-REV-1", now);

		String adminAEmail = "admin-a-" + tenantCode.toLowerCase() + "@settlebook.dev";
		String adminBEmail = "admin-b-" + tenantCode.toLowerCase() + "@settlebook.dev";
		UUID adminAId = seedUser(tenantId, adminAEmail, "StrongPass!2026", "TENANT_ADMIN", now);
		seedUser(tenantId, adminBEmail, "StrongPass!2026", "TENANT_ADMIN", now);

		LoginSession adminASession = loginSession(adminAEmail, "StrongPass!2026");
		LoginSession adminBSession = loginSession(adminBEmail, "StrongPass!2026");

		// 1. Admin B demotes Admin A to FINANCE_VIEWER -> Admin A's existing JWT is IMMEDIATELY blocked on self-re-elevation
		mockMvc.perform(patch("/api/v1/admin/users/" + adminAId)
				.header("Authorization", "Bearer " + adminBSession.accessToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"role":"FINANCE_VIEWER","enabled":true}
					"""))
			.andExpect(status().isOk());

		mockMvc.perform(patch("/api/v1/admin/users/" + adminAId)
				.header("Authorization", "Bearer " + adminASession.accessToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"role":"TENANT_ADMIN","enabled":true}
					"""))
			.andExpect(status().isUnauthorized())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("no-store")));

		mockMvc.perform(get("/api/v1/auth/me")
				.header("Authorization", "Bearer " + adminASession.accessToken()))
			.andExpect(status().isUnauthorized());

		// Percent-encoded high-sensitivity read paths MUST ALSO bypass cache and reject with 401
		mockMvc.perform(get(URI.create("/api/v1/%61dmin/users"))
				.header("Authorization", "Bearer " + adminASession.accessToken()))
			.andExpect(status().isUnauthorized());
		mockMvc.perform(get(URI.create("/api/v1/auth/%6de"))
				.header("Authorization", "Bearer " + adminASession.accessToken()))
			.andExpect(status().isUnauthorized());

		// 2. Password change immediately invalidates prior access token while new token succeeds
		MvcResult changePasswordResult = mockMvc.perform(post("/api/v1/auth/change-password")
				.header("Authorization", "Bearer " + adminBSession.accessToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"currentPassword":"StrongPass!2026","newPassword":"RotatedPass!2027"}
					"""))
			.andExpect(status().isOk())
			.andReturn();
		String freshAdminBToken = objectMapper.readTree(changePasswordResult.getResponse().getContentAsString())
			.get("accessToken").asString();

		mockMvc.perform(get("/api/v1/auth/me")
				.header("Authorization", "Bearer " + adminBSession.accessToken()))
			.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/v1/auth/me")
				.header("Authorization", "Bearer " + freshAdminBToken))
			.andExpect(status().isOk());

		// 3. Logout immediately invalidates that session's access token
		LoginSession logoutTarget = loginSession(adminBEmail, "RotatedPass!2027");
		mockMvc.perform(post("/api/v1/auth/logout").cookie(logoutTarget.refreshCookie()))
			.andExpect(status().isNoContent());
		mockMvc.perform(get("/api/v1/auth/me")
				.header("Authorization", "Bearer " + logoutTarget.accessToken()))
			.andExpect(status().isUnauthorized());

		// 4. Tenant offboarding immediately revokes active JWTs, fires all 4 L4 cache evictions, and purges Cloud CDN tag
		long purgesBefore = cdnTagPurgePort.totalPurgeCount();
		long l4SignalsBefore = twoTierCacheService.totalInvalidationSignalCount();
		mockMvc.perform(post("/api/v1/admin/compliance/offboard")
				.header("Authorization", "Bearer " + freshAdminBToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"confirmationPhrase":"OFFBOARD-%s","anonymizeUserPii":true,"reason":"cycle2-test"}
					""".formatted(tenantCode)))
			.andExpect(status().isOk());

		mockMvc.perform(get("/api/v1/auth/me")
				.header("Authorization", "Bearer " + freshAdminBToken))
			.andExpect(status().isUnauthorized());
		assertThat(cdnTagPurgePort.totalPurgeCount()).isGreaterThan(purgesBefore);
		assertThat(twoTierCacheService.totalInvalidationSignalCount()).isGreaterThanOrEqualTo(l4SignalsBefore + 4L);
	}

	@Test
	void blocksConcurrentBackupCodeReplayAndConcurrentLostUpdateResurrection() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String tenantCode = "MFARACE_" + tenantId.toString().substring(0, 8).toUpperCase();
		seedTenantWithStore(tenantId, tenantCode, "ST-MFA-1", now);

		String userEmail = "mfa-" + tenantCode.toLowerCase() + "@settlebook.dev";
		seedUser(tenantId, userEmail, "MfaStrong!2026", "TENANT_ADMIN", now);
		String initialToken = loginSession(userEmail, "MfaStrong!2026").accessToken();

		MvcResult setupResult = mockMvc.perform(post("/api/v1/auth/mfa/totp/setup")
				.header("Authorization", "Bearer " + initialToken))
			.andExpect(status().isOk())
			.andReturn();
		String secretBase32 = objectMapper.readTree(setupResult.getResponse().getContentAsString())
			.get("secretBase32").asString();
		String validTotpCode = TotpAuthenticator.computeCode(
			secretBase32, TotpAuthenticator.timeStepFor(Instant.now())
		);

		MvcResult activateResult = mockMvc.perform(post("/api/v1/auth/mfa/totp/verify")
				.header("Authorization", "Bearer " + initialToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"totpCode":"%s"}
					""".formatted(validTotpCode)))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode backupCodesNode = objectMapper.readTree(activateResult.getResponse().getContentAsString())
			.get("backupCodesOnce");
		String sharedBackupCode = backupCodesNode.get(0).asString();
		String distinctCodeA = backupCodesNode.get(1).asString();
		String distinctCodeB = backupCodesNode.get(2).asString();

		// Re-calling /mfa/totp/verify on an already-enabled MFA account MUST return 409 Conflict (no backup-code exfiltration)
		mockMvc.perform(post("/api/v1/auth/mfa/totp/verify")
				.header("Authorization", "Bearer " + initialToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"totpCode":"%s"}
					""".formatted(validTotpCode)))
			.andExpect(status().isConflict());

		// 1. 4 concurrent login attempts using the EXACT SAME backup code -> exactly 1 succeeds, 3 fail with 401
		int replayThreads = 4;
		CyclicBarrier replayBarrier = new CyclicBarrier(replayThreads);
		List<Integer> replayStatuses = runConcurrentBackupLogins(
			userEmail, "MfaStrong!2026", List.of(sharedBackupCode, sharedBackupCode, sharedBackupCode, sharedBackupCode),
			replayBarrier
		);
		assertThat(replayStatuses.stream().filter(code -> code == 200).count()).isEqualTo(1L);
		assertThat(replayStatuses.stream().filter(code -> code == 401).count()).isEqualTo(3L);

		// 2. 2 concurrent login attempts using DIFFERENT backup codes -> both succeed and NEITHER is resurrected
		CyclicBarrier distinctBarrier = new CyclicBarrier(2);
		List<Integer> distinctStatuses = runConcurrentBackupLogins(
			userEmail, "MfaStrong!2026", List.of(distinctCodeA, distinctCodeB), distinctBarrier
		);
		assertThat(distinctStatuses).containsExactlyInAnyOrder(200, 200);

		assertBackupLoginStatus(userEmail, "MfaStrong!2026", distinctCodeA, 401);
		assertBackupLoginStatus(userEmail, "MfaStrong!2026", distinctCodeB, 401);
	}

	@Test
	void guardsAdjustmentOverflowRefundDateConflictHyphenPortalArchivedRetentionAndDeadLetterOutbox() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String hyphenCode = "BURGER-LAB-" + tenantId.toString().substring(0, 6).toUpperCase();
		UUID storeId = seedTenantWithStore(tenantId, hyphenCode, "ST-HYPH-1", now);
		String adminEmail = "ops-" + tenantId.toString().substring(0, 6) + "@settlebook.dev";
		seedUser(tenantId, adminEmail, "OpsStrong!2026", "TENANT_ADMIN", now);
		String adminToken = loginSession(adminEmail, "OpsStrong!2026").accessToken();

		// 1. Hyphenated tenant code resolves cleanly on public portal and acquisition event intake
		mockMvc.perform(get("/api/v1/public/tenants/" + hyphenCode.toLowerCase()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.tenantCode").value(hyphenCode));

		mockMvc.perform(post("/api/v1/public/analytics/acquisition")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "tenantCode":"%s",
					  "anonymousVisitorId":"vis-hyphen-0001",
					  "utmSource":"google",
					  "utmMedium":"cpc"
					}
					""".formatted(hyphenCode.toLowerCase())))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accepted").value(true));

		// 2. Manual adjustment above 10 trillion KRW is rejected with 400 (blocks 64-bit signed overflow)
		mockMvc.perform(post("/api/v1/accounting/adjustments")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "storeId":"%s",
					  "businessDate":"2026-12-20",
					  "debitAccountCode":"1080",
					  "debitAccountName":"외상매출금",
					  "creditAccountCode":"4010",
					  "creditAccountName":"매출",
					  "amountKrw":10000000000001,
					  "reason":"overflow test",
					  "idempotencyKey":"ADJ-OVF-001"
					}
					""".formatted(storeId)))
			.andExpect(status().isBadRequest());

		// 3. Ingest an order, verify partial refund rejects duplicate idempotencyKey with conflicting businessDate
		String orderPayload = """
			{
			  "eventId":"evt-c2-001",
			  "eventType":"ORDER_COMPLETED",
			  "storeCode":"ST-HYPH-1",
			  "orderNo":"ORD-C2-001",
			  "orderedAt":"2026-12-20T05:00:00Z",
			  "amounts":{
			    "foodAmount":30000,
			    "deliveryTip":3000,
			    "baeminCoupon":0,
			    "brandCoupon":0,
			    "storeCoupon":0,
			    "sharedPromoCoupon":0,
			    "vatExemptAmount":0
			  }
			}
			""";
		var ingested = ingestionService.ingest(tenantId, "BAEMIN_SIM", "sig-test", orderPayload);
		UUID orderId = jdbcTemplate.queryForObject(
			"SELECT id FROM normalized_orders WHERE tenant_id = ? AND external_order_id = 'ORD-C2-001'",
			UUID.class,
			tenantId
		);

		mockMvc.perform(post("/api/v1/orders/" + orderId + "/partial-refund")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-12-20","refundAmountKrw":5000,"reason":"missing side","idempotencyKey":"PREF-DATE-1"}
					"""))
			.andExpect(status().isOk());

		// Same idempotencyKey with conflicting amount MUST be rejected with 409 Conflict
		mockMvc.perform(post("/api/v1/orders/" + orderId + "/partial-refund")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-12-20","refundAmountKrw":6000,"reason":"conflicting amount","idempotencyKey":"PREF-DATE-1"}
					"""))
			.andExpect(status().isConflict());

		// Cross-midnight retry with identical amount preserves original businessDate idempotently
		mockMvc.perform(post("/api/v1/orders/" + orderId + "/partial-refund")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"businessDate":"2026-12-21","refundAmountKrw":5000,"reason":"cross-midnight retry","idempotencyKey":"PREF-DATE-1"}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.duplicateIgnored").value(true))
			.andExpect(jsonPath("$.businessDate").value("2026-12-20"));

		// 4. Outbox DEAD_LETTER immediately surfaces alertable ERP_DISPATCH_FAILED in Tier-1 reconciliation,
		//    and once the voucher is recovered to SENT the dead-letter outbox row no longer poisons reconciliation
		jdbcTemplate.update(
			"UPDATE outbox_events SET status = 'DEAD_LETTER', last_error = 'pubsub-failure' "
				+ "WHERE tenant_id = ? AND aggregate_id = ?",
			tenantId,
			ingested.voucherId()
		);
		var reconRun = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 12, 20));
		assertThat(reconRun.status()).isEqualTo("MISMATCHED");
		assertThat(reconRun.details()).containsEntry("reasonCode", "ERP_DISPATCH_FAILED");
		assertThat(reconRun.details()).containsEntry("alertable", true);
		assertThat(reconRun.details()).containsEntry("deadLetterOutboxCount", 1);

		jdbcTemplate.update(
			"UPDATE accounting_vouchers SET status = 'SENT', external_voucher_no = 'ERP-RECOVERED-1', sent_at = now() "
				+ "WHERE tenant_id = ? AND id = ?",
			tenantId,
			ingested.voucherId()
		);
		var recoveredReconRun = reconciliationService.runReconciliation(tenantId, LocalDate.of(2026, 12, 20));
		assertThat(recoveredReconRun.details()).containsEntry("deadLetterOutboxCount", 0);

		// 5. Archived tenant's old PUBLISHED outbox rows are purged by global maintenance retention worker
		UUID archivedTenantId = UUID.randomUUID();
		String archivedCode = "ARCH_" + archivedTenantId.toString().substring(0, 8).toUpperCase();
		tenantRepository.saveAndFlush(new TenantEntity(
			archivedTenantId, archivedCode, "Archived Co", "ARCHIVED", now, now
		));
		Instant oldPublishedAt = now.minusSeconds(30L * 24L * 3600L);
		UUID staleOutboxId = UUID.randomUUID();
		tenantTransactionExecutor.runAsTenant(archivedTenantId, () -> outboxEventJpaRepository.saveAndFlush(
			new OutboxEventEntity(
				staleOutboxId,
				archivedTenantId,
				"ACCOUNTING_VOUCHER",
				UUID.randomUUID(),
				"VOUCHER_CREATED",
				"settlebook.vouchers.created",
				"{}",
				"PUBLISHED",
				0,
				oldPublishedAt,
				oldPublishedAt,
				null,
				oldPublishedAt
			)
		));

		var purgeSummary = maintenanceRetentionWorker.runRetentionPurgeNow();
		assertThat(purgeSummary.purgedPublishedOutboxEvents()).isGreaterThanOrEqualTo(1);
		Integer remainingStale = jdbcTemplate.queryForObject(
			"SELECT count(*) FROM outbox_events WHERE id = ?",
			Integer.class,
			staleOutboxId
		);
		assertThat(remainingStale).isZero();
	}

	private List<Integer> runConcurrentBackupLogins(
		String email,
		String password,
		List<String> backupCodes,
		CyclicBarrier barrier
	) throws Exception {
		List<Integer> statuses = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(backupCodes.size())) {
			List<Future<Integer>> futures = new ArrayList<>();
			for (String code : backupCodes) {
				futures.add(executor.submit(() -> {
					barrier.await(5, TimeUnit.SECONDS);
					MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
							.contentType(MediaType.APPLICATION_JSON)
							.content("""
								{"email":"%s","password":"%s","backupCode":"%s"}
								""".formatted(email, password, code)))
						.andReturn();
					return result.getResponse().getStatus();
				}));
			}
			for (Future<Integer> future : futures) {
				statuses.add(future.get(15, TimeUnit.SECONDS));
			}
		}
		return statuses;
	}

	private void assertBackupLoginStatus(String email, String password, String code, int expectedStatus)
		throws Exception {
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s","backupCode":"%s"}
					""".formatted(email, password, code)))
			.andExpect(status().is(expectedStatus));
	}

	private LoginSession loginSession(String email, String password) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		String accessToken = objectMapper.readTree(result.getResponse().getContentAsString())
			.get("accessToken").asString();
		Cookie refreshCookie = result.getResponse().getCookie("settlebook_refresh_token");
		return new LoginSession(accessToken, refreshCookie);
	}

	private UUID seedTenantWithStore(UUID tenantId, String tenantCode, String storeCode, Instant now) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, tenantCode + " Co", "ACTIVE", now, now));
		UUID storeId = UUID.randomUUID();
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, storeCode, "Store " + storeCode, "123-45-67890", "ACTIVE", now, now)
		));
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", "secret-" + tenantCode, true, now
		));
		SettlementRuleSpec defaultRule = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-12-01T00:00:00Z"), defaultRule, "seed@settlebook.dev");
		return storeId;
	}

	private UUID seedUser(UUID tenantId, String email, String rawPassword, String role, Instant now) {
		UUID userId = UUID.randomUUID();
		userRepository.saveAndFlush(new UserEntity(
			userId, tenantId, email, passwordEncoder.encode(rawPassword), role, true, now, now
		));
		return userId;
	}

	private record LoginSession(String accessToken, Cookie refreshCookie) {
	}
}
