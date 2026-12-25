// ---
// title: settlebook-api/audit/infra/SecurityAuditRepository
// description: '행 수준 보안 범위 내 불변 보안 감사 로그 필터링 조회를 수행하는 jOOQ 읽기 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-25'
// ---
// [왜] 관리자가 개인정보의 안전성 확보조치 기준 제8조 제2항에 따라 접속·권한 변경·다운로드 이력을
//   카테고리·결과·기간 조건으로 신속히 점검할 수 있어야 하며, 서비스 계층은 jOOQ DSLContext에 직접 의존할 수 없다.
// [동작] TenantTransactionExecutor 경계 내부에서 security_audit_logs 테이블을 조건부 jOOQ 쿼리로
//   최신순(created_at DESC, id DESC) 제한 조회한다.
// [확인] ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 호출자는 반드시 TenantTransactionExecutor 행 수준 보안 트랜잭션 경계 안에서 실행해야 한다.

package com.settlebook.api.audit.infra;

import static com.settlebook.api.jooq.Tables.SECURITY_AUDIT_LOGS;

import com.settlebook.api.audit.application.SecurityAuditService;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * jOOQ read adapter querying tenant-scoped immutable security audit logs.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class SecurityAuditRepository {

	private final DSLContext dsl;

	public List<SecurityAuditService.SecurityAuditLogView> findAuditLogs(
		UUID tenantId,
		@Nullable String category,
		@Nullable String outcome,
		@Nullable OffsetDateTime from,
		@Nullable OffsetDateTime to,
		int limit
	) {
		Condition condition = SECURITY_AUDIT_LOGS.TENANT_ID.eq(tenantId);
		if (category != null) {
			condition = condition.and(SECURITY_AUDIT_LOGS.EVENT_CATEGORY.eq(category));
		}
		if (outcome != null) {
			condition = condition.and(SECURITY_AUDIT_LOGS.OUTCOME.eq(outcome));
		}
		if (from != null) {
			condition = condition.and(SECURITY_AUDIT_LOGS.CREATED_AT.ge(from));
		}
		if (to != null) {
			condition = condition.and(SECURITY_AUDIT_LOGS.CREATED_AT.le(to));
		}

		return dsl.select(
				SECURITY_AUDIT_LOGS.ID,
				SECURITY_AUDIT_LOGS.ACTOR_USER_ID,
				SECURITY_AUDIT_LOGS.ACTOR_EMAIL_MASKED,
				SECURITY_AUDIT_LOGS.ACTOR_ROLE,
				SECURITY_AUDIT_LOGS.EVENT_CATEGORY,
				SECURITY_AUDIT_LOGS.ACTION,
				SECURITY_AUDIT_LOGS.TARGET_TYPE,
				SECURITY_AUDIT_LOGS.TARGET_ID,
				SECURITY_AUDIT_LOGS.OUTCOME,
				SECURITY_AUDIT_LOGS.CLIENT_IP,
				SECURITY_AUDIT_LOGS.DETAIL,
				SECURITY_AUDIT_LOGS.CREATED_AT
			)
			.from(SECURITY_AUDIT_LOGS)
			.where(condition)
			.orderBy(SECURITY_AUDIT_LOGS.CREATED_AT.desc(), SECURITY_AUDIT_LOGS.ID.desc())
			.limit(limit)
			.fetch(auditRecord -> new SecurityAuditService.SecurityAuditLogView(
				auditRecord.get(SECURITY_AUDIT_LOGS.ID),
				auditRecord.get(SECURITY_AUDIT_LOGS.ACTOR_USER_ID),
				auditRecord.get(SECURITY_AUDIT_LOGS.ACTOR_EMAIL_MASKED),
				auditRecord.get(SECURITY_AUDIT_LOGS.ACTOR_ROLE),
				auditRecord.get(SECURITY_AUDIT_LOGS.EVENT_CATEGORY),
				auditRecord.get(SECURITY_AUDIT_LOGS.ACTION),
				auditRecord.get(SECURITY_AUDIT_LOGS.TARGET_TYPE),
				auditRecord.get(SECURITY_AUDIT_LOGS.TARGET_ID),
				auditRecord.get(SECURITY_AUDIT_LOGS.OUTCOME),
				auditRecord.get(SECURITY_AUDIT_LOGS.CLIENT_IP),
				auditRecord.get(SECURITY_AUDIT_LOGS.DETAIL),
				auditRecord.get(SECURITY_AUDIT_LOGS.CREATED_AT)
			));
	}

	public long countAuditLogs(UUID tenantId) {
		return dsl.fetchCount(SECURITY_AUDIT_LOGS, SECURITY_AUDIT_LOGS.TENANT_ID.eq(tenantId));
	}

	@Nullable
	public OffsetDateTime findLastMonthlyInspectionAt(UUID tenantId) {
		return dsl.select(DSL.max(SECURITY_AUDIT_LOGS.CREATED_AT))
			.from(SECURITY_AUDIT_LOGS)
			.where(
				SECURITY_AUDIT_LOGS.TENANT_ID.eq(tenantId)
					.and(SECURITY_AUDIT_LOGS.ACTION.eq("AUDIT_LOG_MONTHLY_REVIEWED"))
					.and(SECURITY_AUDIT_LOGS.OUTCOME.eq(SecurityAuditService.OUTCOME_SUCCESS))
			)
			.fetchOneInto(OffsetDateTime.class);
	}
}
