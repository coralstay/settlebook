// ---
// title: settlebook-api/kernel/ContractGuards
// description: 'DTO·도메인 콤팩트 생성자에서 공백·범위·허용값·불변 복사 가드절을 표준화하는 순수 JDK 유틸리티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2027-01-01'
// ---
// [왜] 모든 요청·응답 DTO에 Lombok @NonNull로 null을 차단하더라도 빈 문자열, 음수 건수, 허용되지 않은 상태 코드,
//   가변 컬렉션 변조 같은 경계 위반을 개별 레코드마다 제각각 작성하면 누락·불일치가 생긴다.
// [동작] 공백·길이 거부(requireNonBlank·requireMaxLength), 허용 열거값 검증(requireAllowed), 범위·부호 검증
//   (requireNonNegative·requirePositive·requireRange), 영업일·타임스탬프·조회 기간 상한 검증, 불변 복사를 IllegalArgumentException으로 통일한다.
// [확인] DomainModelInvariantTest 및 DtoContractGuardTest(라인·분기 100%, PITest 변이 사멸)로 검증한다.
// [한계] 공유 커널 규칙(ArchitectureBoundaryTest)에 따라 java 표준 라이브러리만 사용하며 정규식 기반 형식 검증은
//   Jakarta Bean Validation(@Email 등)과 OpenAPI 스키마 검사에 위임한다.

package com.settlebook.api.kernel;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure-JDK guard clause utilities for DTO and domain compact constructors.
 */
public final class ContractGuards {

	public static final LocalDate MIN_BUSINESS_DATE = LocalDate.of(2020, 1, 1);
	public static final LocalDate MAX_BUSINESS_DATE = LocalDate.of(2035, 12, 31);
	public static final Instant MIN_BUSINESS_TIMESTAMP = MIN_BUSINESS_DATE.atStartOfDay().toInstant(ZoneOffset.UTC);
	public static final Instant MAX_BUSINESS_TIMESTAMP = MAX_BUSINESS_DATE.atTime(23, 59, 59).toInstant(ZoneOffset.UTC);

	private ContractGuards() {
	}

	public static String requireNonBlank(String value, String field) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(field + " must not be blank");
		}
		return value;
	}

	public static String requireMaxLength(String value, int maxLength, String field) {
		requireNonBlank(value, field);
		if (value.length() > maxLength) {
			throw new IllegalArgumentException(
				field + " length must be <= " + maxLength + ", got " + value.length()
			);
		}
		return value;
	}

	public static String requireOptionalMaxLength(String value, int maxLength, String field) {
		if (value == null) {
			return null;
		}
		if (value.length() > maxLength) {
			throw new IllegalArgumentException(
				field + " length must be <= " + maxLength + ", got " + value.length()
			);
		}
		return value;
	}

	public static String requireOptionalAllowed(String value, Set<String> allowed, String field) {
		if (value == null) {
			return null;
		}
		return requireAllowed(value, allowed, field);
	}

	public static String requirePattern(String value, Pattern pattern, String field, String expectedFormat) {
		requireNonBlank(value, field);
		if (!pattern.matcher(value).matches()) {
			throw new IllegalArgumentException(field + " must match " + expectedFormat);
		}
		return value;
	}

	public static LocalDate requireBusinessDateWindow(LocalDate date, String field) {
		if (date == null) {
			throw new IllegalArgumentException(field + " must not be null");
		}
		if (date.isBefore(MIN_BUSINESS_DATE) || date.isAfter(MAX_BUSINESS_DATE)) {
			throw new IllegalArgumentException(
				field + " must be between " + MIN_BUSINESS_DATE + " and " + MAX_BUSINESS_DATE + ", got: " + date
			);
		}
		return date;
	}

	public static LocalDate requireNotFarFutureBusinessDate(
		LocalDate date,
		LocalDate referenceDate,
		int maxFutureDays,
		String field
	) {
		requireBusinessDateWindow(date, field);
		if (referenceDate == null) {
			throw new IllegalArgumentException("referenceDate must not be null");
		}
		requireNonNegative(maxFutureDays, "maxFutureDays");
		LocalDate maxAllowedDate = referenceDate.plusDays(maxFutureDays);
		if (date.isAfter(maxAllowedDate)) {
			throw new IllegalArgumentException(
				field + " must not exceed " + maxAllowedDate + " (max " + maxFutureDays
					+ " days ahead of " + referenceDate + "), got: " + date
			);
		}
		return date;
	}

	public static Instant requireBusinessTimestampWindow(Instant instant, String field) {
		if (instant == null) {
			throw new IllegalArgumentException(field + " must not be null");
		}
		if (instant.isBefore(MIN_BUSINESS_TIMESTAMP) || instant.isAfter(MAX_BUSINESS_TIMESTAMP)) {
			throw new IllegalArgumentException(
				field + " must be between " + MIN_BUSINESS_TIMESTAMP + " and " + MAX_BUSINESS_TIMESTAMP + ", got: " + instant
			);
		}
		return instant;
	}

	public static void requireDateRangeBounded(LocalDate from, LocalDate to, int maxDays, String rangeName) {
		if (from != null) {
			requireBusinessDateWindow(from, "from");
		}
		if (to != null) {
			requireBusinessDateWindow(to, "to");
		}
		if (from == null || to == null) {
			return;
		}
		if (from.isAfter(to)) {
			throw new IllegalArgumentException("from must not be after to");
		}
		long spanDays = ChronoUnit.DAYS.between(from, to);
		if (spanDays > maxDays) {
			throw new IllegalArgumentException(
				rangeName + " date range must not exceed " + maxDays + " days, got " + spanDays + " days"
			);
		}
	}

	public static String requireAllowed(String value, Set<String> allowed, String field) {
		requireNonBlank(value, field);
		if (!allowed.contains(value)) {
			throw new IllegalArgumentException(field + " must be one of " + allowed + ", got: " + value);
		}
		return value;
	}

	public static int requireNonNegative(int value, String field) {
		if (value < 0) {
			throw new IllegalArgumentException(field + " must be >= 0, got: " + value);
		}
		return value;
	}

	public static long requireNonNegative(long value, String field) {
		if (value < 0L) {
			throw new IllegalArgumentException(field + " must be >= 0, got: " + value);
		}
		return value;
	}

	public static int requirePositive(int value, String field) {
		if (value <= 0) {
			throw new IllegalArgumentException(field + " must be > 0, got: " + value);
		}
		return value;
	}

	public static long requirePositive(long value, String field) {
		if (value <= 0L) {
			throw new IllegalArgumentException(field + " must be > 0, got: " + value);
		}
		return value;
	}

	public static int requireRange(int value, int min, int max, String field) {
		if (value < min || value > max) {
			throw new IllegalArgumentException(field + " must be between " + min + " and " + max + ", got: " + value);
		}
		return value;
	}

	public static long requireLongRange(long value, long min, long max, String field) {
		if (value < min || value > max) {
			throw new IllegalArgumentException(field + " must be between " + min + " and " + max + ", got: " + value);
		}
		return value;
	}

	public static double requireFiniteNonNegative(double value, String field) {
		if (!Double.isFinite(value) || value < 0.0) {
			throw new IllegalArgumentException(field + " must be finite and >= 0, got: " + value);
		}
		return value;
	}

	public static double requireFiniteRange(double value, double min, double max, String field) {
		if (!Double.isFinite(value) || value < min || value > max) {
			throw new IllegalArgumentException(
				field + " must be finite and between " + min + " and " + max + ", got: " + value
			);
		}
		return value;
	}

	public static <T> List<T> immutableList(List<T> source, String field) {
		if (source == null) {
			throw new IllegalArgumentException(field + " must not be null");
		}
		for (T element : source) {
			if (element == null) {
				throw new IllegalArgumentException(field + " must not contain null elements");
			}
		}
		return List.copyOf(source);
	}

	public static <V> Map<String, V> immutableMap(Map<String, V> source, String field, boolean allowNullValues) {
		if (source == null) {
			throw new IllegalArgumentException(field + " must not be null");
		}
		Map<String, V> copy = new LinkedHashMap<>();
		for (Map.Entry<String, V> entry : source.entrySet()) {
			validateMapEntry(entry, field, allowNullValues);
			copy.put(entry.getKey(), entry.getValue());
		}
		return Collections.unmodifiableMap(copy);
	}

	private static <V> void validateMapEntry(Map.Entry<String, V> entry, String field, boolean allowNullValues) {
		if (entry.getKey() == null || entry.getKey().isBlank()) {
			throw new IllegalArgumentException(field + " keys must not be blank");
		}
		if (!allowNullValues && entry.getValue() == null) {
			throw new IllegalArgumentException(field + " values must not be null for key: " + entry.getKey());
		}
	}
}
