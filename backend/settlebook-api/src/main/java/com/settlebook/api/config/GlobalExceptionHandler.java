// ---
// title: settlebook-api/config/GlobalExceptionHandler
// description: '전역 예외를 RFC 9457 ProblemDetail HTTP 오류 응답으로 표준화하는 핸들러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-14'
// ---
// [왜] 인증·인가 실패, 입력 검증 오류, 잘못된 JSON 요청, 자원 미존재, 도메인 상태 충돌, 미처리 내부 오류를
//   컨트롤러마다 중복 처리하지 않고 내부 클래스명·스택 트레이스 노출 없이 RFC 9457 ProblemDetail로 반환해야 한다.
// [동작] @RestControllerAdvice로 컨트롤러 계층 예외를 가로채 HTTP 상태 코드와 제목·안전한 상세 메시지를 담은
//   ProblemDetail로 변환한다. HttpMessageNotReadableException·JacksonException은 내부 타입 누출 방지를 위해
//   고정 메시지로 치환하며, 최상위 Exception 핸들러가 예기치 않은 500 오류를 로그에만 기록하고 일반화된 응답을 반환한다.
// [확인] M2SecurityAndRulesIntegrationTest에서 401·403 응답을, M3HardeningAndEdgeCaseTest에서
//   401·400(손상 JSON 내부 패키지명 미노출 검증)·404·409 응답을, ArchitectureBoundaryTest에서 경계를 검증함.
// [한계] 도메인 계층이 명시적으로 던지는 IllegalArgumentException·NoSuchElementException·IllegalStateException은
//   클라이언트 안내를 위해 예외 메시지를 유지하므로, 서비스 계층에서 민감 정보를 예외 메시지에 포함하지 않아야 한다.

package com.settlebook.api.config;

import java.net.URI;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.JacksonException;

@RestControllerAdvice
public class GlobalExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
	private static final String PROBLEM_TYPE_BASE = "https://settlebook.dev/problems/";

	@ExceptionHandler(BadCredentialsException.class)
	ProblemDetail handleBadCredentials(BadCredentialsException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "authentication-failed"));
		problem.setTitle("Authentication Failed");
		return problem;
	}

	@ExceptionHandler(AccessDeniedException.class)
	ProblemDetail handleAccessDenied(AccessDeniedException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Insufficient permissions");
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "access-denied"));
		problem.setTitle("Access Denied");
		return problem;
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
		String details = ex.getBindingResult().getFieldErrors().stream()
			.map(err -> err.getField() + ": " + err.getDefaultMessage())
			.collect(Collectors.joining("; "));
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, details);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "validation-error"));
		problem.setTitle("Validation Error");
		return problem;
	}

	@ExceptionHandler(IllegalArgumentException.class)
	ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "invalid-request"));
		problem.setTitle("Invalid Request");
		return problem;
	}

	@ExceptionHandler({HttpMessageNotReadableException.class, JacksonException.class})
	ProblemDetail handleMalformedPayload(Exception ex) {
		log.warn("Rejected malformed JSON payload: {}", ex.getMessage());
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.BAD_REQUEST,
			"Malformed JSON request payload"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "malformed-payload"));
		problem.setTitle("Invalid Request");
		return problem;
	}

	@ExceptionHandler(NoSuchElementException.class)
	ProblemDetail handleNotFound(NoSuchElementException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "resource-not-found"));
		problem.setTitle("Resource Not Found");
		return problem;
	}

	@ExceptionHandler(IllegalStateException.class)
	ProblemDetail handleConflict(IllegalStateException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "domain-state-conflict"));
		problem.setTitle("Domain State Conflict");
		return problem;
	}

	@ExceptionHandler(DataIntegrityViolationException.class)
	ProblemDetail handleDataIntegrityConflict(DataIntegrityViolationException ex) {
		log.warn("Data integrity constraint conflict: {}", ex.getMostSpecificCause().getMessage());
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.CONFLICT,
			"Request conflicted with a concurrent update or uniqueness constraint"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "data-integrity-conflict"));
		problem.setTitle("Data Integrity Conflict");
		return problem;
	}

	@ExceptionHandler({QueryTimeoutException.class, CannotAcquireLockException.class})
	ResponseEntity<ProblemDetail> handleDatabaseSaturation(Exception ex) {
		log.warn("Database timeout or lock contention: {}", ex.getMessage());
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

	@ExceptionHandler(Exception.class)
	ProblemDetail handleUnexpected(Exception ex) {
		log.error("Unhandled server exception", ex);
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(
			HttpStatus.INTERNAL_SERVER_ERROR,
			"An unexpected internal error occurred"
		);
		problem.setType(URI.create(PROBLEM_TYPE_BASE + "internal-error"));
		problem.setTitle("Internal Server Error");
		return problem;
	}
}
