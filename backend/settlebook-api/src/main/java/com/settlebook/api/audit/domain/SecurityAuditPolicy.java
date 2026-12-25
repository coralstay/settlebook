// ---
// title: settlebook-api/audit/domain/SecurityAuditPolicy
// description: '개인정보 안전성 확보조치 기준 감사 카테고리·결과·이상행위 임계치·이메일 마스킹·심야 판정 순수 도메인 정책'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-25'
// updated_date: '2026-12-25'
// ---
// [왜] 감사 카테고리·결과 허용 집합, 이메일 마스킹, PIPA 제8조 제2항 심야(22:00~06:00 KST) 특권 작업 판정 규칙을
//   audit.domain 순수 도메인 계층에 집중해 서비스와 분석기가 동일 규칙을 공유한다.
// [동작] 감사 상수, 이메일 마스킹(maskEmail), 심야 특권 행위 판정(isOffHoursPrivilegedEvent)을 순수 함수로 제공한다.
// [확인] SecurityAuditAnomalyAnalyzerTest, ComplianceHardeningIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 법령·KISA 기준 결정론적 임계치 규칙만 포함하며 통계 기반 탐지는 범위 밖이다.

package com.settlebook.api.audit.domain;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Pure domain constants and classification rules for PIPA Art. 5/8 security auditing.
 */
public final class SecurityAuditPolicy {

	public static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");
	public static final int REPEATED_AUTH_FAILURE_THRESHOLD = 3;
	public static final int BULK_DATA_EXPORT_THRESHOLD = 5;
	private static final int OFF_HOURS_START_HOUR = 22;
	private static final int OFF_HOURS_END_HOUR = 6;

	public static final String CATEGORY_AUTH = "AUTH";
	public static final String CATEGORY_ACCESS_CONTROL = "ACCESS_CONTROL";
	public static final String CATEGORY_SECRET_MANAGEMENT = "SECRET_MANAGEMENT";
	public static final String CATEGORY_DATA_EXPORT = "DATA_EXPORT";
	public static final String CATEGORY_ACCOUNTING_CONTROL = "ACCOUNTING_CONTROL";

	public static final String OUTCOME_SUCCESS = "SUCCESS";
	public static final String OUTCOME_FAILURE = "FAILURE";
	public static final String OUTCOME_LOCKED = "LOCKED";
	public static final String OUTCOME_DENIED = "DENIED";

	public static final Set<String> ALLOWED_CATEGORIES = Set.of(
		CATEGORY_AUTH,
		CATEGORY_ACCESS_CONTROL,
		CATEGORY_SECRET_MANAGEMENT,
		CATEGORY_DATA_EXPORT,
		CATEGORY_ACCOUNTING_CONTROL
	);
	public static final Set<String> ALLOWED_OUTCOMES = Set.of(
		OUTCOME_SUCCESS,
		OUTCOME_FAILURE,
		OUTCOME_LOCKED,
		OUTCOME_DENIED
	);
	public static final Set<String> ALLOWED_ANOMALY_SEVERITIES = Set.of("CRITICAL", "HIGH", "MEDIUM");
	public static final Set<String> PRIVILEGED_CATEGORIES = Set.of(
		CATEGORY_ACCESS_CONTROL,
		CATEGORY_SECRET_MANAGEMENT,
		CATEGORY_DATA_EXPORT,
		CATEGORY_ACCOUNTING_CONTROL
	);

	private SecurityAuditPolicy() {
	}

	public static boolean isOffHoursPrivilegedEvent(String eventCategory, OffsetDateTime createdAt) {
		if (!PRIVILEGED_CATEGORIES.contains(eventCategory)) {
			return false;
		}
		int kstHour = createdAt.atZoneSameInstant(KOREA_ZONE).getHour();
		return kstHour >= OFF_HOURS_START_HOUR || kstHour < OFF_HOURS_END_HOUR;
	}

	public static String maskEmail(@Nullable String rawEmail) {
		if (rawEmail == null || rawEmail.isBlank()) {
			return "***";
		}
		String trimmed = rawEmail.trim();
		int atIndex = trimmed.indexOf('@');
		if (atIndex < 0) {
			return trimmed.length() <= 2 ? "***" : trimmed.charAt(0) + "***";
		}
		if (atIndex <= 1) {
			return "***" + trimmed.substring(atIndex);
		}
		return trimmed.charAt(0) + "***" + trimmed.substring(atIndex);
	}
}
