// ---
// title: settlebook-api/experiment/infra/http/ExperimentSimulatorRestAdapter
// description: '라이브 실험 시나리오가 외부 시뮬레이터의 카오스·텔레메트리·전표 API를 호출하는 RestClient 인프라 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] RestClient 아웃바운드 HTTP 호출 구현을 experiment.infra.http로 격리해 experiment.application 계층을
//   외부 전송 프레임워크로부터 분리한다.
// [동작] settlebook.erp.base-url 기반 RestClient로 /sim/chaos, /erp/v1/vouchers/telemetry, /erp/v1/vouchers를 호출한다.
// [확인] ExperimentLabIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] external-simulator 프로세스가 기동되어 있어야 하며 운영 외부 회계 시스템과는 통신하지 않는다.

package com.settlebook.api.experiment.infra.http;

import com.settlebook.api.experiment.application.ExperimentSimulatorPort;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class ExperimentSimulatorRestAdapter implements ExperimentSimulatorPort {

	private final RestClient restClient;
	private final String baseUrl;

	public ExperimentSimulatorRestAdapter(
		@Value("${settlebook.erp.base-url:http://localhost:8081}") String erpBaseUrl
	) {
		this.baseUrl = erpBaseUrl.replaceAll("/+$", "");
		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(Duration.ofSeconds(3));
		requestFactory.setReadTimeout(Duration.ofSeconds(5));
		this.restClient = RestClient.builder()
			.baseUrl(this.baseUrl)
			.requestFactory(requestFactory)
			.build();
	}

	@Override
	public ChaosStateSnapshot getChaosState() {
		try {
			ChaosStateSnapshot snapshot = restClient.get()
				.uri("/sim/chaos")
				.retrieve()
				.body(ChaosStateSnapshot.class);
			return snapshot != null ? snapshot : new ChaosStateSnapshot("NONE", -1, 0);
		} catch (RestClientException clientException) {
			throw simulatorUnavailable(clientException);
		}
	}

	@Override
	public ChaosStateSnapshot configureChaos(String mode, int failNextCount, int latencyMillis) {
		try {
			ChaosStateSnapshot updated = restClient.put()
				.uri("/sim/chaos")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of(
					"erpFailureMode", mode,
					"failNextCount", failNextCount,
					"latencyMs", latencyMillis
				))
				.retrieve()
				.body(ChaosStateSnapshot.class);
			return updated != null ? updated : new ChaosStateSnapshot(mode, failNextCount, latencyMillis);
		} catch (RestClientException clientException) {
			throw simulatorUnavailable(clientException);
		}
	}

	@Override
	public ErpTelemetrySnapshot getTelemetry() {
		try {
			ErpTelemetrySnapshot telemetry = restClient.get()
				.uri("/erp/v1/vouchers/telemetry")
				.retrieve()
				.body(ErpTelemetrySnapshot.class);
			return telemetry != null ? telemetry : new ErpTelemetrySnapshot(0L, 0L);
		} catch (RestClientException clientException) {
			throw simulatorUnavailable(clientException);
		}
	}

	@Override
	public void deleteVoucherByNo(String externalVoucherNo) {
		try {
			restClient.delete()
				.uri("/erp/v1/vouchers/{voucherNo}", externalVoucherNo)
				.retrieve()
				.toBodilessEntity();
		} catch (RestClientException clientException) {
			throw simulatorUnavailable(clientException);
		}
	}

	@Override
	public void deleteTenantVouchersQuietly(UUID tenantId) {
		try {
			restClient.delete()
				.uri(uriBuilder -> uriBuilder.path("/erp/v1/vouchers").queryParam("tenantId", tenantId).build())
				.retrieve()
				.toBodilessEntity();
		} catch (RestClientException ignored) {
			// Best-effort cleanup of ephemeral experiment tenant vouchers
		}
	}

	@Override
	public void insertOrphanVoucher(UUID tenantId, String idempotencyKey, LocalDate businessDate, long totalAmountKrw) {
		postDirectVoucher(tenantId, idempotencyKey, businessDate, totalAmountKrw, "Simulated PITR orphan voucher for experiment");
	}

	@Override
	public String postDirectVoucher(
		UUID tenantId,
		String idempotencyKey,
		LocalDate businessDate,
		long totalAmountKrw,
		String description
	) {
		try {
			Map<String, Object> body = Map.of(
				"tenantId", tenantId.toString(),
				"idempotencyKey", idempotencyKey,
				"businessDate", businessDate.toString(),
				"entryType", "ORIGINAL",
				"description", description,
				"lines", List.of(
					Map.of(
						"entrySide", "DEBIT",
						"accountCode", "1081",
						"accountName", "플랫폼 미수금",
						"amountKrw", totalAmountKrw,
						"memo", "Experiment debit"
					),
					Map.of(
						"entrySide", "CREDIT",
						"accountCode", "4010",
						"accountName", "과세 매출",
						"amountKrw", totalAmountKrw,
						"memo", "Experiment credit"
					)
				)
			);
			DirectPostResponse postResponse = restClient.post()
				.uri("/erp/v1/vouchers")
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.body(DirectPostResponse.class);
			return postResponse != null && postResponse.externalVoucherNo() != null
				? postResponse.externalVoucherNo()
				: "ERP-SIM-OK";
		} catch (RestClientException clientException) {
			throw simulatorUnavailable(clientException);
		}
	}

	private record DirectPostResponse(String externalVoucherNo) {
	}

	private IllegalStateException simulatorUnavailable(RestClientException clientException) {
		return new IllegalStateException(
			"외부 회계 시뮬레이터(" + baseUrl + ")에 연결할 수 없습니다. external-simulator가 실행 중인지 확인하세요. ("
				+ clientException.getMessage() + ")",
			clientException
		);
	}
}
