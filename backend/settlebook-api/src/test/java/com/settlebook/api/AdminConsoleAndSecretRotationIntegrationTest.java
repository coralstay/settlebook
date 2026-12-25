// ---
// title: settlebook-api/test/AdminConsoleAndSecretRotationIntegrationTest
// description: '매장 CRUD·사용자 권한 관리(최후 활성 관리자 잠금 차단 및 6스레드 경합)·웹훅 HMAC 비밀키 로테이션·운영 상태/보존 점검·테넌트 격리·RBAC 403 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 매장·사용자·웹훅 비밀키 로테이션과 운영 상태 점검이 테넌트 격리(RLS/tenantId)·RBAC(FINANCE_VIEWER 403)·
//   최후 활성 TENANT_ADMIN 비활성화 차단(단일·6스레드 병렬 경합)과 비밀키 즉시 회전(구키 401/신키 202) 불변식을
//   실제 PostgreSQL 18에서 보장하는지 구현 전 테스트 주도 개발(Red)로 먼저 고정해야 한다.
// [동작] Testcontainers PostgreSQL 18 위에서 (1) 매장 생성/수정/중복 409, (2) 사용자 생성/신규 계정 로그인/역할·활성 변경/최후 관리자 차단 409,
//   (3) 6스레드 동시 마지막 관리자 2명 비활성화 경합에서 정확히 1명만 비활성화되고 1명은 활성 유지,
//   (4) 웹훅 비밀키 마스킹 GET(평문 미노출) + 로테이션(Cache-Control: no-store) + 구키 서명 401/신키 서명 202 즉시 전환,
//   (5) 운영 상태 GET + 보존 정리 POST, (6) 타 테넌트 교차 접근 차단 및 FINANCE_VIEWER 403을 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.AdminConsoleAndSecretRotationIntegrationTest
// [한계] 로컬 Testcontainers PostgreSQL 18 단일 인스턴스 기준 통합 검증이다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.admin.application.AdminService;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AdminConsoleAndSecretRotationIntegrationTest {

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
	private TenantWebhookSecretRepository secretRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private AdminService adminService;

	@Test
	void storeUserSecretRotationOpsStatusAndTenantIsolationWorkEndToEnd() throws Exception {
		Instant now = Instant.now();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String sufA = tenantA.toString().substring(0, 8);
		String sufB = tenantB.toString().substring(0, 8);

		String codeA = "ADM_A_" + sufA;
		String adminAEmail = "admin-a-" + sufA + "@brand.test";
		String viewerAEmail = "viewer-a-" + sufA + "@brand.test";
		String initialBaeminSecret = "old-baemin-secret-" + sufA;
		UUID adminAId = seedTenant(tenantA, codeA, "ST-A-" + sufA, adminAEmail, viewerAEmail, initialBaeminSecret, now);

		String adminBEmail = "admin-b-" + sufB + "@brand.test";
		UUID adminBId = seedTenant(tenantB, "ADM_B_" + sufB, "ST-B-" + sufB, adminBEmail, null, "old-b-sec-" + sufB, now);

		String tokenAdminA = login(adminAEmail, "Pass!1234");
		String tokenViewerA = login(viewerAEmail, "Pass!1234");
		String tokenAdminB = login(adminBEmail, "Pass!1234");

		// 1. RBAC: FINANCE_VIEWER gets 403 Forbidden on every /api/v1/admin/* endpoint
		mockMvc.perform(get("/api/v1/admin/stores").header("Authorization", "Bearer " + tokenViewerA))
			.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + tokenViewerA))
			.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/webhook-secrets").header("Authorization", "Bearer " + tokenViewerA))
			.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/ops/status").header("Authorization", "Bearer " + tokenViewerA))
			.andExpect(status().isForbidden());
		mockMvc.perform(post("/api/v1/admin/webhook-secrets/rotate")
				.header("Authorization", "Bearer " + tokenViewerA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"platformCode":"BAEMIN_SIM"}
					"""))
			.andExpect(status().isForbidden());

		// 2. Store CRUD: create, duplicate code 409, update profile/status, cross-tenant patch blocked
		MvcResult createdStoreRes = mockMvc.perform(post("/api/v1/admin/stores")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "storeCode": "CK-SEONGSU-%s",
					  "name": "성수직영점",
					  "businessRegistrationNo": "123-45-67890"
					}
					""".formatted(sufA)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.name").value("성수직영점"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andReturn();
		String newStoreId = objectMapper.readTree(createdStoreRes.getResponse().getContentAsString()).get("id").asString();

		// Duplicate store code in same tenant -> 409 Conflict
		mockMvc.perform(post("/api/v1/admin/stores")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "storeCode": "CK-SEONGSU-%s",
					  "name": "중복점",
					  "businessRegistrationNo": "123-45-67890"
					}
					""".formatted(sufA)))
			.andExpect(status().isConflict());

		// Update store name & status -> 200
		mockMvc.perform(patch("/api/v1/admin/stores/" + newStoreId)
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "name": "성수플래그십점",
					  "businessRegistrationNo": "123-45-67890",
					  "status": "INACTIVE"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("성수플래그십점"))
			.andExpect(jsonPath("$.status").value("INACTIVE"));

		// Cross-tenant store update by Tenant B -> 404 Not Found
		mockMvc.perform(patch("/api/v1/admin/stores/" + newStoreId)
				.header("Authorization", "Bearer " + tokenAdminB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "name": "탈취시도",
					  "businessRegistrationNo": "999-99-99999",
					  "status": "CLOSED"
					}
					"""))
			.andExpect(status().isNotFound());

		// 3. User CRUD + Last Active TENANT_ADMIN Lockout Guard
		// Trying to disable sole active TENANT_ADMIN -> 409 Conflict
		mockMvc.perform(patch("/api/v1/admin/users/" + adminAId)
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"role":"TENANT_ADMIN","enabled":false}
					"""))
			.andExpect(status().isConflict());

		// Trying to demote sole active TENANT_ADMIN to FINANCE_VIEWER -> 409 Conflict
		mockMvc.perform(patch("/api/v1/admin/users/" + adminAId)
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"role":"FINANCE_VIEWER","enabled":true}
					"""))
			.andExpect(status().isConflict());

		// Create new user -> 201 and newly created user can log in immediately
		String createdUserEmail = "ops-" + sufA + "@brand.test";
		MvcResult createdUserRes = mockMvc.perform(post("/api/v1/admin/users")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "email": "%s",
					  "password": "NewUserPass2026",
					  "role": "FINANCE_VIEWER"
					}
					""".formatted(createdUserEmail)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.email").value(createdUserEmail))
			.andExpect(jsonPath("$.role").value("FINANCE_VIEWER"))
			.andExpect(jsonPath("$.enabled").value(true))
			.andReturn();
		String createdUserId = objectMapper.readTree(createdUserRes.getResponse().getContentAsString()).get("id").asString();
		assertThat(login(createdUserEmail, "NewUserPass2026")).isNotBlank();

		// Cross-tenant user mutation by Tenant B -> 404 Not Found
		mockMvc.perform(patch("/api/v1/admin/users/" + adminAId)
				.header("Authorization", "Bearer " + tokenAdminB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"role":"FINANCE_VIEWER","enabled":false}
					"""))
			.andExpect(status().isNotFound());
		assertThat(adminBId).isNotNull();

		// Disable newly created FINANCE_VIEWER -> 200 OK
		mockMvc.perform(patch("/api/v1/admin/users/" + createdUserId)
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"role":"FINANCE_VIEWER","enabled":false}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.enabled").value(false));

		// 4. Webhook HMAC Secret Management: GET returns masked ONLY, Rotate returns rawSecretOnce with no-store & takes immediate effect
		MvcResult secretListRes = mockMvc.perform(get("/api/v1/admin/webhook-secrets")
				.header("Authorization", "Bearer " + tokenAdminA))
			.andExpect(status().isOk())
			.andReturn();
		String secretListBody = secretListRes.getResponse().getContentAsString();
		assertThat(secretListBody).doesNotContain(initialBaeminSecret);
		assertThat(secretListBody).contains("****");

		MvcResult rotateRes = mockMvc.perform(post("/api/v1/admin/webhook-secrets/rotate")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"platformCode":"BAEMIN_SIM"}
					"""))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.platformCode").value("BAEMIN_SIM"))
			.andExpect(jsonPath("$.active").value(true))
			.andExpect(jsonPath("$.rawSecretOnce").isNotEmpty())
			.andReturn();
		JsonNode rotateNode = objectMapper.readTree(rotateRes.getResponse().getContentAsString());
		String rotatedRawSecret = rotateNode.get("rawSecretOnce").asString();
		assertThat(rotatedRawSecret).matches("^[0-9a-f]{64}$");
		assertThat(rotatedRawSecret).isNotEqualTo(initialBaeminSecret);

		// Subsequent GET MUST NOT expose the rotated raw secret
		MvcResult afterRotateList = mockMvc.perform(get("/api/v1/admin/webhook-secrets")
				.header("Authorization", "Bearer " + tokenAdminA))
			.andExpect(status().isOk())
			.andReturn();
		assertThat(afterRotateList.getResponse().getContentAsString()).doesNotContain(rotatedRawSecret);

		// Webhook signed with OLD secret -> 401 Unauthorized; signed with NEW rotated secret -> 202 Accepted!
		String webhookBody = """
			{
			  "eventId": "rot-evt-%s",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "ST-A-%s",
			  "orderNo": "ROT-ORD-1",
			  "orderedAt": "2026-08-20T06:00:00Z",
			  "amounts": {"foodAmount": 25000, "deliveryTip": 3000}
			}
			""".formatted(sufA, sufA);
		long ts = Instant.now().getEpochSecond();
		byte[] bytes = webhookBody.getBytes(StandardCharsets.UTF_8);
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, codeA)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(ts))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, WebhookHmacSigner.sign(initialBaeminSecret, ts, bytes))
				.content(webhookBody))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, codeA)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(ts))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, WebhookHmacSigner.sign(rotatedRawSecret, ts, bytes))
				.content(webhookBody))
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("PROCESSED"));

		// 5. Ops Status + Maintenance Retention Trigger
		mockMvc.perform(get("/api/v1/admin/ops/status")
				.header("Authorization", "Bearer " + tokenAdminA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.revision").isNotEmpty())
			.andExpect(jsonPath("$.activeStoreCount").value(1))
			.andExpect(jsonPath("$.activeUserCount").value(2))
			.andExpect(jsonPath("$.activeWebhookSecretCount").value(1))
			.andExpect(jsonPath("$.pendingVoucherCount").value(1));

		mockMvc.perform(post("/api/v1/admin/maintenance/retention")
				.header("Authorization", "Bearer " + tokenAdminA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.executedAt").isNotEmpty());
	}

	@Test
	void sixConcurrentAdminDeactivationsNeverLockOutTheLastActiveTenantAdmin() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		UUID admin1Id = seedTenant(tenantId, "RACE_ADM_" + suf, "RA-" + suf, "ra1-" + suf + "@brand.test", null, "sec-" + suf, now);
		UUID admin2Id = UUID.randomUUID();
		userRepository.saveAndFlush(new UserEntity(
			admin2Id, tenantId, "ra2-" + suf + "@brand.test",
			passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now
		));

		// 6 threads simultaneously try to disable admin1 (3 threads) and admin2 (3 threads)
		int threads = 6;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		AtomicInteger succeeded = new AtomicInteger(0);
		AtomicInteger blocked = new AtomicInteger(0);

		try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				UUID targetUserId = (i % 2 == 0) ? admin1Id : admin2Id;
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						start.await(10, TimeUnit.SECONDS);
						adminService.updateUser(tenantId, targetUserId, "TENANT_ADMIN", false);
						succeeded.incrementAndGet();
					} catch (IllegalStateException ex) {
						blocked.incrementAndGet();
					} catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			for (Future<?> f : futures) {
				f.get(30, TimeUnit.SECONDS);
			}
		}

		// At least one active TENANT_ADMIN MUST remain enabled after concurrent deactivation storm!
		long activeAdminsRemaining = adminService.listUsers(tenantId).stream()
			.filter(u -> "TENANT_ADMIN".equals(u.role()) && u.enabled())
			.count();
		assertThat(activeAdminsRemaining).isEqualTo(1L);
		assertThat(blocked.get()).isGreaterThanOrEqualTo(3);
	}

	private UUID seedTenant(
		UUID tenantId,
		String tenantCode,
		String storeCode,
		String adminEmail,
		String viewerEmail,
		String baeminSecret,
		Instant now
	) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "관리자 테스트 테넌트", "ACTIVE", now, now));
		UUID adminId = UUID.randomUUID();
		userRepository.saveAndFlush(new UserEntity(
			adminId, tenantId, adminEmail, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now
		));
		if (viewerEmail != null) {
			userRepository.saveAndFlush(new UserEntity(
				UUID.randomUUID(), tenantId, viewerEmail, passwordEncoder.encode("Pass!1234"), "FINANCE_VIEWER", true, now, now
			));
		}
		secretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", baeminSecret, true, now
		));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "테스트매장", "111-11-11111", "ACTIVE", now, now)
		));
		SettlementRuleSpec spec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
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
		return objectMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asString();
	}
}
