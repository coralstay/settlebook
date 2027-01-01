// ---
// title: settlebook-api/config/GlobalExceptionHandler
// description: '전역 예외를 RFC 9457 ProblemDetail HTTP 오류 응답으로 표준화하는 핸들러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2027-01-01'
// ---
// [왜] 인증·인가 실패, 입력 검증 오류, 잘못된 JSON 요청, 자원 미존재, 도메인 상태 충돌, 미처리 내부 오류를
//   컨트롤러마다 중복 처리하지 않고 내부 클래스명·스택 트레이스 노출 없이 RFC 9457 ProblemDetail로 반환해야 한다.
// [동작] ResponseEntityExceptionHandler를 상속해 404·405·415·파라미터 누락 등 표준 Spring MVC 4xx를
//   RFC 9457 ProblemDetail로 보존하고, 인증·인가·검증·데이터베이스 포화(503 Retry-After)·도메인 충돌을
//   내부 클래스명 노출 없이 안전한 상세 문구로 변환한다.
// [확인] WebMvcSliceTest(404·405·타입 불일치·데이터 무결성), M2SecurityAndRulesIntegrationTest,
//   M3HardeningAndEdgeCaseTest, ProductionResilienceIntegrationTest로 검증함.
// [한계] 도메인 계층의 IllegalArgumentException·NoSuchElementException은 클라이언트 안내를 위해
//   내부 패키지 문자열만 정제한 뒤 예외 문구를 유지한다.

package com.settlebook.api.config;

import com.settlebook.api.audit.domain.AuditEventCommand;
import com.settlebook.api.audit.application.SecurityAuditService;
import com.settlebook.api.feature.domain.FeatureDisabledException;
import com.settlebook.api.kernel.CoalescedReadTimeoutException;
import com.settlebook.api.kernel.DatabaseSaturationDetector;
import com.settlebook.api.kernel.LogSanitizer;
import com.settlebook.api.security.application.MfaRequiredException;
import com.settlebook.api.tenancy.domain.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final String PROBLEM_TYPE_BASE = "https://settlebook.dev/problems/";
	private static final Set<String> TRANSIENT_DATABASE_SQL_STATES = Set.of(
		"55P03", "57014", "40P01", "40001", "53300", "08001", "08006"
	);

	private final @Nullable ObjectProvider<SecurityAuditService> auditServiceProvider;
	private final @Nullable ObjectProvider<MeterRegistry> meterRegistryProvider;

	public GlobalExceptionHandler() {
		this(null, null);
	}

	@Autowired
	public GlobalExceptionHandler(
		@Nullable ObjectProvider<SecurityAuditService> auditServiceProvider,
		@Nullable ObjectProvider<MeterRegistry> meterRegistryProvider
	) {
		this.auditServiceProvider = auditServiceProvider;
		this.meterRegistryProvider = meterRegistryProvider;
	}

	@ExceptionHandler(MfaRequiredException.class)
	ProblemDetail handleMfaRequired(MfaRequiredException exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, exception.getMessage());
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "mfa-required"));
		problem.setTitle("Multi-Factor Authentication Required");
		problem.setProperty("code", "MFA_REQUIRED");
		return problem;
	}

	@ExceptionHandler(BadCredentialsException.class)
	ProblemDetail handleBadCredentials(BadCredentialsException exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, exception.getMessage());
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "authentication-failed"));
		problem.setTitle("Authentication Failed");
		return problem;
	}

	@ExceptionHandler(AccessDeniedException.class)
	ProblemDetail handleAccessDenied(AccessDeniedException exception, HttpServletRequest request) {
		log.warn("Access denied: path={} message={}",
			LogSanitizer.sanitize(request.getRequestURI()), LogSanitizer.sanitize(exception.getMessage()));
		incrementErrorMetric("access_denied");
		SecurityAuditService auditService = auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null;
		if (auditService != null) {
			try {
				auditService.recordCommitted(TenantContext.get().orElse(null), AuditEventCommand.of(
					SecurityAuditService.CATEGORY_ACCESS_CONTROL,
					"ACCESS_DENIED",
					"HTTP_ENDPOINT",
					request.getMethod() + " " + request.getRequestURI(),
					SecurityAuditService.OUTCOME_DENIED,
					"insufficient_permissions"
				));
			} catch (RuntimeException auditEx) {
				log.warn("Failed to persist ACCESS_DENIED audit event: {}", LogSanitizer.sanitize(auditEx.getMessage()));
			}
		}
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Insufficient permissions");
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "access-denied"));
		problem.setTitle("Access Denied");
		return problem;
	}

	@ExceptionHandler(FeatureDisabledException.class)
	ProblemDetail handleFeatureDisabled(FeatureDisabledException exception) {
		log.warn("Blocked access to disabled feature '{}'", exception.featureKey().key());
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.FORBIDDEN,
			"Feature '" + exception.featureKey().key() + "' is not enabled for this environment or tenant"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "feature-disabled"));
		problem.setTitle("Feature Not Enabled");
		problem.setProperty("feature", exception.featureKey().key());
		return problem;
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(
		MethodArgumentNotValidException exception,
		HttpHeaders headers,
		HttpStatusCode status,
		WebRequest request
	) {
		List<String> errors = new ArrayList<>();
		exception.getBindingResult().getFieldErrors()
			.forEach(err -> errors.add(err.getField() + ": " + err.getDefaultMessage()));
		exception.getBindingResult().getGlobalErrors()
			.forEach(err -> errors.add(err.getObjectName() + ": " + err.getDefaultMessage()));
		String details = errors.isEmpty() ? "Validation failed" : String.join("; ", errors);
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, details);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "validation-error"));
		problem.setTitle("Validation Error");
		return handleExceptionInternal(exception, problem, headers, HttpStatus.BAD_REQUEST, request);
	}

	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(
		HttpMessageNotReadableException exception,
		HttpHeaders headers,
		HttpStatusCode status,
		WebRequest request
	) {
		String detail = extractSafeDomainArgumentMessage(exception);
		log.warn("Rejected malformed JSON payload: {}", LogSanitizer.sanitize(exception.getMessage()));
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "malformed-payload"));
		problem.setTitle("Invalid Request");
		return handleExceptionInternal(exception, problem, headers, HttpStatus.BAD_REQUEST, request);
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.BAD_REQUEST,
			"Invalid value for parameter '" + exception.getName() + "'"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "invalid-parameter"));
		problem.setTitle("Invalid Request");
		return problem;
	}

	@ExceptionHandler(IllegalArgumentException.class)
	ProblemDetail handleIllegalArgument(IllegalArgumentException exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.BAD_REQUEST,
			sanitizeMessage(exception.getMessage(), "Invalid request parameter")
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "invalid-request"));
		problem.setTitle("Invalid Request");
		return problem;
	}

	@ExceptionHandler(ArithmeticException.class)
	ProblemDetail handleArithmeticOverflow(ArithmeticException exception) {
		log.warn("Arithmetic overflow rejected: {}", LogSanitizer.sanitize(exception.getMessage()));
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.BAD_REQUEST,
			"Monetary calculation exceeded allowed numeric bounds"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "numeric-overflow"));
		problem.setTitle("Invalid Request");
		return problem;
	}

	@ExceptionHandler(NoSuchElementException.class)
	ProblemDetail handleNotFound(NoSuchElementException exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.NOT_FOUND,
			sanitizeMessage(exception.getMessage(), "Requested resource was not found")
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "resource-not-found"));
		problem.setTitle("Resource Not Found");
		return problem;
	}

	@ExceptionHandler(IllegalStateException.class)
	ProblemDetail handleConflict(IllegalStateException exception) {
		log.warn("Domain state conflict: {}", LogSanitizer.sanitize(exception.getMessage()));
		incrementErrorMetric("conflict");
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.CONFLICT,
			sanitizeMessage(exception.getMessage(), "Request conflicted with current resource state")
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "domain-state-conflict"));
		problem.setTitle("Domain State Conflict");
		return problem;
	}

	@ExceptionHandler(DataIntegrityViolationException.class)
	ProblemDetail handleDataIntegrityConflict(DataIntegrityViolationException exception) {
		log.warn("Data integrity constraint conflict: {}", LogSanitizer.sanitize(exception.getMostSpecificCause().getMessage()));
		incrementErrorMetric("conflict");
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.CONFLICT,
			"Request conflicted with a concurrent update or uniqueness constraint"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "data-integrity-conflict"));
		problem.setTitle("Data Integrity Conflict");
		return problem;
	}

	@ExceptionHandler({OptimisticLockingFailureException.class, OptimisticLockException.class})
	ProblemDetail handleOptimisticLockConflict(Exception exception) {
		log.warn("Optimistic locking version conflict: {}", LogSanitizer.sanitize(exception.getMessage()));
		incrementErrorMetric("conflict");
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.CONFLICT,
			"Resource was modified concurrently; reload and retry"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "optimistic-lock-conflict"));
		problem.setTitle("Optimistic Lock Conflict");
		return problem;
	}

	@ExceptionHandler({
		QueryTimeoutException.class,
		CannotAcquireLockException.class,
		DeadlockLoserDataAccessException.class,
		CannotGetJdbcConnectionException.class,
		CannotCreateTransactionException.class,
		CoalescedReadTimeoutException.class
	})
	ResponseEntity<ProblemDetail> handleDatabaseSaturation(Exception exception) {
		log.warn("Database timeout, deadlock, or pool saturation: {}", LogSanitizer.sanitize(exception.getMessage()));
		incrementErrorMetric("db_saturation");
		String shedReason = exception instanceof CoalescedReadTimeoutException
			? "coalesced_timeout_503"
			: "db_saturation_503";
		incrementShedMetric(shedReason);
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.SERVICE_UNAVAILABLE,
			"Database temporarily busy; please retry shortly"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "service-temporarily-unavailable"));
		problem.setTitle("Service Temporarily Unavailable");
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
			.header(HttpHeaders.RETRY_AFTER, "2")
			.body(problem);
	}

	@ExceptionHandler(TransactionSystemException.class)
	ResponseEntity<ProblemDetail> handleTransactionSystemException(TransactionSystemException exception) {
		if (isDatabaseSaturation(exception)) {
			return handleDatabaseSaturation(exception);
		}
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(handleUnexpected(exception));
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ProblemDetail> handleUnexpectedResponse(Exception exception) {
		if (isDatabaseSaturation(exception)) {
			return handleDatabaseSaturation(exception);
		}
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(handleUnexpected(exception));
	}

	private static boolean isDatabaseSaturation(Throwable rootException) {
		if (DatabaseSaturationDetector.isDatabaseSaturation(rootException)) {
			return true;
		}
		Throwable cause = rootException;
		for (int depth = 0; cause != null && depth < 12; depth++) {
			if (isTransientSqlState(cause)) {
				return true;
			}
			Throwable next = cause.getCause();
			if (next == cause) {
				return false;
			}
			cause = next;
		}
		return false;
	}

	private static boolean isTransientSqlState(Throwable throwable) {
		if (!(throwable instanceof SQLException sqlException)) {
			return false;
		}
		String sqlState = sqlException.getSQLState();
		return sqlState != null && TRANSIENT_DATABASE_SQL_STATES.contains(sqlState);
	}

	ProblemDetail handleUnexpected(Exception exception) {
		log.error("Unhandled server exception", exception);
		incrementErrorMetric("internal");
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.INTERNAL_SERVER_ERROR,
			"An unexpected internal error occurred"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "internal-error"));
		problem.setTitle("Internal Server Error");
		return problem;
	}

	private void incrementErrorMetric(String category) {
		MeterRegistry registry = meterRegistryProvider != null ? meterRegistryProvider.getIfAvailable() : null;
		if (registry != null) {
			registry.counter("settlebook.api.errors.total", "category", category).increment();
		}
	}

	private void incrementShedMetric(String reason) {
		MeterRegistry registry = meterRegistryProvider != null ? meterRegistryProvider.getIfAvailable() : null;
		if (registry != null) {
			registry.counter("settlebook.api.shed.total", "reason", reason).increment();
		}
	}

	private static String extractSafeDomainArgumentMessage(Throwable exception) {
		Throwable cur = exception;
		while (cur != null) {
			if (cur instanceof IllegalArgumentException argEx && argEx.getMessage() != null && !argEx.getMessage().isBlank()) {
				return sanitizeMessage(argEx.getMessage(), "Malformed JSON request payload");
			}
			cur = cur.getCause();
		}
		return "Malformed JSON request payload";
	}

	private static final int MAX_CLIENT_ERROR_MESSAGE_LENGTH = 240;
	private static final List<String> FORBIDDEN_ERROR_FRAGMENTS = List.of(
		"com.settlebook.",
		"java.",
		"javax.",
		"jakarta.",
		"org.springframework.",
		"org.postgresql.",
		"org.jooq.",
		"org.hibernate.",
		"tools.jackson.",
		"io.github.resilience4j.",
		"PSQLException",
		"SQL [",
		"ERROR:",
		"relation \"",
		"column \"",
		"constraint \"",
		"\n",
		"\r"
	);

	static String sanitizeMessage(String raw, String fallback) {
		if (raw == null || raw.isBlank()) {
			return fallback;
		}
		for (String forbidden : FORBIDDEN_ERROR_FRAGMENTS) {
			if (raw.contains(forbidden)) {
				return fallback;
			}
		}
		String trimmed = raw.trim();
		if (trimmed.length() > MAX_CLIENT_ERROR_MESSAGE_LENGTH) {
			return trimmed.substring(0, MAX_CLIENT_ERROR_MESSAGE_LENGTH) + "...";
		}
		return trimmed;
	}
}
