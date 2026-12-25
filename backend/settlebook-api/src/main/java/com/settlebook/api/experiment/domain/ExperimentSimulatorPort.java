// ---
// title: settlebook-api/experiment/domain/ExperimentSimulatorPort
// description: '실험 시나리오와 세션 가드가 외부 시뮬레이터를 제어하는 아웃바운드 도메인 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] experiment.application이 Spring RestClient HTTP 전송 구현에 직접 결합하지 않도록
//   외부 시뮬레이터 제어 계약을 experiment.domain 포트로 역전시키고 HTTP 어댑터를 experiment.infra.http로 분리한다.
// [동작] 카오스 상태 조회·설정, ERP 텔레메트리 조회, 전표 단건/테넌트 삭제, 고아·직접 전표 주입 계약을 선언한다.
// [확인] ExperimentLabIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 HTTP 통신 구현은 experiment.infra.http.ExperimentSimulatorRestAdapter가 제공한다.

package com.settlebook.api.experiment.domain;

import java.time.LocalDate;
import java.util.UUID;

public interface ExperimentSimulatorPort {

	record ChaosStateSnapshot(String erpFailureMode, int remainingFailures, int latencyMs) {
	}

	record ErpTelemetrySnapshot(long postCalls, long getProbes) {
	}

	ChaosStateSnapshot getChaosState();

	ChaosStateSnapshot configureChaos(String mode, int failNextCount, int latencyMillis);

	ErpTelemetrySnapshot getTelemetry();

	void deleteVoucherByNo(String externalVoucherNo);

	void deleteTenantVouchersQuietly(UUID tenantId);

	void insertOrphanVoucher(UUID tenantId, String idempotencyKey, LocalDate businessDate, long totalAmountKrw);

	String postDirectVoucher(
		UUID tenantId,
		String idempotencyKey,
		LocalDate businessDate,
		long totalAmountKrw,
		String description
	);
}
