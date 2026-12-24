// ---
// title: settlebook-api/audit/infra/persistence/SecurityAuditLogJpaRepository
// description: '불변 보안 감사 로그(security_audit_logs)의 단건 추가 전용 쓰기 JPA 저장소'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 인증·권한 변경·다운로드·회계 통제 감사 이벤트를 JPA 단건 삽입 경로로 일관되게 영속화해야 한다.
// [동작] Spring Data JPA JpaRepository를 확장해 SecurityAuditLogEntity 단건 저장을 제공한다.
// [확인] ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 조건부 필터링 조회는 jOOQ 읽기 어댑터(SecurityAuditRepository)로 위임하며 삭제·수정 메서드는 DB 트리거로 차단된다.

package com.settlebook.api.audit.infra.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SecurityAuditLogJpaRepository extends JpaRepository<SecurityAuditLogEntity, UUID> {
}
