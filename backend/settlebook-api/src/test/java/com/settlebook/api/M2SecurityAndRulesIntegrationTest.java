// ---
// title: settlebook-api/test/M2SecurityAndRulesIntegrationTest
// description: 'RS256 로그인·리프레시 회전 재사용 폐기·역할 기반 규칙 버전 관리·웹훅 HMAC 검증 M2 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 리프레시 토큰 회전 및 재사용 시 세션 패밀리 전체 폐기, 역할 기반 접근 제어(TENANT_ADMIN vs FINANCE_VIEWER),
//   시점별 정산 규칙 버전 소급 적용·복식부기 영속성, 웹훅 HMAC 서명·타임스탬프 허용 창 차단을 실제 DB에서 검증한다.
// [동작] 준비: Testcontainers PostgreSQL 17에 테넌트·매장·역할별 사용자·웹훅 비밀 키 시드 →
//   실행: login→refresh→구 쿠키 재사용→신 쿠키 재검증, v1/v2 규칙 발행·권한 거부·11/12월 미리보기·원장 저장, 위조/만료/정상 웹훅 호출 →
//   단언: 재사용 401 및 패밀리 무효화, 뷰어 403·시점별 수수료(2,040/2,940원) 및 트리거 통과, 불량 웹훅 401·정상 202 PROCESSED 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 로그아웃 엔드포인트(/api/v1/auth/logout), 만료된 액세스·리프레시 토큰 경계,
//   그리고 쿠팡이츠(COUPANG_EATS_SIM) 웹훅 HMAC 검증 경로는 이 파일에서 별도 검증하지 않는다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.ledger.LedgerEntryEntity;
import com.settlebook.api.domain.ledger.LedgerEntryId;
import com.settlebook.api.domain.ledger.LedgerEntryRepository;
import com.settlebook.api.domain.ledger.LedgerLineEntity;
import com.settlebook.api.domain.ledger.LedgerLineId;
import com.settlebook.api.domain.ledger.LedgerLineRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.domain.engine.SettlementCalculationResult;
import com.settlebook.api.settlement.domain.engine.SettlementOrderInput;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

/**
 * M2 Security, RBAC, Versioned Rule Engine, and Webhook HMAC Integration Tests on PostgreSQL 17.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class M2SecurityAndRulesIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private TenantWebhookSecretRepository webhookSecretRepository;

	@Autowired
	private LedgerEntryRepository ledgerEntryRepository;

	@Autowired
	private LedgerLineRepository ledgerLineRepository;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Test
	void loginRefreshRotationAndReuseDetectionRevokesEntireSessionFamily() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String email = "admin-" + suffix + "@brand.test";

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "AUTH_" + suffix, "Auth Brand", "ACTIVE", now, now));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(),
			tenantId,
			email,
			passwordEncoder.encode("StrongPass!123"),
			"TENANT_ADMIN",
			true,
			now,
			now
		));

		// 1. Login -> receives RS256 access token + HttpOnly refresh cookie + RFC 9111 Cache-Control: no-store
		MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"StrongPass!123"}
					""".formatted(email)))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
			.andExpect(jsonPath("$.accessToken").isNotEmpty())
			.andExpect(jsonPath("$.role").value("TENANT_ADMIN"))
			.andReturn();

		Cookie refreshCookie1 = extractRefreshCookie(loginResult);
		assertThat(refreshCookie1).isNotNull();
		assertThat(refreshCookie1.isHttpOnly()).isTrue();

		// 2. Refresh with cookie1 -> rotates to cookie2
		MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
				.cookie(refreshCookie1))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accessToken").isNotEmpty())
			.andReturn();

		Cookie refreshCookie2 = extractRefreshCookie(refreshResult);
		assertThat(refreshCookie2).isNotNull();
		assertThat(refreshCookie2.getValue()).isNotEqualTo(refreshCookie1.getValue());

		// 3. Replay already-rotated cookie1 -> reuse detected -> 401 RFC 9457 ProblemDetail AND revokes entire family
		mockMvc.perform(post("/api/v1/auth/refresh")
				.cookie(refreshCookie1))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.type").value("https://settlebook.dev/problems/authentication-failed"))
			.andExpect(jsonPath("$.title").value("Authentication Failed"));

		// 4. Previously valid cookie2 must now ALSO fail because family was revoked
		mockMvc.perform(post("/api/v1/auth/refresh")
				.cookie(refreshCookie2))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void rbacVersionedRuleReplayAndBalancedLedgerPersistenceUnderRls() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		UUID storeId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String adminEmail = "tenant-admin-" + suffix + "@brand.test";
		String viewerEmail = "finance-viewer-" + suffix + "@brand.test";

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "RULE_" + suffix, "Rule Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(storeId, tenantId, "R-001", "Gangnam Main", "666-66-66666", "ACTIVE", now, now)
		));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("Pass!1234"), "TENANT_ADMIN", true, now, now
		));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, viewerEmail, passwordEncoder.encode("Pass!1234"), "FINANCE_VIEWER", true, now, now
		));

		String adminToken = loginAndGetAccessToken(adminEmail, "Pass!1234");
		String viewerToken = loginAndGetAccessToken(viewerEmail, "Pass!1234");

		// 1. TENANT_ADMIN publishes Rule v1 (effective 2026-11-01, 6.8% Baemin fee) -> 201 Created + RFC 9110 Location & ETag
		SettlementRuleSpec v1Spec = buildRuleSpec(680, 300);
		mockMvc.perform(post("/api/v1/rules")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"effectiveFrom", "2026-11-01T00:00:00Z",
					"ruleSpec", v1Spec
				))))
			.andExpect(status().isCreated())
			.andExpect(header().string("Location", "/api/v1/rules?version=1"))
			.andExpect(header().exists("ETag"))
			.andExpect(jsonPath("$.version").value(1));

		// 2. TENANT_ADMIN publishes Rule v2 (effective 2026-12-01, 9.8% Baemin fee)
		SettlementRuleSpec v2Spec = buildRuleSpec(980, 350);
		mockMvc.perform(post("/api/v1/rules")
				.header("Authorization", "Bearer " + adminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"effectiveFrom", "2026-12-01T00:00:00Z",
					"ruleSpec", v2Spec
				))))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.version").value(2));

		// 3. FINANCE_VIEWER cannot create rules -> 403 Forbidden
		mockMvc.perform(post("/api/v1/rules")
				.header("Authorization", "Bearer " + viewerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"effectiveFrom", "2027-01-01T00:00:00Z",
					"ruleSpec", v2Spec
				))))
			.andExpect(status().isForbidden());

		// 4. FINANCE_VIEWER can list versions under RLS -> sees v2 and v1, and RFC 9110 If-None-Match yields 304 Not Modified
		MvcResult rulesListRes = mockMvc.perform(get("/api/v1/rules")
				.header("Authorization", "Bearer " + viewerToken))
			.andExpect(status().isOk())
			.andExpect(header().exists("ETag"))
			.andExpect(jsonPath("$.length()").value(2))
			.andExpect(jsonPath("$[0].version").value(2))
			.andExpect(jsonPath("$[1].version").value(1))
			.andReturn();
		String rulesEtag = rulesListRes.getResponse().getHeader("ETag");
		mockMvc.perform(get("/api/v1/rules")
				.header("Authorization", "Bearer " + viewerToken)
				.header("If-None-Match", rulesEtag))
			.andExpect(status().isNotModified());

		// 5. Historical preview for Nov 15 order resolves Rule v1 (6.8% -> 2,040 KRW)
		SettlementOrderInput novOrder = new SettlementOrderInput(
			"BAEMIN_SIM", "ORD-NOV-1", Instant.parse("2026-11-15T06:00:00Z"),
			30_000L, 3_000L, 0L, 0L, 0L, 0L, 0L, 0L
		);
		mockMvc.perform(post("/api/v1/rules/preview")
				.header("Authorization", "Bearer " + viewerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("sampleOrder", novOrder))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.ruleVersion").value(1))
			.andExpect(jsonPath("$.platformFeeKrw").value(2040));

		// 6. Current preview for Dec 13 order resolves Rule v2 (9.8% -> 2,940 KRW)
		SettlementOrderInput decOrder = new SettlementOrderInput(
			"BAEMIN_SIM", "ORD-DEC-1", Instant.parse("2026-12-13T06:00:00Z"),
			30_000L, 3_000L, 0L, 0L, 0L, 0L, 0L, 0L
		);
		MvcResult decPreview = mockMvc.perform(post("/api/v1/rules/preview")
				.header("Authorization", "Bearer " + viewerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("sampleOrder", decOrder))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.ruleVersion").value(2))
			.andExpect(jsonPath("$.platformFeeKrw").value(2940))
			.andReturn();

		// 7. Persist engine-generated LedgerDraft into PostgreSQL 17 -> must pass deferred double-entry trigger & RLS
		SettlementCalculationResult calcResult = objectMapper.readValue(
			decPreview.getResponse().getContentAsString(),
			SettlementCalculationResult.class
		);
		var draft = calcResult.ledgerDraft();
		UUID entryId = UUID.randomUUID();
		tenantTx.runAsTenant(tenantId, () -> {
			ledgerEntryRepository.saveAndFlush(new LedgerEntryEntity(
				new LedgerEntryId(entryId, draft.businessDate()),
				tenantId,
				storeId,
				null,
				calcResult.ruleVersion(),
				draft.entryType().name(),
				null,
				"idem-m2-" + suffix,
				draft.totalDebitKrw(),
				draft.totalCreditKrw(),
				draft.description(),
				now
			));
			for (var line : draft.lines()) {
				ledgerLineRepository.saveAndFlush(new LedgerLineEntity(
					new LedgerLineId(UUID.randomUUID(), draft.businessDate()),
					tenantId,
					entryId,
					line.lineNo(),
					line.entrySide().name(),
					line.accountCode(),
					line.accountName(),
					line.amountKrw(),
					line.memo(),
					now
				));
			}
		});
	}

	@Autowired
	private com.settlebook.api.settlement.application.TenantRuleService tenantRuleService;

	@Test
	void webhookChainRejectsForgedOrExpiredRequestsAndAcceptsValidHmac() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String tenantCode = "WH_" + tenantId.toString().substring(0, 8);
		String secret = "super-secret-baemin-hmac-key-2026";

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "Webhook Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, "WH-001", "Webhook Store", "777-77-77777", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(tenantId, now.minusSeconds(3600), buildRuleSpec(680, 300), "seed@brand.test");
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", secret, true, now
		));

		String payload = """
			{
			  "eventId": "evt-9001",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "WH-001",
			  "orderNo": "BM-9001",
			  "orderedAt": "%s",
			  "amounts": {
			    "foodAmount": 28000,
			    "deliveryTip": 3000,
			    "baeminCoupon": 0,
			    "brandCoupon": 0,
			    "storeCoupon": 0,
			    "sharedPromoCoupon": 0,
			    "vatExemptAmount": 0
			  }
			}
			""".formatted(now.toString()).trim();
		byte[] bodyBytes = payload.getBytes(StandardCharsets.UTF_8);
		long validTs = now.getEpochSecond();
		String validSig = WebhookHmacSigner.sign(secret, validTs, bodyBytes);

		// 1. Missing headers -> 401
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.content(payload))
			.andExpect(status().isUnauthorized());

		// 2. Tampered body with original signature -> 401
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantCode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(validTs))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, validSig)
				.content(payload.replace("28000", "999999")))
			.andExpect(status().isUnauthorized());

		// 3. Expired timestamp (6 minutes old) even with valid signature -> 401
		long expiredTs = now.minusSeconds(360).getEpochSecond();
		String expiredSig = WebhookHmacSigner.sign(secret, expiredTs, bodyBytes);
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantCode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(expiredTs))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, expiredSig)
				.content(payload))
			.andExpect(status().isUnauthorized());

		// 4. Valid HMAC + fresh timestamp -> 202 Accepted & persisted into ledger/outbox
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantCode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(validTs))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, validSig)
				.content(payload))
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("PROCESSED"))
			.andExpect(jsonPath("$.tenantId").value(tenantId.toString()))
			.andExpect(jsonPath("$.platformCode").value("BAEMIN_SIM"))
			.andExpect(jsonPath("$.externalEventId").value("evt-9001"));
	}

	private String loginAndGetAccessToken(String email, String password) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode tree = objectMapper.readTree(result.getResponse().getContentAsString());
		return tree.get("accessToken").asText();
	}

	private Cookie extractRefreshCookie(MvcResult result) {
		List<String> setCookies = result.getResponse().getHeaders("Set-Cookie");
		for (String header : setCookies) {
			if (header.startsWith("settlebook_refresh_token=")) {
				String value = header.substring("settlebook_refresh_token=".length()).split(";", 2)[0];
				Cookie cookie = new Cookie("settlebook_refresh_token", value);
				cookie.setHttpOnly(header.toLowerCase().contains("httponly"));
				return cookie;
			}
		}
		return null;
	}

	private SettlementRuleSpec buildRuleSpec(int baeminCommissionBps, int flatRoyaltyBps) {
		return new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", baeminCommissionBps, "COUPANG_EATS_SIM", 980),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(
				SettlementRuleSpec.RoyaltyType.FLAT_RATE,
				flatRoyaltyBps,
				0L,
				true,
				List.of(),
				0
			),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}
}
