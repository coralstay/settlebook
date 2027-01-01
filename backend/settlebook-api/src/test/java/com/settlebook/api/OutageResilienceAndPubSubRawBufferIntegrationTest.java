// ---
// title: settlebook-api/test/OutageResilienceAndPubSubRawBufferIntegrationTest
// description: 'Valkey 사망 Fail-Open, DB/WAS 장애 중 Pub/Sub 원시 웹훅 보존·장시간 지연 드레인·중복 멱등성·Push 인증 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2027-01-01'
// ---
// [왜] Valkey·PostgreSQL·settlebook-api 중 어느 계층이 사망해도 배달 웹훅 원문이 Google Cloud Pub/Sub에 무손실 보존되고,
//   복구 후 5분 재전송 창 경과·최소 1회 중복 전달·위조 서명·기형 전문 DLT 격리·3자 대사 오차 0원이 보장되는지 실컨테이너로 검증한다.
// [동작] Testcontainers PostgreSQL 18 + Valkey 8 + Pub/Sub 에뮬레이터로 Valkey 강제 종료 Fail-Open,
//   DB 일시 장애 NACK->2시간 지연 복구 드레인, WAS 중지 중 적재->재기동 자동 드레인, /internal/pubsub/webhooks/raw 푸시 인증을 단언한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*OutageResilienceAndPubSubRawBufferIntegrationTest*'
// [한계] 실제 Cloud Run OIDC Google JWKS 서명 키 검증은 별도 단위 검증으로 보완하며 본 통합 테스트는 shared_token과 에뮬레이터 Pull을 실측한다.

package com.settlebook.api;

import static com.settlebook.api.jooq.Tables.NORMALIZED_ORDERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.google.cloud.spring.pubsub.PubSubAdmin;
import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.settlebook.api.caching.application.CachingTelemetry;
import com.settlebook.api.caching.application.TwoTierCacheService;
import com.settlebook.api.caching.domain.CacheLookupResult;
import com.settlebook.api.caching.domain.CacheLookupResult.CacheHitLayer;
import com.settlebook.api.caching.domain.CacheNamespace;
import com.settlebook.api.caching.infra.CacheVersionRepository;
import com.settlebook.api.caching.infra.CaffeineLocalCacheStore;
import com.settlebook.api.caching.infra.ValkeySharedKeyValueCacheAdapter;
import com.settlebook.api.domain.auth.TenantWebhookSecretEntity;
import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.ingestion.application.BufferedWebhookConsumerService;
import com.settlebook.api.ingestion.application.BufferedWebhookConsumerService.ConsumptionDisposition;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.ingestion.domain.RawWebhookEnvelope;
import com.settlebook.api.ingestion.infra.PubSubRawWebhookSubscriber;
import com.settlebook.api.reconciliation.application.ReconciliationService;
import com.settlebook.api.security.application.WebhookSecretProtector;
import com.settlebook.api.security.application.WebhookSignatureVerifier;
import com.settlebook.api.security.domain.SecuritySettings;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.security.infra.filter.PubSubPushAuthenticationFilter;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.gcloud.PubSubEmulatorContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class OutageResilienceAndPubSubRawBufferIntegrationTest {

	private static final String TEST_PUSH_TOKEN = "test-pubsub-push-secret-token-2026";
	private static final String RAW_WEBHOOK_TOPIC = "settlebook.webhooks.raw";
	private static final String RAW_WEBHOOK_SUBSCRIPTION = "settlebook.webhooks.raw.sub";

	@Container
	static final PubSubEmulatorContainer PUBSUB_EMULATOR = new PubSubEmulatorContainer(
		DockerImageName.parse("gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators")
	);

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.cloud.gcp.project-id", () -> "settlebook-outage-test");
		registry.add("spring.cloud.gcp.pubsub.enabled", () -> "true");
		registry.add("spring.cloud.gcp.pubsub.emulator-host", PUBSUB_EMULATOR::getEmulatorEndpoint);
		registry.add("settlebook.pubsub.push-auth-mode", () -> "shared_token");
		registry.add("settlebook.pubsub.push-verification-token", () -> TEST_PUSH_TOKEN);
	}

	@Autowired
	private PubSubAdmin pubSubAdmin;

	@Autowired
	private PubSubTemplate pubSubTemplate;

	@Autowired
	private BufferedWebhookConsumerService bufferedWebhookConsumerService;

	@Autowired
	private DeliveryEventIngestionService deliveryEventIngestionService;

	@Autowired
	private WebhookSignatureVerifier webhookSignatureVerifier;

	@Autowired
	private SecuritySettings securitySettings;

	@Autowired
	private ReconciliationService reconciliationService;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private TenantWebhookSecretRepository webhookSecretRepository;

	@Autowired
	private WebhookSecretProtector webhookSecretProtector;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private TenantTransactionExecutor tenantTransactionExecutor;

	@Autowired
	private CacheVersionRepository cacheVersionRepository;

	@Autowired
	private DSLContext dsl;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private MockMvc mockMvc;

	@Test
	void valkeyHardKillFailsOpenToPostgresWithZeroReconciliationDiscrepancy() throws Exception {
		SeededTenantFixture fixture = seedTenantFixture("VK_KILL");
		try (GenericContainer<?> valkey = new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
			.withExposedPorts(6379)) {
			valkey.start();
			String valkeyUri = "redis://" + valkey.getHost() + ":" + valkey.getMappedPort(6379);
			try (ValkeySharedKeyValueCacheAdapter adapter =
				new ValkeySharedKeyValueCacheAdapter(valkeyUri, 200L, "sb:test:outage:vk")) {
				TwoTierCacheService cacheService = new TwoTierCacheService(
					new TwoTierCacheService.CacheRuntimeCollaborators(
						"outage-drill-node",
						new CaffeineLocalCacheStore(new SimpleMeterRegistry()),
						adapter,
						cacheVersionRepository,
						tenantTransactionExecutor,
						new SimpleMeterRegistry(),
						Clock.systemUTC()
					),
					new CachingTelemetry.CachingOptions(2_000L, 2_000L, 0.0d, 1_200L)
				);

				// Warm Valkey cache and prove L4B HIT
				cacheService.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, fixture.tenantId(), "active-rule",
					() -> Optional.of("rule-v1"), s -> s, s -> s
				);
				CacheLookupResult<String> warmHit = cacheService.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, fixture.tenantId(), "active-rule",
					() -> Optional.of("should-not-hit-db"), s -> s, s -> s
				);
				assertThat(warmHit.hitLayer()).isEqualTo(CacheHitLayer.L4B_VALKEY);

				// Hard-kill Valkey container during live traffic
				valkey.stop();

				CacheLookupResult<String> failOpenResult = cacheService.getOrLoad(
					CacheNamespace.RULE_VERSION_SNAPSHOT, fixture.tenantId(), "active-rule",
					() -> Optional.of("rule-v1-from-pg"), s -> s, s -> s
				);
				assertThat(failOpenResult.hitLayer()).isEqualTo(CacheHitLayer.L4B_FALLBACK_L6);
				assertThat(failOpenResult.value()).isEqualTo("rule-v1-from-pg");

				// Financial ingestion and reconciliation remain 100% intact while Valkey is dead
				Instant orderedAt = Instant.now();
				String payload = buildBaeminPayload("evt-vk-1", fixture.storeCode(), "BM-VK-1", orderedAt, 25_000L);
				var ingestionOutcome = deliveryEventIngestionService.ingest(
					fixture.tenantId(), "BAEMIN_SIM", "v1=direct", payload
				);
				assertThat(ingestionOutcome.status()).isEqualTo("PROCESSED");

				LocalDate businessDate = ingestionOutcome.businessDate();
				var recon = reconciliationService.runReconciliation(fixture.tenantId(), businessDate);
				assertThat(recon.details().get("platformVsLedgerDiscrepancyKrw")).isEqualTo(0L);
				assertThat(recon.details().get("dailySettlementProjectionDiscrepancyKrw")).isEqualTo(0L);
				assertThat(recon.details().get("unexplainedLedgerVsErpDriftKrw")).isEqualTo(0L);
				assertThat(recon.details().get("alertable")).isEqualTo(false);
			}
		}
	}

	@Test
	void bufferedConsumerHandlesDbOutageNackTwoHourRecoveryDuplicateIdempotencyForgedSignatureAndPoisonDlt() {
		SeededTenantFixture fixture = seedTenantFixture("DB_OUTAGE");
		Instant edgeReceiptTime = Instant.now();
		String validPayload = buildBaeminPayload("evt-db-1", fixture.storeCode(), "BM-DB-1", edgeReceiptTime, 31_000L);
		RawWebhookEnvelope validEnvelope = signEnvelope(
			fixture, "BAEMIN_SIM", validPayload, edgeReceiptTime.getEpochSecond(), edgeReceiptTime.getEpochSecond()
		);

		// 1. Simulated PostgreSQL outage during credential lookup -> RETRYABLE_TRANSIENT (NACK!)
		WebhookSignatureVerifier failingVerifier = mock(WebhookSignatureVerifier.class);
		when(failingVerifier.verify(anyString(), anyString(), anyLong(), any(byte[].class), anyString(), any(Instant.class)))
			.thenThrow(new DataAccessResourceFailureException("Connection refused to PostgreSQL 18"));
		BufferedWebhookConsumerService outageConsumer = new BufferedWebhookConsumerService(
			failingVerifier,
			deliveryEventIngestionService,
			securitySettings,
			Clock.fixed(edgeReceiptTime.plusSeconds(30), ZoneOffset.UTC),
			new SimpleMeterRegistry(),
			168L
		);
		var transientResult = outageConsumer.consume(validEnvelope, "msg-db-down-1");
		assertThat(transientResult.disposition()).isEqualTo(ConsumptionDisposition.RETRYABLE_TRANSIENT);
		assertThat(transientResult.disposition().shouldAckBroker()).isFalse();

		// 2. DB recovers 2 hours later (beyond 5m replay window) -> edge receipt freshness + HMAC verified -> ACCEPTED!
		BufferedWebhookConsumerService delayedRecoveryConsumer = new BufferedWebhookConsumerService(
			webhookSignatureVerifier,
			deliveryEventIngestionService,
			securitySettings,
			Clock.fixed(edgeReceiptTime.plus(Duration.ofHours(2)), ZoneOffset.UTC),
			new SimpleMeterRegistry(),
			168L
		);
		var recoveredResult = delayedRecoveryConsumer.consume(validEnvelope, "msg-db-recovered-1");
		assertThat(recoveredResult.disposition()).isEqualTo(ConsumptionDisposition.ACCEPTED);
		assertThat(recoveredResult.disposition().shouldAckBroker()).isTrue();
		assertThat(recoveredResult.ingestionOutcome()).isNotNull();
		assertThat(recoveredResult.ingestionOutcome().status()).isEqualTo("PROCESSED");

		// 3. Pub/Sub At-Least-Once duplicate redelivery -> DUPLICATE_IGNORED (0 duplicate orders!)
		var duplicateResult = delayedRecoveryConsumer.consume(validEnvelope, "msg-db-recovered-dup");
		assertThat(duplicateResult.disposition()).isEqualTo(ConsumptionDisposition.ACCEPTED);
		assertThat(duplicateResult.ingestionOutcome().status()).isEqualTo("DUPLICATE_IGNORED");
		int orderCount = countTenantOrders(fixture.tenantId());
		assertThat(orderCount).isEqualTo(1);

		// 4. Forged HMAC signature -> PERMANENT_REJECT_UNAUTHENTICATED (ACK & drop without DLT storm)
		RawWebhookEnvelope forgedEnvelope = new RawWebhookEnvelope(
			1,
			UUID.randomUUID().toString(),
			"BAEMIN_SIM",
			fixture.tenantCode(),
			edgeReceiptTime.getEpochSecond(),
			edgeReceiptTime.getEpochSecond(),
			"v1=" + "0".repeat(64),
			Base64.getEncoder().encodeToString(validPayload.getBytes(StandardCharsets.UTF_8))
		);
		var forgedResult = bufferedWebhookConsumerService.consume(forgedEnvelope, "msg-forged");
		assertThat(forgedResult.disposition()).isEqualTo(ConsumptionDisposition.PERMANENT_REJECT_UNAUTHENTICATED);
		assertThat(forgedResult.disposition().shouldAckBroker()).isTrue();

		// 5. Valid HMAC signature + malformed payload -> POISON_DEAD_LETTER (NACK to DLT for forensic recovery!)
		String poisonJson = "{\"eventId\":\"evt-poison\",\"broken\":true}";
		RawWebhookEnvelope poisonEnvelope = signEnvelope(
			fixture, "BAEMIN_SIM", poisonJson, edgeReceiptTime.getEpochSecond(), edgeReceiptTime.getEpochSecond()
		);
		var poisonResult = bufferedWebhookConsumerService.consume(poisonEnvelope, "msg-poison");
		assertThat(poisonResult.disposition()).isEqualTo(ConsumptionDisposition.POISON_DEAD_LETTER);
		assertThat(poisonResult.disposition().shouldAckBroker()).isFalse();
	}

	@Test
	void wasRestartDrainsPubSubBufferedWebhooksAndPushEndpointEnforcesTokenAuth() throws Exception {
		SeededTenantFixture fixture = seedTenantFixture("WAS_RESTART");
		if (pubSubAdmin.getTopic(RAW_WEBHOOK_TOPIC) == null) {
			pubSubAdmin.createTopic(RAW_WEBHOOK_TOPIC);
		}
		if (pubSubAdmin.getSubscription(RAW_WEBHOOK_SUBSCRIPTION) == null) {
			pubSubAdmin.createSubscription(RAW_WEBHOOK_SUBSCRIPTION, RAW_WEBHOOK_TOPIC);
		}

		Instant now = Instant.now();
		// Buffer 3 signed orders into real Google Cloud Pub/Sub Emulator WHILE subscriber is stopped (WAS down!)
		List<RawWebhookEnvelope> bufferedBatch = List.of(
			signEnvelope(fixture, "BAEMIN_SIM",
				buildBaeminPayload("evt-was-1", fixture.storeCode(), "BM-WAS-1", now, 20_000L),
				now.getEpochSecond(), now.getEpochSecond()),
			signEnvelope(fixture, "COUPANG_EATS_SIM",
				buildCoupangPayload("evt-was-2", fixture.storeCode(), "CP-WAS-2", now, 30_000L),
				now.getEpochSecond(), now.getEpochSecond()),
			signEnvelope(fixture, "YOGIYO_SIM",
				buildYogiyoPayload("evt-was-3", fixture.storeCode(), "YG-WAS-3", now, 15_000L),
				now.getEpochSecond(), now.getEpochSecond())
		);
		for (RawWebhookEnvelope envelope : bufferedBatch) {
			pubSubTemplate.publish(RAW_WEBHOOK_TOPIC, objectMapper.writeValueAsString(envelope)).get(10, TimeUnit.SECONDS);
		}

		// Start subscriber (simulating settlebook-api WAS restart) and verify full automatic drain
		PubSubRawWebhookSubscriber subscriber = new PubSubRawWebhookSubscriber(
			pubSubTemplate,
			bufferedWebhookConsumerService,
			objectMapper,
			RAW_WEBHOOK_SUBSCRIPTION
		);
		subscriber.start();
		try {
			long deadlineMillis = System.currentTimeMillis() + 15_000L;
			while (System.currentTimeMillis() < deadlineMillis && countTenantOrders(fixture.tenantId()) < 3) {
				Thread.sleep(150L);
			}
			assertThat(countTenantOrders(fixture.tenantId())).isEqualTo(3);
		} finally {
			subscriber.stop();
		}

		// Verify Cloud Run Push endpoint authentication (401 without/wrong token, 204 with valid token)
		RawWebhookEnvelope pushEnvelope = signEnvelope(
			fixture,
			"BAEMIN_SIM",
			buildBaeminPayload("evt-push-4", fixture.storeCode(), "BM-PUSH-4", now, 18_000L),
			now.getEpochSecond(),
			now.getEpochSecond()
		);
		String encodedEnvelope = Base64.getEncoder().encodeToString(
			objectMapper.writeValueAsString(pushEnvelope).getBytes(StandardCharsets.UTF_8)
		);
		String pushRequestJson = """
			{"message":{"data":"%s","messageId":"push-msg-4"},"subscription":"projects/test/subscriptions/raw"}
			""".formatted(encodedEnvelope);

		mockMvc.perform(post("/internal/pubsub/webhooks/raw")
				.contentType(MediaType.APPLICATION_JSON)
				.content(pushRequestJson))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/internal/pubsub/webhooks/raw")
				.header(PubSubPushAuthenticationFilter.HEADER_SHARED_TOKEN, "wrong-token")
				.contentType(MediaType.APPLICATION_JSON)
				.content(pushRequestJson))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/internal/pubsub/webhooks/raw")
				.header(PubSubPushAuthenticationFilter.HEADER_SHARED_TOKEN, TEST_PUSH_TOKEN)
				.contentType(MediaType.APPLICATION_JSON)
				.content(pushRequestJson))
			.andExpect(status().isNoContent());

		assertThat(countTenantOrders(fixture.tenantId())).isEqualTo(4);
		LocalDate businessDate = LocalDate.ofInstant(now, ZoneOffset.ofHours(9));
		var recon = reconciliationService.runReconciliation(fixture.tenantId(), businessDate);
		assertThat(recon.details().get("platformVsLedgerDiscrepancyKrw")).isEqualTo(0L);
		assertThat(recon.details().get("dailySettlementProjectionDiscrepancyKrw")).isEqualTo(0L);
		assertThat(recon.details().get("unexplainedLedgerVsErpDriftKrw")).isEqualTo(0L);
		assertThat(recon.details().get("alertable")).isEqualTo(false);
	}

	private int countTenantOrders(UUID tenantId) {
		return tenantTransactionExecutor.executeAsTenant(tenantId, () ->
			dsl.fetchCount(NORMALIZED_ORDERS)
		);
	}

	private SeededTenantFixture seedTenantFixture(String prefix) {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String tenantCode = prefix + "_" + suffix;
		String storeCode = "ST-" + suffix;
		String plaintextSecret = "secret-" + suffix + "-outage-drill";

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, tenantCode, prefix + " Brand", "ACTIVE", now, now));
		tenantTransactionExecutor.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, prefix + " Store", "111-22-33333", "ACTIVE", now, now)
		));
		String storedSecret = webhookSecretProtector.encrypt(plaintextSecret);
		for (String platformCode : List.of("BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM")) {
			webhookSecretRepository.saveAndFlush(
				new TenantWebhookSecretEntity(UUID.randomUUID(), tenantId, platformCode, storedSecret, true, now)
			);
		}
		SettlementRuleSpec spec = new SettlementRuleSpec(
			0,
			Map.of("BAEMIN_SIM", 680, "COUPANG_EATS_SIM", 780, "YOGIYO_SIM", 970),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, now.minusSeconds(3600), spec, "outage@test.local");
		return new SeededTenantFixture(tenantId, tenantCode, storeCode, plaintextSecret);
	}

	private RawWebhookEnvelope signEnvelope(
		SeededTenantFixture fixture,
		String platformCode,
		String rawBodyJson,
		long timestampSeconds,
		long receivedAtEpochSeconds
	) {
		byte[] rawBytes = rawBodyJson.getBytes(StandardCharsets.UTF_8);
		String signature = WebhookHmacSigner.sign(fixture.plaintextSecret(), timestampSeconds, rawBytes);
		return new RawWebhookEnvelope(
			1,
			UUID.randomUUID().toString(),
			platformCode,
			fixture.tenantCode(),
			timestampSeconds,
			receivedAtEpochSeconds,
			signature,
			Base64.getEncoder().encodeToString(rawBytes)
		);
	}

	private static String buildBaeminPayload(
		String eventId, String storeCode, String orderNo, Instant orderedAt, long foodAmountKrw
	) {
		return """
			{"eventId":"%s","eventType":"ORDER_COMPLETED","storeCode":"%s","orderNo":"%s","orderedAt":"%s",
			"amounts":{"foodAmount":%d,"deliveryTip":3000,"baeminCoupon":0,"brandCoupon":0,"storeCoupon":0,"sharedPromoCoupon":0,"vatExemptAmount":0}}
			""".formatted(eventId, storeCode, orderNo, orderedAt.toString(), foodAmountKrw).trim();
	}

	private static String buildCoupangPayload(
		String eventId, String storeCode, String orderId, Instant orderedAt, long grossKrw
	) {
		return """
			{"event_id":"%s","action":"DELIVERED","merchant_store_id":"%s","order_id":"%s","created_at_epoch_ms":%d,
			"gross_krw":%d,"rider_fee_krw":2500,"platform_coupon_krw":0,"brand_coupon_krw":0,"store_coupon_krw":0,"promo_shared_krw":0,"tax_free_krw":0}
			""".formatted(eventId, storeCode, orderId, orderedAt.toEpochMilli(), grossKrw).trim();
	}

	private static String buildYogiyoPayload(
		String eventId, String storeCode, String orderId, Instant orderedAt, long grossKrw
	) {
		return """
			{"meta":{"eventId":"%s","eventType":"COMPLETED","occurredAt":"%s"},"shop":{"code":"%s"},
			"order":{"id":"%s","grossKrw":%d,"deliveryKrw":2000,"yogiyoDiscountKrw":0,"franchiseDiscountKrw":0,"shopDiscountKrw":0,"coPromoDiscountKrw":0,"nonTaxableKrw":0}}
			""".formatted(eventId, orderedAt.toString(), storeCode, orderId, grossKrw).trim();
	}

	private record SeededTenantFixture(UUID tenantId, String tenantCode, String storeCode, String plaintextSecret) {
	}
}
