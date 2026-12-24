// ---
// title: settlebook-api/voucher/infra/AccountingErpClient
// description: '외부 회계 전사적 자원 관리 시스템 전표 전송용 Spring 선언형 HTTP 서비스 클라이언트 인터페이스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 외부 회계 전사적 자원 관리 시스템과의 HTTP 전표 연동 계약을 보일러플레이트 없이 선언적으로 격리해야 한다.
// [동작] @HttpExchange("/erp/v1")로 전표 생성(@PostExchange)과 멱등 키·영업일 기준 전표 조회(@GetExchange) 계약을 정의한다.
// [확인] M3EndToEndPipelineIntegrationTest, M3HardeningAndEdgeCaseTest, M4ReconciliationAndQueryOptimizationTest,
//   ConcurrencyAndReconciliationExperimentTest, ArchitectureBoundaryTest(voucher 패키지 외부 직접 참조 차단)로 검증했다.
// [한계] 시뮬레이터 및 공통 전표 생성·조회 API만 정의하며 회계사별 상용 인증 헤더·배치 전송 규격은 추후 어댑터 확장이 필요하다.

package com.settlebook.api.voucher.infra;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * Spring Boot 4 / Spring Framework 7 declarative HTTP Service Client for external Accounting ERP integration.
 */
@HttpExchange("/erp/v1")
public interface AccountingErpClient {

	@PostExchange("/vouchers")
	ErpVoucherResponse postVoucher(@RequestBody ErpVoucherRequest request);

	@GetExchange("/vouchers")
	ErpVoucherLookupResponse listVouchers(
		@RequestParam("tenantId") UUID tenantId,
		@RequestParam(name = "businessDate", required = false) String businessDateIso,
		@RequestParam(name = "idempotencyKey", required = false) String idempotencyKey
	);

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

	record ErpVoucherLookupResponse(
		int count,
		List<ErpStoredVoucher> vouchers
	) {
	}

	record ErpStoredVoucher(
		String externalVoucherNo,
		UUID tenantId,
		String idempotencyKey,
		LocalDate businessDate,
		String entryType,
		long totalAmountKrw,
		Instant postedAt
	) {
	}
}
