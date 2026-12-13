package com.settlebook.api.outbox;

import com.settlebook.api.voucher.VoucherDispatchService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * In-process fallback publisher used when Google Cloud Pub/Sub is explicitly disabled in lightweight tests.
 */
@Component
@ConditionalOnProperty(prefix = "spring.cloud.gcp.pubsub", name = "enabled", havingValue = "false")
public class DirectVoucherEventPublisher implements VoucherEventPublisher {

	private final VoucherDispatchService voucherDispatchService;

	public DirectVoucherEventPublisher(VoucherDispatchService voucherDispatchService) {
		this.voucherDispatchService = voucherDispatchService;
	}

	@Override
	public void publish(VoucherCreatedEvent event) {
		voucherDispatchService.dispatch(event.tenantId(), event.voucherId());
	}
}
