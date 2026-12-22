// ---
// title: settlebook-api/feature/FeatureFlagService
// description: 'CNCF OpenFeature 표준 Client · ProgrammableOpenFeatureProvider · 전략 라우터로 기능 권한을 평가하는 서비스'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-22'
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
		String env = properties.environment().toLowerCase(Locale.ROOT);
		return "prod".equals(env) || "production".equals(env);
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
		MutableContext ctx = new MutableContext();
		if (extraAttributes != null) {
			extraAttributes.forEach(ctx::add);
		}
		String normalizedRole = role == null || role.isBlank() ? "ANONYMOUS" : role.trim();
		String sanitizedCohort = sanitizeCohortKey(cohortKey);
		if (sanitizedCohort != null) {
			ctx.setTargetingKey("cohort:" + sanitizedCohort);
			ctx.add("cohortKey", sanitizedCohort);
		} else if (tenantId != null) {
			ctx.setTargetingKey(tenantId.toString());
		} else {
			ctx.setTargetingKey("role:" + normalizedRole);
		}
		if (tenantId != null) {
			ctx.add("tenantId", tenantId.toString());
		}
		ctx.add("environment", properties.environment());
		ctx.add("revision", properties.revision());
		ctx.add("role", normalizedRole);
		return ctx;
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
		String normalized = experimentKey == null ? "" : experimentKey.trim().toLowerCase(Locale.ROOT);
		Integer configured = properties.experimentRollouts().get(normalized);
		if (configured != null) {
			return configured;
		}
		FeatureFlagDefinition def = provider.definitions().get(normalized);
		if (def != null && def.defaultRule() instanceof ActivationRule.PercentageRolloutRule pctRule) {
			return pctRule.percentage();
		}
		return 50;
	}

	public CapabilitiesView resolveFor(UUID tenantId, String role) {
		return resolveFor(tenantId, role, null);
	}

	public CapabilitiesView resolveFor(@Nullable UUID tenantId, @Nullable String role, @Nullable String cohortKey) {
		// Feature access flags MUST be evaluated strictly against authenticated tenant/role context (matching
		// FeatureGuardInterceptor), never influenced by an untrusted client-supplied X-Settlebook-Cohort header.
		EvaluationContext featureContext = buildContext(tenantId, role);
		Map<String, Boolean> tenantEntitlementOverrides = resolveTenantEntitlements(tenantId);
		Map<String, Boolean> resolved = new LinkedHashMap<>();
		for (FeatureKey item : FeatureKey.values()) {
			boolean baseEnabled = openFeatureClient.getBooleanValue(item.key(), false, featureContext);
			boolean allowedByTenantProfile = !Boolean.FALSE.equals(tenantEntitlementOverrides.get(item.key()));
			resolved.put(item.key(), baseEnabled && allowedByTenantProfile);
		}

		List<String> releaseFlags = Arrays.stream(FeatureKey.values())
			.filter(item -> item.category() == FeatureKey.Category.RELEASE)
			.map(FeatureKey::key)
			.toList();

		EvaluationContext experimentCtx = buildContext(tenantId, role, cohortKey, Map.of());
		Map<String, String> experiments = new LinkedHashMap<>();
		for (FeatureFlagDefinition def : provider.definitions().values()) {
			if (def.category() == FeatureKey.Category.EXPERIMENT && def.exposeInCapabilities()) {
				EvaluationContext perExperimentCtx = experimentCtx;
				if (tenantId != null) {
					ExperimentRolloutOverrideLookup lookup = rolloutOverrideLookupSupplier.get();
					OptionalInt overridePct = lookup == null
						? OptionalInt.empty()
						: lookup.findRolloutPercentage(tenantId, def.key());
					if (overridePct.isPresent()) {
						perExperimentCtx = buildContext(
							tenantId,
							role,
							cohortKey,
							Map.of(
								ProgrammableOpenFeatureProvider.EXPERIMENT_ROLLOUT_OVERRIDE_PCT_ATTR,
								String.valueOf(overridePct.getAsInt())
							)
						);
					}
				}
				String variant = openFeatureClient.getStringValue(def.key(), def.defaultVariant(), perExperimentCtx);
				experiments.put(def.key(), variant);
			}
		}

		if (tenantId != null) {
			TenantExperimentRegistryLookup registryLookup = tenantExperimentRegistryLookupSupplier.get();
			List<TenantExperimentRegistryLookup.TenantExperimentDescriptor> customExperiments = registryLookup == null
				? List.of()
				: registryLookup.findActiveExperimentsForTenant(tenantId);
			for (TenantExperimentRegistryLookup.TenantExperimentDescriptor desc : customExperiments) {
				if (experiments.containsKey(desc.experimentKey())) {
					continue;
				}
				ActivationRule.RuleDecision decision = new ActivationRule.PercentageRolloutRule(desc.rolloutPercentage())
					.evaluate(desc.experimentKey(), experimentCtx);
				experiments.put(
					desc.experimentKey(),
					decision.matched() ? desc.treatmentVariant() : desc.controlVariant()
				);
			}
		}

		return new CapabilitiesView(
			properties.environment(),
			tenantId == null ? null : tenantId.toString(),
			role == null ? "ANONYMOUS" : role,
			resolved,
			releaseFlags,
			properties.revision(),
			experiments
		);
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
