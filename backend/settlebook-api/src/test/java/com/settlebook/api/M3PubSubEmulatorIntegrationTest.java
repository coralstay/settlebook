// ---
// title: settlebook-api/test/M3PubSubEmulatorIntegrationTest
// description: 'OutboxRelayWorker가 실제 Google Cloud Pub/Sub 에뮬레이터로 전표 이벤트를 발행하는 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] Pub/Sub 활성화 프로필에서 PubSubVoucherEventPublisher가 실제 Google Cloud Pub/Sub 에뮬레이터 토픽으로
//   VoucherCreatedEvent를 발행하고 아웃박스 상태를 PUBLISHED로 전이하는지 실제 컨테이너 경계에서 검증한다.
// [동작] 준비: Testcontainers PostgreSQL 17 + PubSubEmulatorContainer 기동, 토픽·구독 생성, 테넌트·매장·규칙 시드 →
//   실행: 주문 이벤트 1건 수집 후 outboxRelayWorker.relayPendingForTenant 호출, 구독에서 메시지 pull 및 ack →
//   단언: PubSubVoucherEventPublisher 빈 주입, 발행 1건, OUTBOX_EVENTS PUBLISHED 전이, 수신 JSON의 tenantId·voucherId·ledgerEntryId 일치 확인.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] Pub/Sub 에뮬레이터 발행 실패 시 아웃박스 재시도·백오프 동작과
//   구독 측 다운스트림 컨슈머가 수신 메시지를 회계 ERP로 전달하는 소비 경로는 덮지 않는다.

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
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.outbox.application.OutboxRelayWorker;
import com.settlebook.api.outbox.infra.PubSubVoucherEventPublisher;
import com.settlebook.api.outbox.domain.VoucherCreatedEvent;
import com.settlebook.api.outbox.domain.VoucherEventPublisher;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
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
