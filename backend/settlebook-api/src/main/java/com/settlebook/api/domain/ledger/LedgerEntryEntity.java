// ---
// title: settlebook-api/domain/ledger/LedgerEntryEntity
// description: '월별 범위 파티셔닝과 불변 원장 원칙을 반영해 복식부기 분개 헤더를 JPA로 영속화하는 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-22'
// ---
// [왜] 정산 회계 원장의 단건 기장·역분개 헤더 저장과 원분개·전표 조회 복원을 Spring Data JPA 쓰기 경계로 일관 관리하고,
//   커밋 시점 데이터베이스 지연 대차균형 트리거와 월별 파티션 라우팅을 실운영 경로에서 직접 활용한다.
// [동작] ledger_entries 테이블에 복합 키 LedgerEntryId(id, businessDate)로 매핑되며 모든 컬럼이 updatable = false다.
//   Persistable<LedgerEntryId> 구현으로 신규 기장 시 불필요한 SELECT 없이 직접 INSERT를 수행한다.
// [확인] M1FoundationIntegrationTest, M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest,
//   M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 다건 키셋 페이지네이션(LedgerQueryRepository)과 3자 대사 합계 집계(ReconciliationRepository)는 jOOQ 읽기 경로가 담당한다.

package com.settlebook.api.domain.ledger;

import com.settlebook.api.domain.AssignedIdEntity;
import com.settlebook.api.kernel.EntryType;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Immutable
@Entity
@Table(name = "ledger_entries")
public class LedgerEntryEntity extends AssignedIdEntity<LedgerEntryId> {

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
		if (totalDebitKrw <= 0L || totalDebitKrw != totalCreditKrw) {
			throw new IllegalArgumentException(
				"LedgerEntry must be positive and balanced: debit=" + totalDebitKrw + ", credit=" + totalCreditKrw
			);
		}
		this.id = id;
		this.tenantId = tenantId;
		this.storeId = storeId;
		this.orderId = orderId;
		this.ruleVersion = ruleVersion;
		this.entryType = EntryType.fromCode(entryType).name();
		this.reversedEntryId = reversedEntryId;
		this.idempotencyKey = idempotencyKey;
		this.totalDebitKrw = totalDebitKrw;
		this.totalCreditKrw = totalCreditKrw;
		this.description = description;
		this.postedAt = postedAt;
	}
}
