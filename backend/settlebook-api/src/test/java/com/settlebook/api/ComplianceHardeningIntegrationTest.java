// ---
// title: settlebook-api/test/ComplianceHardeningIntegrationTest
// description: '개인정보 안전성 확보조치 기준(제5조·제8조·제12조)·KISA 비밀번호 규칙·클라우드컴퓨팅법(제26조·제27조) 및 V10 불변 감사 로그·계정 잠금·데이터 이식 내보내기 통합 검증 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 개인정보의 안전성 확보조치 기준 제5조(권한 변경 3년 보관·연속 실패 접근 제한·해제 통제), 제8조(5대 항목
//   접속기록·다운로드 기록·위변조 방지·점검 조회), KISA 비밀번호 작성규칙, 클라우드컴퓨팅법 제26~27조(저장 리전 고지·
//   계약 종료 데이터 이식 반환)가 실제 PostgreSQL 18 V10 트리거·행 수준 보안·HTTP 보안 체인에서 동작함을 검증해야 한다.
// [동작] Testcontainers PostgreSQL 18 위에서 ① 5회 연속 로그인 실패 잠금·정답 비밀번호 401 차단·관리자 해제·재로그인,
//   ② KISA 비밀번호 규칙 위반 400 차단 및 통과 계정 생성 감사 로그, ③ 권한 변경·비밀키 회전·CSV 다운로드·회계 마감
//   감사 기록과 V10 UPDATE/DELETE 트리거 위변조 차단, ④ 클라우드컴퓨팅법 데이터 이식 내보내기(passwordHash/원문 비밀키 미노출),
//   ⑤ 타 테넌트 RLS 교차 격리·FINANCE_VIEWER 403·엄격 API CSP 헤더를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.ComplianceHardeningIntegrationTest 실행으로 검증한다.
// [한계] 로컬 Testcontainers PostgreSQL 18 단일 인스턴스 환경의 통합 검증이다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.domain.tenant.StoreEntity;
import com.settlebook.api.domain.tenant.StoreRepository;
import com.settlebook.api.domain.tenant.TenantEntity;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import com.settlebook.api.settlement.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.service.TenantRuleService;
import com.settlebook.api.tenancy.TenantTransactionExecutor;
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
class ComplianceHardeningIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private TenantRepository tenantRepository;

	@Autowired
	private StoreRepository storeRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private TenantRuleService tenantRuleService;

	@Autowired
	private TenantTransactionExecutor tenantTx;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void enforcesFiveFailureLockoutAdminUnlockImmutableAuditTrailAndKisaPasswordPolicy() throws Exception {
		Instant now = Instant.now();
		UUID tenantA = UUID.randomUUID();
		UUID tenantB = UUID.randomUUID();
		String sufA = tenantA.toString().substring(0, 8);
		String sufB = tenantB.toString().substring(0, 8);

		String adminA = "comp-admin-a-" + sufA + "@brand.test";
		String viewerA = "comp-viewer-a-" + sufA + "@brand.test";
		String adminB = "comp-admin-b-" + sufB + "@brand.test";

		seedTenant(tenantA, "COMP_A_" + sufA, "CA-" + sufA, adminA, now);
		UUID viewerAId = seedUser(tenantA, viewerA, "ViewerPass!2026", "FINANCE_VIEWER", now);
		seedTenant(tenantB, "COMP_B_" + sufB, "CB-" + sufB, adminB, now);

		String tokenAdminA = login(adminA, "AdminPass!2026");
		String tokenAdminB = login(adminB, "AdminPass!2026");

		// 1. Five consecutive wrong passwords lock viewerA (PIPA Safety Measures Article 5(6))
		for (int attempt = 1; attempt <= 5; attempt++) {
			mockMvc.perform(post("/api/v1/auth/login")
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{"email":"%s","password":"WrongPassword!99"}
						""".formatted(viewerA)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.detail").value("Invalid credentials"));
		}

		// 6th attempt with the CORRECT password is STILL blocked with identical generic 401 (no enumeration oracle)
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"ViewerPass!2026"}
					""".formatted(viewerA)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.detail").value("Invalid credentials"));

		UserEntity lockedRow = userRepository.findById(viewerAId).orElseThrow();
		assertThat(lockedRow.getFailedLoginAttempts()).isEqualTo(5);
		assertThat(lockedRow.getLockedUntil()).isAfter(Instant.now());

		// Cross-tenant admin B CANNOT unlock tenant A's user (404)
		mockMvc.perform(post("/api/v1/admin/users/" + viewerAId + "/unlock")
				.header("Authorization", "Bearer " + tokenAdminB))
			.andExpect(status().isNotFound());

		// Tenant A admin unlocks viewerA after identity confirmation (PIPC Manual p.65)
		mockMvc.perform(post("/api/v1/admin/users/" + viewerAId + "/unlock")
				.header("Authorization", "Bearer " + tokenAdminA))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(jsonPath("$.id").value(viewerAId.toString()));

		// Unlocked viewerA can now authenticate and counter is reset to 0
		String tokenViewerA = login(viewerA, "ViewerPass!2026");
		assertThat(tokenViewerA).isNotBlank();
		UserEntity unlockedRow = userRepository.findById(viewerAId).orElseThrow();
		assertThat(unlockedRow.getFailedLoginAttempts()).isZero();
		assertThat(unlockedRow.getLockedUntil()).isNull();

		// 2. FINANCE_VIEWER gets 403 on audit logs and compliance export
		mockMvc.perform(get("/api/v1/admin/audit-logs")
				.header("Authorization", "Bearer " + tokenViewerA))
			.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/compliance/tenant-export")
				.header("Authorization", "Bearer " + tokenViewerA))
			.andExpect(status().isForbidden());

		// 3. KISA password policy enforcement on user creation
		String newUserEmail = "opsuser-" + sufA + "@brand.test";
		mockMvc.perform(post("/api/v1/admin/users")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"lower1234","role":"FINANCE_VIEWER"}
					""".formatted(newUserEmail)))
			.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/v1/admin/users")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"Aaaa1234!","role":"FINANCE_VIEWER"}
					""".formatted(newUserEmail)))
			.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/v1/admin/users")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"MyOpsuser-%s!9","role":"FINANCE_VIEWER"}
					""".formatted(newUserEmail, sufA)))
			.andExpect(status().isBadRequest());

		MvcResult createdUserRes = mockMvc.perform(post("/api/v1/admin/users")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"StrongKisa!2026","role":"FINANCE_VIEWER"}
					""".formatted(newUserEmail)))
			.andExpect(status().isCreated())
			.andReturn();
		String createdUserId = objectMapper.readTree(createdUserRes.getResponse().getContentAsString()).get("id").asString();

		// Privilege update + secret rotation + CSV download + accounting close -> all audited
		mockMvc.perform(patch("/api/v1/admin/users/" + createdUserId)
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"role":"TENANT_ADMIN","enabled":true}
					"""))
			.andExpect(status().isOk());

		MvcResult rotateRes = mockMvc.perform(post("/api/v1/admin/webhook-secrets/rotate")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"platformCode":"BAEMIN_SIM"}
					"""))
			.andExpect(status().isOk())
			.andReturn();
		String rotatedRawSecret = objectMapper.readTree(rotateRes.getResponse().getContentAsString())
			.get("rawSecretOnce").asString();

		mockMvc.perform(get("/api/v1/reports/daily-settlements/export.csv")
				.header("Authorization", "Bearer " + tokenAdminA))
			.andExpect(status().isOk());

		mockMvc.perform(post("/api/v1/accounting/periods/close")
				.header("Authorization", "Bearer " + tokenAdminA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"closedThroughDate":"2026-09-30","reason":"분기 결산 마감"}
					"""))
			.andExpect(status().isOk());

		// 4. Verify immutable audit logs via Admin API + strict API CSP (no unsafe-inline)
		MvcResult auditRes = mockMvc.perform(get("/api/v1/admin/audit-logs?limit=50")
				.header("Authorization", "Bearer " + tokenAdminA))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
			.andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-inline"))))
			.andReturn();
		String auditJson = auditRes.getResponse().getContentAsString();
		assertThat(auditJson).doesNotContain(rotatedRawSecret);

		JsonNode logsNode = objectMapper.readTree(auditJson);
		List<String> actions = new java.util.ArrayList<>();
		for (JsonNode entry : logsNode) {
			actions.add(entry.get("action").asString());
			assertThat(entry.get("clientIp").asString()).isNotBlank();
			assertThat(entry.get("actorEmailMasked").asString()).contains("***");
		}
		assertThat(actions).contains(
			"AUTH_LOGIN_SUCCESS",
			"AUTH_LOGIN_FAILURE",
			"AUTH_ACCOUNT_LOCKED",
			"AUTH_LOGIN_LOCKED",
			"USER_LOCKOUT_CLEARED",
			"USER_CREATED",
			"USER_ACCESS_UPDATED",
			"WEBHOOK_SECRET_ROTATED",
			"CSV_DAILY_SETTLEMENTS_EXPORT",
			"ACCOUNTING_PERIOD_CLOSED"
		);

		// 5. Verify V10 PostgreSQL immutability trigger blocks UPDATE and DELETE on security_audit_logs
		UUID sampleAuditId = UUID.fromString(logsNode.get(0).get("id").asString());
		assertThatThrownBy(() -> jdbcTemplate.update(
			"UPDATE security_audit_logs SET outcome = 'SUCCESS' WHERE id = ?", sampleAuditId
		)).isInstanceOf(DataAccessException.class)
			.hasMessageContaining("immutable");
		assertThatThrownBy(() -> jdbcTemplate.update(
			"DELETE FROM security_audit_logs WHERE id = ?", sampleAuditId
		)).isInstanceOf(DataAccessException.class)
			.hasMessageContaining("immutable");

		// 6. Verify Cloud Computing Act Art. 26 & 27(3) tenant portability export (zero secrets, cross-tenant isolated)
		MvcResult exportRes = mockMvc.perform(get("/api/v1/admin/compliance/tenant-export")
				.header("Authorization", "Bearer " + tokenAdminA))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("settlebook-tenant-export.json")))
			.andExpect(jsonPath("$.schemaVersion").value("1.0"))
			.andExpect(jsonPath("$.dataResidencyRegion").value("asia-northeast3"))
			.andExpect(jsonPath("$.tenantId").value(tenantA.toString()))
			.andExpect(jsonPath("$.statutoryRetentionPolicies.length()").value(4))
			.andExpect(jsonPath("$.recordCounts.storeCount").value(1))
			.andExpect(jsonPath("$.recordCounts.userCount").value(3))
			.andReturn();
		String exportBody = exportRes.getResponse().getContentAsString();
		assertThat(exportBody)
			.doesNotContain("passwordHash")
			.doesNotContain("$2a$")
			.doesNotContain(rotatedRawSecret)
			.doesNotContain(adminB);

		// Tenant B sees ONLY its own audit logs (zero leakage of Tenant A's actions)
		MvcResult auditResB = mockMvc.perform(get("/api/v1/admin/audit-logs?limit=50")
				.header("Authorization", "Bearer " + tokenAdminB))
			.andExpect(status().isOk())
			.andReturn();
		assertThat(auditResB.getResponse().getContentAsString())
			.doesNotContain(createdUserId)
			.doesNotContain(viewerAId.toString())
			.doesNotContain("ACCOUNTING_PERIOD_CLOSED");
	}

	private UUID seedTenant(UUID tenantId, String code, String storeCode, String adminEmail, Instant now) {
		tenantRepository.saveAndFlush(new TenantEntity(tenantId, code, "Compliance " + code, "ACTIVE", now, now));
		tenantTx.runAsTenant(tenantId, () -> storeRepository.saveAndFlush(
			new StoreEntity(UUID.randomUUID(), tenantId, storeCode, "Store " + storeCode, "111-11-11111", "ACTIVE", now, now)
		));
		UUID adminId = seedUser(tenantId, adminEmail, "AdminPass!2026", "TENANT_ADMIN", now);
		SettlementRuleSpec rule = new SettlementRuleSpec(
			4,
			Map.of("BAEMIN_SIM", 680),
			false,
			new SettlementRuleSpec.CouponPolicy(5_000, 5_000, 0, SettlementRuleSpec.VatCouponTreatment.REDUCE_SUPPLY),
			new SettlementRuleSpec.RoyaltyPolicy(SettlementRuleSpec.RoyaltyType.FLAT_RATE, 300, 0L, true, List.of(), 0),
			SettlementRuleSpec.RoundingMode.HALF_UP,
			SettlementRuleSpec.VoucherGrouping.PER_ORDER,
			SettlementRuleSpec.AccountCodeMapping.koreanStandardDefault()
		);
		tenantRuleService.createNewVersion(tenantId, now.minusSeconds(3600), rule, adminEmail);
		return adminId;
	}

	private UUID seedUser(UUID tenantId, String email, String rawPassword, String role, Instant now) {
		UUID userId = UUID.randomUUID();
		userRepository.saveAndFlush(new UserEntity(
			userId, tenantId, email, passwordEncoder.encode(rawPassword), role, true, now, now
		));
		return userId;
	}

	private String login(String email, String password) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"%s"}
					""".formatted(email, password)))
			.andExpect(status().isOk())
			.andReturn();
		return objectMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asString();
	}
}
