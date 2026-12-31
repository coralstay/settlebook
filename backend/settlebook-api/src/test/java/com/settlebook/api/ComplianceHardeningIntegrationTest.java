// ---
// title: settlebook-api/test/ComplianceHardeningIntegrationTest
// description: '개인정보 안전성 확보조치 기준(제5조·제8조·제12조)·KISA 비밀번호 규칙·클라우드컴퓨팅법(제26조·제27조) 및 V10 불변 감사 로그·계정 잠금·데이터 이식 내보내기 통합 검증 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2027-01-01'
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
import com.settlebook.api.security.infra.crypto.TotpAuthenticator;
import com.settlebook.api.security.infra.crypto.WebhookHmacSigner;
import com.settlebook.api.settlement.domain.rule.SettlementRuleSpec;
import com.settlebook.api.settlement.application.TenantRuleService;
import com.settlebook.api.tenancy.application.TenantTransactionExecutor;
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

	@Test
	void enforcesTotpMfaPasswordChangeMultiSessionRevokeAuditSummaryCsvOffboardingAndSecurityTxt() throws Exception {
		Instant now = Instant.now();
		UUID tenantId = UUID.randomUUID();
		String suf = tenantId.toString().substring(0, 8);
		String tenantCode = "V11_COMP_" + suf;
		String adminEmail = "v11-admin-" + suf + "@brand.test";
		String viewerEmail = "v11-viewer-" + suf + "@brand.test";

		seedTenant(tenantId, tenantCode, "V11-" + suf, adminEmail, now);
		UUID viewerId = seedUser(tenantId, viewerEmail, "ViewerPass!2026", "FINANCE_VIEWER", now);

		// 1. RFC 9116 /.well-known/security.txt & OWASP hardening headers (COOP/CORP/Permissions-Policy)
		mockMvc.perform(get("/.well-known/security.txt"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("public")))
			.andExpect(header().string("Cross-Origin-Opener-Policy", "same-origin"))
			.andExpect(header().string("Cross-Origin-Resource-Policy", "same-origin"))
			.andExpect(header().string("Permissions-Policy", containsString("usb=()")))
			.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(containsString("Contact:")));

		// 2. Two logins create 2 active sessions; /me & /sessions list them accurately
		String adminToken1 = login(adminEmail, "AdminPass!2026");
		MvcResult secondLoginRes = mockMvc.perform(post("/api/v1/auth/login")
				.header(HttpHeaders.USER_AGENT, "SettlebookTestBrowser/1.0")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"AdminPass!2026"}
					""".formatted(adminEmail)))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("private")))
			.andReturn();
		String adminToken2 = objectMapper.readTree(secondLoginRes.getResponse().getContentAsString()).get("accessToken").asString();
		jakarta.servlet.http.Cookie refreshCookie2 = extractRefreshCookie(secondLoginRes);
		assertThat(refreshCookie2).isNotNull();

		mockMvc.perform(get("/api/v1/auth/me")
				.header("Authorization", "Bearer " + adminToken2))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totpEnabled").value(false))
			.andExpect(jsonPath("$.activeSessionCount").value(2));

		mockMvc.perform(get("/api/v1/auth/sessions")
				.cookie(refreshCookie2)
				.header("Authorization", "Bearer " + adminToken2))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(2));

		// 3. TOTP 2FA setup -> verify -> login challenge -> TOTP login -> replay blocked -> backup code login -> admin reset-mfa
		String viewerToken = login(viewerEmail, "ViewerPass!2026");

		// Trigger an AccessDeniedException (FINANCE_VIEWER calling admin endpoint) and verify audit trail later
		mockMvc.perform(get("/api/v1/admin/users")
				.header("Authorization", "Bearer " + viewerToken))
			.andExpect(status().isForbidden());

		MvcResult setupRes = mockMvc.perform(post("/api/v1/auth/mfa/totp/setup")
				.header("Authorization", "Bearer " + viewerToken))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(jsonPath("$.issuer").value("Settlebook"))
			.andExpect(jsonPath("$.otpauthUri", containsString("otpauth://totp/")))
			.andReturn();
		String totpSecret = objectMapper.readTree(setupRes.getResponse().getContentAsString()).get("secretBase32").asString();

		long step = TotpAuthenticator.timeStepFor(Instant.now());
		String verifyCode = TotpAuthenticator.computeCode(totpSecret, step);
		MvcResult activationRes = mockMvc.perform(post("/api/v1/auth/mfa/totp/verify")
				.header("Authorization", "Bearer " + viewerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"totpCode":"%s"}
					""".formatted(verifyCode)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totpEnabled").value(true))
			.andExpect(jsonPath("$.backupCodesOnce.length()").value(8))
			.andReturn();
		String firstBackupCode = objectMapper.readTree(activationRes.getResponse().getContentAsString())
			.get("backupCodesOnce").get(0).asString();

		// Wrong password on MFA-enabled account returns generic 401 (no MFA enumeration)
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"WrongPass!99"}
					""".formatted(viewerEmail)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.detail").value("Invalid credentials"));

		// Correct password without TOTP code returns structured MFA_REQUIRED 401
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"ViewerPass!2026"}
					""".formatted(viewerEmail)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("MFA_REQUIRED"));

		// Replaying the same step code already used during verify is rejected
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"ViewerPass!2026","totpCode":"%s"}
					""".formatted(viewerEmail, verifyCode)))
			.andExpect(status().isUnauthorized());

		// Next step (+1 within skew tolerance) succeeds
		String nextStepCode = TotpAuthenticator.computeCode(totpSecret, step + 1);
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"ViewerPass!2026","totpCode":"%s"}
					""".formatted(viewerEmail, nextStepCode)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accessToken").isNotEmpty());

		// Single-use backup code succeeds once, then fails on reuse
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"ViewerPass!2026","backupCode":"%s"}
					""".formatted(viewerEmail, firstBackupCode)))
			.andExpect(status().isOk());
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"ViewerPass!2026","backupCode":"%s"}
					""".formatted(viewerEmail, firstBackupCode)))
			.andExpect(status().isUnauthorized());

		// Admin resets viewer's MFA
		mockMvc.perform(post("/api/v1/admin/users/" + viewerId + "/reset-mfa")
				.header("Authorization", "Bearer " + adminToken2))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totpEnabled").value(false));

		// 4. Self-service password change enforces KISA strength, revokes old sessions, and allows new login
		MvcResult changePwRes = mockMvc.perform(post("/api/v1/auth/change-password")
				.header("Authorization", "Bearer " + adminToken2)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"currentPassword":"AdminPass!2026","newPassword":"RotatedAdmin!2027"}
					"""))
			.andExpect(status().isOk())
			.andReturn();
		String freshAdminToken = objectMapper.readTree(changePwRes.getResponse().getContentAsString()).get("accessToken").asString();

		// Prior refresh cookie2 was revoked by change-password
		mockMvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie2))
			.andExpect(status().isUnauthorized());

		// 5. PIPA Art. 8(2) audit summary, monthly inspection sign-off, CSV export, and manual retention audit
		mockMvc.perform(post("/api/v1/admin/maintenance/retention")
				.header("Authorization", "Bearer " + freshAdminToken))
			.andExpect(status().isOk());

		mockMvc.perform(post("/api/v1/admin/audit-logs/inspections")
				.header("Authorization", "Bearer " + freshAdminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"inspectionPeriod":"2026-12","reviewerNote":"월간 접속기록 이상행위 점검 완료"}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.action").value("AUDIT_LOG_MONTHLY_REVIEWED"));

		mockMvc.perform(get("/api/v1/admin/audit-logs/summary")
				.header("Authorization", "Bearer " + freshAdminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalEvents").isNumber())
			.andExpect(jsonPath("$.mfaFailureCount").value(2))
			.andExpect(jsonPath("$.lastMonthlyInspectionAt").isNotEmpty());

		MvcResult csvRes = mockMvc.perform(get("/api/v1/admin/audit-logs/export.csv?limit=50")
				.header("Authorization", "Bearer " + freshAdminToken))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("settlebook-security-audit-logs.csv")))
			.andReturn();
		String csvText = csvRes.getResponse().getContentAsString();
		assertThat(csvText)
			.startsWith("\uFEFFcreatedAt,id,eventCategory,action")
			.contains("ACCESS_DENIED")
			.contains("SETTLEMENT_RULE_CREATED")
			.contains("RETENTION_PURGE_TRIGGERED")
			.contains("AUDIT_LOG_MONTHLY_REVIEWED");

		// 6. Logout-all revokes all sessions cleanly
		mockMvc.perform(post("/api/v1/auth/logout-all")
				.header("Authorization", "Bearer " + freshAdminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.revokedSessionCount").value(1));

		// 7. Cloud Computing Act Art. 27(3)-(4) & PIPA Art. 21 confirmed tenant offboarding
		String freshTokenAfterLogoutAll = login(adminEmail, "RotatedAdmin!2027");
		mockMvc.perform(post("/api/v1/admin/compliance/offboard")
				.header("Authorization", "Bearer " + freshTokenAfterLogoutAll)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"confirmationPhrase":"WRONG-CONFIRM","anonymizeUserPii":true,"reason":"test"}
					"""))
			.andExpect(status().isBadRequest());

		mockMvc.perform(post("/api/v1/admin/compliance/offboard")
				.header("Authorization", "Bearer " + freshTokenAfterLogoutAll)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"confirmationPhrase":"OFFBOARD-%s","anonymizeUserPii":true,"reason":"계약 종료 반환 및 파기"}
					""".formatted(tenantCode)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.newTenantStatus").value("ARCHIVED"))
			.andExpect(jsonPath("$.disabledUserCount").value(2))
			.andExpect(jsonPath("$.userPiiAnonymized").value(true))
			.andExpect(jsonPath("$.preservedStatutoryRecords.length()").value(4));

		// Archived tenant login is blocked and user PII email was anonymized
		mockMvc.perform(post("/api/v1/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"email":"%s","password":"RotatedAdmin!2027"}
					""".formatted(adminEmail)))
			.andExpect(status().isUnauthorized());
		UserEntity anonymizedViewer = userRepository.findById(viewerId).orElseThrow();
		assertThat(anonymizedViewer.isEnabled()).isFalse();
		assertThat(anonymizedViewer.getEmail()).endsWith("@anonymized.invalid");
		// Statutory immutable audit logs survive offboarding
		Integer preservedAuditRows = jdbcTemplate.queryForObject(
			"SELECT count(*) FROM security_audit_logs WHERE tenant_id = ? AND action = 'TENANT_OFFBOARDED'",
			Integer.class,
			tenantId
		);
		assertThat(preservedAuditRows).isEqualTo(1);
	}

	@Test
	void onboardsB2bTenantAtomicallyAndMetersMonthlyUsageUnderRbacAndRls() throws Exception {
		Instant now = Instant.now();
		UUID opsTenantId = UUID.randomUUID();
		String suf = opsTenantId.toString().substring(0, 8);
		String tenantAdminEmail = "onb-tadmin-" + suf + "@ops.test";
		String superAdminEmail = "onb-super-" + suf + "@ops.test";
		String viewerEmail = "onb-viewer-" + suf + "@ops.test";
		seedTenant(opsTenantId, "OPS_" + suf, "OP-" + suf, tenantAdminEmail, now);
		seedUser(null, superAdminEmail, "SuperPass!2026", "SUPER_ADMIN", now);
		seedUser(opsTenantId, viewerEmail, "ViewerPass!2026", "FINANCE_VIEWER", now);

		String tenantAdminToken = login(tenantAdminEmail, "AdminPass!2026");
		String superAdminToken = login(superAdminEmail, "SuperPass!2026");
		String viewerToken = login(viewerEmail, "ViewerPass!2026");

		String newTenantCode = "B2B_" + suf.toUpperCase(java.util.Locale.ROOT);
		String newAdminEmail = "owner-" + suf + "@newbrand.co.kr";
		String newStoreCode = "NB-" + suf.toUpperCase(java.util.Locale.ROOT);
		String onboardJson = """
			{
			  "tenantCode":"%s",
			  "tenantName":"신규 B2B 브랜드",
			  "adminEmail":"%s",
			  "adminPassword":"NewBrand!2026",
			  "initialStoreCode":"%s",
			  "initialStoreName":"강남 1호점",
			  "initialBusinessRegistrationNo":"220-81-00001"
			}
			""".formatted(newTenantCode, newAdminEmail, newStoreCode);

		// 1. RBAC: TENANT_ADMIN and FINANCE_VIEWER are strictly forbidden (403)
		mockMvc.perform(post("/api/v1/admin/tenants/onboard")
				.header("Authorization", "Bearer " + tenantAdminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(onboardJson))
			.andExpect(status().isForbidden());
		mockMvc.perform(post("/api/v1/admin/tenants/onboard")
				.header("Authorization", "Bearer " + viewerToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(onboardJson))
			.andExpect(status().isForbidden());

		// 2. SUPER_ADMIN atomically provisions tenant + initial TENANT_ADMIN + store + 3 secrets + v1 rule
		MvcResult onboardedRes = mockMvc.perform(post("/api/v1/admin/tenants/onboard")
				.header("Authorization", "Bearer " + superAdminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(onboardJson))
			.andExpect(status().isCreated())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(jsonPath("$.tenantCode").value(newTenantCode))
			.andExpect(jsonPath("$.tenantStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.initialRuleVersion").value(1))
			.andExpect(jsonPath("$.dataResidencyRegion").value("asia-northeast3"))
			.andExpect(jsonPath("$.webhookSecretsOnce.length()").value(3))
			.andReturn();
		JsonNode onboarded = objectMapper.readTree(onboardedRes.getResponse().getContentAsString());
		String baeminRawSecret = null;
		for (JsonNode s : onboarded.get("webhookSecretsOnce")) {
			if ("BAEMIN_SIM".equals(s.get("platformCode").asString())) {
				baeminRawSecret = s.get("rawSecretOnce").asString();
			}
		}
		assertThat(baeminRawSecret).hasSize(64);

		// Duplicate tenantCode fails closed with 409 Conflict
		mockMvc.perform(post("/api/v1/admin/tenants/onboard")
				.header("Authorization", "Bearer " + superAdminToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content(onboardJson.replace(newAdminEmail, "other-" + suf + "@newbrand.co.kr")))
			.andExpect(status().isConflict());

		// 3. Provisioned tenant admin logs in immediately and receives a signed BAEMIN_SIM webhook
		String newAdminToken = login(newAdminEmail, "NewBrand!2026");
		long ts = Instant.now().getEpochSecond();
		String webhookBody = """
			{
			  "eventId":"evt-onb-%s",
			  "eventType":"ORDER_COMPLETED",
			  "storeCode":"%s",
			  "orderNo":"ORD-ONB-%s",
			  "orderedAt":"%s",
			  "amounts":{"foodAmount":45000,"deliveryTip":3000}
			}
			""".formatted(suf, newStoreCode, suf, Instant.now().toString());
		String sig = WebhookHmacSigner.sign(baeminRawSecret, ts, webhookBody.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		MvcResult webhookRes = mockMvc.perform(post("/webhooks/baemin_sim/events")
				.contentType(MediaType.APPLICATION_JSON)
				.header(WebhookHmacSigner.HEADER_TENANT_CODE, newTenantCode)
				.header(WebhookHmacSigner.HEADER_TIMESTAMP, String.valueOf(ts))
				.header(WebhookHmacSigner.HEADER_SIGNATURE, sig)
				.content(webhookBody))
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.status").value("PROCESSED"))
			.andReturn();
		// Business-day cutoff (04:00 KST) routes 00:00~03:59 KST on the 1st of a month to the prior billing month.
		String ingestedBillingMonth = objectMapper.readTree(webhookRes.getResponse().getContentAsString())
			.get("businessDate").asString().substring(0, 7);

		// 4. Tenant usage meter returns exact monthly counts isolated to the new tenant
		mockMvc.perform(get("/api/v1/admin/compliance/usage-meter")
				.param("billingMonth", ingestedBillingMonth)
				.header("Authorization", "Bearer " + newAdminToken))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(jsonPath("$.tenantCode").value(newTenantCode))
			.andExpect(jsonPath("$.billingMonth").value(ingestedBillingMonth))
			.andExpect(jsonPath("$.activeStoreCount").value(1))
			.andExpect(jsonPath("$.activeUserCount").value(1))
			.andExpect(jsonPath("$.monthlyOrderCount").value(1))
			.andExpect(jsonPath("$.monthlyLedgerEntryCount").value(1))
			.andExpect(jsonPath("$.monthlyGrossSalesKrw").value(45000))
			.andExpect(jsonPath("$.dataResidencyRegion").value("asia-northeast3"));

		// Default billingMonth query (without param) also succeeds with no-store
		mockMvc.perform(get("/api/v1/admin/compliance/usage-meter")
				.header("Authorization", "Bearer " + newAdminToken))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
			.andExpect(jsonPath("$.tenantCode").value(newTenantCode));

		// Other tenant's usage meter stays strictly isolated (0 orders) & FINANCE_VIEWER receives 403
		mockMvc.perform(get("/api/v1/admin/compliance/usage-meter")
				.param("billingMonth", ingestedBillingMonth)
				.header("Authorization", "Bearer " + tenantAdminToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.monthlyOrderCount").value(0));
		mockMvc.perform(get("/api/v1/admin/compliance/usage-meter")
				.header("Authorization", "Bearer " + viewerToken))
			.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/compliance/usage-meter?billingMonth=invalid")
				.header("Authorization", "Bearer " + newAdminToken))
			.andExpect(status().isBadRequest());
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

	private jakarta.servlet.http.Cookie extractRefreshCookie(MvcResult result) {
		for (String header : result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)) {
			if (header.startsWith("settlebook_refresh_token=")) {
				String value = header.substring("settlebook_refresh_token=".length()).split(";", 2)[0];
				jakarta.servlet.http.Cookie cookie = new jakarta.servlet.http.Cookie("settlebook_refresh_token", value);
				cookie.setHttpOnly(header.toLowerCase(java.util.Locale.ROOT).contains("httponly"));
				return cookie;
			}
		}
		return null;
	}
}
