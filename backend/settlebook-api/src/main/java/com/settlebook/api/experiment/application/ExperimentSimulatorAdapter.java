// ---
// title: settlebook-api/experiment/application/ExperimentSimulatorAdapter
// description: '라이브 실험 시나리오(C2·C3·R2·R4)가 외부 시뮬레이터의 카오스 제어·텔레메트리·단건 삭제·고아 주입을 호출하는 HTTP 어댑터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] AccountingErpClient 경계(voucher 패키지 전용)를 침범하지 않으면서도 라이브 실험 서비스가
//   외부 시뮬레이터의 카오스 모드(HTTP_503·COMMIT_THEN_TIMEOUT·지연), 호출 카운터 텔레메트리, 수동 삭제 및 고아 전표 주입을 제어해야 한다.
// [동작] settlebook.erp.base-url 기반 RestClient로 /sim/chaos, /erp/v1/vouchers/telemetry, /erp/v1/vouchers(POST/DELETE)를
//   호출하고, 연결 불가 시 운영자가 원인을 즉시 알 수 있는 IllegalStateException을 반환한다.
// [확인] ExperimentLabIntegrationTest 및 ArchitectureBoundaryTest(AccountingErpClient 경계·private 필드 규칙)로 검증한다.
// [한계] external-simulator 프로세스가 기동되어 있어야 하며 운영 외부 회계 시스템과는 통신하지 않는다.

package com.settlebook.api.experiment.application;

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

/**
 * Isolated HTTP control adapter for driving external-simulator during live concurrency/reconciliation experiments.
 */
@Component
public class ExperimentSimulatorAdapter {

	private final RestClient restClient;
	private final String baseUrl;

	public ExperimentSimulatorAdapter(
		@Value("${settlebook.erp.base-url:http://localhost:8081}") String erpBaseUrl
	) {
		this.baseUrl = erpBaseUrl.replaceAll("/+$", "");
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(3));
		factory.setReadTimeout(Duration.ofSeconds(5));
		this.restClient = RestClient.builder()
			.baseUrl(this.baseUrl)
			.requestFactory(factory)
			.build();
	}

	public ChaosStateSnapshot getChaosState() {
		try {
			ChaosStateSnapshot snapshot = restClient.get()
				.uri("/sim/chaos")
				.retrieve()
				.body(ChaosStateSnapshot.class);
			return snapshot != null ? snapshot : new ChaosStateSnapshot("NONE", -1, 0);
		} catch (RestClientException ex) {
			throw simulatorUnavailable(ex);
		}
	}

	public ChaosStateSnapshot configureChaos(String mode, int failNextCount, int latencyMs) {
		try {
			ChaosStateSnapshot updated = restClient.put()
				.uri("/sim/chaos")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of(
					"erpFailureMode", mode,
					"failNextCount", failNextCount,
					"latencyMs", latencyMs
				))
				.retrieve()
				.body(ChaosStateSnapshot.class);
			return updated != null ? updated : new ChaosStateSnapshot(mode, failNextCount, latencyMs);
		} catch (RestClientException ex) {
			throw simulatorUnavailable(ex);
		}
	}

	public ErpTelemetrySnapshot getTelemetry() {
		try {
			ErpTelemetrySnapshot telemetry = restClient.get()
				.uri("/erp/v1/vouchers/telemetry")
				.retrieve()
				.body(ErpTelemetrySnapshot.class);
			return telemetry != null ? telemetry : new ErpTelemetrySnapshot(0L, 0L);
		} catch (RestClientException ex) {
			throw simulatorUnavailable(ex);
		}
	}

	public void deleteVoucherByNo(String externalVoucherNo) {
		try {
			restClient.delete()
				.uri("/erp/v1/vouchers/{voucherNo}", externalVoucherNo)
				.retrieve()
				.toBodilessEntity();
		} catch (RestClientException ex) {
			throw simulatorUnavailable(ex);
		}
	}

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

	public void insertOrphanVoucher(UUID tenantId, String idempotencyKey, LocalDate businessDate, long totalAmountKrw) {
		postDirectVoucher(tenantId, idempotencyKey, businessDate, totalAmountKrw, "Simulated PITR orphan voucher for experiment");
	}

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
			DirectPostResponse resp = restClient.post()
				.uri("/erp/v1/vouchers")
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.body(DirectPostResponse.class);
			return resp != null && resp.externalVoucherNo() != null ? resp.externalVoucherNo() : "ERP-SIM-OK";
		} catch (RestClientException ex) {
			throw simulatorUnavailable(ex);
		}
	}

	private record DirectPostResponse(String externalVoucherNo) {
	}

	private IllegalStateException simulatorUnavailable(RestClientException ex) {
		return new IllegalStateException(
			"외부 회계 시뮬레이터(" + baseUrl + ")에 연결할 수 없습니다. external-simulator가 실행 중인지 확인하세요. (" + ex.getMessage() + ")",
			ex
		);
	}

	public record ChaosStateSnapshot(String erpFailureMode, int remainingFailures, int latencyMs) {
	}

	public record ErpTelemetrySnapshot(long postCalls, long getProbes) {
	}
}
