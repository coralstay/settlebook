// ---
// title: settlebook-api/domain/ledger/LedgerLineId
// description: '월별 파티셔닝된 ledger_lines 테이블의 복합 기본 키 임베디드 식별자'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] business_date 기준 월별 범위 파티셔닝이 적용된 ledger_lines 테이블의 복합 기본 키
//   (id, business_date)를 JPA 엔티티 식별자로 정확히 표현해야 한다.
// [동작] @Embeddable과 Serializable을 구현해 UUID id와 LocalDate businessDate를 불변 필드로 보관하고
//   두 필드 기반의 equals·hashCode를 정의한다.
// [확인] Hibernate 7 ddl-auto=validate, M1FoundationIntegrationTest, M2SecurityAndRulesIntegrationTest,
//   ArchitectureBoundaryTest로 검증됨.
// [한계] ledger_lines 테이블의 파티션 키 구조에 종속되므로 파티션 기준 컬럼이 변경되면 스키마와 함께
//   이 식별자 클래스도 수정해야 한다.

package com.settlebook.api.domain.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class LedgerLineId implements Serializable {

	private static final long serialVersionUID = 1L;

	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	protected LedgerLineId() {
	}

	public LedgerLineId(UUID id, LocalDate businessDate) {
		this.id = id;
		this.businessDate = businessDate;
	}

	public UUID getId() {
		return id;
	}

	public LocalDate getBusinessDate() {
		return businessDate;
	}

	@Override
	public boolean equals(Object other) {
		if (this == other) {
			return true;
		}
		if (!(other instanceof LedgerLineId that)) {
			return false;
		}
		return Objects.equals(id, that.id) && Objects.equals(businessDate, that.businessDate);
	}

	@Override
	public int hashCode() {
		return Objects.hash(id, businessDate);
	}
}
