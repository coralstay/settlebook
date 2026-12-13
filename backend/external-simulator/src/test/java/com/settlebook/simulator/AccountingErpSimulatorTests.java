package com.settlebook.simulator;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class AccountingErpSimulatorTests {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@BeforeEach
	void resetSimulator() throws Exception {
		mockMvc.perform(delete("/sim/chaos")).andExpect(status().isOk());
		mockMvc.perform(delete("/erp/v1/vouchers")).andExpect(status().isNoContent());
	}

	@Test
	void idempotentVoucherPostingAndChaosFaultInjectionWork() throws Exception {
		UUID tenantId = UUID.randomUUID();
		String validVoucher = """
			{
			  "tenantId": "%s",
			  "idempotencyKey": "voucher-idem-1",
			  "businessDate": "2026-12-13",
			  "entryType": "ORIGINAL",
			  "description": "Balanced voucher",
			  "lines": [
			    {"entrySide": "DEBIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 30000},
			    {"entrySide": "CREDIT", "accountCode": "4010", "accountName": "Sales", "amountKrw": 30000}
			  ]
			}
			""".formatted(tenantId);

		// 1. First post succeeds
		MvcResult first = mockMvc.perform(post("/erp/v1/vouchers")
				.contentType(MediaType.APPLICATION_JSON)
				.content(validVoucher))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("POSTED"))
			.andExpect(jsonPath("$.totalAmountKrw").value(30000))
			.andReturn();
		String firstVoucherNo = objectMapper.readTree(first.getResponse().getContentAsString())
			.get("externalVoucherNo").asText();

		// 2. Duplicate post with same idempotencyKey returns exact same voucherNo and does not double-count
		mockMvc.perform(post("/erp/v1/vouchers")
				.contentType(MediaType.APPLICATION_JSON)
				.content(validVoucher))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.externalVoucherNo").value(firstVoucherNo));

		mockMvc.perform(get("/erp/v1/vouchers").param("tenantId", tenantId.toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.count").value(1))
			.andExpect(jsonPath("$.netPostedAmountKrw").value(30000));

		// 3. Inject HTTP_503 for next 1 call -> returns 503 then auto-recovers
		mockMvc.perform(put("/sim/chaos")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"erpFailureMode":"HTTP_503","failNextCount":1,"latencyMs":0}
					"""))
			.andExpect(status().isOk());

		mockMvc.perform(post("/erp/v1/vouchers")
				.contentType(MediaType.APPLICATION_JSON)
				.content(validVoucher))
			.andExpect(status().isServiceUnavailable());

		// 4. Inject HTTP_429 -> returns 429 with Retry-After header
		mockMvc.perform(put("/sim/chaos")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"erpFailureMode":"HTTP_429","failNextCount":1,"latencyMs":0}
					"""))
			.andExpect(status().isOk());

		mockMvc.perform(post("/erp/v1/vouchers")
				.contentType(MediaType.APPLICATION_JSON)
				.content(validVoucher))
			.andExpect(status().isTooManyRequests())
			.andExpect(header().exists("Retry-After"));
	}
}
