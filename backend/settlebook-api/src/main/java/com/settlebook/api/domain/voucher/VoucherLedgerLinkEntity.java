// ---
// title: settlebook-api/domain/voucher/VoucherLedgerLinkEntity
// description: '일별 매장 합산 전표(DAILY_STORE_BATCH)와 포함된 원장 분개 목록을 1:N 불변 연결하는 JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-20'
// ---
// [왜] 하나의 원장 분개가 두 번 합산 전표에 포함되는 이중 기표를 데이터베이스 유일 제약과 불변 연결 기록으로 원천 차단해야 한다.
// [동작] voucher_ledger_links 테이블에 Persistable<VoucherLedgerLinkId>로 직접 INSERT되며 수정·삭제를 허용하지 않는다.
// [확인] DailyBatchVoucherAndYogiyoIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 저장해야 한다.

package com.settlebook.api.domain.voucher;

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
@Table(name = "voucher_ledger_links")
public class VoucherLedgerLinkEntity implements Persistable<VoucherLedgerLinkId> {

	@EmbeddedId
	private VoucherLedgerLinkId id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Transient
	private boolean isNew = true;

	public VoucherLedgerLinkEntity(VoucherLedgerLinkId id, UUID tenantId, Instant createdAt) {
		this.id = id;
		this.tenantId = tenantId;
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
