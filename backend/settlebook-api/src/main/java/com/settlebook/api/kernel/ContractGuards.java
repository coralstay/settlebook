// ---
// title: settlebook-api/kernel/ContractGuards
// description: 'DTO·도메인 콤팩트 생성자에서 공백·범위·허용값·불변 복사 가드절을 표준화하는 순수 JDK 유틸리티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 모든 요청·응답 DTO에 Lombok @NonNull로 null을 차단하더라도 빈 문자열, 음수 건수, 허용되지 않은 상태 코드,
//   가변 컬렉션 변조 같은 경계 위반을 개별 레코드마다 제각각 작성하면 누락·불일치가 생긴다.
// [동작] 공백 거부(requireNonBlank), 허용 열거값 검증(requireAllowed), 범위·부호 검증(requireNonNegative·
//   requirePositive·requireRange), 불변 복사(immutableList·immutableMap)를 IllegalArgumentException으로 통일한다.
// [확인] DomainModelInvariantTest 및 DtoContractGuardTest(라인·분기 100%, PITest 변이 사멸)로 검증한다.
// [한계] 공유 커널 규칙(ArchitectureBoundaryTest)에 따라 java 표준 라이브러리만 사용하며 정규식 기반 형식 검증은
//   Jakarta Bean Validation(@Email 등)과 OpenAPI 스키마 검사에 위임한다.

package com.settlebook.api.kernel;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-JDK guard clause utilities for DTO and domain compact constructors.
 */
public final class ContractGuards {

	private ContractGuards() {
	}

	public static String requireNonBlank(String value, String field) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(field + " must not be blank");
		}
		return value;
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
			if (entry.getKey() == null || entry.getKey().isBlank()) {
				throw new IllegalArgumentException(field + " keys must not be blank");
			}
			if (!allowNullValues && entry.getValue() == null) {
				throw new IllegalArgumentException(field + " values must not be null for key: " + entry.getKey());
			}
			copy.put(entry.getKey(), entry.getValue());
		}
		return Collections.unmodifiableMap(copy);
	}
}
