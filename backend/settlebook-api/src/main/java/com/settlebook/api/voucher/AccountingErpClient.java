package com.settlebook.api.voucher;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * Spring Boot 4 / Spring Framework 7 declarative HTTP Service Client for external Accounting ERP integration.
 */
@HttpExchange("/erp/v1")
public interface AccountingErpClient {

	@PostExchange("/vouchers")
	ErpVoucherResponse postVoucher(@RequestBody ErpVoucherRequest request);

	record ErpVoucherRequest(
		UUID tenantId,
		String idempotencyKey,
		LocalDate businessDate,
		String entryType,
		String description,
		List<ErpVoucherLine> lines
	) {
	}

	record ErpVoucherLine(
		String entrySide,
		String accountCode,
		String accountName,
		long amountKrw,
		String memo
	) {
	}

	record ErpVoucherResponse(
		String externalVoucherNo,
		String status,
		long totalAmountKrw,
		Instant postedAt
	) {
	}
}
