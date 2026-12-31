// ---
// title: settlebook-api/ingestion/api/DeliveryWebhookController
// description: 'HMAC 서명 검증을 통과한 배달 플랫폼 웹훅 이벤트를 수신해 적재 서비스로 위임하는 REST 컨트롤러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 외부 배달 플랫폼 콜백을 인증 필터 검증 결과에 묶어 안전하게 적재 파이프라인으로 전달해야 한다.
// [동작] POST /webhooks/{platform}/events 요청에서 WebhookAuthenticationToken 주체의 테넌트·플랫폼 식별자와
//   원문 JSON·서명 헤더를 추출해 DeliveryEventIngestionService에 위임하고 HTTP 202를 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest,
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 서명 검증·리플레이 차단은 앞단 보안 필터에 위임하며 컨트롤러 자체에서는 원문 스키마 사전 검증을 수행하지 않는다.

package com.settlebook.api.ingestion.api;

import com.settlebook.api.ingestion.application.DeliveryEventIngestionService;
import com.settlebook.api.kernel.WebhookPrincipal;
import com.settlebook.api.kernel.WebhookSignatureHeaders;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Production delivery webhook receiver authenticated by WebhookSignatureVerificationFilter.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/webhooks")
public class DeliveryWebhookController {

	private final DeliveryEventIngestionService ingestionService;

	@PostMapping("/{platform}/events")
	@PreAuthorize("hasRole('WEBHOOK')")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public DeliveryEventIngestionService.IngestionOutcome receiveEvent(
		@PathVariable("platform") String platform,
		@RequestHeader(name = WebhookSignatureHeaders.HEADER_SIGNATURE, required = false) String signatureHeader,
		@RequestBody String rawBody,
		Authentication authentication
	) {
		var principal = (WebhookPrincipal) authentication.getPrincipal();
		return ingestionService.ingest(principal.tenantId(), principal.platformCode(), signatureHeader, rawBody);
	}
}
