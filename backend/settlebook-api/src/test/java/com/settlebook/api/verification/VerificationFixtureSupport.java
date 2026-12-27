// ---
// title: settlebook-api/test/verification/VerificationFixtureSupport
// description: 'Cycle 6 차분·증분 통합 테스트가 공유하는 테넌트·매장·3대 배달 플랫폼 웹훅·전표 정산 픽스처 헬퍼'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-27'
// updated_date: '2026-12-27'
// ---
// [왜] DifferentialPostgreSqlReconciliationTest와 IncrementalProjectionAndDeltaParityIntegrationTest가 동일한
//   테넌트 시드·3대 배달 플랫폼 웹훅 JSON 조립·전표 상태 전이 보일러플레이트를 중복 보유하면 유지보수 비용과 SonarQube 중복 지표가 증가한다.
// [동작] 테넌트/매장/사용자 시드, BAEMIN_SIM·COUPANG_EATS_SIM·YOGIYO_SIM 웹훅 수집, 주문 식별자 조회,
//   영업일 단위 전표 SENT 전이 헬퍼를 패키지 전용 정적/컴포넌트 유틸리티로 제공한다.
// [확인] DifferentialPostgreSqlReconciliationTest 및 IncrementalProjectionAndDeltaParityIntegrationTest 실행으로 검증한다.
// [한계] 테스트 전용 픽스처 헬퍼이며 운영 코드 경로에서는 참조할 수 없다.

package com.settlebook.api.verification;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

final class VerificationFixtureSupport {

	private VerificationFixtureSupport() {
	}

	static void seedTenantWithStoresAndAdmin(
		FixtureDependencies dependencies,
		UUID tenantId,
		String tenantCodePrefix,
		String tenantDisplayName,
		List<StoreSeed> stores,
		UUID adminUserId,
		String adminEmail,
		Instant seedTime
	) {
		dependencies.tenantRepository().saveAndFlush(new TenantEntity(
			tenantId,
			tenantCodePrefix,
			tenantDisplayName,
			"ACTIVE",
			seedTime,
			seedTime
		));
		dependencies.tenantTransactionExecutor().executeAsTenant(tenantId, () -> {
			for (StoreSeed storeSeed : stores) {
				dependencies.storeRepository().saveAndFlush(new StoreEntity(
					storeSeed.storeId(),
					tenantId,
					storeSeed.storeCode(),
					storeSeed.storeName(),
					storeSeed.businessRegistrationNo(),
					"ACTIVE",
					seedTime,
					seedTime
				));
			}
			return null;
		});
		dependencies.userRepository().saveAndFlush(new UserEntity(
			adminUserId,
			tenantId,
			adminEmail,
			dependencies.passwordEncoder().encode("StrongPass!2026"),
			"TENANT_ADMIN",
			true,
			seedTime,
			seedTime
		));
	}

	static UUID findOrderIdByExternalId(
		TenantTransactionExecutor tenantTransactionExecutor,
		JdbcTemplate jdbcTemplate,
		UUID tenantId,
		String externalOrderId
	) {
		return tenantTransactionExecutor.executeAsTenantReadOnly(tenantId, () ->
			jdbcTemplate.queryForObject(
				"SELECT id FROM normalized_orders WHERE external_order_id = ?",
				UUID.class,
				externalOrderId
			)
		);
	}

	static void markAllVouchersSentForDate(
		TenantTransactionExecutor tenantTransactionExecutor,
		JdbcTemplate jdbcTemplate,
		UUID tenantId,
		LocalDate businessDate,
		String externalVoucherPrefix
	) {
		tenantTransactionExecutor.executeAsTenant(tenantId, () -> {
			jdbcTemplate.update(
				"UPDATE accounting_vouchers SET status = 'SENT', "
					+ "external_voucher_no = ? || LEFT(id::text, 8), sent_at = NOW() "
					+ "WHERE business_date = ?",
				externalVoucherPrefix,
				Date.valueOf(businessDate)
			);
			jdbcTemplate.update(
				"UPDATE outbox_events SET status = 'PUBLISHED', published_at = NOW() "
					+ "WHERE aggregate_id IN (SELECT id FROM accounting_vouchers WHERE business_date = ?)",
				Date.valueOf(businessDate)
			);
			return null;
		});
	}

	static void ingestOrderWebhook(
		DeliveryEventIngestionService ingestionService,
		UUID tenantId,
		WebhookOrderFixture orderFixture
	) {
		String payload = switch (orderFixture.platformCode()) {
			case "BAEMIN_SIM" -> formatBaeminPayload(orderFixture);
			case "COUPANG_EATS_SIM" -> formatCoupangPayload(orderFixture);
			case "YOGIYO_SIM" -> formatYogiyoPayload(orderFixture);
			default -> throw new IllegalArgumentException("Unsupported simulator platform: " + orderFixture.platformCode());
		};
		ingestionService.ingest(tenantId, orderFixture.platformCode(), null, payload);
	}

	private static String formatBaeminPayload(WebhookOrderFixture fixture) {
		return """
			{
			  "eventId": "%s",
			  "eventType": "%s",
			  "storeCode": "%s",
			  "orderNo": "%s",
			  "orderedAt": "%s",
			  "amounts": {
			    "foodAmount": %d,
			    "deliveryTip": %d,
			    "baeminCoupon": %d,
			    "brandCoupon": %d,
			    "storeCoupon": %d,
			    "sharedPromoCoupon": %d,
			    "vatExemptAmount": %d
			  }
			}
			""".formatted(
				fixture.eventId(),
				fixture.eventType(),
				fixture.storeCode(),
				fixture.externalOrderId(),
				fixture.orderedAtIso(),
				fixture.grossAmountKrw(),
				fixture.deliveryFeeKrw(),
				fixture.platformCouponKrw(),
				fixture.hqCouponKrw(),
				fixture.storeCouponKrw(),
				fixture.sharedPromoCouponKrw(),
				fixture.vatExemptKrw()
			);
	}

	private static String formatCoupangPayload(WebhookOrderFixture fixture) {
		long orderedEpochMillis = OffsetDateTime.parse(fixture.orderedAtIso()).toInstant().toEpochMilli();
		return """
			{
			  "event_id": "%s",
			  "action": "%s",
			  "merchant_store_id": "%s",
			  "order_id": "%s",
			  "created_at_epoch_ms": %d,
			  "gross_krw": %d,
			  "rider_fee_krw": %d,
			  "platform_coupon_krw": %d,
			  "brand_coupon_krw": %d,
			  "store_coupon_krw": %d,
			  "promo_shared_krw": %d,
			  "tax_free_krw": %d
			}
			""".formatted(
				fixture.eventId(),
				fixture.eventType(),
				fixture.storeCode(),
				fixture.externalOrderId(),
				orderedEpochMillis,
				fixture.grossAmountKrw(),
				fixture.deliveryFeeKrw(),
				fixture.platformCouponKrw(),
				fixture.hqCouponKrw(),
				fixture.storeCouponKrw(),
				fixture.sharedPromoCouponKrw(),
				fixture.vatExemptKrw()
			);
	}

	private static String formatYogiyoPayload(WebhookOrderFixture fixture) {
		return """
			{
			  "meta": {
			    "eventId": "%s",
			    "eventType": "%s",
			    "occurredAt": "%s"
			  },
			  "shop": {
			    "code": "%s"
			  },
			  "order": {
			    "id": "%s",
			    "grossKrw": %d,
			    "deliveryKrw": %d,
			    "yogiyoDiscountKrw": %d,
			    "franchiseDiscountKrw": %d,
			    "shopDiscountKrw": %d,
			    "coPromoDiscountKrw": %d,
			    "nonTaxableKrw": %d
			  }
			}
			""".formatted(
				fixture.eventId(),
				fixture.eventType(),
				fixture.orderedAtIso(),
				fixture.storeCode(),
				fixture.externalOrderId(),
				fixture.grossAmountKrw(),
				fixture.deliveryFeeKrw(),
				fixture.platformCouponKrw(),
				fixture.hqCouponKrw(),
				fixture.storeCouponKrw(),
				fixture.sharedPromoCouponKrw(),
				fixture.vatExemptKrw()
			);
	}

	record FixtureDependencies(
		TenantRepository tenantRepository,
		StoreRepository storeRepository,
		UserRepository userRepository,
		PasswordEncoder passwordEncoder,
		TenantTransactionExecutor tenantTransactionExecutor
	) {
	}

	record StoreSeed(
		UUID storeId,
		String storeCode,
		String storeName,
		String businessRegistrationNo
	) {
	}

	record WebhookOrderFixture(
		String platformCode,
		String eventId,
		String externalOrderId,
		String eventType,
		String storeCode,
		String orderedAtIso,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long platformCouponKrw,
		long hqCouponKrw,
		long storeCouponKrw,
		long sharedPromoCouponKrw,
		long vatExemptKrw
	) {
	}
}
