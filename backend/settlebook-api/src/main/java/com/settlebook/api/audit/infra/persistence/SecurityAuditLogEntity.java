// ---
// title: settlebook-api/audit/infra/persistence/SecurityAuditLogEntity
// description: '개인정보 안전성 확보조치 기준 제5조(권한 변경 3년)·제8조(접속기록 5대 항목 및 위변조 방지)를 영속화하는 불변 JPA 엔티티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 인증 성공·실패·잠금, 사용자 권한 부여·변경·말소, 웹훅 비밀키 회전, 대량 CSV·테넌트 내보내기,
//   회계 마감·부분 환불 감사 내역을 수정·삭제 불가 테이블(security_audit_logs)에 단일 정본으로 기록해야 한다.
// [동작] Hibernate 7 JPA 매핑으로 security_audit_logs에 단건 추가 전용(append-only) 삽입만 허용하며,
//   public 세터 없이 생성 시점 불변 상태로 고정한다.
// [확인] Hibernate ddl-auto=validate, ArchitectureBoundaryTest 및 ComplianceHardeningIntegrationTest로 검증한다.
// [한계] 데이터베이스 수준 UPDATE/DELETE 차단은 Flyway V10 불변 트리거와 settlebook_app 최소 권한으로 보증한다.

package com.settlebook.api.audit.infra.persistence;

import com.settlebook.api.domain.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

@Getter
@ToString
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Immutable
@Entity
@Table(name = "security_audit_logs")
public class SecurityAuditLogEntity extends AssignedIdEntity<UUID> {

	@Id
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Nullable
	@Column(name = "tenant_id", updatable = false)
	private UUID tenantId;

	@Nullable
	@Column(name = "actor_user_id", updatable = false)
	private UUID actorUserId;

	@Column(name = "actor_email_masked", nullable = false, updatable = false, length = 160)
	private String actorEmailMasked;

	@Column(name = "actor_role", nullable = false, updatable = false, length = 32)
	private String actorRole;

	@Column(name = "event_category", nullable = false, updatable = false, length = 32)
	private String eventCategory;

	@Column(name = "action", nullable = false, updatable = false, length = 64)
	private String action;

	@Nullable
	@Column(name = "target_type", updatable = false, length = 48)
	private String targetType;

	@Nullable
	@Column(name = "target_id", updatable = false, length = 128)
	private String targetId;

	@Column(name = "outcome", nullable = false, updatable = false, length = 24)
	private String outcome;

	@Column(name = "client_ip", nullable = false, updatable = false, length = 64)
	private String clientIp;

	@Nullable
	@Column(name = "detail", updatable = false, length = 500)
	private String detail;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public SecurityAuditLogEntity(
		UUID id,
		@Nullable UUID tenantId,
		@Nullable UUID actorUserId,
		String actorEmailMasked,
		String actorRole,
		String eventCategory,
		String action,
		@Nullable String targetType,
		@Nullable String targetId,
		String outcome,
		String clientIp,
		@Nullable String detail,
		Instant createdAt
	) {
		this.id = id;
		this.tenantId = tenantId;
		this.actorUserId = actorUserId;
		this.actorEmailMasked = actorEmailMasked;
		this.actorRole = actorRole;
		this.eventCategory = eventCategory;
		this.action = action;
		this.targetType = targetType;
		this.targetId = targetId;
		this.outcome = outcome;
		this.clientIp = clientIp;
		this.detail = detail;
		this.createdAt = createdAt;
	}
}
