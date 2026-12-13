package com.settlebook.api;

import static com.settlebook.api.jooq.Tables.OUTBOX_EVENTS;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.spring.pubsub.PubSubAdmin;
import com.google.cloud.spring.pubsub.core.PubSubTemplate;
import com.google.cloud.spring.pubsub.support.AcknowledgeablePubsubMessage;
import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.ingestion.DeliveryEventIngestionService;
import com.settlebook.api.outbox.OutboxRelayWorker;
import com.settlebook.api.outbox.PubSubVoucherEventPublisher;
import com.settlebook.api.outbox.VoucherCreatedEvent;
import com.settlebook.api.outbox.VoucherEventPublisher;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.service.TenantRuleService;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.gcloud.PubSubEmulatorContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

/**
 * Verifies real Google Cloud Pub/Sub publishing from OutboxRelayWorker against Testcontainers PubSubEmulatorContainer.
 */
@Import(TestcontainersConfiguration.class)
@Testcontainers
@SpringBootTest
class M3PubSubEmulatorIntegrationTest {

	@Container
	static final PubSubEmulatorContainer PUBSUB_EMULATOR = new PubSubEmulatorContainer(
		DockerImageName.parse("gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators")
	);

	@DynamicPropertySource
	static void configurePubSubEmulator(DynamicPropertyRegistry registry) {
		registry.add("spring.cloud.gcp.project-id", () -> "settlebook-test");
		registry.add("spring.cloud.gcp.pubsub.enabled", () -> "true");
		registry.add("spring.cloud.gcp.pubsub.emulator-host", PUBSUB_EMULATOR::getEmulatorEndpoint);
	}

	@Autowired
	private PubSubAdmin pubSubAdmin;

	@Autowired
	private PubSubTemplate pubSubTemplate;

	@Autowired
	private VoucherEventPublisher publisher;

	@Autowired
	private DeliveryEventIngestionService ingestionService;

	@Autowired
	private OutboxRelayWorker outboxRelayWorker;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private DSLContext dsl;

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	void outboxRelayPublishesVoucherEventToRealGoogleCloudPubSubEmulator() {
		assertThat(publisher).isInstanceOf(PubSubVoucherEventPublisher.class);

		String topic = DeliveryEventIngestionService.VOUCHER_TOPIC;
		String subscription = topic + ".sub";
		if (pubSubAdmin.getTopic(topic) == null) {
			pubSubAdmin.createTopic(topic);
		}
		if (pubSubAdmin.getSubscription(subscription) == null) {
			pubSubAdmin.createSubscription(subscription, topic);
		}

		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suffix = tenantId.toString().substring(0, 8);
		String storeCode = "PS-" + suffix;

		tenantRepository.saveAndFlush(new TenantEntity(tenantId, "PS_" + suffix, "PubSub Brand", "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "PubSub Store", "999-99-99999", "ACTIVE", now, now)
		));
		SettlementRuleSpec spec = new SettlementRuleSpec(
			0,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, now.minusSeconds(3600), spec, "pubsub@brand.test");

		String rawPayload = """
			{
			  "eventId": "evt-ps-1",
			  "eventType": "ORDER_COMPLETED",
			  "storeCode": "%s",
			  "orderNo": "BM-PS-1",
			  "orderedAt": "%s",
			  "amounts": {
			    "foodAmount": 40000,
			    "deliveryTip": 3000,
			    "baeminCoupon": 0,
			    "brandCoupon": 0,
			    "storeCoupon": 0,
			    "sharedPromoCoupon": 0,
			    "vatExemptAmount": 0
			  }
			}
			""".formatted(storeCode, now.toString()).trim();

		var outcome = ingestionService.ingest(tenantId, "BAEMIN_SIM", "v1=verified", rawPayload);
		assertThat(outcome.status()).isEqualTo("PROCESSED");
		assertThat(outcome.voucherId()).isNotNull();

		// Relay outbox -> publishes into real Google Cloud Pub/Sub Emulator topic
		int published = outboxRelayWorker.relayPendingForTenant(tenantId);
		assertThat(published).isEqualTo(1);

		// Confirm outbox row transitioned to PUBLISHED
		String outboxStatus = tenantTx.executeAsTenant(tenantId, () ->
			dsl.select(OUTBOX_EVENTS.STATUS)
				.from(OUTBOX_EVENTS)
				.where(OUTBOX_EVENTS.AGGREGATE_ID.eq(outcome.voucherId()))
				.fetchSingle(OUTBOX_EVENTS.STATUS)
		);
		assertThat(outboxStatus).isEqualTo("PUBLISHED");

		// Pull message from Google Cloud Pub/Sub Emulator subscription and assert payload matches
		List<AcknowledgeablePubsubMessage> pulled = pubSubTemplate.pull(subscription, 5, false);
		assertThat(pulled).hasSize(1);
		String messageJson = pulled.get(0).getPubsubMessage().getData().toStringUtf8();
		pulled.get(0).ack();

		VoucherCreatedEvent received = objectMapper.readValue(messageJson, VoucherCreatedEvent.class);
		assertThat(received.tenantId()).isEqualTo(tenantId);
		assertThat(received.voucherId()).isEqualTo(outcome.voucherId());
		assertThat(received.ledgerEntryId()).isEqualTo(outcome.ledgerEntryId());
	}
}
