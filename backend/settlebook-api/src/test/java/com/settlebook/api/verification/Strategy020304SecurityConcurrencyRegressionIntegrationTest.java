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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.TestcontainersConfiguration;
import com.settlebook.api.admin.application.TenantComplianceService;
import com.settlebook.api.admin.application.TenantUiProfileService;
import com.settlebook.api.config.GlobalExceptionHandler;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.experiment.api.CachingLabController;
import com.settlebook.api.experiment.application.CachingLabService;
import com.settlebook.api.experiment.application.CachingLabViews;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.domain.FeatureDisabledException;
import com.settlebook.api.feature.infra.FeatureProperties;
import com.settlebook.api.feature.infra.OpenFeatureConfig;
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
import com.settlebook.api.tenancy.domain.TenantContext;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class Strategy020304SecurityConcurrencyRegressionIntegrationTest {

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
	private SecretEnvelopeReencryptionService secretEnvelopeReencryptionService;

	@Autowired
	private TenantComplianceService tenantComplianceService;

	@Autowired
	private TenantUiProfileService tenantUiProfileService;

	@Autowired
	private CachingLabService cachingLabService;

	@Autowired
	private FeatureFlagService featureFlagService;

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
	void reencryptionCoversHistoricalSecretsSkipsRetiredKeyLogsSuperAdminAuditAndSupportsGraceWindow() {
		Instant t0 = Instant.parse("2027-01-01T00:00:00Z");
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = "REENC_" + suffix;
		String keyV0 = randomAesKey();
		String keyV1 = randomAesKey();
		String keyV2 = randomAesKey();

		WebhookSecretCipher cipherV0 = new WebhookSecretCipher(buildWebhookProps(keyV0, "k0", null, null, Duration.ofMinutes(15)));
		WebhookSecretCipher cipherV1 = new WebhookSecretCipher(buildWebhookProps(keyV1, "k1", null, null, Duration.ofMinutes(15)));
		WebhookSecretCipher dualCipherV2 = new WebhookSecretCipher(buildWebhookProps(keyV2, "k2", keyV1, "k1", Duration.ofMinutes(15)));
		WebhookSecretCipher k2OnlyCipher = new WebhookSecretCipher(buildWebhookProps(keyV2, "k2", null, null, Duration.ofMinutes(15)));

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "재암호화 검증", "ACTIVE", t0, t0));
		String retiredHmac = "retired-k0-" + suffix + "-aaaaaaaaaa";
		String previousHmac = "prev-hmac-" + suffix + "-0123456789";
		String activeHmac = "curr-hmac-" + suffix + "-9876543210";

		// Historical inactive secret encrypted under ALREADY-RETIRED k0 (not present in dualCipherV2)
		TenantWebhookSecretEntity retiredHistoricalSecret = new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, PLATFORM_BAEMIN, cipherV0.encrypt(retiredHmac), true, t0.minusSeconds(3600)
		);
		retiredHistoricalSecret.markRotated(t0.minusSeconds(1800));
		webhookSecretRepository.saveAndFlush(retiredHistoricalSecret);

		// Historical inactive secret encrypted under previous key k1
		TenantWebhookSecretEntity historicalSecret = new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, PLATFORM_BAEMIN, cipherV1.encrypt(previousHmac), true, t0.minusSeconds(1200)
		);
		historicalSecret.markRotated(t0);
		webhookSecretRepository.saveAndFlush(historicalSecret);

		// Active secret encrypted under k1
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, PLATFORM_BAEMIN, cipherV1.encrypt(activeHmac), true, t0
		));

		// Tenant user with TOTP secret encrypted under k1
		UUID tenantAdminId = UUID.randomUUID();
		UserEntity tenantAdmin = new UserEntity(
			tenantAdminId, tenantId, "admin-reenc-" + suffix + "@brand.test",
			passwordEncoder.encode("AdminPass!2027"), "TENANT_ADMIN", true, t0, t0
		);
		tenantAdmin.beginTotpEnrollment(cipherV1.encrypt("MFRGGZDFMY2TQLLB"), t0);
		userRepository.saveAndFlush(tenantAdmin);

		// Platform SUPER_ADMIN (tenant_id IS NULL) with TOTP secret encrypted under k1
		UUID superAdminId = UUID.randomUUID();
		UserEntity superAdmin = new UserEntity(
			superAdminId, null, "super-reenc-" + suffix + "@platform.test",
			passwordEncoder.encode("SuperPass!2027"), "SUPER_ADMIN", true, t0, t0
		);
		superAdmin.beginTotpEnrollment(cipherV1.encrypt("JBSWY3DPEHPK3PXP"), t0);
		userRepository.saveAndFlush(superAdmin);

		// 1. Re-encryption skips retired-k0 inactive secret without rolling back active k1/historical k1/TOTP
		SecretEnvelopeReencryptionService.ReencryptionSummary summary =
			secretEnvelopeReencryptionService.reencryptTenantSecrets(tenantId, dualCipherV2);
		assertThat(summary.webhookSecretsReencrypted()).isEqualTo(2);
		assertThat(summary.totpSecretsReencrypted()).isEqualTo(1);
		assertThat(summary.skippedRetiredInactiveWebhookSecrets()).isEqualTo(1);

		List<TenantWebhookSecretEntity> allSecrets = webhookSecretRepository
			.findAllByTenantIdOrderByPlatformCodeAscCreatedAtDesc(tenantId);
		assertThat(allSecrets.stream().filter(secret -> secret.getSecretKey().startsWith("enc:v1:k2:")).count())
			.isEqualTo(2L);
		assertThat(allSecrets.stream().filter(secret -> secret.getSecretKey().startsWith("enc:v1:k0:")).count())
			.isEqualTo(1L);
		UserEntity reloadedTenantAdmin = userRepository.findById(tenantAdminId).orElseThrow();
		assertThat(reloadedTenantAdmin.getTotpSecretEncrypted()).startsWith("enc:v1:k2:");
		assertThat(k2OnlyCipher.decrypt(reloadedTenantAdmin.getTotpSecretEncrypted())).isEqualTo("MFRGGZDFMY2TQLLB");

		// Tenant audit trail records both re-encrypted and skippedRetiredInactive counts
		String tenantAuditDetail = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> jdbcTemplate.queryForObject("""
				SELECT detail FROM security_audit_logs
				WHERE tenant_id = ? AND action = 'SECRET_ENVELOPES_REENCRYPTED'
				ORDER BY created_at DESC LIMIT 1
				""", String.class, tenantId)
		);
		assertThat(tenantAuditDetail).contains("webhookSecrets=2", "totpSecrets=1", "skippedRetiredInactive=1");

		// 2. Platform SUPER_ADMIN (tenant_id IS NULL) TOTP re-encrypted k1 -> k2 AND records platform-scope audit event
		long platformAuditCountBefore = jdbcTemplate.queryForObject("""
			SELECT COUNT(*) FROM security_audit_logs
			WHERE tenant_id IS NULL
			  AND event_category = 'SECRET_MANAGEMENT'
			  AND action = 'PLATFORM_ADMIN_TOTP_ENVELOPES_REENCRYPTED'
			  AND outcome = 'SUCCESS'
			""", Long.class);
		int reencryptedSuperAdmins = secretEnvelopeReencryptionService.reencryptPlatformSuperAdminTotpSecrets(dualCipherV2);
		assertThat(reencryptedSuperAdmins).isGreaterThanOrEqualTo(1);
		UserEntity reloadedSuperAdmin = userRepository.findById(superAdminId).orElseThrow();
		assertThat(reloadedSuperAdmin.getTotpSecretEncrypted()).startsWith("enc:v1:k2:");
		assertThat(k2OnlyCipher.decrypt(reloadedSuperAdmin.getTotpSecretEncrypted())).isEqualTo("JBSWY3DPEHPK3PXP");

		long platformAuditCountAfter = jdbcTemplate.queryForObject("""
			SELECT COUNT(*) FROM security_audit_logs
			WHERE tenant_id IS NULL
			  AND event_category = 'SECRET_MANAGEMENT'
			  AND action = 'PLATFORM_ADMIN_TOTP_ENVELOPES_REENCRYPTED'
			  AND outcome = 'SUCCESS'
			""", Long.class);
		assertThat(platformAuditCountAfter).isEqualTo(platformAuditCountBefore + 1L);
		// Verify RLS still hides platform-scope (tenant_id IS NULL) audit rows from tenant-scoped readers
		long tenantVisiblePlatformAuditCount = tenantTransactionExecutor.executeAsTenantReadOnly(
			tenantId,
			() -> jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM security_audit_logs WHERE action = 'PLATFORM_ADMIN_TOTP_ENVELOPES_REENCRYPTED'",
				Long.class
			)
		);
		assertThat(tenantVisiblePlatformAuditCount).isZero();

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
	void concurrentReencryptionAndTenantOffboardingCompleteWithout40P01Deadlock() throws Exception {
		String keyV1 = randomAesKey();
		String keyV2 = randomAesKey();
		WebhookSecretCipher cipherV1 = new WebhookSecretCipher(buildWebhookProps(keyV1, "k1", null, null, Duration.ZERO));
		WebhookSecretCipher dualCipherV2 = new WebhookSecretCipher(buildWebhookProps(keyV2, "k2", keyV1, "k1", Duration.ZERO));

		ExecutorService racePool = Executors.newFixedThreadPool(2);
		try {
			for (int round = 0; round < 3; round++) {
				Instant now = Instant.now();
				UUID tenantId = UUID.randomUUID();
				String suffix = tenantId.toString().substring(0, 8);
				String tenantCode = "RACE_" + suffix;
				tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, "교착 경합 검증 " + round, "ACTIVE", now, now));

				for (int userIndex = 0; userIndex < 3; userIndex++) {
					UserEntity tenantUser = new UserEntity(
						UUID.randomUUID(),
						tenantId,
						"race-u" + userIndex + "-" + suffix + "@brand.test",
						passwordEncoder.encode("RacePass!2027"),
						userIndex == 0 ? "TENANT_ADMIN" : "FINANCE_VIEWER",
						true,
						now,
						now
					);
					tenantUser.beginTotpEnrollment(cipherV1.encrypt("JBSWY3DPEHPK3PXP"), now);
					userRepository.saveAndFlush(tenantUser);
				}
				for (String platformCode : List.of(PLATFORM_BAEMIN, "COUPANG_EATS_SIM", "YOGIYO_SIM")) {
					webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
						UUID.randomUUID(),
						tenantId,
						platformCode,
						cipherV1.encrypt("race-secret-" + platformCode + "-" + suffix),
						true,
						now
					));
				}

				String offboardReason = "concurrent_deadlock_regression_" + round;
				CyclicBarrier startGate = new CyclicBarrier(2);
				Future<SecretEnvelopeReencryptionService.ReencryptionSummary> reencryptFuture = racePool.submit(() -> {
					startGate.await(5, TimeUnit.SECONDS);
					return secretEnvelopeReencryptionService.reencryptTenantSecrets(tenantId, dualCipherV2);
				});
				Future<com.settlebook.api.admin.application.AdminViews.TenantOffboardingReceiptView> offboardFuture =
					racePool.submit(() -> {
						startGate.await(5, TimeUnit.SECONDS);
						return tenantComplianceService.offboardTenant(
							tenantId, "OFFBOARD-" + tenantCode, true, offboardReason
						);
					});

				// Both transactions MUST finish cleanly within timeout with zero PostgreSQL 40P01 deadlock
				SecretEnvelopeReencryptionService.ReencryptionSummary reencryptResult =
					reencryptFuture.get(15, TimeUnit.SECONDS);
				com.settlebook.api.admin.application.AdminViews.TenantOffboardingReceiptView offboardResult =
					offboardFuture.get(15, TimeUnit.SECONDS);

				assertThat(reencryptResult).isNotNull();
				assertThat(offboardResult.newTenantStatus()).isEqualTo("ARCHIVED");
				assertThat(offboardResult.deactivatedWebhookSecretCount()).isEqualTo(3);
				assertThat(webhookSecretRepository.findAllByTenantIdAndActiveTrue(tenantId)).isEmpty();
			}
		} finally {
			racePool.shutdownNow();
			racePool.awaitTermination(5, TimeUnit.SECONDS);
		}
	}

	@Test
	void outOfOrderCancelConvergesAcrossZeroGraceKeyRotationAndDuplicateOrderChecksRawInputs() {
		Instant now = Instant.now();
		Instant secretCreatedAt = now.minusSeconds(60);
		Instant edgeReceivedAt = now.minusSeconds(20);
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = "STRAT3_" + suffix;
		String storeCode = "ST3-" + suffix;
		String adminEmail = "strat3-" + suffix + "@brand.test";
		String secretV1Plain = "strat3-v1-" + suffix + "-abcdef0123456789";
		String secretV2Plain = "strat3-v2-" + suffix + "-9876543210fedcba";

		seedTenant(tenantId, tenantCode, storeCode, adminEmail, secretV1Plain, secretCreatedAt);

		String orderCode = "ORD-OOO-" + suffix;
		String cancelPayload = buildBaeminJson("evt-cancel-" + suffix, orderCode, storeCode, 30_000L, 4_000L, 0L, "ORDER_CANCELLED");
		long edgeEpochSeconds = edgeReceivedAt.getEpochSecond();
		String cancelSigV1 = WebhookHmacSigner.sign(secretV1Plain, edgeEpochSeconds, cancelPayload.getBytes(StandardCharsets.UTF_8));
		RawWebhookEnvelope cancelEnvelope = new RawWebhookEnvelope(
			1, "edge-ooo-" + suffix, PLATFORM_BAEMIN, tenantCode, edgeEpochSeconds, edgeEpochSeconds, cancelSigV1,
			Base64.getEncoder().encodeToString(cancelPayload.getBytes(StandardCharsets.UTF_8))
		);

		// 1. Out-of-order ORDER_CANCELLED via buffered Pub/Sub returns RETRYABLE_TRANSIENT (NOT POISON_DEAD_LETTER)
		BufferedWebhookConsumerService.ConsumptionResult oooResult =
			bufferedWebhookConsumerService.consume(cancelEnvelope, "msg-ooo-1");
		assertThat(oooResult.disposition())
			.isEqualTo(BufferedWebhookConsumerService.ConsumptionDisposition.RETRYABLE_TRANSIENT);
		assertThat(oooResult.reason()).isEqualTo("out_of_order_cancellation_pending_original_order");

		// 2. Rotate tenant webhook key BEFORE original order arrives (with default graceWindow = 0)
		Instant rotatedAt = edgeReceivedAt.plusSeconds(5);
		TenantWebhookSecretEntity v1Entity = webhookSecretRepository
			.findByTenantIdAndPlatformCodeAndActiveTrue(tenantId, PLATFORM_BAEMIN)
			.orElseThrow();
		v1Entity.markRotated(rotatedAt);
		webhookSecretRepository.saveAndFlush(v1Entity);
		webhookSecretRepository.saveAndFlush(new TenantWebhookSecretEntity(
			UUID.randomUUID(), tenantId, PLATFORM_BAEMIN, secretV2Plain, true, rotatedAt
		));

		// 3. Ingest ORDER_COMPLETED, then test duplicate payload checks:
		//    (a) tampered amount OR tampered vatExemptAmount MUST be rejected (409)
		String completePayload = buildBaeminJson("evt-comp-" + suffix, orderCode, storeCode, 30_000L, 4_000L, 0L, "ORDER_COMPLETED");
		ingestionService.ingest(tenantId, PLATFORM_BAEMIN, "v1=comp", completePayload);

		String mismatchedAmountDuplicate = buildBaeminJson("evt-comp-amt-" + suffix, orderCode, storeCode, 99_000L, 4_000L, 0L, "ORDER_COMPLETED");
		assertThatThrownBy(() -> ingestionService.ingest(tenantId, PLATFORM_BAEMIN, "v1=dup-amt", mismatchedAmountDuplicate))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Conflicting payload");

		String mismatchedVatExemptDuplicate = buildBaeminJson("evt-comp-vat-" + suffix, orderCode, storeCode, 30_000L, 4_000L, 5_000L, "ORDER_COMPLETED");
		assertThatThrownBy(() -> ingestionService.ingest(tenantId, PLATFORM_BAEMIN, "v1=dup-vat", mismatchedVatExemptDuplicate))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Conflicting payload");

		//    (b) Retroactive coupon-split rule change alters calculated hqCoupon/storeCoupon/netPayment,
		//        yet an identical raw duplicate webhook with distinct eventId MUST still return DUPLICATE_IGNORED (not 409)
		SettlementRuleSpec retroactiveCouponSplitRule = new SettlementRuleSpec(
			4,
			Map.of(PLATFORM_BAEMIN, 680, "COUPANG_EATS_SIM", 980, "YOGIYO_SIM", 1250),
			false,
			new SettlementRuleSpec.CouponPolicy(7_000, 3_000, 0, SettlementRuleSpec.VatCouponTreatment.PROMOTION_EXPENSE),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(
			tenantId, Instant.parse("2026-01-01T00:00:00Z"), retroactiveCouponSplitRule, adminEmail
		);
		String identicalRawDuplicateAfterRuleChange =
			buildBaeminJson("evt-comp-ret-" + suffix, orderCode, storeCode, 30_000L, 4_000L, 0L, "ORDER_COMPLETED");
		DeliveryEventIngestionService.IngestionOutcome duplicateOutcome = ingestionService.ingest(
			tenantId, PLATFORM_BAEMIN, "v1=dup-ret", identicalRawDuplicateAfterRuleChange
		);
		assertThat(duplicateOutcome.status()).isEqualTo("DUPLICATE_IGNORED");

		// 4. Retrying the buffered out-of-order cancel (signed with v1 BEFORE rotation, graceWindow=0) converges (ACCEPTED)
		BufferedWebhookConsumerService.ConsumptionResult convergedResult =
			bufferedWebhookConsumerService.consume(cancelEnvelope, "msg-ooo-after-rotation");
		assertThat(convergedResult.disposition())
			.isEqualTo(BufferedWebhookConsumerService.ConsumptionDisposition.ACCEPTED);

		// 5. A new buffered envelope received AFTER rotation signed with old v1 is STILL rejected (invalid_signature)
		long postRotationSeconds = rotatedAt.plusSeconds(10).getEpochSecond();
		String latePayload = buildBaeminJson("evt-late-v1-" + suffix, "ORD-LATE-" + suffix, storeCode, 15_000L, 0L, 0L, "ORDER_COMPLETED");
		String lateSigV1 = WebhookHmacSigner.sign(secretV1Plain, postRotationSeconds, latePayload.getBytes(StandardCharsets.UTF_8));
		RawWebhookEnvelope postRotationEnvelope = new RawWebhookEnvelope(
			1, "edge-late-" + suffix, PLATFORM_BAEMIN, tenantCode, postRotationSeconds, postRotationSeconds, lateSigV1,
			Base64.getEncoder().encodeToString(latePayload.getBytes(StandardCharsets.UTF_8))
		);
		BufferedWebhookConsumerService.ConsumptionResult rejectedPostRotation =
			bufferedWebhookConsumerService.consume(postRotationEnvelope, "msg-late-v1");
		assertThat(rejectedPostRotation.disposition())
			.isEqualTo(BufferedWebhookConsumerService.ConsumptionDisposition.PERMANENT_REJECT_UNAUTHENTICATED);
		assertThat(rejectedPostRotation.reason()).isEqualTo("invalid_signature");

		// 6. Partial refund: cross-midnight (+1 day) replay preserves original businessDate, multi-day (>1 day) conflicts (409)
		String refundOrderCode = "ORD-PREF-" + suffix;
		String refundOrderPayload = buildBaeminJson("evt-pref-" + suffix, refundOrderCode, storeCode, 30_000L, 0L, 0L, "ORDER_COMPLETED");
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
	void pubSubOidcLogSanitizerLegacyRuleCompatAndCachingLabGuardsHold() throws Exception {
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

		// 3. SettlementRuleSpec preserves legacy JSON deserialization (>20 entries or hyphenated keys),
		//    while TenantRuleService.createNewVersion rejects those inputs on new version creation
		Map<String, Integer> legacyOversizedMap = new LinkedHashMap<>();
		for (int index = 0; index < 21; index++) {
			legacyOversizedMap.put("LEGACY-PLAT-" + index, 500);
		}
		SettlementRuleSpec legacySpec = buildRuleSpec(legacyOversizedMap);
		String legacyJson = objectMapper.writeValueAsString(legacySpec);
		SettlementRuleSpec deserializedLegacy = objectMapper.readValue(legacyJson, SettlementRuleSpec.class);
		assertThat(deserializedLegacy.platformCommissionBps()).hasSize(21);
		assertThat(deserializedLegacy.platformCommissionBps()).containsKey("LEGACY-PLAT-0");

		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = "LAB_" + suffix;
		String adminEmail = "lab-admin-" + suffix + "@brand.test";
		String superAdminEmail = "lab-super-" + suffix + "@platform.test";
		seedTenant(tenantId, tenantCode, "LABST-" + suffix, adminEmail, "lab-secret-" + suffix, now);
		userRepository.saveAndFlush(new UserEntity(
			UUID.randomUUID(), null, superAdminEmail, passwordEncoder.encode("SuperLab!2027"), "SUPER_ADMIN", true, now, now
		));

		assertThatThrownBy(() -> tenantRuleService.createNewVersion(tenantId, now, legacySpec, adminEmail))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("cannot exceed 20");
		SettlementRuleSpec badKeySpec = buildRuleSpec(Map.of("BAD-KEY!", 500));
		assertThatThrownBy(() -> tenantRuleService.createNewVersion(tenantId, now, badKeySpec, adminEmail))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Invalid platform commission key");

		// 4. CachingLabController denies POST /api/v1/labs/caching/benchmark with 403 in default prod config
		//    (even when CHAOS_SIMULATOR default entitlement is true)
		FeatureProperties defaultProdProps = new FeatureProperties("prod", Map.of(), Map.of(), Map.of());
		FeatureFlagService defaultProdFlags = OpenFeatureConfig.standaloneService(defaultProdProps);
		CachingLabController prodLabController = new CachingLabController(cachingLabService, defaultProdFlags, false);
		TenantContext.set(tenantId);
		try {
			var tenantAdminAuth = new UsernamePasswordAuthenticationToken(
				adminEmail,
				"n/a",
				List.of(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN"))
			);
			CachingLabViews.RunCacheBenchmarkRequest benchReq = new CachingLabViews.RunCacheBenchmarkRequest(
				CachingLabViews.SCENARIO_STAMPEDE, 4, tenantId
			);
			assertThatThrownBy(() -> prodLabController.runBenchmark(benchReq, tenantAdminAuth))
				.isInstanceOf(FeatureDisabledException.class);

			MockMvc prodMockMvc = MockMvcBuilders.standaloneSetup(prodLabController)
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
			prodMockMvc.perform(post("/api/v1/labs/caching/benchmark")
					.principal(tenantAdminAuth)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"tenantId\":\"" + tenantId + "\",\"scenario\":\"STAMPEDE_SINGLE_FLIGHT\",\"concurrency\":4}"))
				.andExpect(status().isForbidden());
		} finally {
			TenantContext.clear();
		}

		// 5. SUPER_ADMIN (tenant_id=null) with benchmarkEnabledInProd=true is STILL blocked (403) when target tenant
		//    disables chaos_simulator, while succeeding (200) for another tenant where chaos_simulator stays enabled
		tenantUiProfileService.upsertProfile(
			tenantId,
			new TenantUiProfileService.ActorMetadata(null, superAdminEmail, "SUPER_ADMIN"),
			new TenantUiProfileService.UpsertTenantUiProfileCommand(
				"차단 테넌트",
				"emerald",
				"차단 헤드라인",
				"차단 서브헤드라인",
				"/",
				Map.of("chaos_simulator", false)
			)
		);
		UUID enabledTenantId = UUID.randomUUID();
		String enabledSuffix = enabledTenantId.toString().substring(0, 8);
		seedTenant(enabledTenantId, "LABOK_" + enabledSuffix, "LABOK-" + enabledSuffix, "lab-ok-" + enabledSuffix + "@brand.test", "lab-ok-sec-" + enabledSuffix, now);

		CachingLabController enabledProdLabController = new CachingLabController(cachingLabService, featureFlagService, true);
		MockMvc superAdminMockMvc = MockMvcBuilders.standaloneSetup(enabledProdLabController)
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();
		var superAdminAuth = new UsernamePasswordAuthenticationToken(
			superAdminEmail,
			"n/a",
			List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))
		);
		TenantContext.clear();
		superAdminMockMvc.perform(post("/api/v1/labs/caching/benchmark")
				.principal(superAdminAuth)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"tenantId\":\"" + tenantId + "\",\"scenario\":\"STAMPEDE_SINGLE_FLIGHT\",\"concurrency\":4}"))
			.andExpect(status().isForbidden());
		superAdminMockMvc.perform(post("/api/v1/labs/caching/benchmark")
				.principal(superAdminAuth)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"tenantId\":\"" + enabledTenantId + "\",\"scenario\":\"STAMPEDE_SINGLE_FLIGHT\",\"concurrency\":4}"))
			.andExpect(status().isOk());

		// Also verify full Spring Security MockMvc rejects TENANT_ADMIN in default prod config (403)
		MvcResult superLogin = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + superAdminEmail + "\",\"password\":\"SuperLab!2027\"}"))
			.andExpect(status().isOk())
			.andReturn();
		String superAccessToken = objectMapper.readTree(superLogin.getResponse().getContentAsString())
			.get("accessToken")
			.asString();
		mockMvc.perform(post("/api/v1/labs/caching/benchmark")
				.header("Authorization", "Bearer " + superAccessToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"tenantId\":\"" + enabledTenantId + "\",\"scenario\":\"STAMPEDE_SINGLE_FLIGHT\",\"concurrency\":4}"))
			.andExpect(status().isForbidden());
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

	private static String buildBaeminJson(
		String eventId,
		String orderNo,
		String storeCode,
		long foodAmountKrw,
		long sharedPromoCouponKrw,
		long vatExemptAmountKrw,
		String eventType
	) {
		return """
			{"eventId":"%s","eventType":"%s","storeCode":"%s","orderNo":"%s","orderedAt":"2026-12-20T05:00:00Z",
			"amounts":{"foodAmount":%d,"deliveryTip":3000,"baeminCoupon":0,"brandCoupon":0,"storeCoupon":0,
			"sharedPromoCoupon":%d,"vatExemptAmount":%d}}
			""".formatted(eventId, eventType, storeCode, orderNo, foodAmountKrw, sharedPromoCouponKrw, vatExemptAmountKrw);
	}

	private static String randomAesKey() {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		return Base64.getEncoder().encodeToString(bytes);
	}
}
