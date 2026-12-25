// ---
// title: settlebook-api/test/WebMvcSliceTest
// description: 'Docker·DB 없이 MockMvc 단독 슬라이스로 RFC 9110/9111/8288/9457 HTTP 헤더·쿠키·ETag·오류 정제를 검증하는 L3 슬라이스 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 컨테이너를 띄우는 통합 테스트 전 단계에서 컨트롤러 라우팅, 보안 쿠키 속성, 캐시 제어, ETag 304, Link rel="next",
//   RFC 9457 오류 응답 정제를 1초 미만 피드백으로 검증해야 한다.
// [동작] MockMvcBuilders.standaloneSetup과 Mockito 모의 서비스로 AuthController·TenantRuleController·
//   SettlementReportController·GlobalExceptionHandler HTTP 계약을 컨테이너 없이 검증한다.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-14).
// [한계] Spring Security 필터 체인의 실제 JWT 서명 검증 및 PostgreSQL RLS 격리는 M2~M4 통합 테스트에서 검증한다.

package com.settlebook.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.config.GlobalExceptionHandler;
import com.settlebook.api.reconciliation.api.SettlementReportController;
import com.settlebook.api.reconciliation.application.SettlementReportService;
import com.settlebook.api.security.application.AccountSecurityService;
import com.settlebook.api.security.api.AuthController;
import com.settlebook.api.security.application.AuthService;
import com.settlebook.api.security.infra.config.SecurityProperties;
import com.settlebook.api.settlement.api.TenantRuleController;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.domain.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * L3 Fast HTTP Slice Tests running without Docker/PostgreSQL to verify RFC 9110/9111/8288/9457 web contracts.
 */
class WebMvcSliceTest {

	@AfterEach
	void clearTenantContext() {
		TenantContext.clear();
	}

	@Test
	void authControllerEmitsNoStoreSecureCookieOnLoginAndClearsCookieOnLogout() throws Exception {
		AuthService authService = mock(AuthService.class);
		SecurityProperties props = new SecurityProperties(
			new SecurityProperties.JwtProperties("settlebook-test", Duration.ofMinutes(15), Duration.ofDays(7), "", ""),
			new SecurityProperties.WebhookProperties(Duration.ofMinutes(5)),
			new SecurityProperties.CookieProperties("settlebook_refresh_token", true, "Strict")
		);
		UUID userId = UUID.randomUUID();
		UUID tenantId = UUID.randomUUID();
		Instant now = Instant.now();
		when(authService.login(
			eq("admin@settlebook.dev"),
			eq("Settlebook!2026"),
			isNull(),
			isNull(),
			any(),
			any(),
			isNull()
		)).thenReturn(
			new AuthService.AuthTokens(
				"jwt-access-token", now.plusSeconds(900),
				"opaque-refresh-token", now.plusSeconds(3600),
				userId, tenantId, "admin@settlebook.dev", "TENANT_ADMIN"
			)
		);

		MockMvc mvc = MockMvcBuilders.standaloneSetup(
				new AuthController(authService, mock(AccountSecurityService.class), props, Clock.systemUTC())
			)
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();

		mvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"admin@settlebook.dev\",\"password\":\"Settlebook!2026\"}"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string(HttpHeaders.PRAGMA, "no-cache"))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Secure")))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Strict")));

		mvc.perform(post("/api/v1/auth/logout"))
			.andExpect(status().isNoContent())
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));
	}

	@Test
	void tenantRuleControllerSupportsStrongEtag304AndMapsDataIntegrityTo409() throws Exception {
		TenantRuleService ruleService = mock(TenantRuleService.class);
		UUID tenantId = UUID.randomUUID();
		TenantContext.set(tenantId);

		SettlementRuleSpec spec = new SettlementRuleSpec(
			4, Map.of("BAEMIN_SIM", 680), false,
			new SettlementRuleSpec.CouponPolicy(10_000, 0, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP, SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		when(ruleService.listVersions(tenantId)).thenReturn(List.of(
			new TenantRuleService.RuleSnapshot(UUID.randomUUID(), tenantId, 3, Instant.now(), spec)
		));

		MockMvc mvc = MockMvcBuilders.standaloneSetup(new TenantRuleController(ruleService))
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();

		String expectedEtag = "\"rules-" + tenantId + "-v3\"";
		mvc.perform(get("/api/v1/rules"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.ETAG, expectedEtag))
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("private")))
			.andExpect(header().string("CDN-Cache-Control", "no-store"))
			.andExpect(header().exists("Cache-Status"))
			.andExpect(header().exists("Server-Timing"));

		mvc.perform(get("/api/v1/rules").header(HttpHeaders.IF_NONE_MATCH, expectedEtag))
			.andExpect(status().isNotModified())
			.andExpect(header().string(HttpHeaders.ETAG, expectedEtag))
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string("CDN-Cache-Control", "no-store"));

		// Verify DataIntegrityViolationException translates to sanitized RFC 9457 409 Conflict
		when(ruleService.resolveEffectiveRule(eq(tenantId), any()))
			.thenThrow(new DataIntegrityViolationException("duplicate key violates uq_tenant_rules_version"));

		mvc.perform(get("/api/v1/rules/effective"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("https://settlebook.dev/problems/data-integrity-conflict"))
			.andExpect(content().string(not(containsString("uq_tenant_rules_version"))));
	}

	@Test
	void settlementReportControllerEmitsRfc8288NextLinkAndNoStorePrivate() throws Exception {
		SettlementReportService reportService = mock(SettlementReportService.class);
		UUID tenantId = UUID.randomUUID();
		UUID cursorId = UUID.randomUUID();
		LocalDate cursorDate = LocalDate.of(2026, 12, 14);
		TenantContext.set(tenantId);

		when(reportService.listLedgersKeyset(tenantId, null, null, null, null, 20)).thenReturn(
			new SettlementReportService.KeysetLedgerPage(List.of(), true, cursorDate, cursorId)
		);

		MockMvc mvc = MockMvcBuilders.standaloneSetup(new SettlementReportController(reportService))
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();

		mvc.perform(get("/api/v1/reports/ledgers"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("private")))
			.andExpect(header().string("CDN-Cache-Control", "no-store"))
			.andExpect(header().string("Cache-Status", containsString("open-financial-no-cache")))
			.andExpect(header().string(HttpHeaders.LINK, containsString("rel=\"next\"")))
			.andExpect(header().string(HttpHeaders.LINK, containsString("cursorId=" + cursorId)));
	}

	@Test
	void globalExceptionHandlerPreserves404And405AndTypeMismatch400InsteadOf500() throws Exception {
		TenantRuleService ruleService = mock(TenantRuleService.class);
		MockMvc mvc = MockMvcBuilders.standaloneSetup(new TenantRuleController(ruleService))
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();

		mvc.perform(get("/api/v1/nonexistent-endpoint"))
			.andExpect(status().isNotFound());

		mvc.perform(delete("/api/v1/rules"))
			.andExpect(status().isMethodNotAllowed());

		mvc.perform(get("/api/v1/rules").param("tenantId", "not-a-valid-uuid"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.type").value("https://settlebook.dev/problems/invalid-parameter"));
	}
}
