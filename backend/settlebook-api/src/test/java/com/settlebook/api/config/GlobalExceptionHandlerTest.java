// ---
// title: settlebook-api/test/GlobalExceptionHandlerTest
// description: 'GlobalExceptionHandler.sanitizeMessage의 SQL·내부 패키지·개행·과대 길이 정제 단위 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 도메인 예외 메시지 정제가 PostgreSQL·jOOQ·Hibernate·Jackson·SQL 단편이나 240자 초과 문자열을
//   클라이언트 응답으로 노출하지 않도록 단위 수준에서 검증해야 한다.
// [동작] 준비: 위험 단편·다중 줄·정상 도메인 메시지·300자 초과 문자열 입력 → 실행: sanitizeMessage() 호출 →
//   단언: 위험 단편은 대체 문구로 치환, 정상 문구는 보존, 과대 길이는 240자 + 말줄임표로 절단됨을 확인한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.config.GlobalExceptionHandlerTest 실행으로 검증한다.
// [한계] Spring MVC 직렬화 통합 경로는 WebMvcSliceTest가 보완한다.

package com.settlebook.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class GlobalExceptionHandlerTest {

	@Test
	void sanitizeMessageMasksInternalPackagesSqlFragmentsAndMultilineErrors() {
		String fallback = "Invalid request parameter";
		List<String> unsafeMessages = List.of(
			"org.postgresql.util.PSQLException: ERROR: duplicate key",
			"org.jooq.exception.DataAccessException: SQL [insert into ...]",
			"org.hibernate.exception.ConstraintViolationException",
			"jakarta.validation.ConstraintViolationException",
			"tools.jackson.databind.exc.MismatchedInputException",
			"io.github.resilience4j.circuitbreaker.CallNotPermittedException",
			"ERROR: relation \"ledger_entries\" does not exist",
			"violates unique constraint \"uq_stores_tenant_code\"",
			"value too long for column \"account_code\"",
			"line1\nline2",
			"   "
		);

		for (String raw : unsafeMessages) {
			assertThat(GlobalExceptionHandler.sanitizeMessage(raw, fallback))
				.as("Expected fallback for: %s", raw)
				.isEqualTo(fallback);
		}
		assertThat(GlobalExceptionHandler.sanitizeMessage(null, fallback)).isEqualTo(fallback);
	}

	@Test
	void sanitizeMessagePreservesSafeDomainTextAndCapsLength() {
		assertThat(GlobalExceptionHandler.sanitizeMessage("  from must not be after to  ", "fallback"))
			.isEqualTo("from must not be after to");

		String longSafe = "x".repeat(300);
		String truncated = GlobalExceptionHandler.sanitizeMessage(longSafe, "fallback");
		assertThat(truncated).hasSize(243).endsWith("...");
	}
}
