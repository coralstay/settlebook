package com.settlebook.api.ingestion;

import com.settlebook.api.security.WebhookAuthenticationToken;
import com.settlebook.api.security.WebhookHmacSigner;
import org.springframework.http.HttpStatus;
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
@RequestMapping("/webhooks")
public class DeliveryWebhookController {

	private final DeliveryEventIngestionService ingestionService;

	public DeliveryWebhookController(DeliveryEventIngestionService ingestionService) {
		this.ingestionService = ingestionService;
	}

	@PostMapping("/{platform}/events")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public DeliveryEventIngestionService.IngestionOutcome receiveEvent(
		@PathVariable("platform") String platform,
		@RequestHeader(name = WebhookHmacSigner.HEADER_SIGNATURE, required = false) String signatureHeader,
		@RequestBody String rawBody,
		Authentication authentication
	) {
		var principal = (WebhookAuthenticationToken.WebhookPrincipal) authentication.getPrincipal();
		return ingestionService.ingest(principal.tenantId(), principal.platformCode(), signatureHeader, rawBody);
	}
}
