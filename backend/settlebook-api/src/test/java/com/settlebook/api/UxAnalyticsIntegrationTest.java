// ---
// title: settlebook-api/test/UxAnalyticsIntegrationTest
// description: 'V13 UX 텔레메트리 행 수준 보안(RLS) 격리·불변 트리거·OpenFeature A/B 변형 귀속·CSV 수식 무력화 통합 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-22'
// updated_date: '2026-12-24'
// ---
// [왜] 프론트엔드 클릭·스크롤·Web Vitals 수집과 OpenFeature A/B 리포트 집계가 실제 PostgreSQL 18 RLS,
//   불변 트리거, JWT 인증, 코호트 변형 귀속 및 CSV 수식 주입 방어 아래 정확히 동작하는지 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18에서 두 테넌트를 생성해 ① 배치 수집 및 서버 권위 OpenFeature 변형 귀속,
//   ② 타 테넌트 RLS 교차 격리(0건), ③ A/B 리포트 JSON 및 수식 주입 방어 CSV 출력,
//   ④ V13 불변 트리거 UPDATE/DELETE 차단을 검증한다.
// [확인] ./backend/gradlew -p backend :settlebook-api:test --tests com.settlebook.api.UxAnalyticsIntegrationTest
// [한계] 브라우저 PerformanceObserver 실제 계측은 프론트엔드 Vitest·Playwright 테스트가 검증한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.feature.api.CapabilitiesController;
import java.time.Instant;
import java.util.List;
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
class UxAnalyticsIntegrationTest {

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
	void ingestsUxTelemetryAttributesOpenFeatureVariantEnforcesRlsImmutabilityAndNeutralizesCsv() throws Exception {
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String emailA = "ux-a-" + tenantA.toString().substring(0, 8) + "@settlebook.dev";
		String emailB = "ux-b-" + tenantB.toString().substring(0, 8) + "@settlebook.dev";
		String password = "UxAnalytics!2026#Safe";

		Instant now = Instant.now();
		tenantRepository.save(new TenantEntity(tenantA, "UX_A_" + tenantA.toString().substring(0, 6), "UX Tenant A", "ACTIVE", now, now));
		tenantRepository.save(new TenantEntity(tenantB, "UX_B_" + tenantB.toString().substring(0, 6), "UX Tenant B", "ACTIVE", now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), tenantA, emailA, passwordEncoder.encode(password), "TENANT_ADMIN", true, now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), tenantB, emailB, passwordEncoder.encode(password), "TENANT_ADMIN", true, now, now));

		String tokenA = loginAndGetToken(emailA, password);
		String tokenB = loginAndGetToken(emailB, password);

		Map<String, Object> batch = Map.of(
			"events", List.of(
				Map.of(
					"sessionId", "sess-ux-1",
					"routePath", "/?secretToken=mustStrip",
					"eventType", "PAGE_VIEW",
					"viewportBucket", "DESKTOP"
				),
				Map.of(
					"sessionId", "sess-ux-1",
					"routePath", "/",
					"eventType", "SCROLL_DEPTH",
					"scrollDepthPct", 75,
					"viewportBucket", "DESKTOP"
				),
				Map.of(
					"sessionId", "sess-ux-1",
					"routePath", "/",
					"eventType", "WEB_VITAL",
					"vitalName", "LCP",
					"vitalValueMillis", 840,
					"viewportBucket", "DESKTOP"
				),
				Map.of(
					"sessionId", "sess-ux-1",
					"routePath", "/",
					"eventType", "CTA_CONVERSION",
					"trackId", "=HYPERLINK(\"evil\")",
					"trackSection", "ab-insight-banner",
					"elementRole", "link",
					"viewportBucket", "DESKTOP"
				)
			)
		);

		mockMvc.perform(post("/api/v1/analytics/events")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA)
				.header(CapabilitiesController.COHORT_HEADER, "cohort-ux-verify-1")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(batch)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.acceptedCount").value(4))
			.andExpect(jsonPath("$.assignedExperimentKey").value("dashboard_insight_layout"))
			.andExpect(jsonPath("$.assignedVariant").isNotEmpty());

		// Tenant A sees all 4 events with query string stripped to "/"
		mockMvc.perform(get("/api/v1/analytics/reports/ab-summary")
				.param("experimentKey", "dashboard_insight_layout")
				.param("days", "14")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalEvents").value(4))
			.andExpect(jsonPath("$.totalSessions").value(1))
			.andExpect(jsonPath("$.routeBreakdown[0].routePath").value("/"))
			.andExpect(jsonPath("$.topElements[0].conversions").value(1));

		// Tenant B must observe 0 events under PostgreSQL RLS
		mockMvc.perform(get("/api/v1/analytics/reports/ab-summary")
				.param("experimentKey", "dashboard_insight_layout")
				.param("days", "14")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenB))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalEvents").value(0))
			.andExpect(jsonPath("$.totalSessions").value(0));

		// CSV export neutralizes leading '=' spreadsheet formula injection
		MvcResult csvResult = mockMvc.perform(get("/api/v1/analytics/reports/ab-summary.csv")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
			.andExpect(status().isOk())
			.andExpect(content().contentTypeCompatibleWith("text/csv"))
			.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.containsString("ux-ab-report.csv")))
			.andReturn();
		String csvBody = csvResult.getResponse().getContentAsString();
		// Input allowlist strips '=' and quotes at ingestion, and CsvCellSanitizer neutralizes the leading '-' formula char
		assertThat(csvBody).contains("'-HYPERLINK--evil--");
		assertThat(csvBody).doesNotContain(",=HYPERLINK(");
		assertThat(csvBody).doesNotContain(",-HYPERLINK--evil--");

		// Non-experiment internal flag key must be rejected with HTTP 400 (prevents flag-name oracle)
		mockMvc.perform(get("/api/v1/analytics/reports/ab-summary")
				.param("experimentKey", "preview_probe_mode")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
			.andExpect(status().isBadRequest());

		// Immutability trigger blocks UPDATE and DELETE on ux_telemetry_events
		assertThatThrownBy(() -> jdbcTemplate.update(
			"UPDATE ux_telemetry_events SET route_path = '/tampered' WHERE tenant_id = ?", tenantA
		)).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"DELETE FROM ux_telemetry_events WHERE tenant_id = ?", tenantA
		)).isInstanceOf(DataAccessException.class);

		// V15 90-day retention batch purges >90d expired rows while preserving recent rows and blocking direct DELETE
		UUID expiredEventId = UUID.randomUUID();
		jdbcTemplate.update(
			"""
			INSERT INTO ux_telemetry_events (
				id, tenant_id, session_id, cohort_id, route_path, event_type,
				experiment_key, experiment_variant, viewport_bucket, created_at
			) VALUES (?, ?, 'sess-old', 'cohort-old', '/', 'PAGE_VIEW',
				'dashboard_insight_layout', 'control', 'DESKTOP', now() - interval '95 days')
			""",
			expiredEventId,
			tenantA
		);
		mockMvc.perform(post("/api/v1/admin/maintenance/retention")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.purgedUxTelemetryEvents").value(1))
			.andExpect(jsonPath("$.stepErrors").isEmpty());

		Integer remainingForTenantA = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM ux_telemetry_events WHERE tenant_id = ?",
			Integer.class,
			tenantA
		);
		assertThat(remainingForTenantA).isEqualTo(4);
	}

	@Test
	void runtimeExperimentRolloutControlUpdatesOpenFeatureImmediatelyIsolatesTenantsAndAuditsChanges() throws Exception {
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String adminA = "exp-admin-a-" + tenantA.toString().substring(0, 8) + "@settlebook.dev";
		String viewerA = "exp-viewer-a-" + tenantA.toString().substring(0, 8) + "@settlebook.dev";
		String adminB = "exp-admin-b-" + tenantB.toString().substring(0, 8) + "@settlebook.dev";
		String password = "ExpControl!2026#Safe";

		Instant now = Instant.now();
		tenantRepository.save(new TenantEntity(tenantA, "EXP_A_" + tenantA.toString().substring(0, 6), "Exp Tenant A", "ACTIVE", now, now));
		tenantRepository.save(new TenantEntity(tenantB, "EXP_B_" + tenantB.toString().substring(0, 6), "Exp Tenant B", "ACTIVE", now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), tenantA, adminA, passwordEncoder.encode(password), "TENANT_ADMIN", true, now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), tenantA, viewerA, passwordEncoder.encode(password), "FINANCE_VIEWER", true, now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), tenantB, adminB, passwordEncoder.encode(password), "TENANT_ADMIN", true, now, now));

		String adminTokenA = loginAndGetToken(adminA, password);
		String viewerTokenA = loginAndGetToken(viewerA, password);
		String adminTokenB = loginAndGetToken(adminB, password);

		// Default baseline is 50% from OpenFeature config
		mockMvc.perform(get("/api/v1/analytics/experiments/dashboard_insight_layout/control")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerTokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rolloutPercentage").value(50))
			.andExpect(jsonPath("$.status").value("RUNNING"))
			.andExpect(jsonPath("$.source").value("DEFAULT_CONFIG"));

		// FINANCE_VIEWER cannot mutate rollout percentage
		mockMvc.perform(put("/api/v1/analytics/experiments/dashboard_insight_layout/control")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("action", "PROMOTE_TREATMENT", "reason", "viewer-attempt"))))
			.andExpect(status().isForbidden());

		// TENANT_ADMIN promotes treatment to 100% -> every cohort immediately receives treatment
		mockMvc.perform(put("/api/v1/analytics/experiments/dashboard_insight_layout/control")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("action", "PROMOTE_TREATMENT", "reason", "p=0.01 lift=+8.2%"))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rolloutPercentage").value(100))
			.andExpect(jsonPath("$.status").value("PROMOTED_TREATMENT"))
			.andExpect(jsonPath("$.source").value("TENANT_DB_OVERRIDE"));

		for (String cohort : List.of("cohort-1", "cohort-2", "cohort-3", "cohort-4")) {
			mockMvc.perform(get("/api/v1/capabilities")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
					.header(CapabilitiesController.COHORT_HEADER, cohort))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.experiments.dashboard_insight_layout").value("treatment"));
		}

		// Tenant B remains isolated at its default 50% config
		mockMvc.perform(get("/api/v1/analytics/experiments/dashboard_insight_layout/control")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenB))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rolloutPercentage").value(50))
			.andExpect(jsonPath("$.source").value("DEFAULT_CONFIG"));

		// TENANT_ADMIN triggers immediate rollback to control (0%) -> every cohort immediately receives control
		mockMvc.perform(put("/api/v1/analytics/experiments/dashboard_insight_layout/control")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("action", "ROLLBACK_CONTROL", "reason", "rage-click-guardrail"))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rolloutPercentage").value(0))
			.andExpect(jsonPath("$.status").value("ROLLED_BACK_CONTROL"))
			.andExpect(jsonPath("$.version").value(1));

		for (String cohort : List.of("cohort-1", "cohort-2", "cohort-3", "cohort-4")) {
			mockMvc.perform(get("/api/v1/capabilities")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
					.header(CapabilitiesController.COHORT_HEADER, cohort))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.experiments.dashboard_insight_layout").value("control"));
		}

		// Custom partial rollout percentage (25%)
		mockMvc.perform(put("/api/v1/analytics/experiments/dashboard_insight_layout/control")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("action", "SET_ROLLOUT", "rolloutPercentage", 25, "reason", "canary-25"))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rolloutPercentage").value(25))
			.andExpect(jsonPath("$.status").value("RUNNING"))
			.andExpect(jsonPath("$.version").value(2));

		// Unregistered internal experiment key must be rejected
		mockMvc.perform(put("/api/v1/analytics/experiments/preview_probe_mode/control")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("action", "PROMOTE_TREATMENT"))))
			.andExpect(status().isBadRequest());

		// All 3 mutations recorded in immutable security_audit_logs
		Integer auditCount = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM security_audit_logs WHERE tenant_id = ? AND target_type = 'EXPERIMENT_ROLLOUT'",
			Integer.class,
			tenantA
		);
		assertThat(auditCount).isEqualTo(3);
	}

	@Test
	void dynamicPerTenantExperimentCreationIsolatesTenantsEvaluatesOpenFeatureAndGeneratesTenantBundle() throws Exception {
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String adminA = "dyn-admin-a-" + tenantA.toString().substring(0, 8) + "@settlebook.dev";
		String viewerA = "dyn-viewer-a-" + tenantA.toString().substring(0, 8) + "@settlebook.dev";
		String adminB = "dyn-admin-b-" + tenantB.toString().substring(0, 8) + "@settlebook.dev";
		String superEmail = "dyn-super-" + tenantA.toString().substring(0, 8) + "@settlebook.dev";
		String password = "DynExp!2026#Safe";

		Instant now = Instant.now();
		tenantRepository.save(new TenantEntity(tenantA, "DYN_A_" + tenantA.toString().substring(0, 6), "Dynamic Tenant A", "ACTIVE", now, now));
		tenantRepository.save(new TenantEntity(tenantB, "DYN_B_" + tenantB.toString().substring(0, 6), "Dynamic Tenant B", "ACTIVE", now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), tenantA, adminA, passwordEncoder.encode(password), "TENANT_ADMIN", true, now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), tenantA, viewerA, passwordEncoder.encode(password), "FINANCE_VIEWER", true, now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), tenantB, adminB, passwordEncoder.encode(password), "TENANT_ADMIN", true, now, now));
		userRepository.save(new UserEntity(UUID.randomUUID(), null, superEmail, passwordEncoder.encode(password), "SUPER_ADMIN", true, now, now));

		String adminTokenA = loginAndGetToken(adminA, password);
		String viewerTokenA = loginAndGetToken(viewerA, password);
		String adminTokenB = loginAndGetToken(adminB, password);
		String superToken = loginAndGetToken(superEmail, password);

		Map<String, Object> createPayload = Map.of(
			"experimentKey", "refund_cta_test",
			"name", "주문 환불 CTA 하단 고정 카드 실험",
			"hypothesis", "하단 고정 카드를 배치하면 부분 환불 완료 전환율이 15% 이상 상승한다",
			"targetRoute", "/orders",
			"primaryConversionTrackId", "order-refund-submit",
			"controlVariant", "legacy_btn",
			"treatmentVariant", "sticky_card",
			"rolloutPercentage", 100
		);

		// FINANCE_VIEWER cannot create new tenant experiments
		mockMvc.perform(post("/api/v1/analytics/experiments")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(createPayload)))
			.andExpect(status().isForbidden());

		// TENANT_ADMIN creates custom experiment -> HTTP 201 Created
		mockMvc.perform(post("/api/v1/analytics/experiments")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(createPayload)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.experimentKey").value("refund_cta_test"))
			.andExpect(jsonPath("$.controlVariant").value("legacy_btn"))
			.andExpect(jsonPath("$.treatmentVariant").value("sticky_card"))
			.andExpect(jsonPath("$.rolloutPercentage").value(100))
			.andExpect(jsonPath("$.status").value("PROMOTED_TREATMENT"))
			.andExpect(jsonPath("$.source").value("TENANT_CUSTOM"));

		// Duplicate key on same tenant rejected with 400
		mockMvc.perform(post("/api/v1/analytics/experiments")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(createPayload)))
			.andExpect(status().isBadRequest());

		// Built-in catalog collision rejected with 400
		mockMvc.perform(post("/api/v1/analytics/experiments")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"experimentKey", "dashboard_insight_layout",
					"name", "중복 충돌",
					"hypothesis", "기본 카탈로그 키 충돌 테스트"
				))))
			.andExpect(status().isBadRequest());

		// Tenant A immediately observes custom experiment in /api/v1/capabilities
		mockMvc.perform(get("/api/v1/capabilities")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.header(CapabilitiesController.COHORT_HEADER, "cohort-dyn-1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.experiments.refund_cta_test").value("sticky_card"));

		// Tenant B is isolated by PostgreSQL RLS: neither capabilities nor experiment list leaks Tenant A's experiment
		mockMvc.perform(get("/api/v1/capabilities")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenB)
				.header(CapabilitiesController.COHORT_HEADER, "cohort-dyn-1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.experiments.refund_cta_test").doesNotExist());

		mockMvc.perform(get("/api/v1/analytics/experiments")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenB))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].experimentKey").value("dashboard_insight_layout"));

		// Tenant A ingests UX events: 1 exposed session (ASSIGNED + VIEWED + target CTA + unrelated CTA) + 1 unexposed session
		Map<String, Object> customBatch = Map.of(
			"events", List.of(
				Map.of(
					"sessionId", "sess-dyn-1",
					"routePath", "/orders",
					"eventType", "EXPERIMENT_EXPOSURE",
					"exposureStage", "ASSIGNED",
					"experimentKey", "refund_cta_test",
					"viewportBucket", "DESKTOP"
				),
				Map.of(
					"sessionId", "sess-dyn-1",
					"routePath", "/orders",
					"eventType", "EXPERIMENT_EXPOSURE",
					"exposureStage", "VIEWED",
					"experimentKey", "refund_cta_test",
					"viewportBucket", "DESKTOP"
				),
				Map.of(
					"sessionId", "sess-dyn-1",
					"routePath", "/orders",
					"eventType", "PAGE_VIEW",
					"experimentKey", "refund_cta_test",
					"viewportBucket", "DESKTOP"
				),
				Map.of(
					"sessionId", "sess-dyn-1",
					"routePath", "/orders",
					"eventType", "CTA_CONVERSION",
					"trackId", "unrelated-other-cta",
					"trackSection", "orders-header",
					"elementRole", "button",
					"experimentKey", "refund_cta_test",
					"viewportBucket", "DESKTOP"
				),
				Map.of(
					"sessionId", "sess-dyn-1",
					"routePath", "/orders",
					"eventType", "CTA_CONVERSION",
					"trackId", "order-refund-submit",
					"trackSection", "orders-refund-card",
					"elementRole", "button",
					"experimentKey", "refund_cta_test",
					"viewportBucket", "DESKTOP"
				),
				Map.of(
					"sessionId", "sess-unexposed-noise",
					"routePath", "/ledgers",
					"eventType", "PAGE_VIEW",
					"experimentKey", "refund_cta_test",
					"viewportBucket", "DESKTOP"
				)
			)
		);
		mockMvc.perform(post("/api/v1/analytics/events")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.header(CapabilitiesController.COHORT_HEADER, "cohort-dyn-1")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(customBatch)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.acceptedCount").value(6))
			.andExpect(jsonPath("$.assignedExperimentKey").value("refund_cta_test"))
			.andExpect(jsonPath("$.assignedVariant").value("sticky_card"));

		// Tenant report bundle scopes denominator to exposed sessions and conversions to primaryConversionTrackId
		mockMvc.perform(get("/api/v1/analytics/reports/tenant-bundle")
				.param("days", "14")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.tenantId").value(tenantA.toString()))
			.andExpect(jsonPath("$.experiments.length()").value(2))
			.andExpect(jsonPath("$.experiments[1].experiment.experimentKey").value("refund_cta_test"))
			.andExpect(jsonPath("$.experiments[1].report.totalSessions").value(1))
			.andExpect(jsonPath("$.experiments[1].report.comparison.controlVariant").value("legacy_btn"))
			.andExpect(jsonPath("$.experiments[1].report.comparison.treatmentVariant").value("sticky_card"))
			.andExpect(jsonPath("$.experiments[1].report.comparison.expectedTreatmentRolloutPct").value(100))
			.andExpect(jsonPath("$.experiments[1].report.variants[1].variant").value("sticky_card"))
			.andExpect(jsonPath("$.experiments[1].report.variants[1].assignedExposures").value(1))
			.andExpect(jsonPath("$.experiments[1].report.variants[1].viewedExposures").value(1))
			.andExpect(jsonPath("$.experiments[1].report.variants[1].ctaConversions").value(1));

		// PATCH updates experiment metadata and variant payloads
		mockMvc.perform(patch("/api/v1/analytics/experiments/refund_cta_test")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"name", "주문 환불 CTA 하단 카드 v2",
					"hypothesis", "개선된 안내 문구와 하단 고정 카드로 부분 환불 완료율을 높인다",
					"targetRoute", "/orders",
					"primaryConversionTrackId", "order-refund-submit",
					"controlPayload", Map.of("ctaLabel", "기존 환불"),
					"treatmentPayload", Map.of("ctaLabel", "빠른 부분 환불")
				))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("주문 환불 CTA 하단 카드 v2"))
			.andExpect(jsonPath("$.treatmentPayload.ctaLabel").value("빠른 부분 환불"));

		// Archive disables experiment in capabilities and blocks PATCH until restored
		mockMvc.perform(post("/api/v1/analytics/experiments/refund_cta_test/archive")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("reason", "실험 종료 보관"))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ARCHIVED"))
			.andExpect(jsonPath("$.rolloutPercentage").value(0));

		mockMvc.perform(get("/api/v1/capabilities")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.header(CapabilitiesController.COHORT_HEADER, "cohort-dyn-1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.experiments.refund_cta_test").doesNotExist());

		mockMvc.perform(patch("/api/v1/analytics/experiments/refund_cta_test")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of(
					"name", "보관 중 수정 차단",
					"hypothesis", "보관 상태에서는 수정이 거절되어야 한다"
				))))
			.andExpect(status().isConflict());

		// Restore re-activates experiment at requested rollout percentage
		mockMvc.perform(post("/api/v1/analytics/experiments/refund_cta_test/restore")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("rolloutPercentage", 100, "reason", "재검증 복구"))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PROMOTED_TREATMENT"))
			.andExpect(jsonPath("$.rolloutPercentage").value(100));

		mockMvc.perform(get("/api/v1/capabilities")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.header(CapabilitiesController.COHORT_HEADER, "cohort-dyn-1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.experiments.refund_cta_test").value("sticky_card"));

		// Accessible tenants endpoint returns only Tenant A for TENANT_ADMIN, and includes both for SUPER_ADMIN
		mockMvc.perform(get("/api/v1/analytics/tenants")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].tenantId").value(tenantA.toString()));

		mockMvc.perform(get("/api/v1/analytics/tenants")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[?(@.tenantId == '" + tenantA + "')]").exists())
			.andExpect(jsonPath("$[?(@.tenantId == '" + tenantB + "')]").exists());

		// Runtime rollback on custom experiment immediately flips /api/v1/capabilities back to legacy_btn
		mockMvc.perform(put("/api/v1/analytics/experiments/refund_cta_test/control")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("action", "ROLLBACK_CONTROL", "reason", "custom-guardrail"))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rolloutPercentage").value(0))
			.andExpect(jsonPath("$.status").value("ROLLED_BACK_CONTROL"));

		mockMvc.perform(get("/api/v1/capabilities")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
				.header(CapabilitiesController.COHORT_HEADER, "cohort-dyn-1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.experiments.refund_cta_test").value("legacy_btn"));
	}

	private String loginAndGetToken(String email, String password) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
		return node.get("accessToken").asText();
	}
}
