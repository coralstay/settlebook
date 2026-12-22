// ---
// title: settlebook-api/domain/voucher/VoucherLedgerLinkId
// description: '일별 매장 합산 전표-원장 연결 테이블(voucher_ledger_links)의 복합 기본 키 값 객체'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-22'
// ---
// [왜] 월별 파티션 테이블(ledger_entries)을 참조하는 voucher_ledger_links의 (voucher_id, ledger_entry_id, business_date)
//   복합 기본 키를 Spring Data JPA에서 안전하게 표현해야 한다.
// [동작] @Embeddable 불변 값 객체로 equals/hashCode와 Serializable을 구현한다.
// [확인] DailyBatchVoucherAndYogiyoIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 복합 키 구성 필드 변경은 허용하지 않는다.

package com.settlebook.api.domain.voucher;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Embeddable
public class VoucherLedgerLinkId implements Serializable {

	private static final long serialVersionUID = 1L;

	@Column(name = "voucher_id", nullable = false, updatable = false)
	private UUID voucherId;

	@Column(name = "ledger_entry_id", nullable = false, updatable = false)
	private UUID ledgerEntryId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;
}
