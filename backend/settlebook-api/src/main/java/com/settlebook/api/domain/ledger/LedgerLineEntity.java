// ---
// title: settlebook-api/domain/ledger/LedgerLineEntity
// description: '월별 파티셔닝과 커밋 시점 대차균형 검증 대상인 복식부기 분개 라인 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-19'
// ---
// [왜] 하나의 분개 헤더에 속하는 개별 차변(DEBIT)·대변(CREDIT) 분개 라인을 Spring Data JPA 배치 삽입으로
//   원자 영속화하고, 역분개 생성 및 회계 전표 페이로드 조립 시 단건 분개의 라인을 복원해야 한다.
// [동작] ledger_lines 테이블에 복합 키 LedgerLineId(id, businessDate)로 매핑되며 모든 컬럼이 updatable = false다.
//   Persistable<LedgerLineId> 구현으로 신규 삽입 시 SELECT 없이 배치 INSERT를 수행한다.
// [확인] M1FoundationIntegrationTest, M2SecurityAndRulesIntegrationTest, M3EndToEndPipelineIntegrationTest,
//   M4ReconciliationAndQueryOptimizationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 일별 3자 대사 계정 합계 집계는 jOOQ 읽기 경로(ReconciliationRepository)가 담당한다.

package com.settlebook.api.domain.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "ledger_lines")
public class LedgerLineEntity implements Persistable<LedgerLineId> {

	@EmbeddedId
	private LedgerLineId id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "ledger_entry_id", nullable = false, updatable = false)
	private UUID ledgerEntryId;

	@Column(name = "line_no", nullable = false, updatable = false)
	private short lineNo;

	@Column(name = "entry_side", nullable = false, length = 10, updatable = false)
	private String entrySide;

	@Column(name = "account_code", nullable = false, length = 32, updatable = false)
	private String accountCode;

	@Column(name = "account_name", nullable = false, length = 120, updatable = false)
	private String accountName;

	@Column(name = "amount_krw", nullable = false, updatable = false)
	private long amountKrw;

	@Column(name = "memo", length = 300, updatable = false)
	private String memo;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Transient
	private boolean isNew = true;
	public LedgerLineEntity(
		LedgerLineId id,
		UUID tenantId,
		UUID ledgerEntryId,
		short lineNo,
		String entrySide,
		String accountCode,
		String accountName,
		long amountKrw,
		String memo,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.ledgerEntryId = ledgerEntryId;
		this.lineNo = lineNo;
		this.entrySide = entrySide;
		this.accountCode = accountCode;
		this.accountName = accountName;
		this.amountKrw = amountKrw;
		this.memo = memo;
		this.createdAt = createdAt;
		this.isNew = true;
	}
	@Override
	public boolean isNew() {
		return isNew;
	}

	@PostLoad
	@PostPersist
	void markNotNew() {
		this.isNew = false;
	}
}
