// ---
// title: settlebook-api/domain/ledger/LedgerLineEntity
// description: '월별 파티셔닝과 커밋 시점 대차균형 검증 대상인 복식부기 분개 라인 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 하나의 분개 헤더에 속하는 개별 차변(DEBIT)·대변(CREDIT) 계정 과목과 원화 정수 금액을 불변
//   레코드로 기록해 복식부기 대차 균형 검증과 계정별 잔액 집계를 지원해야 한다.
// [동작] ledger_lines 테이블에 복합 키 LedgerLineId(id, businessDate)로 매핑되며 모든 컬럼이
//   updatable = false다. 각 월별 자식 파티션에는 커밋 시점에 라인 수 2건 이상 및 차변·대변·헤더 합계
//   일치를 검증하는 지연 제약 트리거(verify_ledger_entry_balance)와 강제 행 수준 보안이 부착된다.
// [확인] Hibernate 7 ddl-auto=validate, M1FoundationIntegrationTest(대차 불균형 1,000원 커밋 거부 및
//   계정별 합계 검증), M2SecurityAndRulesIntegrationTest, ArchitectureBoundaryTest(부동소수점 필드 금지)로
//   검증됨.
// [한계] 운영 수집·리포트 경로는 jOOQ 생성 테이블을 직접 사용하며, 이 엔티티는 일부 필드(lineNo,
//   accountCode, accountName, memo 등)의 getter를 제공하지 않는다. entrySide 허용값과 amountKrw 양수
//   제약은 엔티티 생성자가 아닌 데이터베이스 CHECK 제약에 의존한다.

package com.settlebook.api.domain.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ledger_lines")
public class LedgerLineEntity {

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

	protected LedgerLineEntity() {
	}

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
	}

	public LedgerLineId getId() {
		return id;
	}

	public UUID getLedgerEntryId() {
		return ledgerEntryId;
	}

	public String getEntrySide() {
		return entrySide;
	}

	public long getAmountKrw() {
		return amountKrw;
	}
}
