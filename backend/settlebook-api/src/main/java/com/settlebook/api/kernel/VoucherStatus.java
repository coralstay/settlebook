// ---
// title: settlebook-api/kernel/VoucherStatus
// description: '회계 전표 전송 생명주기 상태와 재전송 가능 여부를 정의하는 도메인 열거형'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 전표 전송 상태 문자열("PENDING", "SENT", "FAILED", "DEAD_LETTER")이 서비스·쿼리·대사에 흩어져 오타와 상태 전이 누락 위험을 높였다.
// [동작] 4가지 전표 상태 열거값과 전송 완료 판별(isSent), 재전송 가능 판별(isReplayable), 안전 파싱(fromCode)을 제공한다.
// [확인] DomainModelInvariantTest, M3EndToEndPipelineIntegrationTest, M4ReconciliationAndQueryOptimizationTest로 검증했다.
// [한계] 데이터베이스 V1 accounting_vouchers.status CHECK 제약의 4종 상태에 1:1 대응한다.

package com.settlebook.api.kernel;

import java.util.Locale;

/**
 * Lifecycle states of an external Accounting ERP voucher.
 */
public enum VoucherStatus {
	PENDING,
	SENT,
	FAILED,
	DEAD_LETTER;

	public boolean isSent() {
		return this == SENT;
	}

	public boolean isReplayable() {
		return this == PENDING || this == FAILED || this == DEAD_LETTER;
	}

	public static VoucherStatus fromCode(String code) {
		if (code == null || code.isBlank()) {
			throw new IllegalArgumentException("VoucherStatus code must not be blank");
		}
		return VoucherStatus.valueOf(code.trim().toUpperCase(Locale.ROOT));
	}
}
