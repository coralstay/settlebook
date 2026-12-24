// ---
// title: external-simulator/delivery/api/DeliveryWebhookDispatcherController
// description: '배달 웹훅 시뮬레이션 요청을 검증해 DeliveryWebhookDispatchService에 위임하는 얇은 REST 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 컨트롤러에서 RestClient HTTP 전송과 SSRF 검증 로직을 제거해 순수 HTTP 요청/응답 변환에만 집중시킨다.
// [동작] POST /sim/delivery/dispatch 요청을 DispatchCommand로 변환해 DeliveryWebhookDispatchService에 위임하고
//   유효성 위반(IllegalArgumentException)을 HTTP 400으로 매핑한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] BAEMIN_SIM, COUPANG_EATS_SIM, YOGIYO_SIM 세 플랫폼만 지원한다.

package com.settlebook.simulator.delivery.api;

import com.settlebook.simulator.delivery.application.DeliveryWebhookDispatchService;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.DispatchCommand;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.DispatchOutcome;
import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
@RequestMapping("/sim/delivery")
public class DeliveryWebhookDispatcherController {

	private final DeliveryWebhookDispatchService dispatchService;

	@PostMapping("/dispatch")
	public DispatchResult dispatch(@Valid @RequestBody DispatchRequest request) {
		try {
			DispatchOutcome outcome = dispatchService.dispatch(toCommand(request));
			return new DispatchResult(
				outcome.platformCode(),
				outcome.endpoint(),
				outcome.dispatchedCount(),
				outcome.statusCodes(),
				outcome.responses()
			);
		} catch (IllegalArgumentException validationException) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, validationException.getMessage(), validationException);
		}
	}

	private static DispatchCommand toCommand(DispatchRequest request) {
		return new DispatchCommand(
			request.platformCode(),
			request.tenantCode(),
			request.webhookSecret(),
			request.storeCode(),
			request.eventId(),
			request.orderId(),
			request.eventType(),
			request.orderedAt(),
			request.grossAmountKrw(),
			request.deliveryFeeKrw(),
			request.platformCouponKrw(),
			request.hqCouponKrw(),
			request.storeCouponKrw(),
			request.sharedPromoCouponKrw(),
			request.vatExemptKrw(),
			request.duplicateCount(),
			request.targetBaseUrl()
		);
	}

	public record DispatchRequest(
		@NotBlank String platformCode,
		@NotBlank String tenantCode,
		@NotBlank String webhookSecret,
		@NotBlank String storeCode,
		@NotBlank String eventId,
		@NotBlank String orderId,
		@NotBlank String eventType,
		Instant orderedAt,
		@Min(1) long grossAmountKrw,
		@Min(0) long deliveryFeeKrw,
		@Min(0) long platformCouponKrw,
		@Min(0) long hqCouponKrw,
		@Min(0) long storeCouponKrw,
		@Min(0) long sharedPromoCouponKrw,
		@Min(0) long vatExemptKrw,
		@Min(0) @Max(DeliveryWebhookModels.MAX_DUPLICATE_COUNT) int duplicateCount,
		String targetBaseUrl
	) {
	}

	public record DispatchResult(
		String platformCode,
		String endpoint,
		int dispatchedCount,
		List<Integer> statusCodes,
		List<String> responses
	) {
	}
}
