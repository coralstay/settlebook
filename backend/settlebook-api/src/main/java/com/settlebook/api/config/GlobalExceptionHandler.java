// ---
// title: settlebook-api/config/GlobalExceptionHandler
// description: '전역 예외를 RFC 9457 ProblemDetail HTTP 오류 응답으로 표준화하는 핸들러'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 인증·인가 실패, 입력 검증 오류, 잘못된 JSON 요청, 자원 미존재, 도메인 상태 충돌을 컨트롤러마다
//   중복 처리하지 않고 일관된 RFC 9457 ProblemDetail 형식으로 반환해야 한다.
// [동작] @RestControllerAdvice로 컨트롤러 계층 예외를 가로채 HTTP 상태 코드와 제목·상세를 담은
//   ProblemDetail로 변환한다. BadCredentialsException은 401, AccessDeniedException은 403(고정 메시지
//   Insufficient permissions), MethodArgumentNotValidException은 필드별 오류를 세미콜론으로 합쳐 400,
//   IllegalArgumentException·HttpMessageNotReadableException·JacksonException은 400,
//   NoSuchElementException은 404, IllegalStateException은 409로 매핑한다.
// [확인] M2SecurityAndRulesIntegrationTest에서 401(Authentication Failed)·403(Access Denied) 응답을,
//   M3HardeningAndEdgeCaseTest에서 401(비활성 사용자)·400(손상된 JSON)·404(타 테넌트 전표·미등록 매장)·
//   409(선행 주문 없는 취소) 응답을 검증했으며 ArchitectureBoundaryTest를 통과함.
//   MethodArgumentNotValidException(Validation Error) 경로는 현재 통합 테스트에서 직접 호출되지 않아 미검증.
// [한계] 예외 메시지(ex.getMessage())를 400·401·404·409 응답 detail에 그대로 노출하므로 내부 구현 세부
//   정보가 담긴 예외 메시지가 호출자에게 전달될 수 있다. 또한 미처리 예외(500)나 데이터베이스 제약 위반
//   예외용 전용 핸들러는 두지 않고 Spring 기본 오류 처리에 맡긴다.

package com.settlebook.api.config;

import java.util.NoSuchElementException;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.JacksonException;

@RestControllerAdvice
public class GlobalExceptionHandler {

	@ExceptionHandler(BadCredentialsException.class)
	ProblemDetail handleBadCredentials(BadCredentialsException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
		problem.setTitle("Authentication Failed");
		return problem;
	}

	@ExceptionHandler(AccessDeniedException.class)
	ProblemDetail handleAccessDenied(AccessDeniedException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Insufficient permissions");
		problem.setTitle("Access Denied");
		return problem;
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
		String details = ex.getBindingResult().getFieldErrors().stream()
			.map(err -> err.getField() + ": " + err.getDefaultMessage())
			.collect(Collectors.joining("; "));
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, details);
		problem.setTitle("Validation Error");
		return problem;
	}

	@ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class, JacksonException.class})
	ProblemDetail handleBadRequest(Exception ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
		problem.setTitle("Invalid Request");
		return problem;
	}

	@ExceptionHandler(NoSuchElementException.class)
	ProblemDetail handleNotFound(NoSuchElementException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
		problem.setTitle("Resource Not Found");
		return problem;
	}

	@ExceptionHandler(IllegalStateException.class)
	ProblemDetail handleConflict(IllegalStateException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
		problem.setTitle("Domain State Conflict");
		return problem;
	}
}
