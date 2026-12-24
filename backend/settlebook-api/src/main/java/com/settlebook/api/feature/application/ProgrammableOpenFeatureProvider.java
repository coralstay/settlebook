// ---
// title: settlebook-api/feature/application/ProgrammableOpenFeatureProvider
// description: 'CNCF OpenFeature FeatureProvider를 구현하는 $0/월 인프로세스 객체지향 규칙 평가 프로바이더'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 유료 외부 SaaS 의존 없이 CNCF OpenFeature 표준 프로바이더 계약을 준수하면서
//   합성 ActivationRule · 전역 오버라이드 · 역할 권한 · 테넌트 권한을 결정론적 우선순위로 평가해야 한다.
//   향후 Unleash·flagd 등으로 이전 시 이 프로바이더 Bean 1개만 교체하면 비즈니스 코드는 무변경이다.
// [동작] FeatureProvider의 boolean/string/integer/double/object 평가를 구현하고,
//   우선순위(정의 기본 규칙 → overrides → roleEntitlements → tenantEntitlements) 결과와
//   ImmutableMetadata·Reason·AuditTelemetryHook을 OpenFeature 표준 형식으로 반환한다.
// [확인] OpenFeatureOopTest, FeatureFlagServiceTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 인프로세스 메모리 평가 모델이므로 다중 인스턴스 실시간 핫리로드는 외부 OpenFeature Provider로 확장한다.

package com.settlebook.api.feature.application;

import com.settlebook.api.feature.infra.AuditTelemetryHook;
import com.settlebook.api.feature.infra.FeatureProperties;
import com.settlebook.api.feature.domain.ActivationRule;
import com.settlebook.api.feature.domain.FeatureFlagDefinition;
import com.settlebook.api.feature.domain.FeatureKey;
import dev.openfeature.sdk.ErrorCode;
import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.Hook;
import dev.openfeature.sdk.ImmutableMetadata;
import dev.openfeature.sdk.Metadata;
import dev.openfeature.sdk.ProviderEvaluation;
import dev.openfeature.sdk.Reason;
import dev.openfeature.sdk.Value;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public class ProgrammableOpenFeatureProvider implements FeatureProvider {

	public static final String PROVIDER_NAME = "settlebook-programmable-provider";
	public static final String EXPERIMENT_ROLLOUT_OVERRIDE_PCT_ATTR = "experimentRolloutOverridePct";

	private final Map<String, FeatureFlagDefinition> definitions = new ConcurrentHashMap<>();
	private final Map<String, Boolean> globalOverrides;
	private final Map<String, Map<String, Boolean>> roleEntitlements;
	private final Map<String, Map<String, Boolean>> tenantEntitlements;
	private final List<Hook> providerHooks;

	public ProgrammableOpenFeatureProvider(
		FeatureProperties properties,
		AuditTelemetryHook auditHook
	) {
		this(FeatureFlagDefinition.defaultCatalog(), properties, auditHook);
	}

	public ProgrammableOpenFeatureProvider(
		Map<String, FeatureFlagDefinition> initialDefinitions,
		FeatureProperties properties,
		AuditTelemetryHook auditHook
	) {
		Objects.requireNonNull(properties, "FeatureProperties must not be null");
		Map<String, FeatureFlagDefinition> seed = initialDefinitions == null
			? FeatureFlagDefinition.defaultCatalog()
			: initialDefinitions;
		Map<String, Integer> rollouts = properties.experimentRollouts();
		for (Map.Entry<String, FeatureFlagDefinition> entry : seed.entrySet()) {
			FeatureFlagDefinition def = entry.getValue();
			Integer configuredPct = rollouts.get(normalizeKey(def.key()));
			if (configuredPct != null && def.category() == FeatureKey.Category.EXPERIMENT) {
				def = new FeatureFlagDefinition(
					def.key(),
					def.category(),
					def.owner(),
					def.expiresAt(),
					new ActivationRule.PercentageRolloutRule(configuredPct),
					def.enabledVariant(),
					def.disabledVariant(),
					def.variants(),
					def.defaultVariant(),
					def.description(),
					def.exposeInCapabilities()
				);
			}
			this.definitions.put(def.key(), def);
		}
		this.globalOverrides = normalizeBooleanMap(properties.overrides());
		this.roleEntitlements = normalizeNestedMap(properties.roleEntitlements());
		this.tenantEntitlements = normalizeNestedMap(properties.tenantEntitlements());
		this.providerHooks = auditHook == null ? List.of() : List.of(auditHook);
	}

	@Override
	public Metadata getMetadata() {
		return () -> PROVIDER_NAME;
	}

	@Override
	public List<Hook> getProviderHooks() {
		return providerHooks;
	}

	public Map<String, FeatureFlagDefinition> definitions() {
		return Collections.unmodifiableMap(definitions);
	}

	public void registerDefinition(FeatureFlagDefinition definition) {
		Objects.requireNonNull(definition, "FeatureFlagDefinition must not be null");
		definitions.put(definition.key(), definition);
	}

	@Override
	public ProviderEvaluation<Boolean> getBooleanEvaluation(
		String key,
		Boolean defaultValue,
		EvaluationContext ctx
	) {
		FeatureFlagDefinition definition = definitions.get(normalizeKey(key));
		if (definition == null) {
			return ProviderEvaluation.<Boolean>builder()
				.value(Boolean.TRUE.equals(defaultValue))
				.reason(Reason.ERROR.name())
				.errorCode(ErrorCode.FLAG_NOT_FOUND)
				.errorMessage("Unregistered feature flag key: " + key)
				.build();
		}
		PolicyResolution resolved = evaluatePolicy(definition, ctx);
		String variant = resolved.enabled() ? definition.enabledVariant() : definition.disabledVariant();
		return ProviderEvaluation.<Boolean>builder()
			.value(resolved.enabled())
			.variant(variant)
			.reason(resolved.reason().name())
			.flagMetadata(buildMetadata(definition, resolved.matchedRule()))
			.build();
	}

	@Override
	public ProviderEvaluation<String> getStringEvaluation(
		String key,
		String defaultValue,
		EvaluationContext ctx
	) {
		FeatureFlagDefinition definition = definitions.get(normalizeKey(key));
		if (definition == null) {
			return ProviderEvaluation.<String>builder()
				.value(defaultValue)
				.reason(Reason.ERROR.name())
				.errorCode(ErrorCode.FLAG_NOT_FOUND)
				.errorMessage("Unregistered string feature flag key: " + key)
				.build();
		}
		PolicyResolution resolved = evaluatePolicy(definition, ctx);
		String variantKey = resolved.enabled() ? definition.enabledVariant() : definition.disabledVariant();
		String mapped = definition.variants().getOrDefault(variantKey, variantKey);
		return ProviderEvaluation.<String>builder()
			.value(mapped)
			.variant(variantKey)
			.reason(resolved.reason().name())
			.flagMetadata(buildMetadata(definition, resolved.matchedRule()))
			.build();
	}

	@Override
	public ProviderEvaluation<Integer> getIntegerEvaluation(
		String key,
		Integer defaultValue,
		EvaluationContext ctx
	) {
		return ProviderEvaluation.<Integer>builder()
			.value(defaultValue)
			.reason(Reason.DEFAULT.name())
			.build();
	}

	@Override
	public ProviderEvaluation<Double> getDoubleEvaluation(
		String key,
		Double defaultValue,
		EvaluationContext ctx
	) {
		return ProviderEvaluation.<Double>builder()
			.value(defaultValue)
			.reason(Reason.DEFAULT.name())
			.build();
	}

	@Override
	public ProviderEvaluation<Value> getObjectEvaluation(
		String key,
		Value defaultValue,
		EvaluationContext ctx
	) {
		return ProviderEvaluation.<Value>builder()
			.value(defaultValue)
			.reason(Reason.DEFAULT.name())
			.build();
	}

	private record PolicyResolution(boolean enabled, Reason reason, String matchedRule) {
	}

	private PolicyResolution evaluatePolicy(FeatureFlagDefinition definition, EvaluationContext ctx) {
		ActivationRule.RuleDecision decision = definition.defaultRule().evaluate(definition.key(), ctx);
		PolicyResolution resolved = new PolicyResolution(decision.matched(), decision.reason(), decision.ruleName());
		resolved = applyExperimentRolloutOverride(definition, ctx, resolved);
		resolved = applyGlobalOverride(definition, resolved);
		resolved = applyRoleEntitlement(definition, ctx, resolved);
		return applyTenantEntitlement(definition, ctx, resolved);
	}

	private PolicyResolution applyExperimentRolloutOverride(
		FeatureFlagDefinition definition,
		EvaluationContext ctx,
		PolicyResolution current
	) {
		if (definition.category() != FeatureKey.Category.EXPERIMENT) {
			return current;
		}
		Integer rolloutOverridePct = contextInteger(ctx, EXPERIMENT_ROLLOUT_OVERRIDE_PCT_ATTR);
		if (rolloutOverridePct == null || rolloutOverridePct < 0 || rolloutOverridePct > 100) {
			return current;
		}
		ActivationRule.RuleDecision overrideDecision =
			new ActivationRule.PercentageRolloutRule(rolloutOverridePct).evaluate(definition.key(), ctx);
		return new PolicyResolution(
			overrideDecision.matched(),
			Reason.TARGETING_MATCH,
			"tenant_rollout_override:" + rolloutOverridePct + "%"
		);
	}

	private PolicyResolution applyGlobalOverride(FeatureFlagDefinition definition, PolicyResolution current) {
		Boolean globalOverride = globalOverrides.get(definition.key());
		if (globalOverride == null) {
			return current;
		}
		return new PolicyResolution(globalOverride, Reason.STATIC, "global_override");
	}

	private PolicyResolution applyRoleEntitlement(
		FeatureFlagDefinition definition,
		EvaluationContext ctx,
		PolicyResolution current
	) {
		String role = contextString(ctx, "role");
		if (role.isEmpty()) {
			return current;
		}
		Boolean roleOverride = lookupScoped(roleEntitlements, role, definition.key());
		if (roleOverride == null) {
			return current;
		}
		return new PolicyResolution(roleOverride, Reason.TARGETING_MATCH, "role_entitlement:" + role);
	}

	private PolicyResolution applyTenantEntitlement(
		FeatureFlagDefinition definition,
		EvaluationContext ctx,
		PolicyResolution current
	) {
		String tenantId = resolveEffectiveTenantId(ctx);
		if (tenantId.isEmpty()) {
			return current;
		}
		Boolean tenantOverride = lookupScoped(tenantEntitlements, tenantId, definition.key());
		if (tenantOverride == null) {
			return current;
		}
		return new PolicyResolution(tenantOverride, Reason.TARGETING_MATCH, "tenant_entitlement:" + tenantId);
	}

	private static String resolveEffectiveTenantId(EvaluationContext ctx) {
		String tenantId = contextString(ctx, "tenantId");
		if (!tenantId.isEmpty() || ctx == null || ctx.getTargetingKey() == null) {
			return tenantId;
		}
		String rawTarget = ctx.getTargetingKey().trim();
		// Never allow client-supplied cohort/role targeting keys to spoof tenantEntitlements
		if (rawTarget.startsWith("cohort:") || rawTarget.startsWith("role:")) {
			return "";
		}
		return rawTarget;
	}

	private static ImmutableMetadata buildMetadata(FeatureFlagDefinition definition, String matchedRule) {
		ImmutableMetadata.ImmutableMetadataBuilder builder = ImmutableMetadata.builder()
			.addString("owner", definition.owner())
			.addString("category", definition.category().name())
			.addString("matched_rule", matchedRule);
		if (definition.expiresAt() != null) {
			builder.addString("expires_at", definition.expiresAt().toString());
		}
		return builder.build();
	}

	private static String contextString(EvaluationContext ctx, String key) {
		if (ctx == null) {
			return "";
		}
		Value value = ctx.getValue(key);
		if (value == null || value.isNull()) {
			return "";
		}
		return value.isString() ? value.asString().trim() : String.valueOf(value.asObject()).trim();
	}

	private static Integer contextInteger(EvaluationContext ctx, String key) {
		if (ctx == null) {
			return null;
		}
		Value value = ctx.getValue(key);
		if (value == null || value.isNull()) {
			return null;
		}
		if (value.isNumber()) {
			return value.asInteger();
		}
		if (value.isString()) {
			try {
				return Integer.valueOf(value.asString().trim());
			} catch (NumberFormatException ignored) {
				return null;
			}
		}
		return null;
	}

	private static Boolean lookupScoped(Map<String, Map<String, Boolean>> scopedMap, String scopeKey, String flagKey) {
		Map<String, Boolean> inner = scopedMap.get(scopeKey);
		if (inner == null) {
			return null;
		}
		return inner.get(flagKey);
	}

	private static String normalizeKey(String rawKey) {
		return rawKey == null ? "" : rawKey.trim().toLowerCase(Locale.ROOT);
	}

	private static Map<String, Boolean> normalizeBooleanMap(Map<String, Boolean> source) {
		if (source == null || source.isEmpty()) {
			return Map.of();
		}
		Map<String, Boolean> out = new ConcurrentHashMap<>();
		for (Map.Entry<String, Boolean> entry : source.entrySet()) {
			if (entry.getKey() != null && entry.getValue() != null) {
				out.put(normalizeKey(entry.getKey()), entry.getValue());
			}
		}
		return Collections.unmodifiableMap(out);
	}

	private static Map<String, Map<String, Boolean>> normalizeNestedMap(Map<String, Map<String, Boolean>> source) {
		if (source == null || source.isEmpty()) {
			return Map.of();
		}
		Map<String, Map<String, Boolean>> out = new ConcurrentHashMap<>();
		for (Map.Entry<String, Map<String, Boolean>> entry : source.entrySet()) {
			if (entry.getKey() != null && entry.getValue() != null) {
				out.put(entry.getKey().trim(), normalizeBooleanMap(entry.getValue()));
			}
		}
		return Collections.unmodifiableMap(out);
	}
}
