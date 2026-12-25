// ---
// title: external-simulator/erp/application/AccountingErpApplicationService
// description: '카오스 장애 평가·전표 멱등 저장·텔레메트리 집계를 조율하는 ERP 시뮬레이터 응용 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] AccountingErpController가 저장소와 카오스·텔레메트리 상태를 직접 다루지 않고 erp.application 유스케이스를 거치도록 분리한다.
// [동작] POST 호출 횟수와 GET 프로브 횟수를 집계하고, ChaosControlState 판정에 따라 지연·장애 모드와
//   ErpVoucherRepository 멱등 저장 결과를 도메인 결정 객체로 반환한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 인메모리 텔레메트리 카운터는 프로세스 재기동 시 0으로 초기화된다.

package com.settlebook.simulator.erp.application;

import com.settlebook.simulator.chaos.application.ChaosControlService;
import com.settlebook.simulator.chaos.domain.ChaosControlState;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpTelemetry;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherPostCommand;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherRepository;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.ErpVoucherSummary;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.PostResult;
import com.settlebook.simulator.erp.domain.ErpVoucherModels.StoredVoucher;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AccountingErpApplicationService {

	private final ChaosControlService chaosControlService;
	private final ErpVoucherRepository voucherRepository;
	private final AtomicLong postCalls = new AtomicLong();
	private final AtomicLong getProbes = new AtomicLong();

	public enum PostOutcomeType {
		POSTED,
		REJECTED,
		INTERRUPTED,
		HTTP_503,
		HTTP_429,
		TIMEOUT,
		COMMIT_THEN_TIMEOUT
	}

	public record PostExecutionOutcome(
		PostOutcomeType outcomeType,
		StoredVoucher storedVoucher,
		String errorCode,
		String errorMessage
	) {
	}

	public PostExecutionOutcome postVoucher(ErpVoucherPostCommand postCommand) {
		postCalls.incrementAndGet();
		ChaosControlState.FailureDecision failureDecision = chaosControlService.evaluateErpCall();
		if (failureDecision.latencyMs() > 0 && !sleepSafely(failureDecision.latencyMs())) {
			return new PostExecutionOutcome(
				PostOutcomeType.INTERRUPTED, null, "ERP_INTERRUPTED", "Simulated external accounting ERP interrupted"
			);
		}
		if (failureDecision.mode() != ChaosControlState.FailureMode.NONE
			&& failureDecision.mode() != ChaosControlState.FailureMode.COMMIT_THEN_TIMEOUT) {
			return failureOutcome(failureDecision.mode());
		}

		PostResult postResult = voucherRepository.postIdempotently(postCommand);
		if (postResult.isRejected()) {
			return new PostExecutionOutcome(
				PostOutcomeType.REJECTED, null, postResult.errorCode(), postResult.errorMessage()
			);
		}
		if (failureDecision.mode() == ChaosControlState.FailureMode.COMMIT_THEN_TIMEOUT) {
			return new PostExecutionOutcome(
				PostOutcomeType.COMMIT_THEN_TIMEOUT,
				postResult.voucher(),
				"ERP_COMMIT_THEN_TIMEOUT",
				"Voucher persisted on ERP before response timed out"
			);
		}
		return new PostExecutionOutcome(PostOutcomeType.POSTED, postResult.voucher(), null, null);
	}

	public ErpVoucherSummary summarizeVouchers(UUID tenantId, LocalDate businessDate, String idempotencyKey) {
		getProbes.incrementAndGet();
		return voucherRepository.summarize(tenantId, businessDate, idempotencyKey);
	}

	public ErpTelemetry telemetry() {
		return new ErpTelemetry(postCalls.get(), getProbes.get());
	}

	public boolean deleteVoucher(String externalVoucherNo) {
		return voucherRepository.deleteByVoucherNo(externalVoucherNo);
	}

	public void clearVouchers(UUID tenantId) {
		if (tenantId != null) {
			voucherRepository.deleteByTenant(tenantId);
		} else {
			voucherRepository.clear();
		}
	}

	private PostExecutionOutcome failureOutcome(ChaosControlState.FailureMode mode) {
		return switch (mode) {
			case HTTP_503 -> new PostExecutionOutcome(
				PostOutcomeType.HTTP_503, null, "ERP_UNAVAILABLE", "Simulated external accounting ERP 503 outage"
			);
			case HTTP_429 -> new PostExecutionOutcome(
				PostOutcomeType.HTTP_429, null, "ERP_RATE_LIMITED", "Simulated external accounting ERP 429 rate limit"
			);
			case TIMEOUT -> {
				sleepSafely(5_000);
				yield new PostExecutionOutcome(
					PostOutcomeType.TIMEOUT, null, "ERP_TIMEOUT", "Simulated external accounting ERP timeout"
				);
			}
			default -> new PostExecutionOutcome(
				PostOutcomeType.HTTP_503, null, "ERP_UNAVAILABLE", "Simulated external accounting ERP failure"
			);
		};
	}

	private static boolean sleepSafely(long durationMillis) {
		try {
			Thread.sleep(durationMillis);
			return true;
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			return false;
		}
	}
}
