// ---
// title: settlebook-api/domain/ledger/LedgerEntryEntity
// description: '월별 범위 파티셔닝과 불변 원장 원칙을 반영한 복식부기 분개 헤더 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 정산 회계 원장은 사후 수정 없이 추가·역분개(REVERSAL)로만 이력을 남겨야 하며, 대량 분개 조회
//   성능과 감사 추적을 위해 영업일 기준 월별 파티션과 멱등성·차대변 합계 일치를 스키마 계층에서
//   보장해야 한다.
// [동작] ledger_entries 테이블에 매핑되며 복합 기본 키 LedgerEntryId(id, businessDate)를 사용한다.
//   모든 컬럼을 updatable = false로 선언해 JPA 갱신을 막고, 차변·대변 합계는 부동소수점 오차를 피하기
//   위해 원화 정수(long / BIGINT)로 저장한다. 데이터베이스 계층에서는 강제 행 수준 보안, 차대변 합계
//   CHECK 제약, (tenant_id, idempotency_key, business_date) 유일 제약이 함께 적용된다.
// [확인] Hibernate 7 ddl-auto=validate, M1FoundationIntegrationTest(월별 파티션 배치·지연 대차균형
//   트리거 롤백), M2SecurityAndRulesIntegrationTest(규칙 엔진 분개 초안 저장), ArchitectureBoundaryTest
//   (부동소수점 필드 금지·도메인 계층 격리)로 검증됨.
// [한계] 실제 수집·조회 파이프라인은 jOOQ 생성 테이블로 직접 읽고 쓰며, 이 엔티티는 스키마 계약 검증과
//   기반 통합 테스트 저장 경로에 주로 쓰인다. 일부 컬럼(storeId, orderId, entryType 등)의 getter가
//   생략되어 있고 분개 라인 대차 균형 검증은 엔티티 내부가 아닌 데이터베이스 지연 트리거와 정산 엔진이
//   담당한다.

package com.settlebook.api.domain.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ledger_entries")
public class LedgerEntryEntity {

	@EmbeddedId
	private LedgerEntryId id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "store_id", nullable = false, updatable = false)
	private UUID storeId;

	@Column(name = "order_id", updatable = false)
	private UUID orderId;

	@Column(name = "rule_version", nullable = false, updatable = false)
	private int ruleVersion;

	@Column(name = "entry_type", nullable = false, length = 32, updatable = false)
	private String entryType;

	@Column(name = "reversed_entry_id", updatable = false)
	private UUID reversedEntryId;

	@Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
	private String idempotencyKey;

	@Column(name = "total_debit_krw", nullable = false, updatable = false)
	private long totalDebitKrw;

	@Column(name = "total_credit_krw", nullable = false, updatable = false)
	private long totalCreditKrw;

	@Column(name = "description", nullable = false, length = 500, updatable = false)
	private String description;

	@Column(name = "posted_at", nullable = false, updatable = false)
	private Instant postedAt;

	protected LedgerEntryEntity() {
	}

	public LedgerEntryEntity(
		LedgerEntryId id,
		UUID tenantId,
		UUID storeId,
		UUID orderId,
		int ruleVersion,
		String entryType,
		UUID reversedEntryId,
		String idempotencyKey,
		long totalDebitKrw,
		long totalCreditKrw,
		String description,
		Instant postedAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.storeId = storeId;
		this.orderId = orderId;
		this.ruleVersion = ruleVersion;
		this.entryType = entryType;
		this.reversedEntryId = reversedEntryId;
		this.idempotencyKey = idempotencyKey;
		this.totalDebitKrw = totalDebitKrw;
		this.totalCreditKrw = totalCreditKrw;
		this.description = description;
		this.postedAt = postedAt;
	}

	public LedgerEntryId getId() {
		return id;
	}

	public UUID getTenantId() {
		return tenantId;
	}

	public long getTotalDebitKrw() {
		return totalDebitKrw;
	}

	public long getTotalCreditKrw() {
		return totalCreditKrw;
	}
}
