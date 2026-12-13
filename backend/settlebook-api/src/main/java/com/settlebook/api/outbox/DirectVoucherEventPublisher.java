// ---
// title: settlebook-api/outbox/DirectVoucherEventPublisher
// description: 'Google Cloud Pub/Sub 비활성화 테스트 환경에서 전표 전송 서비스를 직접 호출하는 대체 발행기'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 외부 메시지 브로커 컨테이너 없이 경량 통합 테스트에서도 아웃박스에서 전표 전송까지 종단 검증할 수 있어야 한다.
// [동작] spring.cloud.gcp.pubsub.enabled=false 조건에서 활성화되어 VoucherCreatedEvent를 수신하면
//   VoucherDispatchService.dispatch를 인프로세스로 동기 호출한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ArchitectureBoundaryTest로 검증했다.
// [한계] 브로커 버퍼링이나 비동기 소비자 격리를 제공하지 않으므로 운영 환경이 아닌 테스트 전용 대체 경로다.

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
