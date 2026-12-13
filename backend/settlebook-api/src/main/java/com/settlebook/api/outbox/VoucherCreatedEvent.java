package com.settlebook.api.outbox;

import java.time.LocalDate;
import java.util.UUID;

public record VoucherCreatedEvent(
	UUID outboxEventId,
	UUID tenantId,
	UUID voucherId,
	UUID ledgerEntryId,
	LocalDate businessDate,
	String topicName
) {
}
