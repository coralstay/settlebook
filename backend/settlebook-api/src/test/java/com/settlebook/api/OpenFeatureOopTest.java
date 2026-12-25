// ---
// title: settlebook-api/test/OpenFeatureOopTest
// description: 'CNCF OpenFeature Java SDK 프로바이더·합성 규칙·단조 비율 버킷팅·AuditTelemetryHook·전략 라우터·수명 감사기 단위·슬라이스 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] settlebook의 CNCF OpenFeature 기반 객체지향 피처 플래그 계층(Java 25 sealed ActivationRule,
//   단조 SHA-256 비율, Micrometer+SLF4J Hook, Strategy 패턴 라우터, 임시 플래그 만료 감사)이
//   회귀 없이 결정론적으로 동작함을 컨테이너 없이 빠르게 증명해야 한다.
// [동작] 규칙 대수 합성, 1->5->25->50->100% 단조성, OpenFeature Client 표준 평가·오류 코드·메타데이터,
//   AuditTelemetryHook 4단계 및 Micrometer 카운터, FeatureStrategyRouter 다형성, FlagLifecycleAuditor를 단언한다.
// [확인] ./gradlew :settlebook-api:test --tests '*OpenFeatureOopTest*' 및 :settlebook-api:check로 검증한다.
// [한계] 외부 네트워크형 OpenFeature 프로바이더(flagd/Unleash) 교체 시에는 별도 통합 테스트를 추가한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.settlebook.api.config.GlobalExceptionHandler;
import com.settlebook.api.feature.domain.ActivationRule;
import com.settlebook.api.feature.domain.EvaluationReason;
import com.settlebook.api.feature.domain.FeatureEvaluationInput;
import com.settlebook.api.feature.infra.AuditTelemetryHook;
import com.settlebook.api.feature.api.CapabilitiesController;
import com.settlebook.api.feature.domain.FeatureFlagDefinition;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.infra.FeatureGuardInterceptor;
import com.settlebook.api.feature.domain.FeatureKey;
import com.settlebook.api.feature.infra.FeatureProperties;
import com.settlebook.api.feature.application.FeatureStrategyRouter;
import com.settlebook.api.feature.application.FlagLifecycleAuditor;
import com.settlebook.api.feature.infra.OpenFeatureConfig;
import com.settlebook.api.feature.infra.ProgrammableOpenFeatureProvider;
import com.settlebook.api.tenancy.domain.TenantContext;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.ErrorCode;
import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.MutableContext;
import dev.openfeature.sdk.Reason;
import dev.openfeature.sdk.Value;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class OpenFeatureOopTest {

	@AfterEach
	void cleanup() {
		TenantContext.clear();
		SecurityContextHolder.clearContext();
	}

	@Test
	void activationRuleBooleanAlgebraAndAttributeComposition() {
		UUID vipTenant = UUID.randomUUID();
		ActivationRule rule = ActivationRule.productionEnvironment()
			.and(ActivationRule.RoleRule.of("PLATFORM_ADMIN")
				.or(ActivationRule.TenantAllowlistRule.of(List.of(vipTenant.toString()))))
			.and(ActivationRule.AttributeEqualsRule.of("tier", "blocked").negate());

		FeatureEvaluationInput vipInput = FeatureEvaluationInput.of(
			vipTenant.toString(),
			Map.of("environment", "prod", "role", "TENANT_ADMIN", "tier", "enterprise")
		);
		FeatureEvaluationInput blockedVipInput = FeatureEvaluationInput.of(
			vipTenant.toString(),
			Map.of("environment", "prod", "role", "TENANT_ADMIN", "tier", "blocked")
		);
		FeatureEvaluationInput adminInput = FeatureEvaluationInput.of(
			UUID.randomUUID().toString(),
			Map.of("environment", "production", "role", "PLATFORM_ADMIN", "tier", "internal")
		);
		FeatureEvaluationInput regularInput = FeatureEvaluationInput.of(
			UUID.randomUUID().toString(),
			Map.of("environment", "prod", "role", "TENANT_ADMIN", "tier", "enterprise")
		);
		FeatureEvaluationInput devInput = FeatureEvaluationInput.of(
			vipTenant.toString(),
			Map.of("environment", "dev", "role", "PLATFORM_ADMIN")
		);

		assertThat(rule.evaluate("demo", vipInput).matched()).isTrue();
		assertThat(rule.evaluate("demo", adminInput).matched()).isTrue();
		assertThat(rule.evaluate("demo", blockedVipInput).matched()).isFalse();
		assertThat(rule.evaluate("demo", regularInput).matched()).isFalse();
		assertThat(rule.evaluate("demo", devInput).matched()).isFalse();

		assertThat(ActivationRule.always().evaluate("demo", vipInput).reason()).isEqualTo(EvaluationReason.STATIC);
		assertThat(ActivationRule.never().evaluate("demo", vipInput).matched()).isFalse();
		assertThat(ActivationRule.always().negate().evaluate("demo", vipInput).matched()).isFalse();
	}

	@Test
	void percentageRolloutIsDeterministicAndMonotonicAcrossCanarySteps() {
		assertThatThrownBy(() -> new ActivationRule.PercentageRolloutRule(-1))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new ActivationRule.PercentageRolloutRule(101))
			.isInstanceOf(IllegalArgumentException.class);

		FeatureEvaluationInput noKey = FeatureEvaluationInput.of(null, Map.of("environment", "prod"));
		assertThat(new ActivationRule.PercentageRolloutRule(50).evaluate("f", noKey).matched()).isFalse();
		assertThat(new ActivationRule.PercentageRolloutRule(0).evaluate("f", FeatureEvaluationInput.of("t1", Map.of())).matched()).isFalse();
		assertThat(new ActivationRule.PercentageRolloutRule(100).evaluate("f", FeatureEvaluationInput.of("t1", Map.of())).matched()).isTrue();

		List<String> tenants = java.util.stream.IntStream.range(0, 500)
			.mapToObj(i -> "tenant-" + i)
			.toList();
		int[] steps = {1, 5, 25, 50, 100};
		Set<String> prev = new HashSet<>();
		for (int pct : steps) {
			ActivationRule.PercentageRolloutRule rule = new ActivationRule.PercentageRolloutRule(pct);
			Set<String> enabled = new HashSet<>();
			for (String tenant : tenants) {
				if (rule.evaluate("gradual_ledger_v2", FeatureEvaluationInput.of(tenant, Map.of())).matched()) {
					enabled.add(tenant);
				}
			}
			// 단조성 불변식: 비율을 늘릴 때 기존 활성 테넌트는 절대 비활성으로 되돌아가면 안 된다.
			assertThat(enabled).containsAll(prev);
			prev = enabled;
		}
		assertThat(prev).hasSameSizeAs(tenants);

		int b1 = ActivationRule.computeRolloutBucket("flag_x", "tenant-42");
		int b2 = ActivationRule.computeRolloutBucket("flag_x", "tenant-42");
		assertThat(b1).isEqualTo(b2).isBetween(0, 99);
	}

	@Test
	void openFeatureClientProviderMetadataHooksAndMicrometerIntegration() {
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		AuditTelemetryHook hook = new AuditTelemetryHook(registry);
		FeatureProperties props = new FeatureProperties("prod", Map.of(), Map.of(), Map.of());
		FeatureFlagService service = OpenFeatureConfig.standaloneService(props, hook);

		FeatureFlagDefinition canaryExp = new FeatureFlagDefinition(
			"settlement_fast_path",
			FeatureKey.Category.EXPERIMENT,
			"settlement-core",
			LocalDate.of(2027, 6, 30),
			ActivationRule.productionEnvironment().and(new ActivationRule.PercentageRolloutRule(50)),
			"v2-fast",
			"v1-safe",
			Map.of("v2-fast", "v2-fast", "v1-safe", "v1-safe"),
			"v1-safe",
			"정산 빠른 경로 점진 실험",
			false
		);
		service.definitionRegistry().registerDefinition(canaryExp);

		UUID tenantId = UUID.randomUUID();
		FlagEvaluationDetails<Boolean> details = service.evaluateBooleanDetails(
			"settlement_fast_path",
			tenantId,
			"TENANT_ADMIN",
			false
		);
		assertThat(details.getFlagKey()).isEqualTo("settlement_fast_path");
		assertThat(details.getReason()).isEqualTo(Reason.SPLIT.name());
		assertThat(details.getVariant()).isIn("v2-fast", "v1-safe");
		assertThat(details.getFlagMetadata().getString("owner")).isEqualTo("settlement-core");
		assertThat(details.getFlagMetadata().getString("category")).isEqualTo("EXPERIMENT");
		assertThat(details.getFlagMetadata().getString("expires_at")).isEqualTo("2027-06-30");

		// 미등록 플래그는 OpenFeature FLAG_NOT_FOUND + 기본값 폴백
		FlagEvaluationDetails<Boolean> missing = service.evaluateBooleanDetails("unknown_flag", tenantId, "TENANT_ADMIN", false);
		assertThat(missing.getValue()).isFalse();
		assertThat(missing.getErrorCode()).isEqualTo(ErrorCode.FLAG_NOT_FOUND);
		assertThat(missing.getReason()).isEqualTo(Reason.ERROR.name());

		// 문자열·정수·실수·객체 프로바이더 표준 인터페이스 검증
		Client client = service.openFeatureClient();
		EvaluationContext ctx = service.buildContext(tenantId, "TENANT_ADMIN", Map.of("plan", "enterprise"));
		assertThat(client.getIntegerValue("batch_limit", 100, ctx)).isEqualTo(100);
		assertThat(client.getDoubleValue("fee_ratio", 0.03, ctx)).isEqualTo(0.03);
		assertThat(client.getObjectValue("extra", new Value("ok"), ctx).asString()).isEqualTo("ok");
		assertThat(client.getStringValue("missing_str", "fallback", ctx)).isEqualTo("fallback");

		// Hook 4단계 실행(성공 4건 after + 미등록 2건 error = 6건 finallyAfter) 및 Micrometer 카운터 증가 검증
		assertThat(hook.afterCount()).isEqualTo(4L);
		assertThat(hook.errorCount()).isEqualTo(2L);
		assertThat(hook.finallyCount()).isEqualTo(6L);
		assertThat(hook.recentRecords()).hasSize(4);
		assertThat(registry.find("settlebook_feature_flag_evaluations_total").counters()).isNotEmpty();
	}

	@Test
	void featureStrategyRouterAndPreviewProbePolymorphismWorkThroughOpenFeature() throws Exception {
		UUID tenantId = UUID.randomUUID();
		FeatureProperties prodProps = new FeatureProperties(
			"prod",
			Map.of(),
			Map.of(),
			Map.of(tenantId.toString(), Map.of("dev_beta_analytics", true))
		);
		FeatureFlagService service = OpenFeatureConfig.standaloneService(prodProps);

		FeatureStrategyRouter<FeatureStrategyRouter.PreviewProbePayloadStrategy> router = service.previewProbeStrategyRouter();
		var tenantRes = router.resolveWithVariant(service.buildContext(tenantId, "TENANT_ADMIN"));
		var adminRes = router.resolveWithVariant(service.buildContext(tenantId, "PLATFORM_ADMIN"));
		assertThat(tenantRes.variant()).isEqualTo("standard");
		assertThat(tenantRes.strategy()).isInstanceOf(FeatureStrategyRouter.StandardPreviewProbeStrategy.class);
		assertThat(adminRes.variant()).isEqualTo("detailed");
		assertThat(adminRes.strategy()).isInstanceOf(FeatureStrategyRouter.DetailedPreviewProbeStrategy.class);

		// 불리언 2분기 라우터 및 안전 폴백 + 잘못된 기본 변형 방어 검증
		FeatureStrategyRouter<String> boolRouter = FeatureStrategyRouter.forBoolean(
			service.openFeatureClient(),
			FeatureKey.DEV_BETA_ANALYTICS.key(),
			"BETA_PIPELINE",
			"LEGACY_PIPELINE",
			false
		);
		assertThat(boolRouter.resolve(service.buildContext(tenantId, "TENANT_ADMIN"))).isEqualTo("BETA_PIPELINE");
		assertThat(boolRouter.resolve(service.buildContext(UUID.randomUUID(), "TENANT_ADMIN"))).isEqualTo("LEGACY_PIPELINE");

		FeatureStrategyRouter<String> fallbackRouter = FeatureStrategyRouter.ofString(
			service.openFeatureClient(),
			FeatureFlagDefinition.PREVIEW_PROBE_MODE_FLAG_KEY,
			Map.of("standard", "STD_ONLY"),
			"standard"
		);
		assertThat(fallbackRouter.resolve(service.buildContext(tenantId, "PLATFORM_ADMIN"))).isEqualTo("STD_ONLY");

		assertThatThrownBy(() -> FeatureStrategyRouter.ofString(
			service.openFeatureClient(),
			FeatureFlagDefinition.PREVIEW_PROBE_MODE_FLAG_KEY,
			Map.of("standard", "STD"),
			"missing"
		)).isInstanceOf(IllegalArgumentException.class);

		// 실제 MockMvc /api/v1/capabilities/preview-probe 전략 다형성 검증
		MockMvc mvc = MockMvcBuilders.standaloneSetup(new CapabilitiesController(service))
			.addInterceptors(new FeatureGuardInterceptor(service))
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();
		TenantContext.set(tenantId);

		var tenantAuth = new UsernamePasswordAuthenticationToken(
			"tenant@settlebook.dev", "n/a", List.of(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN"))
		);
		SecurityContextHolder.getContext().setAuthentication(tenantAuth);
		mvc.perform(get("/api/v1/capabilities/preview-probe").principal(tenantAuth))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("enabled"))
			.andExpect(jsonPath("$.featureEngine").doesNotExist());

		var platformAdminAuth = new UsernamePasswordAuthenticationToken(
			"ops@settlebook.dev", "n/a", List.of(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN"))
		);
		SecurityContextHolder.getContext().setAuthentication(platformAdminAuth);
		mvc.perform(get("/api/v1/capabilities/preview-probe").principal(platformAdminAuth))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("enabled"))
			.andExpect(jsonPath("$.featureEngine").value("openfeature"))
			.andExpect(jsonPath("$.featureProvider").value(ProgrammableOpenFeatureProvider.PROVIDER_NAME))
			.andExpect(jsonPath("$.releaseFlags[0]").value("dev_beta_analytics"));
	}

	@Test
	void flagLifecycleAuditorEnforcesOwnerAndExpirationAndOpenFeatureConfigWiresBeans() {
		FeatureProperties props = new FeatureProperties("prod", Map.of(), Map.of(), Map.of());
		OpenFeatureConfig config = new OpenFeatureConfig();
		AuditTelemetryHook hook = new AuditTelemetryHook();
		ProgrammableOpenFeatureProvider provider = config.programmableOpenFeatureProvider(props, hook);
		Client client = config.openFeatureClient(provider);
		FeatureFlagService wired = new FeatureFlagService(props, provider, client);

		// 기본 카탈로그는 2026-12-17 기준 위반 0건이어야 한다.
		assertThat(wired.auditLifecycle(LocalDate.of(2026, 12, 17))).isEmpty();
		assertThat(wired.providerName()).isEqualTo(ProgrammableOpenFeatureProvider.PROVIDER_NAME);

		List<FeatureFlagDefinition> badDefs = List.of(
			new FeatureFlagDefinition(
				"orphan_flag", FeatureKey.Category.ENTITLEMENT, " ", null,
				ActivationRule.always(), "on", "off", Map.of(), "off", "", true
			),
			new FeatureFlagDefinition(
				"forever_release", FeatureKey.Category.RELEASE, "settlebook-platform", null,
				ActivationRule.never(), "on", "off", Map.of(), "off", "", true
			),
			new FeatureFlagDefinition(
				"stale_experiment", FeatureKey.Category.EXPERIMENT, "settlebook-platform", LocalDate.of(2026, 12, 1),
				new ActivationRule.PercentageRolloutRule(10), "on", "off", Map.of(), "off", "", false
			)
		);
		List<FlagLifecycleAuditor.FlagAuditViolation> violations =
			new FlagLifecycleAuditor().audit(badDefs, LocalDate.of(2026, 12, 17));
		assertThat(violations)
			.extracting(v -> v.flagKey() + ":" + v.code())
			.containsExactlyInAnyOrder(
				"orphan_flag:FLAG_MISSING_OWNER",
				"forever_release:TEMP_FLAG_MISSING_EXPIRATION",
				"stale_experiment:TEMP_FLAG_EXPIRED"
			);
	}

	@Test
	void canaryAbExperimentExposesRevisionStickyVariantsAndBlocksCohortTenantSpoofing() throws Exception {
		UUID privilegedTenant = UUID.fromString("11111111-1111-4111-8111-111111111111");
		UUID normalTenant = UUID.fromString("22222222-2222-4222-8222-222222222222");

		// Invalid rollout percentages fail closed
		assertThatThrownBy(() -> new FeatureProperties(
			"prod", Map.of(), Map.of(), Map.of(), "rev-1", Map.of("dashboard_insight_layout", 101)
		)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new FeatureProperties(
			"prod", Map.of(), Map.of(), Map.of(), "rev-1", Map.of("dashboard_insight_layout", -1)
		)).isInstanceOf(IllegalArgumentException.class);

		SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
		AuditTelemetryHook hook = new AuditTelemetryHook(meterRegistry);
		FeatureProperties props = new FeatureProperties(
			"prod",
			Map.of(),
			Map.of(),
			Map.of(privilegedTenant.toString(), Map.of("dev_beta_analytics", true)),
			"settlebook-api-00008-ab1",
			Map.of(FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY, 50)
		);
		FeatureFlagService service = OpenFeatureConfig.standaloneService(props, hook);

		// 1) Deterministic 50:50 split & sticky assignment across 200 cohorts
		int treatments = 0;
		for (int i = 0; i < 200; i++) {
			String cohort = "exp-user-" + i;
			String first = service.resolveFor(normalTenant, "TENANT_ADMIN", cohort)
				.experiments().get(FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY);
			String second = service.resolveFor(normalTenant, "TENANT_ADMIN", cohort)
				.experiments().get(FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY);
			assertThat(first).isIn("control", "treatment").isEqualTo(second);
			if ("treatment".equals(first)) {
				treatments++;
			}
		}
		assertThat(treatments).isBetween(70, 130);

		// 2) Security: Spoofing X-Settlebook-Cohort with privilegedTenant UUID MUST NOT grant tenantEntitlements
		MockMvc mvc = MockMvcBuilders.standaloneSetup(new CapabilitiesController(service))
			.addInterceptors(new FeatureGuardInterceptor(service))
			.setControllerAdvice(new GlobalExceptionHandler())
			.build();
		TenantContext.set(normalTenant);
		var auth = new UsernamePasswordAuthenticationToken(
			"normal@settlebook.dev", "n/a", List.of(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN"))
		);
		SecurityContextHolder.getContext().setAuthentication(auth);

		mvc.perform(get("/api/v1/capabilities")
				.principal(auth)
				.header(CapabilitiesController.COHORT_HEADER, privilegedTenant.toString()))
			.andExpect(status().isOk())
			.andExpect(header().string(CapabilitiesController.REVISION_HEADER, "settlebook-api-00008-ab1"))
			.andExpect(header().string("Vary", "Authorization, " + CapabilitiesController.COHORT_HEADER))
			.andExpect(jsonPath("$.revision").value("settlebook-api-00008-ab1"))
			.andExpect(jsonPath("$.features.dev_beta_analytics").value(false))
			.andExpect(jsonPath("$.experiments.dashboard_insight_layout").isString());

		// Also verify legitimate privilegedTenant STILL keeps its tenantEntitlement even when X-Settlebook-Cohort is sent
		TenantContext.set(privilegedTenant);
		mvc.perform(get("/api/v1/capabilities")
				.principal(auth)
				.header(CapabilitiesController.COHORT_HEADER, "sticky-cohort-99"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.features.dev_beta_analytics").value(true))
			.andExpect(jsonPath("$.experiments.dashboard_insight_layout").isString());

		// TenantAllowlistRule directly honors tenantId attribute over cohort targetingKey and rejects cohort:/role: fallback
		var allowlist = ActivationRule.TenantAllowlistRule.of(List.of(privilegedTenant.toString(), "cohort:evil"));
		assertThat(allowlist.evaluate(
			"dev_beta_analytics",
			FeatureEvaluationInput.of("cohort:other", Map.of("tenantId", privilegedTenant.toString(), "role", "TENANT_ADMIN"))
		).matched()).isTrue();
		assertThat(allowlist.evaluate(
			"dev_beta_analytics",
			FeatureEvaluationInput.of("cohort:evil", Map.of("role", "TENANT_ADMIN"))
		).matched()).isFalse();

		// Reserved security attributes (tenantId/role/environment) cannot be overridden via extraAttributes
		EvaluationContext hardenedCtx = service.buildContext(
			normalTenant,
			"TENANT_ADMIN",
			"cohort-1",
			Map.of("tenantId", privilegedTenant.toString(), "role", "SUPER_ADMIN", "environment", "dev", "plan", "enterprise")
		);
		assertThat(hardenedCtx.getValue("tenantId").asString()).isEqualTo(normalTenant.toString());
		assertThat(hardenedCtx.getValue("role").asString()).isEqualTo("TENANT_ADMIN");
		assertThat(hardenedCtx.getValue("environment").asString()).isEqualTo("prod");
		assertThat(hardenedCtx.getValue("plan").asString()).isEqualTo("enterprise");

		// Also verify SUPER_ADMIN (tenantId == null) sending privilegedTenant in X-Settlebook-Cohort cannot spoof tenantEntitlements
		TenantContext.clear();
		mvc.perform(get("/api/v1/capabilities")
				.principal(auth)
				.header(CapabilitiesController.COHORT_HEADER, privilegedTenant.toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.features.dev_beta_analytics").value(false));

		// Malformed / injection cohort header is silently ignored (sanitized to null) without error
		assertThat(FeatureFlagService.sanitizeCohortKey("../bad\r\nheader")).isNull();
		assertThat(FeatureFlagService.sanitizeCohortKey("a".repeat(65))).isNull();
		assertThat(FeatureFlagService.sanitizeCohortKey("sb_cohort-01.a")).isEqualTo("sb_cohort-01.a");

		// 3) Micrometer telemetry recorded experiment evaluations with variant tags
		double evalCount = meterRegistry.find(AuditTelemetryHook.METRIC_EVALUATIONS_TOTAL)
			.tag("flag", FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY)
			.counters()
			.stream()
			.mapToDouble(c -> c.count())
			.sum();
		assertThat(evalCount).isGreaterThanOrEqualTo(400.0);

		// 4) 0% and 100% experimentRollouts overrides deterministically force control or treatment
		FeatureFlagService alwaysControl = OpenFeatureConfig.standaloneService(
			new FeatureProperties("prod", Map.of(), Map.of(), Map.of(), "rev-c", Map.of(FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY, 0))
		);
		FeatureFlagService alwaysTreatment = OpenFeatureConfig.standaloneService(
			new FeatureProperties("prod", Map.of(), Map.of(), Map.of(), "rev-t", Map.of(FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY, 100))
		);
		assertThat(alwaysControl.resolveFor(normalTenant, "TENANT_ADMIN", "any-cohort").experiments())
			.containsEntry(FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY, "control");
		assertThat(alwaysTreatment.resolveFor(normalTenant, "TENANT_ADMIN", "any-cohort").experiments())
			.containsEntry(FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY, "treatment");

		// 5) Spring Security 7 FACTOR_BEARER authority must not shadow ROLE_* during extractRole()
		var factorFirstAuth = new UsernamePasswordAuthenticationToken(
			"admin@settlebook.dev",
			"n/a",
			List.of(
				new SimpleGrantedAuthority("FACTOR_BEARER"),
				new SimpleGrantedAuthority("ROLE_TENANT_ADMIN")
			)
		);
		assertThat(service.extractRole(factorFirstAuth)).isEqualTo("TENANT_ADMIN");
		var factorOnlyAuth = new UsernamePasswordAuthenticationToken(
			"factor-only@settlebook.dev",
			"n/a",
			List.of(new SimpleGrantedAuthority("FACTOR_BEARER"))
		);
		assertThat(service.extractRole(factorOnlyAuth)).isEqualTo("ANONYMOUS");
	}
}
