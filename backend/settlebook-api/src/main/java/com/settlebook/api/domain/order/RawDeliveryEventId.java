// ---
// title: settlebook-api/domain/order/RawDeliveryEventId
// description: '월별 파티셔닝된 raw_delivery_events 테이블의 복합 기본 키 임베디드 식별자'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] business_date 기준 월별 범위 파티셔닝이 적용된 raw_delivery_events 테이블의 복합 기본 키
//   (id, business_date)를 RawDeliveryEventEntity에서 JPA 규칙에 맞게 매핑해야 한다.
// [동작] @Embeddable과 Serializable을 구현해 불변 UUID id와 LocalDate businessDate를 묶고, 두 필드
//   기반의 equals·hashCode를 제공한다.
// [확인] SettlebookApiApplicationTests 및 통합 테스트 기동 시 Hibernate 7 ddl-auto=validate로 복합 키
//   매핑이 검증되며 ArchitectureBoundaryTest를 통과함. (실제 쓰기 경로는 jOOQ를 사용하므로 런타임 직접
//   생성 테스트는 없음.)
// [한계] raw_delivery_events 테이블의 파티션 키 구조에 종속되며, 운영 수집에서는 jOOQ가 직접 컬럼을
//   다루므로 Hibernate 스키마 검증 전용 식별자로만 동작한다.

package com.settlebook.api.domain.order;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class RawDeliveryEventId implements Serializable {

	private static final long serialVersionUID = 1L;

	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	protected RawDeliveryEventId() {
	}

	public RawDeliveryEventId(UUID id, LocalDate businessDate) {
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
		if (!(other instanceof RawDeliveryEventId that)) {
			return false;
		}
		return Objects.equals(id, that.id) && Objects.equals(businessDate, that.businessDate);
	}

	@Override
	public int hashCode() {
		return Objects.hash(id, businessDate);
	}
}
