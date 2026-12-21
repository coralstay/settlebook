// ---
// title: settlebook-api/audit/SecurityAuditService
// description: '개인정보 안전성 확보조치 기준 제5조·제8조 준수 불변 보안 감사 로그 기록(원자 트랜잭션·독립 커밋) 및 테넌트 점검 조회 서비스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 로그인 성공·실패·잠금, 리프레시 토큰 재사용 폐기, 사용자 권한 변경, 웹훅 비밀키 회전, 대량 CSV·이식성
//   다운로드, 회계 마감·보정·부분 환불 이력을 5대 법정 항목(식별자·접속일시·접속지 IP·처리 대상·수행 업무)으로
//   위·변조 불가 저장소에 기록하고 테넌트 관리자가 직접 점검할 수 있어야 한다.
// [동작] 현재 Spring Security 인증 주체와 HTTP 요청 클라이언트 IP를 자동 추출(이메일 마스킹 적용)하며,
//   도메인 쓰기 트랜잭션과 원자 커밋하는 recordWithinTenantTransaction()과 인증 실패·다운로드 등 독립 커밋하는
//   recordCommitted(), 그리고 조건부 감사 로그 조회(listAuditLogs)를 제공한다.
// [확인] ComplianceHardeningIntegrationTest, DtoContractGuardTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] HTTP 요청 문맥 밖(스케줄러·직접 서비스 호출)에서는 clientIp를 'internal'로 기록한다.

package com.settlebook.api.audit;

import com.settlebook.api.domain.audit.SecurityAuditLogEntity;
import com.settlebook.api.domain.audit.SecurityAuditLogJpaRepository;
import com.settlebook.api.kernel.ContractGuards;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Application service persisting and querying immutable security audit trails
 * aligned with Korean PIPA Safety Measures Articles 5 & 8 and OWASP Logging standards.
 */
@Service
@RequiredArgsConstructor
public class SecurityAuditService {

	public static final String CATEGORY_AUTH = "AUTH";
	public static final String CATEGORY_ACCESS_CONTROL = "ACCESS_CONTROL";
	public static final String CATEGORY_SECRET_MANAGEMENT = "SECRET_MANAGEMENT";
	public static final String CATEGORY_DATA_EXPORT = "DATA_EXPORT";
	public static final String CATEGORY_ACCOUNTING_CONTROL = "ACCOUNTING_CONTROL";

	public static final String OUTCOME_SUCCESS = "SUCCESS";
	public static final String OUTCOME_FAILURE = "FAILURE";
	public static final String OUTCOME_LOCKED = "LOCKED";
	public static final String OUTCOME_DENIED = "DENIED";

	private static final Set<String> ALLOWED_CATEGORIES = Set.of(
		CATEGORY_AUTH,
		CATEGORY_ACCESS_CONTROL,
		CATEGORY_SECRET_MANAGEMENT,
		CATEGORY_DATA_EXPORT,
		CATEGORY_ACCOUNTING_CONTROL
	);
	private static final Set<String> ALLOWED_OUTCOMES = Set.of(
		OUTCOME_SUCCESS,
		OUTCOME_FAILURE,
		OUTCOME_LOCKED,
		OUTCOME_DENIED
	);
	private static final int MIN_LIMIT = 1;
	private static final int MAX_LIMIT = 500;
	private static final int MAX_QUERY_RANGE_DAYS = 366;

	private final SecurityAuditLogJpaRepository auditLogJpaRepository;
	private final SecurityAuditRepository auditRepository;
	private final TenantTransactionExecutor tenantTx;
	private final Clock clock;

	/**
	 * Persists an immutable audit log entry inside the caller's already-active tenant RLS transaction,
	 * ensuring domain state mutation and audit trail commit or roll back atomically without holding a second DB connection.
	 */
	public void recordWithinTenantTransaction(
		@NonNull UUID tenantId,
		@Nullable UUID explicitActorUserId,
		@Nullable String explicitActorEmail,
		@Nullable String explicitActorRole,
		@NonNull String eventCategory,
		@NonNull String action,
		@Nullable String targetType,
		@Nullable String targetId,
		@NonNull String outcome,
		@Nullable String detail
	) {
		SecurityAuditLogEntity entity = buildEntity(
			tenantId,
			explicitActorUserId,
			explicitActorEmail,
			explicitActorRole,
			eventCategory,
			action,
			targetType,
			targetId,
			outcome,
			detail
		);
		auditLogJpaRepository.saveAndFlush(entity);
	}

	/**
	 * Persists an immutable audit log entry in an independent REQUIRES_NEW transaction under settlebook_app RLS.
	 * Used for authentication failures, lockouts, refresh-token reuse detections, and read-only data exports.
	 */
	public void recordCommitted(
		@Nullable UUID tenantId,
		@Nullable UUID explicitActorUserId,
		@Nullable String explicitActorEmail,
		@Nullable String explicitActorRole,
		@NonNull String eventCategory,
		@NonNull String action,
		@Nullable String targetType,
		@Nullable String targetId,
		@NonNull String outcome,
		@Nullable String detail
	) {
		SecurityAuditLogEntity entity = buildEntity(
			tenantId,
			explicitActorUserId,
			explicitActorEmail,
			explicitActorRole,
			eventCategory,
			action,
			targetType,
			targetId,
			outcome,
			detail
		);
		if (tenantId != null) {
			tenantTx.runAsTenant(tenantId, () -> auditLogJpaRepository.saveAndFlush(entity));
		} else {
			tenantTx.executeWithoutTenantContext(() -> auditLogJpaRepository.saveAndFlush(entity));
		}
	}

	public List<SecurityAuditLogView> listAuditLogs(
		@NonNull UUID tenantId,
		@Nullable String category,
		@Nullable String outcome,
		@Nullable LocalDate from,
		@Nullable LocalDate to,
		int requestedLimit
	) {
		ContractGuards.requireDateRangeBounded(from, to, MAX_QUERY_RANGE_DAYS, "audit-logs");
		String normalizedCategory = normalizeOptionalAllowed(category, ALLOWED_CATEGORIES, "category");
		String normalizedOutcome = normalizeOptionalAllowed(outcome, ALLOWED_OUTCOMES, "outcome");
		int limit = Math.clamp(requestedLimit, MIN_LIMIT, MAX_LIMIT);
		OffsetDateTime fromTs = from != null ? from.atStartOfDay().atOffset(ZoneOffset.UTC) : null;
		OffsetDateTime toTs = to != null ? to.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC).minusNanos(1) : null;
		return tenantTx.executeAsTenant(
			tenantId,
			() -> auditRepository.findAuditLogs(tenantId, normalizedCategory, normalizedOutcome, fromTs, toTs, limit)
		);
	}

	public long countAuditLogsWithinCurrentTenantTx(@NonNull UUID tenantId) {
		return auditRepository.countAuditLogs(tenantId);
	}

	public List<SecurityAuditLogView> listRecentAuditLogsWithinCurrentTenantTx(@NonNull UUID tenantId, int limit) {
		int bounded = Math.clamp(limit, MIN_LIMIT, MAX_LIMIT);
		return auditRepository.findAuditLogs(tenantId, null, null, null, null, bounded);
	}

	private SecurityAuditLogEntity buildEntity(
		@Nullable UUID tenantId,
		@Nullable UUID explicitActorUserId,
		@Nullable String explicitActorEmail,
		@Nullable String explicitActorRole,
		String eventCategory,
		String action,
		@Nullable String targetType,
		@Nullable String targetId,
		String outcome,
		@Nullable String detail
	) {
		String cleanCategory = ContractGuards.requireAllowed(eventCategory.trim().toUpperCase(Locale.ROOT), ALLOWED_CATEGORIES, "eventCategory");
		String cleanAction = ContractGuards.requireMaxLength(ContractGuards.requireNonBlank(action, "action").trim(), 64, "action");
		String cleanOutcome = ContractGuards.requireAllowed(outcome.trim().toUpperCase(Locale.ROOT), ALLOWED_OUTCOMES, "outcome");

		ActorSnapshot resolvedActor = resolveActor(explicitActorUserId, explicitActorEmail, explicitActorRole);
		String clientIp = resolveClientIp();
		Instant now = clock.instant();

		return new SecurityAuditLogEntity(
			UUID.randomUUID(),
			tenantId,
			resolvedActor.userId(),
			truncate(maskEmail(resolvedActor.email()), 160),
			truncate(resolvedActor.role(), 32),
			cleanCategory,
			cleanAction,
			truncateNullable(targetType, 48),
			truncateNullable(targetId, 128),
			cleanOutcome,
			truncate(clientIp, 64),
			truncateNullable(detail, 500),
			now
		);
	}

	private ActorSnapshot resolveActor(
		@Nullable UUID explicitUserId,
		@Nullable String explicitEmail,
		@Nullable String explicitRole
	) {
		UUID userId = explicitUserId;
		String email = explicitEmail;
		String role = explicitRole;

		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth instanceof JwtAuthenticationToken jwtAuth) {
			if (userId == null) {
				userId = parseUuidOrNull(jwtAuth.getToken().getSubject());
			}
			if (email == null || email.isBlank()) {
				email = jwtAuth.getToken().getClaimAsString("email");
			}
			if (role == null || role.isBlank()) {
				role = jwtAuth.getToken().getClaimAsString("role");
			}
		} else if (auth != null) {
			if (email == null || email.isBlank()) {
				email = auth.getName();
			}
			if (role == null || role.isBlank()) {
				role = auth.getAuthorities().stream()
					.map(GrantedAuthority::getAuthority)
					.map(a -> a.startsWith("ROLE_") ? a.substring(5) : a)
					.findFirst()
					.orElse("ANONYMOUS");
			}
		}
		if (email == null || email.isBlank()) {
			email = "anonymous";
		}
		if (role == null || role.isBlank()) {
			role = "ANONYMOUS";
		}
		return new ActorSnapshot(userId, email.trim(), role.trim());
	}

	public static String maskEmail(@Nullable String rawEmail) {
		if (rawEmail == null || rawEmail.isBlank()) {
			return "***";
		}
		String trimmed = rawEmail.trim();
		int atIndex = trimmed.indexOf('@');
		if (atIndex < 0) {
			if (trimmed.length() <= 2) {
				return "***";
			}
			return trimmed.charAt(0) + "***";
		}
		if (atIndex <= 1) {
			return "***" + trimmed.substring(atIndex);
		}
		return trimmed.charAt(0) + "***" + trimmed.substring(atIndex);
	}

	private static String resolveClientIp() {
		RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
		if (attrs instanceof ServletRequestAttributes servletAttrs) {
			HttpServletRequest request = servletAttrs.getRequest();
			if (request != null && request.getRemoteAddr() != null && !request.getRemoteAddr().isBlank()) {
				return request.getRemoteAddr().trim();
			}
		}
		return "internal";
	}

	private static @Nullable String normalizeOptionalAllowed(@Nullable String raw, Set<String> allowed, String field) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		return ContractGuards.requireAllowed(raw.trim().toUpperCase(Locale.ROOT), allowed, field);
	}

	private static @Nullable UUID parseUuidOrNull(@Nullable String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		try {
			return UUID.fromString(raw.trim());
		} catch (IllegalArgumentException ignored) {
			return null;
		}
	}

	private static String truncate(String value, int maxLen) {
		if (value.length() <= maxLen) {
			return value;
		}
		return value.substring(0, maxLen);
	}

	private static @Nullable String truncateNullable(@Nullable String value, int maxLen) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
	}

	private record ActorSnapshot(@Nullable UUID userId, String email, String role) {
	}

	public record SecurityAuditLogView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID actorUserId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actorEmailMasked,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actorRole,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"AUTH", "ACCESS_CONTROL", "SECRET_MANAGEMENT", "DATA_EXPORT", "ACCOUNTING_CONTROL"}
		) String eventCategory,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String action,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String targetType,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String targetId,
		@NonNull @Schema(
			requiredMode = Schema.RequiredMode.REQUIRED,
			allowableValues = {"SUCCESS", "FAILURE", "LOCKED", "DENIED"}
		) String outcome,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String clientIp,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String detail,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt
	) {
		public SecurityAuditLogView {
			ContractGuards.requireNonBlank(actorEmailMasked, "actorEmailMasked");
			ContractGuards.requireNonBlank(actorRole, "actorRole");
			ContractGuards.requireAllowed(eventCategory, ALLOWED_CATEGORIES, "eventCategory");
			ContractGuards.requireNonBlank(action, "action");
			ContractGuards.requireAllowed(outcome, ALLOWED_OUTCOMES, "outcome");
			ContractGuards.requireNonBlank(clientIp, "clientIp");
		}
	}
}
