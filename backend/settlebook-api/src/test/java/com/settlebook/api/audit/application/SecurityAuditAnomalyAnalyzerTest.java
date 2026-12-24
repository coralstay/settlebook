// ---
// title: settlebook-api/test/SecurityAuditAnomalyAnalyzerTest
// description: '개인정보 안전성 확보조치 기준 제8조 제2항 월간 접속기록 이상행위 탐지 5대 규칙 및 CSV 수식 주입 방어 단위·변이 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 접속기록 월간 점검 요약과 이상행위 5대 규칙(리프레시 토큰 재사용·계정 잠금·반복 인증 실패·대량 다운로드·
//   심야 KST 22:00~06:00 권한 작업) 및 감사 CSV 수식 주입 방어가 순수 함수형 코어에서 정확히 동작함을 보증해야 한다.
// [동작] 정상·이상행위 복합 이벤트를 입력해 5대 규칙 경보 생성, 심각도 우선 정렬(CRITICAL→HIGH→MEDIUM),
//   심야/주간 경계 시각 판정, UTF-8 BOM + 수식 중화 CSV 출력을 단위 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.audit.application.SecurityAuditAnomalyAnalyzerTest 및 pitest로 검증한다.
// [한계] 실제 RLS 조회와 월간 점검 서명 영속화는 ComplianceHardeningIntegrationTest가 담당한다.

package com.settlebook.api.audit.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SecurityAuditAnomalyAnalyzerTest {

	private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
	private static final LocalDate TO = LocalDate.of(2026, 12, 21);
	// 2026-12-21 14:00 KST = 05:00 UTC (business hours)
	private static final OffsetDateTime DAYTIME_KST = OffsetDateTime.of(2026, 12, 21, 5, 0, 0, 0, ZoneOffset.UTC);
	// 2026-12-21 23:30 KST = 14:30 UTC (off-hours >= 22:00 KST)
	private static final OffsetDateTime NIGHT_KST = OffsetDateTime.of(2026, 12, 21, 14, 30, 0, 0, ZoneOffset.UTC);
	// 2026-12-21 05:59 KST = 2026-12-20 20:59 UTC (off-hours < 06:00 KST)
	private static final OffsetDateTime EARLY_MORNING_KST = OffsetDateTime.of(2026, 12, 20, 20, 59, 0, 0, ZoneOffset.UTC);

	@Test
	void detectsAllFiveAnomalyRulesAndSortsBySeverity() {
		List<SecurityAuditService.SecurityAuditLogView> logs = new ArrayList<>();
		// 3 repeated auth/mfa failures for actor1
		logs.add(logEntry("a***@b.test", "AUTH", "AUTH_LOGIN_FAILURE", "FAILURE", DAYTIME_KST, "bad"));
		logs.add(logEntry("a***@b.test", "AUTH", "AUTH_LOGIN_FAILURE", "FAILURE", DAYTIME_KST, "bad"));
		logs.add(logEntry("a***@b.test", "AUTH", "AUTH_MFA_FAILURE", "FAILURE", DAYTIME_KST, "bad_mfa"));
		// 1 lockout
		logs.add(logEntry("a***@b.test", "AUTH", "AUTH_ACCOUNT_LOCKED", "LOCKED", DAYTIME_KST, "locked"));
		// 1 refresh token reuse (CRITICAL)
		logs.add(logEntry("s***@b.test", "AUTH", "AUTH_REFRESH_REUSE_DETECTED", "DENIED", DAYTIME_KST, "reused"));
		// 5 bulk data exports by actor2 (1 during off-hours)
		for (int i = 0; i < 4; i++) {
			logs.add(logEntry("e***@b.test", "DATA_EXPORT", "CSV_LEDGERS_EXPORT", "SUCCESS", DAYTIME_KST, "rows=100"));
		}
		logs.add(logEntry("e***@b.test", "DATA_EXPORT", "TENANT_PORTABILITY_EXPORT", "SUCCESS", NIGHT_KST, "rows=500"));
		// 1 early-morning privilege change (off-hours)
		logs.add(logEntry("o***@b.test", "ACCESS_CONTROL", "USER_ACCESS_UPDATED", "SUCCESS", EARLY_MORNING_KST, "role"));

		SecurityAuditService.SecurityAuditSummaryView summary =
			SecurityAuditAnomalyAnalyzer.summarize(FROM, TO, logs, DAYTIME_KST);

		assertThat(summary.totalEvents()).isEqualTo(11);
		assertThat(summary.authFailureCount()).isEqualTo(3);
		assertThat(summary.mfaFailureCount()).isEqualTo(1);
		assertThat(summary.accountLockoutCount()).isEqualTo(1);
		assertThat(summary.refreshReuseCount()).isEqualTo(1);
		assertThat(summary.dataExportCount()).isEqualTo(5);
		assertThat(summary.privilegeChangeCount()).isEqualTo(1);
		assertThat(summary.offHoursEventCount()).isEqualTo(2);
		assertThat(summary.lastMonthlyInspectionAt()).isEqualTo(DAYTIME_KST);

		assertThat(summary.anomalies())
			.extracting(SecurityAuditService.SecurityAuditAnomalyView::ruleCode)
			.containsExactly(
				"REFRESH_TOKEN_REUSE",
				"ACCOUNT_LOCKOUT_TRIGGERED",
				"BULK_DATA_EXPORT",
				"OFF_HOURS_PRIVILEGED_ACTIVITY",
				"REPEATED_AUTH_FAILURES"
			);
		assertThat(summary.anomalies().getFirst().severity()).isEqualTo("CRITICAL");
	}

	@Test
	void returnsZeroAnomaliesForBenignDaytimeTraffic() {
		List<SecurityAuditService.SecurityAuditLogView> logs = List.of(
			logEntry("a***@b.test", "AUTH", "AUTH_LOGIN_SUCCESS", "SUCCESS", NIGHT_KST, "login"),
			logEntry("a***@b.test", "AUTH", "AUTH_LOGIN_FAILURE", "FAILURE", DAYTIME_KST, "typo"),
			logEntry("a***@b.test", "DATA_EXPORT", "CSV_LEDGERS_EXPORT", "SUCCESS", DAYTIME_KST, "rows=10")
		);

		SecurityAuditService.SecurityAuditSummaryView summary =
			SecurityAuditAnomalyAnalyzer.summarize(FROM, TO, logs, null);

		assertThat(summary.offHoursEventCount()).isZero();
		assertThat(summary.anomalies()).isEmpty();
	}

	@Test
	void formatsAuditLogsCsvWithUtf8BomAndFormulaInjectionNeutralization() {
		SecurityAuditService.SecurityAuditLogView dangerous = logEntry(
			"a***@b.test",
			"ACCESS_CONTROL",
			"USER_CREATED",
			"SUCCESS",
			DAYTIME_KST,
			"=HYPERLINK(\"http://evil.test\",\"click\")"
		);

		byte[] bytes = SecurityAuditAnomalyAnalyzer.formatAuditLogsCsv(List.of(dangerous));
		String csv = new String(bytes, StandardCharsets.UTF_8);

		assertThat(csv).startsWith("\uFEFFcreatedAt,id,eventCategory,action,outcome,actorEmailMasked");
		assertThat(csv).contains("\"'=HYPERLINK(\"\"http://evil.test\"\",\"\"click\"\")\"");
	}

	private static SecurityAuditService.SecurityAuditLogView logEntry(
		String actorMasked,
		String category,
		String action,
		String outcome,
		OffsetDateTime createdAt,
		String detail
	) {
		return new SecurityAuditService.SecurityAuditLogView(
			UUID.randomUUID(),
			UUID.randomUUID(),
			actorMasked,
			"TENANT_ADMIN",
			category,
			action,
			"TARGET",
			"id-1",
			outcome,
			"127.0.0.1",
			detail,
			createdAt
		);
	}
}
