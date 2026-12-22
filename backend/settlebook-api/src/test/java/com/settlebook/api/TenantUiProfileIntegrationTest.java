// ---
// title: settlebook-api/test/TenantUiProfileIntegrationTest
// description: 'V19 테넌트 UI 프로필·메뉴 권한 CRUD, 공개 포털 반영, OpenFeature 권한 교집합, SUPER_ADMIN 전환 및 RLS 격리 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-22'
// ---
// [왜] 설정 주도 단일 UI(Configuration-Driven Single UI)가 테넌트별 브랜드·메뉴 권한을 PostgreSQL 18 RLS로 격리해
//   공개 진입 포털과 OpenFeature /api/v1/capabilities에 즉시 반영하는지 통합 검증해야 한다.
// [동작] 두 테넌트와 SUPER_ADMIN을 생성해 ① 기본 프로필 조회, ② PUT /api/v1/admin/ui-profile 저장 및 감사 로그 기록,
//   ③ 공개 포털(/api/v1/public/tenants/{code}) 브랜드 강조색·헤드라인 즉시 반영, ④ /api/v1/capabilities 메뉴 OFF 교집합
//   및 타 테넌트 격리, ⑤ SUPER_ADMIN의 ?tenantId= 전환 조회를 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests com.settlebook.api.TenantUiProfileIntegrationTest
// [한계] 프론트엔드 사이드바 메뉴 숨김 렌더링과 헤더 드롭다운 전환은 Vitest 및 Playwright E2E가 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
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
class TenantUiProfileIntegrationTest {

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
	void updatesTenantUiProfilePropagatesToPublicPortalAndCapabilitiesAndIsolatesTenants() throws Exception {
		UUID tenantAlphaId = UUID.randomUUID();
		UUID tenantBetaId = UUID.randomUUID();
		String alphaCode = "UIP_ALPHA_" + tenantAlphaId.toString().substring(0, 6).toUpperCase();
		String betaCode = "UIP_BETA_" + tenantBetaId.toString().substring(0, 6).toUpperCase();
		String alphaAdminEmail = "uip-alpha-" + tenantAlphaId.toString().substring(0, 8) + "@settlebook.dev";
		String betaAdminEmail = "uip-beta-" + tenantBetaId.toString().substring(0, 8) + "@settlebook.dev";
		String superAdminEmail = "uip-super-" + tenantAlphaId.toString().substring(0, 8) + "@settlebook.dev";
		String rawPassword = "UiProfile!2026#Safe";

		Instant now = Instant.now();
		tenantRepository.save(new TenantEntity(tenantAlphaId, alphaCode, "브랜드 알파", "ACTIVE", now, now));
		tenantRepository.save(new TenantEntity(tenantBetaId, betaCode, "브랜드 베타", "ACTIVE", now, now));
		userRepository.save(new UserEntity(
			UUID.randomUUID(), tenantAlphaId, alphaAdminEmail, passwordEncoder.encode(rawPassword), "TENANT_ADMIN", true, now, now
		));
		userRepository.save(new UserEntity(
			UUID.randomUUID(), tenantBetaId, betaAdminEmail, passwordEncoder.encode(rawPassword), "TENANT_ADMIN", true, now, now
		));
		userRepository.save(new UserEntity(
			UUID.randomUUID(), null, superAdminEmail, passwordEncoder.encode(rawPassword), "SUPER_ADMIN", true, now, now
		));

		String alphaToken = login(alphaAdminEmail, rawPassword);
		String betaToken = login(betaAdminEmail, rawPassword);
		String superToken = login(superAdminEmail, rawPassword);

		// 1. Default profile before any DB save
		mockMvc.perform(get("/api/v1/admin/ui-profile")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + alphaToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.source").value("DEFAULT_PROFILE"))
			.andExpect(jsonPath("$.brandAccentToken").value("indigo"));

		// 2. Tenant Alpha updates brand accent to emerald and turns OFF chaos_simulator
		mockMvc.perform(put("/api/v1/admin/ui-profile")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + alphaToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"displayName", "알파 프랜차이즈 본사",
					"brandAccentToken", "emerald",
					"landingHeadline", "알파 정산 파트너 전용 포털",
					"landingSubheadline", "가맹점 매출과 원장을 실시간으로 확인합니다.",
					"defaultHomeRoute", "/orders",
					"featureEntitlements", Map.of(
						"dashboard_overview", true,
						"ledger_explorer", true,
						"rule_studio", true,
						"reconciliation_audit", true,
						"voucher_dispatch", true,
						"chaos_simulator", false,
						"dev_beta_analytics", false
					)
				))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.source").value("TENANT_DB_PROFILE"))
			.andExpect(jsonPath("$.brandAccentToken").value("emerald"))
			.andExpect(jsonPath("$.defaultHomeRoute").value("/orders"))
			.andExpect(jsonPath("$.featureEntitlements.chaos_simulator").value(false));

		// 3. Public portal immediately reflects DB-configured brand accent and headline
		mockMvc.perform(get("/api/v1/public/tenants/" + alphaCode.toLowerCase().replace('_', '-')))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.tenantName").value("알파 프랜차이즈 본사"))
			.andExpect(jsonPath("$.brandAccentToken").value("emerald"))
			.andExpect(jsonPath("$.landingHeadline").value("알파 정산 파트너 전용 포털"));

		// 4. Capabilities merges tenant entitlement OFF for Alpha, while Beta stays ON
		mockMvc.perform(get("/api/v1/capabilities")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + alphaToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.features.chaos_simulator").value(false))
			.andExpect(jsonPath("$.features.dashboard_overview").value(true));

		mockMvc.perform(get("/api/v1/capabilities")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + betaToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.features.chaos_simulator").value(true));

		// 5. SUPER_ADMIN switches tenant scope via ?tenantId= and observes Alpha's profile entitlements
		mockMvc.perform(get("/api/v1/capabilities")
				.param("tenantId", tenantAlphaId.toString())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.tenantId").value(tenantAlphaId.toString()))
			.andExpect(jsonPath("$.features.chaos_simulator").value(false));

		// 6. Security audit log recorded the profile update
		Integer auditCount = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM security_audit_logs WHERE tenant_id = ? AND action = 'TENANT_UI_PROFILE_UPDATED'",
			Integer.class,
			tenantAlphaId
		);
		assertThat(auditCount).isEqualTo(1);
	}

	private String login(String email, String password) throws Exception {
		MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode responseJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
		return responseJson.get("accessToken").asText();
	}
}
