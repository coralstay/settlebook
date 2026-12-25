// ---
// title: settlebook-api/domain/ledger/LedgerEntryId
// description: '월별 파티셔닝된 ledger_entries 테이블의 복합 기본 키 임베디드 식별자'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] PostgreSQL 선언적 범위 파티셔닝(PARTITION BY RANGE (business_date)) 테이블은 파티션 키인
//   business_date를 기본 키에 포함해야 하므로 JPA 엔티티에서도 (id, business_date) 복합 키 타입이
//   필요하다.
// [동작] @Embeddable과 Serializable을 구현해 UUID id와 LocalDate businessDate를 불변 컬럼으로 매핑하며,
//   Hibernate 1차 캐시와 동등성 비교를 위해 두 필드 기준 equals·hashCode를 제공한다.
// [확인] Hibernate 7 ddl-auto=validate, M1FoundationIntegrationTest, M2SecurityAndRulesIntegrationTest,
//   ArchitectureBoundaryTest로 검증됨.
// [한계] ledger_entries의 파티션 키 설계와 강하게 결합되어 있어 마이그레이션에서 파티션 키가 바뀌면
//   이 복합 키 클래스와 참조 외래 키 엔티티를 함께 수정해야 한다.

package com.settlebook.api.domain.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class LedgerEntryId implements Serializable {

	private static final long serialVersionUID = 1L;

	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	protected LedgerEntryId() {
	}

	public LedgerEntryId(UUID id, LocalDate businessDate) {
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
		if (!(other instanceof LedgerEntryId that)) {
			return false;
		}
		return Objects.equals(id, that.id) && Objects.equals(businessDate, that.businessDate);
	}

	@Override
	public int hashCode() {
		return Objects.hash(id, businessDate);
	}
}
