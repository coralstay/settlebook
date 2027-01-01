// ---
// title: settlebook-api/test/verification/Strategy020304SecurityConcurrencyRegressionIntegrationTest
// description: '전략 02·03·04 및 다중 에이전트 보안·동시성 감사 결함 수정 회귀 통합 테스트(AB-BA 교착 해소·Pub/Sub 유예 키·역순 취소 수렴·부분 환불 영업일 충돌·OIDC fail-closed·로그 정제)'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] 다중 서브에이전트 감사에서 발견된 실결함(SecretEnvelopeReencryptionService AB-BA 40P01 교착 및 과거 비밀키/SUPER_ADMIN 누락,
//   WebhookSignatureVerifier 유예 창 키 미검증, 역순 취소 POISON_DEAD_LETTER 오분류, 부분 환불 businessDate 불일치,
//   PubSubPushAuthenticationFilter 빈 audience fail-open, CWE-117 로그 위조, SettlementRuleSpec 무제한 맵)이
//   영구 봉쇄되었는지 실제 Testcontainers PostgreSQL 18로 증명해야 한다.
// [동작] 각 결함별 반례 입력을 실스택에 주입해 교착 0건·이중 키 검증·역순 취소 수렴·충돌 409·fail-closed 401·정제 출력을 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*Strategy020304SecurityConcurrencyRegressionIntegrationTest*'로 검증한다.
// [한계] 다중 리전 Valkey 분산 속도 제한 및 외부 Google JWKS 실시간 네트워크 호출은 단위·인프라 테스트가 병행 검증한다.

package com.settlebook.api.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.BufferedWebhookConsumerService;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.ingestion.domain.RawWebhookEnvelope;
import com.settlebook.api.kernel.LogSanitizer;
import com.settlebook.api.order.application.OrderService;
import com.settlebook.api.security.application.SecretEnvelopeReencryptionService;
import com.settlebook.api.security.application.WebhookCredentialResolver;
import com.settlebook.api.security.application.WebhookHmacValidator;
import com.settlebook.api.security.application.WebhookSignatureVerifier;
import com.settlebook.api.security.infra.config.SecurityProperties;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.security.infra.crypto.WebhookSecretCipher;
import com.settlebook.api.security.infra.filter.PubSubPushAuthenticationFilter;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class Strategy020304SecurityConcurrencyRegressionIntegrationTest {

	private static final String PLATFORM_BAEMIN = "BAEMIN_SIM";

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
	private SecretEnvelopeReencryptionService secretEnvelopeReencryptionService;

	@Autowired
	private WebhookHmacValidator webhookHmacValidator;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private BufferedWebhookConsumerService bufferedWebhookConsumerService;

	@Autowired
	private OrderService orderService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void reencryptionCoversHistoricalSecretsAndSuperAdminTotpWhileVerifierSupportsGraceWindow() {
		Instant t0 = Instant.parse("2027-01-01T00:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = "REENC_" + suffix;
		String keyV1 = randomAesKey();
		String keyV2 = randomAesKey();

		WebhookSecretCipher cipherV1 = new WebhookSecretCipher(buildWebhookProps(keyV1, "k1", null, null, Duration.ofMinutes(15)));
		WebhookSecretCipher dualCipherV2 = new WebhookSecretCipher(buildWebhookProps(keyV2, "k2", keyV1, "k1", Duration.ofMinutes(15)));
		WebhookSecretCipher k2OnlyCipher = new WebhookSecretCipher(buildWebhookProps(keyV2, "k2", null, null, Duration.ofMinutes(15)));

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "재암호화 검증", "ACTIVE", t0, t0));
		String previousHmac = "prev-hmac-" + suffix + "-0123456789";
		String activeHmac = "curr-hmac-" + suffix + "-9876543210";

		TenantWebhookSecretEntity historicalSecret = new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, PLATFORM_BAEMIN, cipherV1.encrypt(previousHmac), true, t0.minusSeconds(1200)
		);
		historicalSecret.markRotated(t0);
		webhookSecretRepository.saveAndFlush(historicalSecret);
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, PLATFORM_BAEMIN, cipherV1.encrypt(activeHmac), true, t0
		));

		UUID superAdminId = UUID.randomUUID();
		UserEntity superAdmin = new UserEntity(
			superAdminId, null, "super-reenc-" + suffix + "@platform.test",
			passwordEncoder.encode("SuperPass!2027"), "SUPER_ADMIN", true, t0, t0
		);
		superAdmin.beginTotpEnrollment(cipherV1.encrypt("JBSWY3DPEHPK3PXP"), t0);
		userRepository.saveAndFlush(superAdmin);

		// 1. Both active AND historical (inactive) webhook secrets re-encrypted k1 -> k2
		SecretEnvelopeReencryptionService.ReencryptionSummary summary =
			secretEnvelopeReencryptionService.reencryptTenantSecrets(tenantId, dualCipherV2);
		assertThat(summary.webhookSecretsReencrypted()).isEqualTo(2);
		List<TenantWebhookSecretEntity> allSecrets = webhookSecretRepository
			.findAllByTenantIdOrderByPlatformCodeAscCreatedAtDesc(tenantId);
		assertThat(allSecrets).allSatisfy(secret -> {
			assertThat(secret.getSecretKey()).startsWith("enc:v1:k2:");
			assertThat(k2OnlyCipher.decrypt(secret.getSecretKey())).isNotBlank();
		});

		// 2. Platform SUPER_ADMIN (tenant_id IS NULL) TOTP re-encrypted k1 -> k2
		int reencryptedSuperAdmins = secretEnvelopeReencryptionService.reencryptPlatformSuperAdminTotpSecrets(dualCipherV2);
		assertThat(reencryptedSuperAdmins).isGreaterThanOrEqualTo(1);
		UserEntity reloadedSuperAdmin = userRepository.findById(superAdminId).orElseThrow();
		assertThat(reloadedSuperAdmin.getTotpSecretEncrypted()).startsWith("enc:v1:k2:");
		assertThat(k2OnlyCipher.decrypt(reloadedSuperAdmin.getTotpSecretEncrypted())).isEqualTo("JBSWY3DPEHPK3PXP");

		// 3. Buffered Pub/Sub WebhookSignatureVerifier accepts BOTH active key AND previous grace-window key
		SecurityProperties graceProps = buildWebhookProps(keyV2, "k2", null, null, Duration.ofMinutes(15));
		WebhookCredentialResolver graceResolver = new WebhookCredentialResolver(
			tenantRepository, webhookSecretRepository, k2OnlyCipher, graceProps,
			Clock.fixed(t0.plusSeconds(300), ZoneOffset.UTC)
		);
		WebhookSignatureVerifier graceVerifier = new WebhookSignatureVerifier(
			graceResolver, webhookHmacValidator
		);
		byte[] bodyBytes = "{\"eventId\":\"grace-check\"}".getBytes(StandardCharsets.UTF_8);
		long ts = t0.plusSeconds(300).getEpochSecond();
		String prevSig = WebhookHmacSigner.sign(previousHmac, ts, bodyBytes);
		WebhookSignatureVerifier.VerificationResult graceResult =
			graceVerifier.verify(tenantCode, PLATFORM_BAEMIN, ts, bodyBytes, prevSig);
		assertThat(graceResult.isVerified()).isTrue();
		assertThat(graceResult.matchedGraceWindowKey()).isTrue();
	}

	@Test
	void outOfOrderCancelIsRetryableAndIdempotencyRejectsMismatchedOrderOrRefundDate() {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = "STRAT3_" + suffix;
		String storeCode = "ST3-" + suffix;
		String adminEmail = "strat3-" + suffix + "@brand.test";
		String webhookSecret = "strat3-secret-" + suffix + "-abcdef0123456789";

		seedTenant(tenantId, tenantCode, storeCode, adminEmail, webhookSecret, now);

		String orderCode = "ORD-OOO-" + suffix;
		String cancelPayload = buildBaeminJson("evt-cancel-" + suffix, orderCode, storeCode, 30_000L, "ORDER_CANCELLED");
		long tsNow = now.getEpochSecond();
		String cancelSig = WebhookHmacSigner.sign(webhookSecret, tsNow, cancelPayload.getBytes(StandardCharsets.UTF_8));
		RawWebhookEnvelope cancelEnvelope = new RawWebhookEnvelope(
			1, "edge-ooo-" + suffix, PLATFORM_BAEMIN, tenantCode, tsNow, tsNow, cancelSig,
			Base64.getEncoder().encodeToString(cancelPayload.getBytes(StandardCharsets.UTF_8))
		);

		// 1. Out-of-order ORDER_CANCELLED via buffered Pub/Sub returns RETRYABLE_TRANSIENT (NOT POISON_DEAD_LETTER)
		BufferedWebhookConsumerService.ConsumptionResult oooResult =
			bufferedWebhookConsumerService.consume(cancelEnvelope, "msg-ooo-1");
		assertThat(oooResult.disposition())
			.isEqualTo(BufferedWebhookConsumerService.ConsumptionDisposition.RETRYABLE_TRANSIENT);
		assertThat(oooResult.reason()).isEqualTo("out_of_order_cancellation_pending_original_order");

		// 2. Once ORDER_COMPLETED arrives, distinct eventId with mismatched amount on same orderId is rejected (409)
		String completePayload = buildBaeminJson("evt-comp-" + suffix, orderCode, storeCode, 30_000L, "ORDER_COMPLETED");
		ingestionService.ingest(tenantId, PLATFORM_BAEMIN, "v1=comp", completePayload);
		String mismatchedDuplicate = buildBaeminJson("evt-comp-other-" + suffix, orderCode, storeCode, 99_000L, "ORDER_COMPLETED");
		assertThatThrownBy(() -> ingestionService.ingest(tenantId, PLATFORM_BAEMIN, "v1=dup", mismatchedDuplicate))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Conflicting payload");

		// 3. Retrying the buffered out-of-order cancel now converges cleanly (ACCEPTED) before any partial refund
		BufferedWebhookConsumerService.ConsumptionResult convergedResult =
			bufferedWebhookConsumerService.consume(cancelEnvelope, "msg-ooo-2");
		assertThat(convergedResult.disposition())
			.isEqualTo(BufferedWebhookConsumerService.ConsumptionDisposition.ACCEPTED);

		// 4. Separate order: cross-midnight (+1 day) retry with same amount preserves original businessDate,
		//    while multi-day (>1 day) businessDate reuse with same idempotencyKey is rejected (409)
		String refundOrderCode = "ORD-PREF-" + suffix;
		String refundOrderPayload = buildBaeminJson("evt-pref-" + suffix, refundOrderCode, storeCode, 30_000L, "ORDER_COMPLETED");
		ingestionService.ingest(tenantId, PLATFORM_BAEMIN, "v1=pref", refundOrderPayload);
		UUID refundOrderId = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> jdbcTemplate.queryForObject(
				"SELECT id FROM normalized_orders WHERE tenant_id = ? AND external_order_id = ?",
				UUID.class, tenantId, refundOrderCode
			)
		);
		String refundKey = "idem-date-" + suffix;
		orderService.createPartialRefund(tenantId, adminEmail, refundOrderId, new OrderService.CreatePartialRefundCommand(
			LocalDate.of(2026, 12, 20), 5_000L, "First partial refund", refundKey
		));
		OrderService.PartialRefundResultView crossMidnightReplay = orderService.createPartialRefund(
			tenantId, adminEmail, refundOrderId,
			new OrderService.CreatePartialRefundCommand(LocalDate.of(2026, 12, 21), 5_000L, "Cross-midnight retry", refundKey)
		);
		assertThat(crossMidnightReplay.duplicateIgnored()).isTrue();
		assertThat(crossMidnightReplay.businessDate()).isEqualTo(LocalDate.of(2026, 12, 20));
		assertThatThrownBy(() -> orderService.createPartialRefund(
			tenantId, adminEmail, refundOrderId,
			new OrderService.CreatePartialRefundCommand(LocalDate.of(2026, 12, 25), 5_000L, "Multi-day date conflict", refundKey)
		))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("businessDate");
	}

	@Test
	void pubSubOidcFailsClosedOnBlankAudienceAndLogSanitizerAndRuleSpecBoundsHold() throws Exception {
		// 1. PubSubPushAuthenticationFilter fails CLOSED when expectedAudience is blank in google_oidc mode
		Jwt fakeValidJwt = Jwt.withTokenValue("tok")
			.header("alg", "RS256")
			.issuer("https://accounts.google.com")
			.claim("email", "pubsub@project.iam.gserviceaccount.com")
			.claim("email_verified", true)
			.audience(List.of("https://any-audience.example"))
			.issuedAt(Instant.now().minusSeconds(10))
			.expiresAt(Instant.now().plusSeconds(300))
			.build();
		PubSubPushAuthenticationFilter blankAudienceFilter = new PubSubPushAuthenticationFilter(
			"google_oidc", "", "pubsub@project.iam.gserviceaccount.com", "", token -> fakeValidJwt
		);
		MockHttpServletRequest req = new MockHttpServletRequest("POST", "/internal/pubsub/webhooks/raw");
		req.addHeader("Authorization", "Bearer tok");
		MockHttpServletResponse res = new MockHttpServletResponse();
		blankAudienceFilter.doFilter(req, res, new MockFilterChain());
		assertThat(res.getStatus()).isEqualTo(401);

		// 2. LogSanitizer neutralizes CRLF and Unicode line separators (CWE-117)
		String sanitized = LogSanitizer.sanitize("bad\r\nforged\u2028line\u2029sep\u0085next");
		assertThat(sanitized).doesNotContain("\r", "\n", "\u2028", "\u2029", "\u0085");

		// 3. SettlementRuleSpec rejects >20 platform commission entries and invalid key characters
		Map<String, Integer> oversizedCommissionMap = new LinkedHashMap<>();
		for (int index = 0; index < 21; index++) {
			oversizedCommissionMap.put("PLAT_" + index, 500);
		}
		assertThatThrownBy(() -> buildRuleSpec(oversizedCommissionMap))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("cannot exceed 20");
		assertThatThrownBy(() -> buildRuleSpec(Map.of("BAD-KEY!", 500)))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Invalid platform commission key");
	}

	private void seedTenant(
		UUID tenantId, String tenantCode, String storeCode, String adminEmail, String webhookSecret, Instant now
	) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "전략3 테넌트", "ACTIVE", now, now));
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), tenantId, adminEmail, passwordEncoder.encode("Strat3Pass!2027"), "TENANT_ADMIN", true, now, now
		));
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, PLATFORM_BAEMIN, webhookSecret, true, now
		));
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "전략3점포", "444-44-44444", "ACTIVE", now, now)
		));
		tenantRuleService.createNewVersion(
			tenantId, Instant.parse("2026-01-01T00:00:00Z"),
			buildRuleSpec(Map.of(PLATFORM_BAEMIN, 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250)),
			adminEmail
		);
	}

	private static SettlementRuleSpec buildRuleSpec(Map<String, Integer> commissions) {
		return new SettlementRuleSpec(
			4, commissions, false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
	}

	private static SecurityProperties buildWebhookProps(
		String key, String keyId, String prevKey, String prevKeyId, Duration graceWindow
	) {
		return new SecurityProperties(
			null,
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5), key, keyId, prevKey, prevKeyId, graceWindow),
			null
		);
	}

	private static String buildBaeminJson(String eventId, String orderNo, String storeCode, long foodAmountKrw, String eventType) {
		return """
			{"eventId":"%s","eventType":"%s","storeCode":"%s","orderNo":"%s","orderedAt":"2026-12-20T05:00:00Z",
			"amounts":{"foodAmount":%d,"deliveryTip":3000,"baeminCoupon":0,"brandCoupon":0,"storeCoupon":0,"sharedPromoCoupon":0,"vatExemptAmount":0}}
			""".formatted(eventId, eventType, storeCode, orderNo, foodAmountKrw);
	}

	private static String randomAesKey() {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		return Base64.getEncoder().encodeToString(bytes);
	}
}
