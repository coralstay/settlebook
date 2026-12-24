// ---
// title: settlebook-api/audit/application/SecurityAuditAnomalyAnalyzer
// description: '개인정보 안전성 확보조치 기준 제8조 제2항 월간 접속기록 점검·이상행위 탐지 및 CSV 직렬화 순수 함수형 코어'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 개인정보의 안전성 확보조치 기준 제8조 제2항이 요구하는 월 1회 이상 접속기록 점검과 이상행위 탐지
//   (반복 인증 실패·계정 잠금·토큰 재사용·대량 다운로드·심야 권한 작업) 및 안전한 감사 CSV 출력을
//   I/O 없는 순수 함수형 코어(Humble Object 패턴)로 분리해 빠르고 정확하게 단위·변이 검증해야 한다.
// [동작] SecurityAuditLogView 목록을 입력받아 AuditSummaryAccumulator로 5대 이상행위 규칙을 평가해
//   SecurityAuditSummaryView를 산출하고, formatAuditLogsCsv()로 UTF-8 BOM + 수식 주입 중화 CSV 바이트를 생성한다.
// [확인] SecurityAuditAnomalyAnalyzerTest(단위·PIT 변이 테스트) 및 ComplianceHardeningIntegrationTest로 검증한다.
// [한계] 통계 기반 머신러닝 이상탐지가 아닌 법령·KISA 기준 결정론적 임계치 규칙으로 동작한다.

package com.settlebook.api.audit.application;

import com.settlebook.api.kernel.CsvCellSanitizer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Pure zero-I/O analyzer implementing PIPA Safety Measures Article 8(2) monthly access-log
 * anomaly detection and formula-safe RFC 4180 CSV export.
 */
public final class SecurityAuditAnomalyAnalyzer {

	public static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");
	public static final int REPEATED_AUTH_FAILURE_THRESHOLD = 3;
	public static final int BULK_DATA_EXPORT_THRESHOLD = 5;
	private static final int OFF_HOURS_START_HOUR = 22;
	private static final int OFF_HOURS_END_HOUR = 6;
	private static final String CRLF = "\r\n";

	private static final Set<String> PRIVILEGED_CATEGORIES = Set.of(
		SecurityAuditService.CATEGORY_ACCESS_CONTROL,
		SecurityAuditService.CATEGORY_SECRET_MANAGEMENT,
		SecurityAuditService.CATEGORY_DATA_EXPORT,
		SecurityAuditService.CATEGORY_ACCOUNTING_CONTROL
	);

	private SecurityAuditAnomalyAnalyzer() {
	}

	/**
	 * Aggregates audit events into a PIPA Art. 8(2) monthly inspection summary with deterministic anomaly alerts.
	 */
	public static SecurityAuditService.SecurityAuditSummaryView summarize(
		LocalDate from,
		LocalDate to,
		List<SecurityAuditService.SecurityAuditLogView> logs,
		@Nullable OffsetDateTime lastMonthlyInspectionAt
	) {
		AuditSummaryAccumulator accumulator = new AuditSummaryAccumulator();
		for (SecurityAuditService.SecurityAuditLogView entry : logs) {
			accumulator.record(entry);
		}
		return accumulator.toSummaryView(from, to, logs.size(), lastMonthlyInspectionAt);
	}

	/**
	 * Serializes security audit logs to UTF-8 BOM CSV with OWASP formula-injection neutralization.
	 */
	public static byte[] formatAuditLogsCsv(List<SecurityAuditService.SecurityAuditLogView> logs) {
		StringBuilder csvBuilder = new StringBuilder(CsvCellSanitizer.UTF8_BOM);
		csvBuilder.append("createdAt,id,eventCategory,action,outcome,actorEmailMasked,actorRole,clientIp,targetType,targetId,detail")
			.append(CRLF);
		for (SecurityAuditService.SecurityAuditLogView row : logs) {
			csvBuilder.append(CsvCellSanitizer.escapeCell(row.createdAt().toString())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.id().toString())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.eventCategory())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.action())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.outcome())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.actorEmailMasked())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.actorRole())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.clientIp())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.targetType())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.targetId())).append(',')
				.append(CsvCellSanitizer.escapeCell(row.detail()))
				.append(CRLF);
		}
		return csvBuilder.toString().getBytes(StandardCharsets.UTF_8);
	}

	static boolean isOffHoursPrivilegedEvent(SecurityAuditService.SecurityAuditLogView entry) {
		if (!PRIVILEGED_CATEGORIES.contains(entry.eventCategory())) {
			return false;
		}
		int kstHour = entry.createdAt().atZoneSameInstant(KOREA_ZONE).getHour();
		return kstHour >= OFF_HOURS_START_HOUR || kstHour < OFF_HOURS_END_HOUR;
	}

	private static int severityRank(SecurityAuditService.SecurityAuditAnomalyView anomaly) {
		return switch (anomaly.severity()) {
			case "CRITICAL" -> 0;
			case "HIGH" -> 1;
			default -> 2;
		};
	}

	private static final class AuditSummaryAccumulator {
		private long authFailureCount;
		private long accountLockoutCount;
		private long mfaFailureCount;
		private long refreshReuseCount;
		private long dataExportCount;
		private long privilegeChangeCount;
		private long offHoursEventCount;
		private final Map<String, Long> authFailuresByActor = new LinkedHashMap<>();
		private final Map<String, Long> exportsByActor = new LinkedHashMap<>();

		void record(SecurityAuditService.SecurityAuditLogView entry) {
			recordAuthAction(entry);
			recordCategoryCounters(entry);
			if (isOffHoursPrivilegedEvent(entry)) {
				offHoursEventCount++;
			}
		}

		private void recordAuthAction(SecurityAuditService.SecurityAuditLogView entry) {
			switch (entry.action()) {
				case "AUTH_LOGIN_FAILURE" -> {
					authFailureCount++;
					authFailuresByActor.merge(entry.actorEmailMasked(), 1L, Long::sum);
				}
				case "AUTH_MFA_FAILURE" -> {
					mfaFailureCount++;
					authFailureCount++;
					authFailuresByActor.merge(entry.actorEmailMasked(), 1L, Long::sum);
				}
				case "AUTH_ACCOUNT_LOCKED" -> accountLockoutCount++;
				case "AUTH_REFRESH_REUSE_DETECTED" -> refreshReuseCount++;
				default -> {
					// Non-auth-anomaly action
				}
			}
		}

		private void recordCategoryCounters(SecurityAuditService.SecurityAuditLogView entry) {
			String category = entry.eventCategory();
			if (SecurityAuditService.CATEGORY_DATA_EXPORT.equals(category)) {
				dataExportCount++;
				exportsByActor.merge(entry.actorEmailMasked(), 1L, Long::sum);
			}
			if (SecurityAuditService.CATEGORY_ACCESS_CONTROL.equals(category)
				|| SecurityAuditService.CATEGORY_SECRET_MANAGEMENT.equals(category)) {
				privilegeChangeCount++;
			}
		}

		SecurityAuditService.SecurityAuditSummaryView toSummaryView(
			LocalDate from,
			LocalDate to,
			long totalEvents,
			@Nullable OffsetDateTime lastMonthlyInspectionAt
		) {
			List<SecurityAuditService.SecurityAuditAnomalyView> anomalies = new ArrayList<>();
			appendGlobalAnomalies(anomalies);
			appendActorThresholdAnomalies(
				anomalies,
				authFailuresByActor,
				REPEATED_AUTH_FAILURE_THRESHOLD,
				"REPEATED_AUTH_FAILURES",
				"MEDIUM",
				"Repeated authentication or MFA failures observed for actor."
			);
			appendActorThresholdAnomalies(
				anomalies,
				exportsByActor,
				BULK_DATA_EXPORT_THRESHOLD,
				"BULK_DATA_EXPORT",
				"HIGH",
				"High volume of data download/export operations detected (PIPA Art. 8/12)."
			);
			anomalies.sort(Comparator.comparingInt(SecurityAuditAnomalyAnalyzer::severityRank)
				.thenComparing(SecurityAuditService.SecurityAuditAnomalyView::ruleCode));

			return new SecurityAuditService.SecurityAuditSummaryView(
				from,
				to,
				totalEvents,
				authFailureCount,
				accountLockoutCount,
				mfaFailureCount,
				refreshReuseCount,
				dataExportCount,
				privilegeChangeCount,
				offHoursEventCount,
				lastMonthlyInspectionAt,
				List.copyOf(anomalies)
			);
		}

		private void appendGlobalAnomalies(List<SecurityAuditService.SecurityAuditAnomalyView> anomalies) {
			if (refreshReuseCount > 0) {
				anomalies.add(new SecurityAuditService.SecurityAuditAnomalyView(
					"REFRESH_TOKEN_REUSE",
					"CRITICAL",
					"ALL",
					refreshReuseCount,
					"Refresh token replay detected; session family was revoked immediately."
				));
			}
			if (accountLockoutCount > 0) {
				anomalies.add(new SecurityAuditService.SecurityAuditAnomalyView(
					"ACCOUNT_LOCKOUT_TRIGGERED",
					"HIGH",
					"ALL",
					accountLockoutCount,
					"One or more accounts reached consecutive authentication failure lockout threshold."
				));
			}
			if (offHoursEventCount > 0) {
				anomalies.add(new SecurityAuditService.SecurityAuditAnomalyView(
					"OFF_HOURS_PRIVILEGED_ACTIVITY",
					"MEDIUM",
					"ALL",
					offHoursEventCount,
					"Privileged access, secret management, or data export occurred during 22:00-06:00 KST."
				));
			}
		}

		private static void appendActorThresholdAnomalies(
			List<SecurityAuditService.SecurityAuditAnomalyView> anomalies,
			Map<String, Long> countsByActor,
			int threshold,
			String ruleCode,
			String severity,
			String description
		) {
			for (Map.Entry<String, Long> entry : countsByActor.entrySet()) {
				if (entry.getValue() >= threshold) {
					anomalies.add(new SecurityAuditService.SecurityAuditAnomalyView(
						ruleCode, severity, entry.getKey(), entry.getValue(), description
					));
				}
			}
		}
	}
}
