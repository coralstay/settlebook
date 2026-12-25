// ---
// title: settlebook-api/test/ingestion/infra/YogiyoSimNormalizerPropertyAndUnitTest
// description: '요기요 시뮬레이터(YOGIYO_SIM) 봉투형 JSON 정규화기 단위·경계값·QuickTheories 속성 기반·PIT 변이 사멸 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 3번째 배달 플랫폼 요기요(YOGIYO_SIM)의 meta/shop/order 봉투형 웹훅 스키마가 임의 금액 조합과 비정상 페이로드
//   경계값에서도 정확히 NormalizedDeliveryCommand로 정규화·차단되는지 구현 전 테스트 주도 개발(Red)로 먼저 고정해야 한다.
// [동작] 정상 COMPLETED/CANCELLED 정규화, 필수 필드 누락·비정수·64비트 오버플로·범위 외 시각·미지원 이벤트 차단,
//   QuickTheories 500회 무작위 금액 보전 속성을 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests YogiyoSimNormalizerPropertyAndUnitTest :settlebook-api:pitest
// [한계] 서명 검증·DB 적재 통합은 DailyBatchVoucherAndYogiyoIntegrationTest가 담당한다.

package com.settlebook.api.ingestion.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.quicktheories.QuickTheory.qt;
import static org.quicktheories.generators.SourceDSL.longs;

import com.settlebook.api.ingestion.domain.NormalizedDeliveryCommand;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class YogiyoSimNormalizerPropertyAndUnitTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final long FIXED_SEED = 20261221L;
	private final YogiyoSimNormalizer normalizer = new YogiyoSimNormalizer();

	@Test
	void exposesPlatformCodeAndNormalizesCompletedAndCancelledEnvelopes() throws Exception {
		assertThat(normalizer.platformCode()).isEqualTo("YOGIYO_SIM");

		String completedJson = """
			{
			  "meta": {
			    "eventId": "ygy-evt-001",
			    "eventType": "COMPLETED",
			    "occurredAt": "2026-08-10T06:00:00Z"
			  },
			  "shop": {
			    "code": "CK-GANGNAM"
			  },
			  "order": {
			    "id": "YGY-ORD-1001",
			    "grossKrw": 32000,
			    "deliveryKrw": 3000,
			    "yogiyoDiscountKrw": 1000,
			    "franchiseDiscountKrw": 500,
			    "shopDiscountKrw": 500,
			    "coPromoDiscountKrw": 200,
			    "nonTaxableKrw": 1000
			  }
			}
			""";
		NormalizedDeliveryCommand cmd = normalizer.normalize(MAPPER.readTree(completedJson));
		assertThat(cmd.platformCode()).isEqualTo("YOGIYO_SIM");
		assertThat(cmd.externalEventId()).isEqualTo("ygy-evt-001");
		assertThat(cmd.eventType()).isEqualTo(NormalizedDeliveryCommand.EventType.ORDER_COMPLETED);
		assertThat(cmd.storeCode()).isEqualTo("CK-GANGNAM");
		assertThat(cmd.externalOrderId()).isEqualTo("YGY-ORD-1001");
		assertThat(cmd.orderedAt()).isEqualTo(Instant.parse("2026-08-10T06:00:00Z"));
		assertThat(cmd.grossAmountKrw()).isEqualTo(32_000L);
		assertThat(cmd.deliveryFeeKrw()).isEqualTo(3_000L);
		assertThat(cmd.platformCouponKrw()).isEqualTo(1_000L);
		assertThat(cmd.hqCouponKrw()).isEqualTo(500L);
		assertThat(cmd.storeCouponKrw()).isEqualTo(500L);
		assertThat(cmd.sharedPromoCouponKrw()).isEqualTo(200L);
		assertThat(cmd.vatExemptKrw()).isEqualTo(1_000L);

		String cancelledJson = """
			{
			  "meta": {"eventId": "ygy-evt-002", "eventType": "CANCELLED", "occurredAt": "2026-08-10T06:30:00Z"},
			  "shop": {"code": "CK-GANGNAM"},
			  "order": {"id": "YGY-ORD-1001", "grossKrw": 32000}
			}
			""";
		NormalizedDeliveryCommand cancelCmd = normalizer.normalize(MAPPER.readTree(cancelledJson));
		assertThat(cancelCmd.eventType()).isEqualTo(NormalizedDeliveryCommand.EventType.ORDER_CANCELLED);
		assertThat(cancelCmd.deliveryFeeKrw()).isZero();
		assertThat(cancelCmd.platformCouponKrw()).isZero();
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"[]",
		"{}",
		"{\"meta\":{},\"shop\":{\"code\":\"S1\"},\"order\":{\"id\":\"O1\",\"grossKrw\":1000}}",
		"{\"meta\":{\"eventId\":\"e1\",\"eventType\":\"COMPLETED\",\"occurredAt\":\"not-iso\"},\"shop\":{\"code\":\"S1\"},\"order\":{\"id\":\"O1\",\"grossKrw\":1000}}",
		"{\"meta\":{\"eventId\":\"e1\",\"eventType\":\"UNKNOWN\",\"occurredAt\":\"2026-08-10T06:00:00Z\"},\"shop\":{\"code\":\"S1\"},\"order\":{\"id\":\"O1\",\"grossKrw\":1000}}",
		"{\"meta\":{\"eventId\":\"e1\",\"eventType\":\"COMPLETED\",\"occurredAt\":\"2026-08-10T06:00:00Z\"},\"order\":{\"id\":\"O1\",\"grossKrw\":1000}}",
		"{\"meta\":{\"eventId\":\"e1\",\"eventType\":\"COMPLETED\",\"occurredAt\":\"2026-08-10T06:00:00Z\"},\"shop\":{\"code\":\"S1\"}}",
		"{\"meta\":{\"eventId\":\"e1\",\"eventType\":\"COMPLETED\",\"occurredAt\":\"2026-08-10T06:00:00Z\"},\"shop\":{\"code\":\"S1\"},\"order\":{\"id\":\"O1\",\"grossKrw\":12.5}}",
		"{\"meta\":{\"eventId\":\"e1\",\"eventType\":\"COMPLETED\",\"occurredAt\":\"2026-08-10T06:00:00Z\"},\"shop\":{\"code\":\"S1\"},\"order\":{\"id\":\"O1\",\"grossKrw\":99999999999999999999999}}"
	})
	void rejectsMalformedMissingOrNonIntegralYogiyoPayloads(String badJson) throws Exception {
		assertThatThrownBy(() -> normalizer.normalize(MAPPER.readTree(badJson)))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsNullPayload() {
		assertThatThrownBy(() -> normalizer.normalize((JsonNode) null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> normalizer.normalize((String) null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void quickTheoriesVerifiesAllIntegralKrwAmountsPreserveWithoutPrecisionLoss() {
		qt()
			.withFixedSeed(FIXED_SEED)
			.withExamples(500)
			.forAll(
				longs().between(1_000L, 5_000_000L),
				longs().between(0L, 10_000L),
				longs().between(0L, 5_000L),
				longs().between(0L, 5_000L)
			)
			.checkAssert((gross, delivery, yogiyoDisc, hqDisc) -> {
				String json = """
					{
					  "meta":{"eventId":"e-qt","eventType":"ORDER_COMPLETED","occurredAt":"2026-08-10T06:00:00Z"},
					  "shop":{"code":"CK-1"},
					  "order":{"id":"YGY-QT","grossKrw":%d,"deliveryKrw":%d,"yogiyoDiscountKrw":%d,"franchiseDiscountKrw":%d}
					}
					""".formatted(gross, delivery, yogiyoDisc, hqDisc);
				try {
					NormalizedDeliveryCommand out = normalizer.normalize(MAPPER.readTree(json));
					assertThat(out.grossAmountKrw()).isEqualTo(gross);
					assertThat(out.deliveryFeeKrw()).isEqualTo(delivery);
					assertThat(out.platformCouponKrw()).isEqualTo(yogiyoDisc);
					assertThat(out.hqCouponKrw()).isEqualTo(hqDisc);
				} catch (Exception ex) {
					throw new AssertionError(ex);
				}
			});
	}
}
