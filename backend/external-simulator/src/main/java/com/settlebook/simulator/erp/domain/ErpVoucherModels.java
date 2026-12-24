// ---
// title: external-simulator/erp/domain/ErpVoucherModels
// description: '외부 회계 ERP 시뮬레이터의 순수 전표 도메인 모델 및 저장소 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] 저장소 구현체와 응용 서비스가 컨트롤러 내부 DTO에 역의존하지 않도록 순수 도메인 모델과 저장소 포트를 분리한다.
// [동작] ErpVoucherLine, ErpVoucherPostCommand, StoredVoucher, ErpVoucherSummary, ErpTelemetry,
//   PostResult 레코드와 ErpVoucherRepository 포트를 정의한다.
// [확인] AccountingErpSimulatorTests 및 ExternalSimulatorArchitectureTest로 검증한다.
// [한계] 원화 단일 통화와 DEBIT/CREDIT 단식 분개 라인 구조만 표현한다.

package com.settlebook.simulator.erp.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ErpVoucherModels {

	private ErpVoucherModels() {
	}

	public record ErpVoucherLine(
		String entrySide,
		String accountCode,
		String accountName,
		long amountKrw,
		String memo
	) {
	}

	public record ErpVoucherPostCommand(
		UUID tenantId,
		String idempotencyKey,
		LocalDate businessDate,
		String entryType,
		String description,
		List<ErpVoucherLine> lines
	) {
	}

	public record StoredVoucher(
		String externalVoucherNo,
		UUID tenantId,
		String idempotencyKey,
		LocalDate businessDate,
		String entryType,
		long totalAmountKrw,
		String description,
		List<ErpVoucherLine> lines,
		Instant postedAt
	) {
	}

	public record ErpVoucherSummary(
		int count,
		long netPostedAmountKrw,
		List<StoredVoucher> vouchers
	) {
	}

	public record ErpTelemetry(long postCalls, long getProbes) {
	}

	public record PostResult(StoredVoucher voucher, String errorCode, String errorMessage) {
		public static PostResult accepted(StoredVoucher voucher) {
			return new PostResult(voucher, null, null);
		}

		public static PostResult rejected(String errorCode, String errorMessage) {
			return new PostResult(null, errorCode, errorMessage);
		}

		public boolean isRejected() {
			return errorCode != null;
		}
	}

	public interface ErpVoucherRepository {
		PostResult postIdempotently(ErpVoucherPostCommand postCommand);

		ErpVoucherSummary summarize(UUID tenantId, LocalDate businessDate, String idempotencyKey);

		boolean deleteByVoucherNo(String externalVoucherNo);

		void deleteByTenant(UUID tenantId);

		void clear();
	}
}
