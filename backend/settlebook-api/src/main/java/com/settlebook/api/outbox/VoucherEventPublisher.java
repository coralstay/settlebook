package com.settlebook.api.outbox;

/**
 * Outbound messaging port decoupled from the specific cloud message broker.
 */
public interface VoucherEventPublisher {

	void publish(VoucherCreatedEvent event);
}
