// ---
// title: external-simulator/delivery/domain/DeliveryWebhookModels
// description: '배달 웹훅 시뮬레이션 명령·전송 결과·아웃바운드 HTTP 전송 및 페이로드 서명 포트 정의'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 웹훅 발송 컨트롤러·응용 서비스·JSON/HTTP 인프라 어댑터가 컨트롤러 내부 DTO에 역의존하지 않도록
//   순수 도메인 명령·결과 모델과 아웃바운드 포트를 delivery.domain 경계에 정의한다.
// [동작] DispatchCommand, DispatchOutcome, WebhookHttpDeliveryResponse 레코드와 PayloadFormatter,
//   WebhookDispatchPort 인터페이스를 선언한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] BAEMIN_SIM, COUPANG_EATS_SIM, YOGIYO_SIM 세 플랫폼의 단일 이벤트 발송 계약만 표현한다.

package com.settlebook.simulator.delivery.domain;

import java.time.Instant;
import java.util.List;

public final class DeliveryWebhookModels {

	public static final int MAX_DUPLICATE_COUNT = 5;

	private DeliveryWebhookModels() {
	}

	public record DispatchCommand(
		String platformCode,
		String tenantCode,
		String webhookSecret,
		String storeCode,
		String eventId,
		String orderId,
		String eventType,
		Instant orderedAt,
		long grossAmountKrw,
		long deliveryFeeKrw,
		long platformCouponKrw,
		long hqCouponKrw,
		long storeCouponKrw,
		long sharedPromoCouponKrw,
		long vatExemptKrw,
		int duplicateCount,
		String targetBaseUrl
	) {
	}

	public record DispatchOutcome(
		String platformCode,
		String endpoint,
		int dispatchedCount,
		List<Integer> statusCodes,
		List<String> responses
	) {
	}

	public record WebhookHttpDeliveryResponse(int statusCode, String responseBody) {
	}

	public interface WebhookPayloadBuilder {
		String buildPlatformPayload(String platformCode, DispatchCommand dispatchCommand, Instant orderedAt);

		String signHmac(String webhookSecret, long timestampSeconds, byte[] bodyBytes);
	}

	public interface WebhookHttpDispatcher {
		WebhookHttpDeliveryResponse sendWebhook(
			String endpointUrl,
			String tenantCode,
			long timestampSeconds,
			String signatureHeader,
			byte[] bodyBytes
		);
	}
}
