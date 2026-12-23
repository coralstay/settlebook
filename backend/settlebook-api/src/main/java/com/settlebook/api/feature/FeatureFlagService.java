// ---
// title: settlebook-api/feature/FeatureFlagService
// description: 'CNCF OpenFeature 표준 Client · ProgrammableOpenFeatureProvider · 전략 라우터로 기능 권한을 평가하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-23'
// ---
// [왜] 백엔드 컨트롤러 가드와 프론트엔드 화면 조립이 CNCF OpenFeature 단일 표준 계약을 통해
//   테넌트·역할·환경별 기능을 평가하고, 전략 패턴 라우팅과 수명 감사를 일관되게 제공해야 한다.
// [동작] 도메인 격리된 OpenFeature Client와 ProgrammableOpenFeatureProvider로 환경·오버라이드·역할·테넌트
//   권한을 평가해 CapabilitiesView를 생성하며, 전략 라우터와 FlagLifecycleAuditor를 노출한다.
// [확인] FeatureFlagServiceTest, OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 인프로세스 프로바이더 기반 설정 변경은 재기동 또는 외부 OpenFeature Provider 교체로 실시간화한다.

package com.settlebook.api.feature;

import com.settlebook.api.kernel.ContractGuards;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.MutableContext;
import dev.openfeature.sdk.OpenFeatureAPI;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import lombok.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

@Service
public class FeatureFlagService {

	private static final Pattern SAFE_COHORT_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

	public record CapabilitiesView(
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String environment,
		@Nullable @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String tenantId,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String role,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Boolean> features,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> releaseFlags,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String revision,
		@NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> experiments
	) {
		public CapabilitiesView {
			ContractGuards.requireNonBlank(environment, "environment");
			if (tenantId != null && tenantId.isBlank()) {
				throw new IllegalArgumentException("tenantId must not be blank when present");
			}
			ContractGuards.requireNonBlank(role, "role");
			features = ContractGuards.immutableMap(features, "features", false);
			releaseFlags = ContractGuards.immutableList(releaseFlags, "releaseFlags");
			for (String flag : releaseFlags) {
				ContractGuards.requireNonBlank(flag, "releaseFlags[]");
			}
			ContractGuards.requireNonBlank(revision, "revision");
			ContractGuards.requireMaxLength(revision, 128, "revision");
			experiments = ContractGuards.immutableMap(experiments, "experiments", false);
			for (Map.Entry<String, String> entry : experiments.entrySet()) {
				ContractGuards.requireNonBlank(entry.getValue(), "experiments[" + entry.getKey() + "]");
				ContractGuards.requireMaxLength(entry.getValue(), 64, "experiments[" + entry.getKey() + "]");
			}
		}
	}

	private final FeatureProperties properties;
	private final ProgrammableOpenFeatureProvider provider;
	private final Client openFeatureClient;
	private final AuditTelemetryHook auditHook;
	private final FlagLifecycleAuditor lifecycleAuditor;
	private final Supplier<ExperimentRolloutOverrideLookup> rolloutOverrideLookupSupplier;
	private final Supplier<TenantExperimentRegistryLookup> tenantExperimentRegistryLookupSupplier;
	private final Supplier<TenantUiProfileLookup> tenantUiProfileLookupSupplier;

	public FeatureFlagService(FeatureProperties properties) {
		this(properties, new AuditTelemetryHook());
	}

	public FeatureFlagService(FeatureProperties properties, AuditTelemetryHook auditHook) {
		this.properties = properties;
		this.auditHook = auditHook;
		this.provider = new ProgrammableOpenFeatureProvider(properties, auditHook);
		String isolatedDomain = "settlebook-standalone:" + UUID.randomUUID();
		OpenFeatureAPI api = OpenFeatureAPI.getInstance();
		api.setProviderAndWait(isolatedDomain, this.provider);
		this.openFeatureClient = api.getClient(isolatedDomain);
		this.lifecycleAuditor = new FlagLifecycleAuditor();
		this.rolloutOverrideLookupSupplier = () -> ExperimentRolloutOverrideLookup.NONE;
		this.tenantExperimentRegistryLookupSupplier = () -> TenantExperimentRegistryLookup.NONE;
		this.tenantUiProfileLookupSupplier = () -> TenantUiProfileLookup.NONE;
	}

	public FeatureFlagService(
		FeatureProperties properties,
		ProgrammableOpenFeatureProvider provider,
		Client openFeatureClient,
		AuditTelemetryHook auditHook
	) {
		this(
			properties,
			provider,
			openFeatureClient,
			auditHook,
			ExperimentRolloutOverrideLookup.NONE,
			TenantExperimentRegistryLookup.NONE,
			TenantUiProfileLookup.NONE
		);
	}

	@Autowired
	public FeatureFlagService(
		FeatureProperties properties,
		ProgrammableOpenFeatureProvider provider,
		Client openFeatureClient,
		AuditTelemetryHook auditHook,
		ObjectProvider<ExperimentRolloutOverrideLookup> rolloutOverrideLookupProvider,
		ObjectProvider<TenantExperimentRegistryLookup> tenantExperimentRegistryLookupProvider,
		ObjectProvider<TenantUiProfileLookup> tenantUiProfileLookupProvider
	) {
		this.properties = properties;
		this.provider = provider;
		this.openFeatureClient = openFeatureClient;
		this.auditHook = auditHook;
		this.lifecycleAuditor = new FlagLifecycleAuditor();
		this.rolloutOverrideLookupSupplier = rolloutOverrideLookupProvider == null
			? () -> ExperimentRolloutOverrideLookup.NONE
			: () -> rolloutOverrideLookupProvider.getIfAvailable(() -> ExperimentRolloutOverrideLookup.NONE);
		this.tenantExperimentRegistryLookupSupplier = tenantExperimentRegistryLookupProvider == null
			? () -> TenantExperimentRegistryLookup.NONE
			: () -> tenantExperimentRegistryLookupProvider.getIfAvailable(() -> TenantExperimentRegistryLookup.NONE);
		this.tenantUiProfileLookupSupplier = tenantUiProfileLookupProvider == null
			? () -> TenantUiProfileLookup.NONE
			: () -> tenantUiProfileLookupProvider.getIfAvailable(() -> TenantUiProfileLookup.NONE);
	}

	public FeatureFlagService(
		FeatureProperties properties,
		ProgrammableOpenFeatureProvider provider,
		Client openFeatureClient,
		AuditTelemetryHook auditHook,
		@Nullable ExperimentRolloutOverrideLookup rolloutOverrideLookup
	) {
		this(
			properties,
			provider,
			openFeatureClient,
			auditHook,
			rolloutOverrideLookup,
			TenantExperimentRegistryLookup.NONE,
			TenantUiProfileLookup.NONE
		);
	}

	public FeatureFlagService(
		FeatureProperties properties,
		ProgrammableOpenFeatureProvider provider,
		Client openFeatureClient,
		AuditTelemetryHook auditHook,
		@Nullable ExperimentRolloutOverrideLookup rolloutOverrideLookup,
		@Nullable TenantExperimentRegistryLookup tenantExperimentRegistryLookup
	) {
		this(
			properties,
			provider,
			openFeatureClient,
			auditHook,
			rolloutOverrideLookup,
			tenantExperimentRegistryLookup,
			TenantUiProfileLookup.NONE
		);
	}

	public FeatureFlagService(
		FeatureProperties properties,
		ProgrammableOpenFeatureProvider provider,
		Client openFeatureClient,
		AuditTelemetryHook auditHook,
		@Nullable ExperimentRolloutOverrideLookup rolloutOverrideLookup,
		@Nullable TenantExperimentRegistryLookup tenantExperimentRegistryLookup,
		@Nullable TenantUiProfileLookup tenantUiProfileLookup
	) {
		this.properties = properties;
		this.provider = provider;
		this.openFeatureClient = openFeatureClient;
		this.auditHook = auditHook;
		this.lifecycleAuditor = new FlagLifecycleAuditor();
		ExperimentRolloutOverrideLookup resolvedOverride = rolloutOverrideLookup == null
			? ExperimentRolloutOverrideLookup.NONE
			: rolloutOverrideLookup;
		TenantExperimentRegistryLookup resolvedRegistry = tenantExperimentRegistryLookup == null
			? TenantExperimentRegistryLookup.NONE
			: tenantExperimentRegistryLookup;
		TenantUiProfileLookup resolvedUiProfile = tenantUiProfileLookup == null
			? TenantUiProfileLookup.NONE
			: tenantUiProfileLookup;
		this.rolloutOverrideLookupSupplier = () -> resolvedOverride;
		this.tenantExperimentRegistryLookupSupplier = () -> resolvedRegistry;
		this.tenantUiProfileLookupSupplier = () -> resolvedUiProfile;
	}
	public boolean isProduction() {
		String normalizedEnvironment = properties.environment().toLowerCase(Locale.ROOT);
		return "prod".equals(normalizedEnvironment) || "production".equals(normalizedEnvironment);
	}

	public EvaluationContext buildContext(UUID tenantId, String role) {
		return buildContext(tenantId, role, null, Map.of());
	}

	public EvaluationContext buildContext(UUID tenantId, String role, Map<String, String> extraAttributes) {
		return buildContext(tenantId, role, null, extraAttributes);
	}

	public EvaluationContext buildContext(
		@Nullable UUID tenantId,
		@Nullable String role,
		@Nullable String cohortKey,
		@Nullable Map<String, String> extraAttributes
	) {
		MutableContext evaluationContext = new MutableContext();
		if (extraAttributes != null) {
			extraAttributes.forEach(evaluationContext::add);
		}
		String normalizedRole = role == null || role.isBlank() ? "ANONYMOUS" : role.trim();
		String sanitizedCohort = sanitizeCohortKey(cohortKey);
		if (sanitizedCohort != null) {
			evaluationContext.setTargetingKey("cohort:" + sanitizedCohort);
			evaluationContext.add("cohortKey", sanitizedCohort);
		} else if (tenantId != null) {
			evaluationContext.setTargetingKey(tenantId.toString());
		} else {
			evaluationContext.setTargetingKey("role:" + normalizedRole);
		}
		if (tenantId != null) {
			evaluationContext.add("tenantId", tenantId.toString());
		}
		evaluationContext.add("environment", properties.environment());
		evaluationContext.add("revision", properties.revision());
		evaluationContext.add("role", normalizedRole);
		return evaluationContext;
	}

	public static @Nullable String sanitizeCohortKey(@Nullable String rawCohortKey) {
		if (rawCohortKey == null) {
			return null;
		}
		String trimmed = rawCohortKey.trim();
		return SAFE_COHORT_PATTERN.matcher(trimmed).matches() ? trimmed : null;
	}

	public String runtimeRevision() {
		return properties.revision();
	}

	public int defaultExperimentRolloutPercentage(String experimentKey) {
		String normalizedExperimentKey = experimentKey == null ? "" : experimentKey.trim().toLowerCase(Locale.ROOT);
		Integer configuredRolloutPercentage = properties.experimentRollouts().get(normalizedExperimentKey);
		if (configuredRolloutPercentage != null) {
			return configuredRolloutPercentage;
		}
		FeatureFlagDefinition flagDefinition = provider.definitions().get(normalizedExperimentKey);
		if (flagDefinition != null && flagDefinition.defaultRule() instanceof ActivationRule.PercentageRolloutRule percentageRolloutRule) {
			return percentageRolloutRule.percentage();
		}
		return 50;
	}

	public CapabilitiesView resolveFor(UUID tenantId, String role) {
		return resolveFor(tenantId, role, null);
	}

	public CapabilitiesView resolveFor(@Nullable UUID tenantId, @Nullable String role, @Nullable String cohortKey) {
		Map<String, Boolean> resolvedFeatures = evaluateFeatureFlags(tenantId, role);
		List<String> releaseFlags = Arrays.stream(FeatureKey.values())
			.filter(featureKey -> featureKey.category() == FeatureKey.Category.RELEASE)
			.map(FeatureKey::key)
			.toList();

		EvaluationContext baseExperimentContext = buildContext(tenantId, role, cohortKey, Map.of());
		Map<String, String> experimentsByKey = evaluateBuiltinExperiments(
			tenantId,
			role,
			cohortKey,
			baseExperimentContext
		);
		appendCustomTenantExperiments(tenantId, baseExperimentContext, experimentsByKey);

		return new CapabilitiesView(
			properties.environment(),
			tenantId == null ? null : tenantId.toString(),
			role == null ? "ANONYMOUS" : role,
			resolvedFeatures,
			releaseFlags,
			properties.revision(),
			experimentsByKey
		);
	}

	private Map<String, Boolean> evaluateFeatureFlags(@Nullable UUID tenantId, @Nullable String role) {
		// Feature access flags MUST be evaluated strictly against authenticated tenant/role context (matching
		// FeatureGuardInterceptor), never influenced by an untrusted client-supplied X-Settlebook-Cohort header.
		EvaluationContext featureContext = buildContext(tenantId, role);
		Map<String, Boolean> tenantEntitlementOverrides = resolveTenantEntitlements(tenantId);
		Map<String, Boolean> resolvedFeatures = new LinkedHashMap<>();
		for (FeatureKey featureKey : FeatureKey.values()) {
			boolean baseEnabled = openFeatureClient.getBooleanValue(featureKey.key(), false, featureContext);
			boolean isAllowedByTenantProfile = !Boolean.FALSE.equals(tenantEntitlementOverrides.get(featureKey.key()));
			resolvedFeatures.put(featureKey.key(), baseEnabled && isAllowedByTenantProfile);
		}
		return resolvedFeatures;
	}

	private Map<String, String> evaluateBuiltinExperiments(
		@Nullable UUID tenantId,
		@Nullable String role,
		@Nullable String cohortKey,
		EvaluationContext baseExperimentContext
	) {
		Map<String, String> experimentsByKey = new LinkedHashMap<>();
		for (FeatureFlagDefinition flagDefinition : provider.definitions().values()) {
			if (flagDefinition.category() != FeatureKey.Category.EXPERIMENT || !flagDefinition.exposeInCapabilities()) {
				continue;
			}
			EvaluationContext experimentContext = resolveExperimentContextWithOverride(
				tenantId,
				role,
				cohortKey,
				flagDefinition.key(),
				baseExperimentContext
			);
			String assignedVariant = openFeatureClient.getStringValue(
				flagDefinition.key(),
				flagDefinition.defaultVariant(),
				experimentContext
			);
			experimentsByKey.put(flagDefinition.key(), assignedVariant);
		}
		return experimentsByKey;
	}

	private EvaluationContext resolveExperimentContextWithOverride(
		@Nullable UUID tenantId,
		@Nullable String role,
		@Nullable String cohortKey,
		String experimentKey,
		EvaluationContext baseExperimentContext
	) {
		if (tenantId == null) {
			return baseExperimentContext;
		}
		ExperimentRolloutOverrideLookup rolloutOverrideLookup = rolloutOverrideLookupSupplier.get();
		OptionalInt overrideRolloutPercentage = rolloutOverrideLookup == null
			? OptionalInt.empty()
			: rolloutOverrideLookup.findRolloutPercentage(tenantId, experimentKey);
		if (overrideRolloutPercentage.isEmpty()) {
			return baseExperimentContext;
		}
		return buildContext(
			tenantId,
			role,
			cohortKey,
			Map.of(
				ProgrammableOpenFeatureProvider.EXPERIMENT_ROLLOUT_OVERRIDE_PCT_ATTR,
				String.valueOf(overrideRolloutPercentage.getAsInt())
			)
		);
	}

	private void appendCustomTenantExperiments(
		@Nullable UUID tenantId,
		EvaluationContext baseExperimentContext,
		Map<String, String> experimentsByKey
	) {
		if (tenantId == null) {
			return;
		}
		TenantExperimentRegistryLookup registryLookup = tenantExperimentRegistryLookupSupplier.get();
		if (registryLookup == null) {
			return;
		}
		for (TenantExperimentRegistryLookup.TenantExperimentDescriptor experimentDescriptor : registryLookup.findActiveExperimentsForTenant(tenantId)) {
			if (experimentsByKey.containsKey(experimentDescriptor.experimentKey())) {
				continue;
			}
			ActivationRule.RuleDecision rolloutDecision = new ActivationRule.PercentageRolloutRule(
				experimentDescriptor.rolloutPercentage()
			).evaluate(experimentDescriptor.experimentKey(), baseExperimentContext);
			String assignedVariant = rolloutDecision.matched()
				? experimentDescriptor.treatmentVariant()
				: experimentDescriptor.controlVariant();
			experimentsByKey.put(experimentDescriptor.experimentKey(), assignedVariant);
		}
	}

	public boolean isEnabled(@NonNull FeatureKey featureKey, @Nullable UUID tenantId, @Nullable String role) {
		EvaluationContext featureContext = buildContext(tenantId, role);
		boolean baseEnabled = openFeatureClient.getBooleanValue(featureKey.key(), false, featureContext);
		if (!baseEnabled) {
			return false;
		}
		Map<String, Boolean> tenantEntitlementOverrides = resolveTenantEntitlements(tenantId);
		return !Boolean.FALSE.equals(tenantEntitlementOverrides.get(featureKey.key()));
	}

	private Map<String, Boolean> resolveTenantEntitlements(@Nullable UUID tenantId) {
		if (tenantId == null) {
			return Map.of();
		}
		TenantUiProfileLookup uiProfileLookup = tenantUiProfileLookupSupplier.get();
		if (uiProfileLookup == null) {
			return Map.of();
		}
		return uiProfileLookup.findUiProfileForTenant(tenantId)
			.map(TenantUiProfileLookup.TenantUiProfileSnapshot::featureEntitlements)
			.orElseGet(Map::of);
	}

	public FlagEvaluationDetails<Boolean> evaluateBooleanDetails(
		@NonNull String flagKey,
		@Nullable UUID tenantId,
		@Nullable String role,
		boolean defaultValue
	) {
		return openFeatureClient.getBooleanDetails(flagKey, defaultValue, buildContext(tenantId, role));
	}

	public void requireEnabled(@NonNull FeatureKey featureKey, @Nullable UUID tenantId, @Nullable String role) {
		if (!isEnabled(featureKey, tenantId, role)) {
			throw new FeatureDisabledException(featureKey);
		}
	}

	public FeatureStrategyRouter<FeatureStrategyRouter.PreviewProbePayloadStrategy> previewProbeStrategyRouter() {
		return FeatureStrategyRouter.ofString(
			openFeatureClient,
			FeatureFlagDefinition.PREVIEW_PROBE_MODE_FLAG_KEY,
			Map.of(
				"standard", new FeatureStrategyRouter.StandardPreviewProbeStrategy(),
				"detailed", new FeatureStrategyRouter.DetailedPreviewProbeStrategy()
			),
			"standard"
		);
	}

	public List<FlagLifecycleAuditor.FlagAuditViolation> auditLifecycle(LocalDate referenceDate) {
		return lifecycleAuditor.audit(provider.definitions().values(), referenceDate);
	}

	public ProgrammableOpenFeatureProvider provider() {
		return provider;
	}

	public Client openFeatureClient() {
		return openFeatureClient;
	}

	public AuditTelemetryHook auditHook() {
		return auditHook;
	}

	public String extractRole(Authentication authentication) {
		if (authentication == null || authentication.getAuthorities() == null) {
			return "ANONYMOUS";
		}
		// Spring Security 7 attaches MFA factor authorities (e.g., FACTOR_BEARER) alongside ROLE_*.
		// Always resolve explicit ROLE_* authorities first and ignore FACTOR_* metadata authorities.
		String fallback = null;
		for (GrantedAuthority authority : authentication.getAuthorities()) {
			String value = authority.getAuthority();
			if (value == null || value.isBlank()) {
				continue;
			}
			if (value.startsWith("ROLE_")) {
				return value.substring(5);
			}
			if (fallback == null && !value.startsWith("FACTOR_")) {
				fallback = value;
			}
		}
		return fallback != null ? fallback : "ANONYMOUS";
	}
}
