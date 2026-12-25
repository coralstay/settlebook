// ---
// title: external-simulator/test/AccountingErpSimulatorTests
// description: '외부 회계 ERP 시뮬레이터의 전표 멱등 저장과 503·429 카오스 장애 주입 통합 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 외부 회계 ERP 시뮬레이터가 동일 idempotencyKey 재전송 시 중복 기표를 방지하고,
//   /sim/chaos 설정에 따라 HTTP 503과 Retry-After 포함 HTTP 429를 정확히 반환하는지 검증한다.
// [동작] 준비: @BeforeEach로 /sim/chaos와 /erp/v1/vouchers 초기화 후 차대변 균형 전표 JSON 구성 →
//   실행: 동일 전표 2회 POST, 테넌트 조회 GET, HTTP_503 및 HTTP_429(failNextCount=1) 주입 후 재호출 →
//   단언: 동일 externalVoucherNo·count=1·netPostedAmountKrw=30000 및 503·429(Retry-After 헤더) 응답 검증.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-13).
// [한계] 차대변 불균형 전표 400 거부, REVERSAL 역분개 순합계 차감, TIMEOUT(504) 모드,
//   그리고 DeliveryWebhookDispatcherController(/sim/delivery/dispatch) 경로는 덮지 않는다.

package com.settlebook.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.simulator.delivery.domain.DeliveryWebhookModels.DispatchCommand;
import com.settlebook.simulator.delivery.infra.SimulatedWebhookPayloadFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
			.get("externalVoucherNo").asString();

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

	@Test
	void owaspGuardsRejectSsrfTargetUrlExcessiveDuplicatesAndClampChaosBounds() throws Exception {
		// 1. OWASP A10 SSRF: arbitrary targetBaseUrl must be rejected with 400 Bad Request
		mockMvc.perform(post("/sim/delivery/dispatch")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "platformCode": "BAEMIN_SIM",
					  "tenantCode": "CHICKEN_KING",
					  "webhookSecret": "sec",
					  "storeCode": "CK-GANGNAM",
					  "eventId": "evt-ssrf",
					  "orderId": "ord-ssrf",
					  "eventType": "ORDER_COMPLETED",
					  "grossAmountKrw": 10000,
					  "duplicateCount": 1,
					  "targetBaseUrl": "http://169.254.169.254/computeMetadata/v1"
					}
					"""))
			.andExpect(status().isBadRequest());

		// 2. OWASP API4 amplification guard: duplicateCount > 5 must be rejected with 400
		mockMvc.perform(post("/sim/delivery/dispatch")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "platformCode": "BAEMIN_SIM",
					  "tenantCode": "CHICKEN_KING",
					  "webhookSecret": "sec",
					  "storeCode": "CK-GANGNAM",
					  "eventId": "evt-amp",
					  "orderId": "ord-amp",
					  "eventType": "ORDER_COMPLETED",
					  "grossAmountKrw": 10000,
					  "duplicateCount": 99
					}
					"""))
			.andExpect(status().isBadRequest());

		// 3. OWASP API4 chaos resource bounds: latencyMs clamped to 5000 and failNextCount clamped to 50
		mockMvc.perform(put("/sim/chaos")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"erpFailureMode":"HTTP_503","failNextCount":9999,"latencyMs":999999}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.remainingFailures").value(50))
			.andExpect(jsonPath("$.latencyMs").value(5000));
	}

	@Test
	void concurrentChaosCasAndIdempotentErpPostingAreStrictlyLinearizable() throws Exception {
		UUID tenantId = UUID.randomUUID();
		String validVoucher = """
			{
			  "tenantId": "%s",
			  "idempotencyKey": "voucher-conc-cas",
			  "businessDate": "2026-12-14",
			  "entryType": "ORIGINAL",
			  "description": "Concurrent balanced voucher",
			  "lines": [
			    {"entrySide": "DEBIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 30000},
			    {"entrySide": "CREDIT", "accountCode": "4010", "accountName": "Sales", "amountKrw": 30000}
			  ]
			}
			""".formatted(tenantId);

		// Configure exact 5 bounded 503 failures under lock-free CAS
		mockMvc.perform(put("/sim/chaos")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"erpFailureMode":"HTTP_503","failNextCount":5,"latencyMs":0}
					"""))
			.andExpect(status().isOk());

		int threads = 20;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		AtomicInteger status503 = new AtomicInteger();
		AtomicInteger status200 = new AtomicInteger();
		List<String> voucherNos = java.util.Collections.synchronizedList(new ArrayList<>());

		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					try {
						go.await(10, TimeUnit.SECONDS);
						MvcResult res = mockMvc.perform(post("/erp/v1/vouchers")
								.contentType(MediaType.APPLICATION_JSON)
								.content(validVoucher))
							.andReturn();
						int code = res.getResponse().getStatus();
						if (code == 503) {
							status503.incrementAndGet();
						} else if (code == 200) {
							status200.incrementAndGet();
							voucherNos.add(objectMapper.readTree(res.getResponse().getContentAsString())
								.get("externalVoucherNo").asString());
						}
					} catch (Exception ex) {
						throw new RuntimeException(ex);
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			for (Future<?> f : futures) {
				f.get(15, TimeUnit.SECONDS);
			}
		}

		// Lock-free CAS guarantees exact 5 failures and 15 idempotent successes all sharing 1 externalVoucherNo
		assertThat(status503.get()).isEqualTo(5);
		assertThat(status200.get()).isEqualTo(15);
		assertThat(voucherNos).hasSize(15);
		assertThat(voucherNos.stream().distinct().count()).isEqualTo(1L);

		mockMvc.perform(get("/erp/v1/vouchers").param("tenantId", tenantId.toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.count").value(1))
			.andExpect(jsonPath("$.netPostedAmountKrw").value(30000));
	}

	@Test
	void voucherLineAmountOverflowReturns400InsteadOfSilentWrapAround() throws Exception {
		UUID tenantId = UUID.randomUUID();
		String overflowVoucher = """
			{
			  "tenantId": "%s",
			  "idempotencyKey": "overflow-probe-1",
			  "businessDate": "2026-12-14",
			  "entryType": "ORIGINAL",
			  "description": "64-bit overflow probe",
			  "lines": [
			    {"entrySide": "DEBIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 9223372036854775807},
			    {"entrySide": "DEBIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 100},
			    {"entrySide": "CREDIT", "accountCode": "4010", "accountName": "Sales", "amountKrw": 100}
			  ]
			}
			""".formatted(tenantId);

		mockMvc.perform(post("/erp/v1/vouchers")
				.contentType(MediaType.APPLICATION_JSON)
				.content(overflowVoucher))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error").value("AMOUNT_OVERFLOW"));
	}

	@Test
	void commitThenTimeoutPersistsVoucherSupportsFilteredLookupAndSingleDelete() throws Exception {
		UUID tenantId = UUID.randomUUID();
		String payload = """
			{
			  "tenantId": "%s",
			  "idempotencyKey": "VCH:COMMIT_TIMEOUT:1",
			  "businessDate": "2026-12-17",
			  "entryType": "ORIGINAL",
			  "description": "Commit then timeout probe",
			  "lines": [
			    {"entrySide": "DEBIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 22000},
			    {"entrySide": "CREDIT", "accountCode": "4010", "accountName": "Sales", "amountKrw": 22000}
			  ]
			}
			""".formatted(tenantId);

		mockMvc.perform(put("/sim/chaos")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"erpFailureMode\":\"COMMIT_THEN_TIMEOUT\",\"failNextCount\":1,\"latencyMs\":0}"))
			.andExpect(status().isOk());

		// Returns 504 even though voucher was committed to store
		mockMvc.perform(post("/erp/v1/vouchers")
				.contentType(MediaType.APPLICATION_JSON)
				.content(payload))
			.andExpect(status().isGatewayTimeout())
			.andExpect(jsonPath("$.error").value("ERP_COMMIT_THEN_TIMEOUT"));

		// Filtered GET by tenantId + businessDate + idempotencyKey discovers the persisted voucher
		MvcResult lookup = mockMvc.perform(get("/erp/v1/vouchers")
				.param("tenantId", tenantId.toString())
				.param("businessDate", "2026-12-17")
				.param("idempotencyKey", "VCH:COMMIT_TIMEOUT:1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.count").value(1))
			.andReturn();
		String voucherNo = objectMapper.readTree(lookup.getResponse().getContentAsString())
			.path("vouchers").get(0).path("externalVoucherNo").asString();

		// Single-voucher delete removes it cleanly for external divergence experiments
		mockMvc.perform(delete("/erp/v1/vouchers/" + voucherNo))
			.andExpect(status().isNoContent());

		mockMvc.perform(get("/erp/v1/vouchers")
				.param("tenantId", tenantId.toString())
				.param("businessDate", "2026-12-17"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.count").value(0));
	}

	@Test
	void telemetryTracksPostAndGetDeltasAndTenantScopedDeleteIsolatesTenants() throws Exception {
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		MvcResult beforeRes = mockMvc.perform(get("/erp/v1/vouchers/telemetry"))
			.andExpect(status().isOk())
			.andReturn();
		var beforeNode = objectMapper.readTree(beforeRes.getResponse().getContentAsString());
		long postBefore = beforeNode.get("postCalls").asLong();
		long getBefore = beforeNode.get("getProbes").asLong();

		for (UUID tid : List.of(tenantA, tenantB)) {
			String body = """
				{
				  "tenantId": "%s",
				  "idempotencyKey": "VCH:TEL:%s",
				  "businessDate": "2026-12-17",
				  "entryType": "ORIGINAL",
				  "description": "Telemetry test",
				  "lines": [
				    {"entrySide": "DEBIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 10000},
				    {"entrySide": "CREDIT", "accountCode": "4010", "accountName": "Sales", "amountKrw": 10000}
				  ]
				}
				""".formatted(tid, tid);
			mockMvc.perform(post("/erp/v1/vouchers").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk());
		}

		mockMvc.perform(get("/erp/v1/vouchers").param("tenantId", tenantA.toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.count").value(1));

		MvcResult afterRes = mockMvc.perform(get("/erp/v1/vouchers/telemetry"))
			.andExpect(status().isOk())
			.andReturn();
		var afterNode = objectMapper.readTree(afterRes.getResponse().getContentAsString());
		assertThat(afterNode.get("postCalls").asLong() - postBefore).isEqualTo(2L);
		assertThat(afterNode.get("getProbes").asLong() - getBefore).isEqualTo(1L);

		// Deleting tenantA leaves tenantB intact
		mockMvc.perform(delete("/erp/v1/vouchers").param("tenantId", tenantA.toString()))
			.andExpect(status().isNoContent());

		mockMvc.perform(get("/erp/v1/vouchers").param("tenantId", tenantA.toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.count").value(0));
		mockMvc.perform(get("/erp/v1/vouchers").param("tenantId", tenantB.toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.count").value(1));
	}

	@Test
	void yogiyoPayloadFactoryFormatsEnvelopeSchemaAndAcceptsYogiyoDispatchValidation() throws Exception {
		SimulatedWebhookPayloadFactory factory = new SimulatedWebhookPayloadFactory(objectMapper);
		var dispatchCommand = new DispatchCommand(
			"YOGIYO_SIM", "CHICKEN_KING", "dev-yogiyo-hmac-secret", "CK-GANGNAM",
			"ygy-evt-1", "YGY-1001", "ORDER_COMPLETED", Instant.parse("2026-08-12T06:00:00Z"),
			32_000L, 3_000L, 1_000L, 500L, 500L, 200L, 0L, 1, null
		);
		String payload = factory.buildPlatformPayload("YOGIYO_SIM", dispatchCommand, Instant.parse("2026-08-12T06:00:00Z"));
		var node = objectMapper.readTree(payload);
		assertThat(node.path("meta").path("eventId").asString()).isEqualTo("ygy-evt-1");
		assertThat(node.path("meta").path("eventType").asString()).isEqualTo("COMPLETED");
		assertThat(node.path("shop").path("code").asString()).isEqualTo("CK-GANGNAM");
		assertThat(node.path("order").path("id").asString()).isEqualTo("YGY-1001");
		assertThat(node.path("order").path("grossKrw").asLong()).isEqualTo(32_000L);
		assertThat(node.path("order").path("yogiyoDiscountKrw").asLong()).isEqualTo(1_000L);
	}

	@Test
	void partialRefundAdjustmentVoucherSubtractsFromNetPostedAmountWhileManualAdjustmentAdds() throws Exception {
		UUID tenantId = UUID.randomUUID();
		String originalVoucher = """
			{
			  "tenantId": "%s",
			  "idempotencyKey": "VCH:ORIG:10C",
			  "businessDate": "2026-12-18",
			  "entryType": "ORIGINAL",
			  "description": "Original order voucher",
			  "lines": [
			    {"entrySide": "DEBIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 30000},
			    {"entrySide": "CREDIT", "accountCode": "4010", "accountName": "Sales", "amountKrw": 30000}
			  ]
			}
			""".formatted(tenantId);
		String partialRefundVoucher = """
			{
			  "tenantId": "%s",
			  "idempotencyKey": "VCH:PREF:10C",
			  "businessDate": "2026-12-18",
			  "entryType": "ADJUSTMENT",
			  "description": "Partial refund voucher",
			  "lines": [
			    {"entrySide": "DEBIT", "accountCode": "4090", "accountName": "Refund Allowance", "amountKrw": 8000},
			    {"entrySide": "CREDIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 8000}
			  ]
			}
			""".formatted(tenantId);
		String manualAdjustmentVoucher = """
			{
			  "tenantId": "%s",
			  "idempotencyKey": "VCH:ADJ:10C",
			  "businessDate": "2026-12-18",
			  "entryType": "ADJUSTMENT",
			  "description": "Manual adjustment voucher",
			  "lines": [
			    {"entrySide": "DEBIT", "accountCode": "8310", "accountName": "Commission", "amountKrw": 2000},
			    {"entrySide": "CREDIT", "accountCode": "1080", "accountName": "Receivable", "amountKrw": 2000}
			  ]
			}
			""".formatted(tenantId);

		for (String payload : List.of(originalVoucher, partialRefundVoucher, manualAdjustmentVoucher)) {
			mockMvc.perform(post("/erp/v1/vouchers")
					.contentType(MediaType.APPLICATION_JSON)
					.content(payload))
				.andExpect(status().isOk());
		}

		// 30,000 (ORIGINAL) + 2,000 (manual ADJUSTMENT) - 8,000 (VCH:PREF partial refund) = 24,000 KRW
		mockMvc.perform(get("/erp/v1/vouchers")
				.param("tenantId", tenantId.toString())
				.param("businessDate", "2026-12-18"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.count").value(3))
			.andExpect(jsonPath("$.netPostedAmountKrw").value(24000));
	}
}
