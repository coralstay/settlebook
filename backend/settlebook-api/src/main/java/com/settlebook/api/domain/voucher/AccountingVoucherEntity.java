// ---
// title: settlebook-api/domain/voucher/AccountingVoucherEntity
// description: '외부 회계 시스템 전표 전송 상태와 멱등 재시도 이력을 표현하는 JPA 엔티티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-17'
// ---
// [왜] 복식부기 분개를 외부 회계 전사적 자원 관리 시스템에 전송할 때 중복 발행을 막는 멱등성 키,
//   외부 전표 번호, 전송 상태(PENDING, SENT, FAILED, DEAD_LETTER)와 재시도 이력을 영속화해야 한다.
// [동작] accounting_vouchers 테이블에 매핑되며 분개 참조(ledgerEntryId, businessDate)·멱등성 키·
//   외부 회계 공급자는 불변이고, 전송 상태·외부 전표 번호·시도 횟수·최근 오류·전송 시각은 전송 및
//   재처리 과정에서 갱신되도록 선언한다. 데이터베이스에는 강제 행 수준 보안, (tenant_id, idempotency_key)
//   유일 제약, ledger_entries 복합 외래 키가 적용된다.
// [확인] SettlebookApiApplicationTests 및 통합 테스트 기동 시 Hibernate 7 ddl-auto=validate로 스키마
//   매핑이 검증되며 ArchitectureBoundaryTest를 통과함. (실제 전표 생성·전송·서킷브레이커 장애 후 재처리·
//   타 테넌트 접근 차단은 jOOQ 경로로 M3EndToEndPipelineIntegrationTest·M3HardeningAndEdgeCaseTest·
//   M4ReconciliationAndQueryOptimizationTest에서 검증되며, 이 JPA 엔티티 자체는 런타임에 인스턴스화되지 않음.)
// [한계] 공개 생성자·상태 전이 메서드·Spring Data JPA 저장소가 없는 스키마 검증 전용 매핑 클래스이며,
//   실제 전표 적재와 재처리는 DeliveryEventIngestionService와 VoucherDispatchService가 jOOQ로 담당한다.

package com.settlebook.api.domain.voucher;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "accounting_vouchers")
public class AccountingVoucherEntity {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "business_date", nullable = false, updatable = false)
	private LocalDate businessDate;

	@Column(name = "ledger_entry_id", nullable = false, updatable = false)
	private UUID ledgerEntryId;

	@Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
	private String idempotencyKey;

	@Column(name = "erp_provider", nullable = false, length = 64, updatable = false)
	private String erpProvider;

	@Column(name = "status", nullable = false, length = 32)
	private String status;

	@Column(name = "external_voucher_no", length = 128)
	private String externalVoucherNo;

	@Column(name = "attempt_count", nullable = false)
	private int attemptCount;

	@Column(name = "last_error", columnDefinition = "text")
	private String lastError;

	@Column(name = "sent_at")
	private Instant sentAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
