// ---
// title: settlebook-api/analytics/application/UxAnalyticsContractGuards
// description: 'UxAnalyticsViews 레코드 생성자 계약 검증 규칙을 단일화하는 순수 가드 유틸리티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] UxAnalyticsViews 내부 14개 레코드 생성자에 반복되는 범위·정규식·페이로드 맵 검증을
//   전용 가드 유틸리티로 분리해 파일 크기와 순환 복잡도 상한을 동시에 지켜야 한다.
// [동작] 텔레메트리 입력, 통계 비교 결과, 롤아웃 요청, 실험 생성/수정, 슬롯 페이로드 맵 불변식을 검증한다.
// [확인] DtoContractGuardTest 및 UxAnalyticsIntegrationTest로 검증한다.
// [한계] 패키지 내부 전용 검증 헬퍼이며 예외 메시지는 기존 DTO 계약과 동일하게 유지한다.

package com.settlebook.api.analytics.application;

import com.settlebook.api.kernel.ContractGuards;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

final class UxAnalyticsContractGuards {

	private static final Pattern SAFE_PAYLOAD_KEY_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_-]{0,47}$");
	private static final Pattern SAFE_EXP_KEY_RE = Pattern.compile("^[a-z][a-z0-9_]{2,63}$");
	private static final Pattern SAFE_VARIANT_RE = Pattern.compile("^[a-z][a-z0-9_-]{1,31}$");

	private UxAnalyticsContractGuards() {
	}

	static void validateScrollAndVitals(
		@Nullable Integer scrollDepthPct,
		@Nullable String vitalName,
		@Nullable Long vitalValueMillis
	) {
		if (scrollDepthPct != null && !UxAnalyticsViews.ALLOWED_SCROLL_MILESTONES.contains(scrollDepthPct)) {
			throw new IllegalArgumentException("scrollDepthPct must be one of 25, 50, 75, 100");
		}
		if (vitalName != null) {
			ContractGuards.requireAllowed(vitalName, UxAnalyticsViews.ALLOWED_VITAL_NAMES, "vitalName");
		}
		if (vitalValueMillis != null) {
			long upperBound = "CLS".equals(vitalName)
				? UxAnalyticsViews.MAX_CLS_MILLI
				: UxAnalyticsViews.MAX_VITAL_MILLIS;
			ContractGuards.requireLongRange(vitalValueMillis, 0L, upperBound, "vitalValueMillis");
		}
	}

	static void validateRolloutActionPercentage(String action, @Nullable Integer rolloutPercentage) {
		if ("SET_ROLLOUT".equals(action)) {
			if (rolloutPercentage == null || rolloutPercentage < 0 || rolloutPercentage > 100) {
				throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100 for SET_ROLLOUT");
			}
			return;
		}
		requireOptionalPercentage(rolloutPercentage, "rolloutPercentage");
	}

	static void requireOptionalPercentage(@Nullable Integer value, String fieldName) {
		if (value != null && (value < 0 || value > 100)) {
			throw new IllegalArgumentException(fieldName + " must be between 0 and 100");
		}
	}

	static void requirePercentage(int value, String fieldName) {
		if (value < 0 || value > 100) {
			throw new IllegalArgumentException(fieldName + " must be between 0 and 100");
		}
	}

	static void validateExperimentKey(String experimentKey) {
		ContractGuards.requireNonBlank(experimentKey, "experimentKey");
		ContractGuards.requirePattern(
			experimentKey.trim(),
			SAFE_EXP_KEY_RE,
			"experimentKey",
			"experimentKey must match ^[a-z][a-z0-9_]{2,63}$"
		);
	}

	static void validateOptionalTargetRoute(@Nullable String targetRoute) {
		if (targetRoute == null || targetRoute.isBlank()) {
			return;
		}
		String trimmedRoute = targetRoute.trim();
		if (!trimmedRoute.startsWith("/") || trimmedRoute.length() > 160) {
			throw new IllegalArgumentException("targetRoute must start with '/' and be <= 160 chars");
		}
	}

	static void validateOptionalTrackId(@Nullable String primaryConversionTrackId) {
		if (primaryConversionTrackId != null && primaryConversionTrackId.trim().length() > 96) {
			throw new IllegalArgumentException("primaryConversionTrackId length must be <= 96");
		}
	}

	static void validateVariantPair(@Nullable String controlVariant, @Nullable String treatmentVariant) {
		String controlName = normalizeVariantName(controlVariant, "control");
		String treatmentName = normalizeVariantName(treatmentVariant, "treatment");
		if (controlName.equals(treatmentName)) {
			throw new IllegalArgumentException("controlVariant and treatmentVariant must differ");
		}
	}

	private static String normalizeVariantName(@Nullable String rawVariantName, String defaultVariantName) {
		String normalizedName = (rawVariantName == null || rawVariantName.isBlank())
			? defaultVariantName
			: rawVariantName.trim();
		if (!SAFE_VARIANT_RE.matcher(normalizedName).matches()) {
			throw new IllegalArgumentException("controlVariant and treatmentVariant must match ^[a-z][a-z0-9_-]{1,31}$");
		}
		return normalizedName;
	}

	static @Nullable Map<String, String> validateNullablePayloadMap(
		@Nullable Map<String, String> rawPayload,
		String fieldName
	) {
		if (rawPayload == null) {
			return null;
		}
		return validateRequiredPayloadMap(rawPayload, fieldName);
	}

	static Map<String, String> validateRequiredPayloadMap(
		@Nullable Map<String, String> rawPayload,
		String fieldName
	) {
		if (rawPayload == null) {
			throw new IllegalArgumentException(fieldName + " must not be null");
		}
		if (rawPayload.size() > UxAnalyticsViews.MAX_PAYLOAD_KEYS) {
			throw new IllegalArgumentException(
				fieldName + " must have at most " + UxAnalyticsViews.MAX_PAYLOAD_KEYS + " entries"
			);
		}
		Map<String, String> validatedEntries = new LinkedHashMap<>(rawPayload.size());
		rawPayload.forEach((key, value) -> validatedEntries.put(
			validatePayloadKey(key, fieldName),
			validatePayloadValue(key, value, fieldName)
		));
		return Map.copyOf(validatedEntries);
	}

	private static String validatePayloadKey(@Nullable String entryKey, String fieldName) {
		if (entryKey == null
			|| !SAFE_PAYLOAD_KEY_PATTERN.matcher(entryKey).matches()
			|| entryKey.length() > UxAnalyticsViews.MAX_PAYLOAD_KEY_LENGTH) {
			throw new IllegalArgumentException(fieldName + " key must match ^[a-zA-Z][a-zA-Z0-9_-]{0,47}$");
		}
		return entryKey;
	}

	private static String validatePayloadValue(String entryKey, @Nullable String entryValue, String fieldName) {
		if (entryValue == null) {
			throw new IllegalArgumentException(fieldName + " value must not be null for key " + entryKey);
		}
		String trimmedValue = entryValue.trim();
		if (trimmedValue.length() > UxAnalyticsViews.MAX_PAYLOAD_VALUE_LENGTH) {
			throw new IllegalArgumentException(
				fieldName + " value length must be <= " + UxAnalyticsViews.MAX_PAYLOAD_VALUE_LENGTH
			);
		}
		return trimmedValue;
	}
}
