package com.settlebook.api.settlement.api;

import com.settlebook.api.security.WebhookAuthenticationToken;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * M2 webhook receiver entry point proving HMAC-SHA256 authentication & body caching end-to-end.
 * Wired to full raw-event persistence, normalization, ledger posting, and outbox relay in M3.
 */
@RestController
@RequestMapping("/webhooks")
public class WebhookProbeController {

	@PostMapping("/{platform}/events")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public WebhookAckResponse receiveEvent(
		@PathVariable("platform") String platform,
		@RequestBody Map<String, Object> payload,
		Authentication authentication
	) {
		var principal = (WebhookAuthenticationToken.WebhookPrincipal) authentication.getPrincipal();
		Object externalEventId = payload.getOrDefault("eventId", payload.get("event_id"));
		return new WebhookAckResponse(
			"ACCEPTED",
			principal.tenantId(),
			principal.platformCode(),
			externalEventId != null ? externalEventId.toString() : "unknown",
			Instant.now()
		);
	}

	public record WebhookAckResponse(
		String status,
		UUID tenantId,
		String platformCode,
		String externalEventId,
		Instant acceptedAt
	) {
	}
}
