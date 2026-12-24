// ---
// title: settlebook-api/test/AcquisitionAttributionIntegrationTest
// description: 'V17 공개 유입(UTM·Referrer) 수집·개인정보 차단·UserAuthenticatedEvent 신원 연결·최초 유입 퍼널 집계·RLS 격리·90일 파기 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 비인증 공개 테넌트 진입(/api/v1/public/*)에서 유입 경로 매개변수와 Referrer를 안전하게 기록하고,
//   로그인 시 X-Settlebook-Visitor 헤더와 UserAuthenticatedEvent를 통해 신원 연결(Identity Stitching) 및
//   최초 유입(First-Touch) 채널별 전환율이 테넌트 행 수준 보안(RLS) 아래 정확히 산출되는지 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18에서 두 테넌트를 생성해 ① 공개 포털 조회 및 비존재 테넌트 404,
//   ② 공개 유입 수집(이메일·IP Referrer 제거 검증 + 다중 터치 최초 유입 기준), ③ 로그인 시 자동 신원 연결,
//   ④ 타 테넌트 RLS 교차 격리(0건), ⑤ 90일 경과 acquisition_touches 배치 파기 및 불변 트리거 차단을 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests com.settlebook.api.AcquisitionAttributionIntegrationTest
// [한계] 브라우저 URL 쿼리 파싱과 sessionStorage 유지는 프론트엔드 Vitest 및 Playwright E2E가 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.security.api.AuthController;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class AcquisitionAttributionIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void recordsPublicAcquisitionStitchesIdentityOnLoginIsolatesTenantsAndEnforcesRetention() throws Exception {
		UUID tenantAlphaId = UUID.randomUUID();
		UUID tenantBetaId = UUID.randomUUID();
		String alphaCode = "ACQ_ALPHA_" + tenantAlphaId.toString().substring(0, 6).toUpperCase();
		String betaCode = "ACQ_BETA_" + tenantBetaId.toString().substring(0, 6).toUpperCase();
		String alphaAdminEmail = "acq-alpha-" + tenantAlphaId.toString().substring(0, 8) + "@settlebook.dev";
		String betaAdminEmail = "acq-beta-" + tenantBetaId.toString().substring(0, 8) + "@settlebook.dev";
		String rawPassword = "Acquisition!2026#Safe";

		Instant now = Instant.now();
		tenantRepository.save(new TenantEntity(tenantAlphaId, alphaCode, "유입 테스트 알파", "ACTIVE", now, now));
		tenantRepository.save(new TenantEntity(tenantBetaId, betaCode, "유입 테스트 베타", "ACTIVE", now, now));
		userRepository.save(new UserEntity(
			UUID.randomUUID(), tenantAlphaId, alphaAdminEmail, passwordEncoder.encode(rawPassword), "TENANT_ADMIN", true, now, now
		));
		userRepository.save(new UserEntity(
			UUID.randomUUID(), tenantBetaId, betaAdminEmail, passwordEncoder.encode(rawPassword), "TENANT_ADMIN", true, now, now
		));

		// 1. Public tenant portal resolves active tenant without leaking internal UUID
		mockMvc.perform(get("/api/v1/public/tenants/" + alphaCode.toLowerCase().replace('_', '-')))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.tenantCode").value(alphaCode))
			.andExpect(jsonPath("$.tenantName").value("유입 테스트 알파"))
			.andExpect(jsonPath("$.brandAccentToken").value("indigo"))
			.andExpect(jsonPath("$.active").value(true));

		mockMvc.perform(get("/api/v1/public/tenants/nonexistent-brand-xyz"))
			.andExpect(status().isNotFound());

		// 2. Public acquisition recording (first touch from blog, second touch from social, plus another non-converting visitor)
		String convertedVisitorId = "vis-alpha-conv-1";
		String bouncedVisitorId = "vis-alpha-bounce-2";

		mockMvc.perform(post("/api/v1/public/analytics/acquisition")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"tenantCode", alphaCode,
					"anonymousVisitorId", convertedVisitorId,
					"landingRoute", "/tenants/" + alphaCode.toLowerCase() + "?secret=strip",
					"utmSource", "Blog_Post",
					"utmMedium", "organic",
					"utmCampaign", "launch_2026",
					"utmTerm", "email@mustdrop.com",
					"referrerHost", "https://velog.io/some/path?token=123",
					"viewportBucket", "DESKTOP"
				))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accepted").value(true))
			.andExpect(jsonPath("$.normalizedSource").value("blog_post"))
			.andExpect(jsonPath("$.normalizedMedium").value("organic"));

		// Second touch for same visitor from another source (First-Touch attribution must keep blog_post)
		mockMvc.perform(post("/api/v1/public/analytics/acquisition")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"tenantCode", alphaCode,
					"anonymousVisitorId", convertedVisitorId,
					"utmSource", "retarget",
					"utmMedium", "cpc",
					"referrerHost", "127.0.0.1"
				))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accepted").value(true));

		// Second distinct visitor who does not log in
		mockMvc.perform(post("/api/v1/public/analytics/acquisition")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"tenantCode", alphaCode,
					"anonymousVisitorId", bouncedVisitorId,
					"utmSource", "blog_post",
					"utmMedium", "organic",
					"utmCampaign", "launch_2026",
					"referrerHost", "velog.io"
				))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accepted").value(true));

		// Unknown tenantCode is silently absorbed with accepted=false (prevents enumeration oracle)
		mockMvc.perform(post("/api/v1/public/analytics/acquisition")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"tenantCode", "UNKNOWN_TENANT_XYZ",
					"anonymousVisitorId", "vis-unknown-1"
				))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accepted").value(false));

		// 3. Login with X-Settlebook-Visitor automatically stitches identity via UserAuthenticatedEvent
		String alphaAccessToken = loginWithVisitorHeader(alphaAdminEmail, rawPassword, convertedVisitorId);
		// Second login with same visitor stays idempotent (no duplicate link error)
		loginWithVisitorHeader(alphaAdminEmail, rawPassword, convertedVisitorId);
		String betaAccessToken = loginWithVisitorHeader(betaAdminEmail, rawPassword, null);

		// 4. Tenant Alpha sees 3 touches, 2 unique visitors, 1 stitched user (50% login conversion on blog_post/organic/launch_2026)
		mockMvc.perform(get("/api/v1/analytics/reports/acquisition-summary")
				.param("days", "14")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + alphaAccessToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalTouches").value(3))
			.andExpect(jsonPath("$.uniqueVisitors").value(2))
			.andExpect(jsonPath("$.stitchedUsers").value(1))
			.andExpect(jsonPath("$.overallLoginConversionRatePct").value(50.0))
			.andExpect(jsonPath("$.channels.length()").value(1))
			.andExpect(jsonPath("$.channels[0].utmSource").value("blog_post"))
			.andExpect(jsonPath("$.channels[0].utmMedium").value("organic"))
			.andExpect(jsonPath("$.channels[0].utmCampaign").value("launch_2026"))
			.andExpect(jsonPath("$.channels[0].referrerHost").value("velog.io"))
			.andExpect(jsonPath("$.channels[0].uniqueVisitors").value(2))
			.andExpect(jsonPath("$.channels[0].convertedUsers").value(1))
			.andExpect(jsonPath("$.channels[0].loginConversionRatePct").value(50.0));

		// Verify email in utm_term and IP in referrer_host were stripped to null
		Integer leakedPiiCount = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM acquisition_touches WHERE tenant_id = ? AND (utm_term LIKE '%@%' OR referrer_host = '127.0.0.1')",
			Integer.class,
			tenantAlphaId
		);
		assertThat(leakedPiiCount).isZero();

		// 5. Tenant Beta observes 0 touches under PostgreSQL RLS
		mockMvc.perform(get("/api/v1/analytics/reports/acquisition-summary")
				.param("days", "14")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + betaAccessToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalTouches").value(0))
			.andExpect(jsonPath("$.uniqueVisitors").value(0))
			.andExpect(jsonPath("$.stitchedUsers").value(0));

		// 6. Immutability trigger blocks direct UPDATE/DELETE, while 90-day retention batch purges expired touches
		assertThatThrownBy(() -> jdbcTemplate.update(
			"UPDATE acquisition_touches SET utm_source = 'tampered' WHERE tenant_id = ?", tenantAlphaId
		)).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"DELETE FROM acquisition_touches WHERE tenant_id = ?", tenantAlphaId
		)).isInstanceOf(DataAccessException.class);

		jdbcTemplate.update(
			"""
			INSERT INTO acquisition_touches (
				id, tenant_id, anonymous_visitor_id, landing_route, utm_source, utm_medium, viewport_bucket, created_at
			) VALUES (?, ?, 'vis-expired-95d', '/tenants/alpha', 'old', 'referral', 'DESKTOP', now() - interval '95 days')
			""",
			UUID.randomUUID(),
			tenantAlphaId
		);

		mockMvc.perform(post("/api/v1/admin/maintenance/retention")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + alphaAccessToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.purgedUxTelemetryEvents").value(1));

		Integer remainingTouches = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM acquisition_touches WHERE tenant_id = ?",
			Integer.class,
			tenantAlphaId
		);
		assertThat(remainingTouches).isEqualTo(3);
	}

	private String loginWithVisitorHeader(String email, String password, String visitorId) throws Exception {
		var requestBuilder = post("/api/v1/auth/login")
			.contentType(MediaType.APPLICATION_JSON)
			.content(objectMapper.writeValueAsString(Map.of("email", email, "password", password)));
		if (visitorId != null) {
			requestBuilder.header(AuthController.VISITOR_HEADER, visitorId);
		}
		MvcResult loginResult = mockMvc.perform(requestBuilder)
			.andExpect(status().isOk())
			.andReturn();
		JsonNode responseJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
		return responseJson.get("accessToken").asText();
	}
}
