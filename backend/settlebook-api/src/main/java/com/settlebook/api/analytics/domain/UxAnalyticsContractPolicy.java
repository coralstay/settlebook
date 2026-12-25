// ---
// title: settlebook-api/analytics/domain/UxAnalyticsContractPolicy
// description: 'UX 텔레메트리·A/B 실험 키·변형·슬롯 페이로드 불변식과 허용 도메인 상수를 정의하는 순수 도메인 정책'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-25'
// ---
// [왜] UX 이벤트·실험 키·변형명·롤아웃 비율·슬롯 페이로드 검증 불변식을 응용 DTO에서 분리해
//   analytics.domain 순수 도메인 정책으로 단일 정본화한다.
// [동작] 허용 이벤트·바이탈·스크롤 마일스톤 상수와 정규식·범위·맵 검증 순수 함수를 제공한다.
// [확인] DtoContractGuardTest, UxAnalyticsIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 예외 메시지는 기존 HTTP 400 계약 호환성을 그대로 유지한다.

package com.settlebook.api.analytics.domain;

import com.settlebook.api.kernel.ContractGuards;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Pure domain contract invariants and allowed-value registries for UX telemetry and A/B experiments.
 */
public final class UxAnalyticsContractPolicy {

	public static final int MAX_BATCH_SIZE = 50;
	public static final long MAX_VITAL_MILLIS = 3_600_000L;
	public static final long MAX_CLS_MILLI = 100_000L;
	public static final int MAX_PAYLOAD_KEYS = 20;
	public static final int MAX_PAYLOAD_KEY_LENGTH = 48;
	public static final int MAX_PAYLOAD_VALUE_LENGTH = 240;

	public static final Set<String> ALLOWED_EVENT_TYPES = Set.of(
		"PAGE_VIEW", "UI_CLICK", "SCROLL_DEPTH", "WEB_VITAL", "RAGE_CLICK", "CTA_CONVERSION", "EXPERIMENT_EXPOSURE"
	);
	public static final Set<String> ALLOWED_EXPOSURE_STAGES = Set.of("ASSIGNED", "VIEWED");
	public static final Set<String> ALLOWED_VITAL_NAMES = Set.of("LCP", "INP", "CLS", "FCP", "TTFB");
	public static final Set<String> ALLOWED_VIEWPORTS = Set.of("MOBILE", "TABLET", "DESKTOP");
	public static final Set<Integer> ALLOWED_SCROLL_MILESTONES = Set.of(25, 50, 75, 100);
	public static final Set<String> ALLOWED_CONTROL_ACTIONS = Set.of(
		"SET_ROLLOUT", "PROMOTE_TREATMENT", "ROLLBACK_CONTROL", "PAUSE"
	);
	public static final Set<String> ALLOWED_CONTROL_STATUSES = Set.of(
		"RUNNING", "PROMOTED_TREATMENT", "ROLLED_BACK_CONTROL", "PAUSED"
	);
	public static final Set<String> ALLOWED_CONTROL_SOURCES = Set.of("DEFAULT_CONFIG", "TENANT_DB_OVERRIDE");
	public static final Set<String> ALLOWED_EXPERIMENT_STATUSES = Set.of(
		"DRAFT", "RUNNING", "PROMOTED_TREATMENT", "ROLLED_BACK_CONTROL", "PAUSED", "ARCHIVED"
	);
	public static final Set<String> ALLOWED_EXPERIMENT_SOURCES = Set.of("BUILTIN_CATALOG", "TENANT_CUSTOM");

	private static final Pattern SAFE_PAYLOAD_KEY_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_-]{0,47}$");
	private static final Pattern SAFE_EXPERIMENT_KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{2,63}$");
	private static final Pattern SAFE_VARIANT_PATTERN = Pattern.compile("^[a-z][a-z0-9_-]{1,31}$");

	private UxAnalyticsContractPolicy() {
	}

	public static void validateScrollAndVitals(
		@Nullable Integer scrollDepthPct,
		@Nullable String vitalName,
		@Nullable Long vitalValueMillis
	) {
		if (scrollDepthPct != null && !ALLOWED_SCROLL_MILESTONES.contains(scrollDepthPct)) {
			throw new IllegalArgumentException("scrollDepthPct must be one of 25, 50, 75, 100");
		}
		if (vitalName != null) {
			ContractGuards.requireAllowed(vitalName, ALLOWED_VITAL_NAMES, "vitalName");
		}
		if (vitalValueMillis != null) {
			long upperBound = "CLS".equals(vitalName) ? MAX_CLS_MILLI : MAX_VITAL_MILLIS;
			ContractGuards.requireLongRange(vitalValueMillis, 0L, upperBound, "vitalValueMillis");
		}
	}

	public static void validateRolloutActionPercentage(String action, @Nullable Integer rolloutPercentage) {
		if ("SET_ROLLOUT".equals(action)) {
			if (rolloutPercentage == null || rolloutPercentage < 0 || rolloutPercentage > 100) {
				throw new IllegalArgumentException("rolloutPercentage must be between 0 and 100 for SET_ROLLOUT");
			}
			return;
		}
		requireOptionalPercentage(rolloutPercentage, "rolloutPercentage");
	}

	public static void requireOptionalPercentage(@Nullable Integer value, String fieldName) {
		if (value != null && (value < 0 || value > 100)) {
			throw new IllegalArgumentException(fieldName + " must be between 0 and 100");
		}
	}

	public static void requirePercentage(int value, String fieldName) {
		if (value < 0 || value > 100) {
			throw new IllegalArgumentException(fieldName + " must be between 0 and 100");
		}
	}

	public static void validateExperimentKey(String experimentKey) {
		ContractGuards.requireNonBlank(experimentKey, "experimentKey");
		ContractGuards.requirePattern(
			experimentKey.trim(),
			SAFE_EXPERIMENT_KEY_PATTERN,
			"experimentKey",
			"experimentKey must match ^[a-z][a-z0-9_]{2,63}$"
		);
	}

	public static void validateOptionalTargetRoute(@Nullable String targetRoute) {
		if (targetRoute == null || targetRoute.isBlank()) {
			return;
		}
		String trimmedRoute = targetRoute.trim();
		if (!trimmedRoute.startsWith("/") || trimmedRoute.length() > 160) {
			throw new IllegalArgumentException("targetRoute must start with '/' and be <= 160 chars");
		}
	}

	public static void validateOptionalTrackId(@Nullable String primaryConversionTrackId) {
		if (primaryConversionTrackId != null && primaryConversionTrackId.trim().length() > 96) {
			throw new IllegalArgumentException("primaryConversionTrackId length must be <= 96");
		}
	}

	public static void validateVariantPair(@Nullable String controlVariant, @Nullable String treatmentVariant) {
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
		if (!SAFE_VARIANT_PATTERN.matcher(normalizedName).matches()) {
			throw new IllegalArgumentException("controlVariant and treatmentVariant must match ^[a-z][a-z0-9_-]{1,31}$");
		}
		return normalizedName;
	}

	public static @Nullable Map<String, String> validateNullablePayloadMap(
		@Nullable Map<String, String> rawPayload,
		String fieldName
	) {
		if (rawPayload == null) {
			return null;
		}
		return validateRequiredPayloadMap(rawPayload, fieldName);
	}

	public static Map<String, String> validateRequiredPayloadMap(
		@Nullable Map<String, String> rawPayload,
		String fieldName
	) {
		if (rawPayload == null) {
			throw new IllegalArgumentException(fieldName + " must not be null");
		}
		if (rawPayload.size() > MAX_PAYLOAD_KEYS) {
			throw new IllegalArgumentException(
				fieldName + " must have at most " + MAX_PAYLOAD_KEYS + " entries"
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
			|| entryKey.length() > MAX_PAYLOAD_KEY_LENGTH) {
			throw new IllegalArgumentException(fieldName + " key must match ^[a-zA-Z][a-zA-Z0-9_-]{0,47}$");
		}
		return entryKey;
	}

	private static String validatePayloadValue(String entryKey, @Nullable String entryValue, String fieldName) {
		if (entryValue == null) {
			throw new IllegalArgumentException(fieldName + " value must not be null for key " + entryKey);
		}
		String trimmedValue = entryValue.trim();
		if (trimmedValue.length() > MAX_PAYLOAD_VALUE_LENGTH) {
			throw new IllegalArgumentException(
				fieldName + " value length must be <= " + MAX_PAYLOAD_VALUE_LENGTH
			);
		}
		return trimmedValue;
	}
}
