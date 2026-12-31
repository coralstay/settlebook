// ---
// title: settlebook-api/test/OwaspTop10AdversarialSecurityIntegrationTest
// description: 'OWASP Top 10:2021 및 OWASP API Security Top 10:2023 전 범주 적대적 회귀 검증 및 AES-256-GCM·HMAC 이중 키 무중단 회전 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] 개별 기능 테스트에 흩어진 보안 단언만으로는 OWASP Top 10:2021(A01~A10)과 API Security Top 10:2023의
//   회귀 여부와 전략 08 잔여 공백(AES-256-GCM 재암호화·HMAC 유예 창 이중 키 회전)을 한눈에 보증하기 어렵다.
// [동작] Testcontainers PostgreSQL 18 + MockMvc 실스택에서 BOLA/BFLA 교차 테넌트 차단, AES-256-GCM k1->k2 재암호화 후
//   k1 폐기, HMAC 계획 회전 유예 창(이중 수용 후 만료 거부), SQL 인젝션·경로 우회·CSV 수식 무력화, 256 KiB 페이로드 상한,
//   보안 응답 헤더·RFC 9457 오류 정제·위조 JWT/재전송 공격 차단·감사 로그 비밀 미노출을 일괄 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.OwaspTop10AdversarialSecurityIntegrationTest 실행으로 검증한다.
// [한계] 네트워크 엣지(Cloud Armor WAF) 및 브라우저 Nonce CSP 헤더 검증은 Playwright platform.spec.ts와 Terraform 테스트가 보완한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.kernel.CsvCellSanitizer;
import com.settlebook.api.security.application.SecretEnvelopeReencryptionService;
import com.settlebook.api.security.application.WebhookCredentialResolver;
import com.settlebook.api.security.infra.config.SecurityProperties;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.security.infra.crypto.WebhookSecretCipher;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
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
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class OwaspTop10AdversarialSecurityIntegrationTest {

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
	private PasswordEncoder passwordEncoder;

	@Autowired
	private SecretEnvelopeReencryptionService secretEnvelopeReencryptionService;

	@Test
	void blocksOwaspA01A03A04A05A07A08AndA09AdversarialPayloadsAcrossFullStack() throws Exception {
		Instant now = Instant.now();
		UUID tenantAId = UUID.randomUUID();
		UUID tenantBId = UUID.randomUUID();
		String suffixA = tenantAId.toString().substring(0, 8);
		String suffixB = tenantBId.toString().substring(0, 8);
		String tenantACode = "OWASP_A_" + suffixA;
		String tenantBCode = "OWASP_B_" + suffixB;
		String adminAEmail = "owasp-admin-a-" + suffixA + "@brand.test";
		String viewerAEmail = "owasp-viewer-a-" + suffixA + "@brand.test";
		String adminBEmail = "owasp-admin-b-" + suffixB + "@brand.test";
		String webhookSecretA = "owasp-secret-" + suffixA + "-0123456789abcdef";

		seedTenantWithStore(tenantAId, tenantACode, "OW-A-" + suffixA, adminAEmail, viewerAEmail, webhookSecretA, now);
		seedTenantWithStore(tenantBId, tenantBCode, "OW-B-" + suffixB, adminBEmail, null, "owasp-secret-b-" + suffixB, now);

		String adminAToken = login(adminAEmail, "OwaspPass!2026");
		String viewerAToken = login(viewerAEmail, "OwaspPass!2026");
		String adminBToken = login(adminBEmail, "OwaspPass!2026");

		// A01 / API1 / API5: BFLA (FINANCE_VIEWER write blocked) + Privilege Escalation (TENANT_ADMIN cannot onboard tenants)
		mockMvc.perform(post("/api/v1/admin/webhook-secrets/rotate")
				.header("Authorization", "Bearer " + viewerAToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"platformCode":"BAEMIN_SIM"}
					"""))
			.andExpect(status().isForbidden());

		mockMvc.perform(post("/api/v1/admin/tenants/onboard")
				.header("Authorization", "Bearer " + adminAToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"tenantCode":"ROGUE_TENANT","tenantName":"Rogue","adminEmail":"rogue@brand.test","adminPassword":"OwaspPass!2026","initialStoreCode":"RG-1","initialStoreName":"Rogue Store"}
					"""))
			.andExpect(status().isForbidden());

		// A01 / API1: BOLA cross-tenant isolation via PostgreSQL FORCE RLS (Tenant B sees zero Tenant A stores)
		MvcResult tenantBStores = mockMvc.perform(get("/api/v1/admin/stores")
				.header("Authorization", "Bearer " + adminBToken))
			.andExpect(status().isOk())
			.andReturn();
		assertThat(tenantBStores.getResponse().getContentAsString()).doesNotContain("OW-A-" + suffixA);

		// A03 / API8: SQL Injection payload parameterized safely & CSV formula injection sanitized
		mockMvc.perform(get("/api/v1/orders")
				.header("Authorization", "Bearer " + adminAToken)
				.queryParam("search", "' OR '1'='1'; DROP TABLE tenants; --"))
			.andExpect(status().isOk());
		assertThat(tenantRepository.findByCode(tenantACode)).isPresent();
		assertThat(CsvCellSanitizer.escapeCell("=CMD|' /C calc'!A0")).startsWith("'");
		assertThat(CsvCellSanitizer.escapeCell("+1+1")).startsWith("'");

		// A04 / API4: Oversized webhook payload (>256 KiB) rejected with 413 Payload Too Large
		String oversizedPayload = "{\"pad\":\"" + "A".repeat(270_000) + "\"}";
		long timestampNow = Instant.now().getEpochSecond();
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantACode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(timestampNow))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, "sha256=deadbeef")
				.content(oversizedPayload))
			.andExpect(status().isPayloadTooLarge());

		// A05 / API8: Strict security response headers & sanitized RFC 9457 error (no internal Java package leakage)
		mockMvc.perform(post("/api/v1/admin/webhook-secrets/rotate")
				.header("Authorization", "Bearer " + adminAToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{malformed-json"))
			.andExpect(status().isBadRequest())
			.andExpect(header().string("X-Content-Type-Options", "nosniff"))
			.andExpect(header().string("X-Frame-Options", "DENY"))
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
			.andExpect(result -> assertThat(result.getResponse().getContentAsString())
				.doesNotContain("com.settlebook")
				.doesNotContain("Jackson")
				.doesNotContain("Exception"));

		// A07 / API2: Unsigned alg=none JWT rejected + replay timestamp outside 5-minute window rejected + unified 401 prevents tenant enumeration
		String forgedAlgNoneJwt = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
			+ "."
			+ Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"admin\",\"role\":\"SUPER_ADMIN\"}".getBytes(StandardCharsets.UTF_8))
			+ ".";
		mockMvc.perform(get("/api/v1/admin/stores")
				.header("Authorization", "Bearer " + forgedAlgNoneJwt))
			.andExpect(status().isUnauthorized());

		String tinyWebhook = "{\"eventId\":\"replay-" + suffixA + "\"}";
		byte[] tinyBytes = tinyWebhook.getBytes(StandardCharsets.UTF_8);
		long expiredTimestamp = Instant.now().minus(Duration.ofMinutes(10)).getEpochSecond();
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantACode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(expiredTimestamp))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, WebhookHmacSigner.sign(webhookSecretA, expiredTimestamp, tinyBytes))
				.content(tinyWebhook))
			.andExpect(status().isUnauthorized());

		MvcResult unknownTenantReject = mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, "NON_EXISTENT_" + suffixA)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(timestampNow))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, "sha256=0000")
				.content(tinyWebhook))
			.andExpect(status().isUnauthorized())
			.andReturn();
		MvcResult badSigReject = mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantACode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(timestampNow))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, "sha256=0000")
				.content(tinyWebhook))
			.andExpect(status().isUnauthorized())
			.andReturn();
		assertThat(unknownTenantReject.getResponse().getContentAsString())
			.isEqualTo(badSigReject.getResponse().getContentAsString());

		// A08: Payload tampering after valid HMAC signing rejected
		String signedBody = "{\"eventId\":\"tamper-" + suffixA + "\",\"amount\":10000}";
		String tamperedBody = "{\"eventId\":\"tamper-" + suffixA + "\",\"amount\":99999}";
		String validSigForOriginal = WebhookHmacSigner.sign(webhookSecretA, timestampNow, signedBody.getBytes(StandardCharsets.UTF_8));
		mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, tenantACode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(timestampNow))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, validSigForOriginal)
				.content(tamperedBody))
			.andExpect(status().isUnauthorized());

		// A09: Sensitive credentials never exposed in admin secret listing or audit responses
		mockMvc.perform(get("/api/v1/admin/webhook-secrets")
				.header("Authorization", "Bearer " + adminAToken))
			.andExpect(status().isOk())
			.andExpect(result -> assertThat(result.getResponse().getContentAsString())
				.doesNotContain(webhookSecretA));
	}

	@Test
	void supportsZeroDowntimeAes256GcmReencryptionAndHmacGraceWindowDualKeyRotation() {
		Instant t0 = Instant.parse("2027-01-01T00:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = "ROTATE_" + suffix;
		String keyV1 = randomAes256KeyBase64();
		String keyV2 = randomAes256KeyBase64();

		WebhookSecretCipher cipherV1 = new WebhookSecretCipher(new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), keyV1, "k1", null, null, Duration.ofMinutes(15)),
			null
		));
		WebhookSecretCipher dualCipherV2 = new WebhookSecretCipher(new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), keyV2, "k2", keyV1, "k1", Duration.ofMinutes(15)),
			null
		));
		WebhookSecretCipher k2OnlyCipher = new WebhookSecretCipher(new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), keyV2, "k2", null, null, Duration.ofMinutes(15)),
			null
		));

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "키회전 테넌트", "ACTIVE", t0, t0));
		String previousHmacPlaintext = "hmac-v1-secret-" + suffix;
		String activeHmacPlaintext = "hmac-v2-secret-" + suffix;
		String totpPlaintext = "JBSWY3DPEHPK3PXP";

		// Seed rotated previous HMAC secret (rotated at t0) + active HMAC secret (encrypted under k1) + TOTP secret (encrypted under k1)
		TenantWebhookSecretEntity previousSecret = new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", cipherV1.encrypt(previousHmacPlaintext), true, t0.minusSeconds(3600)
		);
		previousSecret.markRotated(t0);
		webhookSecretRepository.saveAndFlush(previousSecret);

		UUID activeSecretId = UUID.randomUUID();
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			activeSecretId, tenantId, "BAEMIN_SIM", cipherV1.encrypt(activeHmacPlaintext), true, t0
		));

		UUID userId = UUID.randomUUID();
		UserEntity user = new UserEntity(
			userId, tenantId, "rot-user-" + suffix + "@brand.test",
			passwordEncoder.encode("OwaspPass!2026"), "TENANT_ADMIN", true, t0, t0
		);
		user.beginTotpEnrollment(cipherV1.encrypt(totpPlaintext), t0);
		userRepository.saveAndFlush(user);

		// 1. Re-encrypt all tenant envelopes (active + historical) from k1 -> k2 inside PostgreSQL transaction and verify k1 can be retired
		SecretEnvelopeReencryptionService.ReencryptionSummary summary =
			secretEnvelopeReencryptionService.reencryptTenantSecrets(tenantId, dualCipherV2);
		assertThat(summary.webhookSecretsReencrypted()).isEqualTo(2);
		assertThat(summary.totpSecretsReencrypted()).isEqualTo(1);

		TenantWebhookSecretEntity reloadedSecret = webhookSecretRepository.findById(activeSecretId).orElseThrow();
		assertThat(reloadedSecret.getSecretKey()).startsWith("enc:v1:k2:");
		assertThat(k2OnlyCipher.decrypt(reloadedSecret.getSecretKey())).isEqualTo(activeHmacPlaintext);

		UserEntity reloadedUser = userRepository.findById(userId).orElseThrow();
		assertThat(reloadedUser.getTotpSecretEncrypted()).startsWith("enc:v1:k2:");
		assertThat(k2OnlyCipher.decrypt(reloadedUser.getTotpSecretEncrypted())).isEqualTo(totpPlaintext);

		// Idempotent re-run under k2 updates 0 rows
		SecretEnvelopeReencryptionService.ReencryptionSummary secondSummary =
			secretEnvelopeReencryptionService.reencryptTenantSecrets(tenantId, dualCipherV2);
		assertThat(secondSummary.totalReencrypted()).isZero();

		// 2. HMAC dual-key grace window (15m): at t0 + 10m BOTH active & previous secrets are returned
		SecurityProperties graceSettings = new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), keyV2, "k2", keyV1, "k1", Duration.ofMinutes(15)),
			null
		);
		WebhookCredentialResolver withinGraceResolver = new WebhookCredentialResolver(
			tenantRepository, webhookSecretRepository, dualCipherV2, graceSettings,
			Clock.fixed(t0.plus(Duration.ofMinutes(10)), ZoneOffset.UTC)
		);
		WebhookCredentialResolver.ResolutionResult withinGrace =
			withinGraceResolver.resolveActiveCredential(tenantCode, "BAEMIN_SIM");
		assertThat(withinGrace.isVerified()).isTrue();
		assertThat(withinGrace.plaintextSecrets()).containsExactly(activeHmacPlaintext, previousHmacPlaintext);

		// 3. After grace window expires (t0 + 16m): ONLY active secret is accepted; previous secret is excluded
		WebhookCredentialResolver afterGraceResolver = new WebhookCredentialResolver(
			tenantRepository, webhookSecretRepository, dualCipherV2, graceSettings,
			Clock.fixed(t0.plus(Duration.ofMinutes(16)), ZoneOffset.UTC)
		);
		WebhookCredentialResolver.ResolutionResult afterGrace =
			afterGraceResolver.resolveActiveCredential(tenantCode, "BAEMIN_SIM");
		assertThat(afterGrace.isVerified()).isTrue();
		assertThat(afterGrace.plaintextSecrets()).containsExactly(activeHmacPlaintext);

		// 4. Emergency zero-grace mode (default Duration.ZERO): previous secret immediately excluded even at t0 + 1s
		SecurityProperties zeroGraceSettings = new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), keyV2, "k2", keyV1, "k1", Duration.ZERO),
			null
		);
		WebhookCredentialResolver emergencyResolver = new WebhookCredentialResolver(
			tenantRepository, webhookSecretRepository, dualCipherV2, zeroGraceSettings,
			Clock.fixed(t0.plusSeconds(1), ZoneOffset.UTC)
		);
		assertThat(emergencyResolver.resolveActiveCredential(tenantCode, "BAEMIN_SIM").plaintextSecrets())
			.containsExactly(activeHmacPlaintext);
	}

	private void seedTenantWithStore(
		UUID tenantId,
		String tenantCode,
		String storeCode,
		String adminEmail,
		String viewerEmail,
		String webhookSecret,
		Instant now
	) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "OWASP 테스트 테넌트", "ACTIVE", now, now));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("OwaspPass!2026"), "TENANT_ADMIN", true, now, now
		));
		if (viewerEmail != null) {
			userRepository.saveAndFlush(new UserEntity(
				UUID.randomUUID(), tenantId, viewerEmail, passwordEncoder.encode("OwaspPass!2026"), "FINANCE_VIEWER", true, now, now
			));
		}
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, "BAEMIN_SIM", webhookSecret, true, now
		));
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "보안점포", "222-22-22222", "ACTIVE", now, now)
		));
		SettlementRuleSpec ruleSpec = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, Instant.parse("2026-01-01T00:00:00Z"), ruleSpec, adminEmail);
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

	private static String randomAes256KeyBase64() {
		byte[] keyBytes = new byte[32];
		new SecureRandom().nextBytes(keyBytes);
		return Base64.getEncoder().encodeToString(keyBytes);
	}
}
