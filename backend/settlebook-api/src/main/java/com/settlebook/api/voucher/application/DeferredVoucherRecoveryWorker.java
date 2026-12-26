// ---
// title: settlebook-api/voucher/application/DeferredVoucherRecoveryWorker
// description: 'ERP 회로 차단기·벌크헤드 백프레셔로 보류(FAILED, attemptCount=0)된 전표를 차단기 회복 직후 자동 재전송하는 스케줄 워커'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-26'
// updated_date: '2026-12-26'
// ---
// [왜] PubSubVoucherSubscriber가 ERP 회로 차단기 개방·벌크헤드 포화 시 DLT 폭주를 막기 위해 메시지를 ACK하면
//   PostgreSQL accounting_vouchers에 보류된 FAILED 전표를 회로 차단기 복구 직후 자동 회수할 백그라운드 워커가 필요하다.
// [동작] settlebook.scheduling.enabled=true 환경에서 주기적으로 ERP 회로 차단기가 닫혀 있는지 확인하고
//   활성 테넌트별로 DEAD_LETTER를 제외한 보류·실패·지연 PENDING 전표를 배치 재전송한다.
// [확인] SecurityAndFinancialHardeningCycle2IntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 스케줄링이 비활성화된 Cloud Run 스케일-투-제로(serverless) 프로필에서는 운영자 재전송 API 또는
//   외부 Cloud Scheduler가 POST /api/v1/vouchers/replay를 호출해 복구를 트리거한다.

package com.settlebook.api.voucher.application;

import com.settlebook.api.tenancy.domain.TenantDirectoryLookup;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically drains deferred FAILED and stale PENDING vouchers once the ERP circuit breaker closes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "settlebook.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DeferredVoucherRecoveryWorker {

	private final TenantDirectoryLookup tenantDirectoryLookup;
	private final VoucherDispatchService voucherDispatchService;

	@Scheduled(fixedDelayString = "${settlebook.erp.deferred-replay-delay-ms:15000}")
	public void replayDeferredVouchersAcrossActiveTenants() {
		if (voucherDispatchService.isCircuitOpen()) {
			return;
		}
		for (TenantDirectoryLookup.TenantSummary activeTenant : tenantDirectoryLookup.findAllActive()) {
			if (voucherDispatchService.isCircuitOpen()) {
				return;
			}
			try {
				List<VoucherDispatchService.DispatchOutcome> outcomes =
					voucherDispatchService.replayDeferredVouchers(activeTenant.id());
				if (!outcomes.isEmpty()) {
					log.info(
						"Auto-recovered deferred voucher batch tenantId={} processedCount={}",
						activeTenant.id(),
						outcomes.size()
					);
				}
			} catch (Exception recoveryException) {
				log.error(
					"Isolated deferred voucher recovery failure for tenantId={}: {}",
					activeTenant.id(),
					recoveryException.getMessage(),
					recoveryException
				);
			}
		}
	}
}
