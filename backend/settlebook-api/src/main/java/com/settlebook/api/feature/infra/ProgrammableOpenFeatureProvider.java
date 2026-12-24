// ---
// title: settlebook-api/feature/infra/ProgrammableOpenFeatureProvider
// description: 'CNCF OpenFeature FeatureProvider와 FeatureDefinitionRegistry를 구현하는 $0/월 인프로세스 프로바이더 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] CNCF OpenFeature SDK 프로바이더 구현과 EvaluationContext/Reason 변환을 feature.infra에 격리해
//   feature.domain(ActivationRule)과 feature.application(FeatureFlagService)의 순수성을 보장한다.
// [동작] OpenFeature EvaluationContext를 순수 FeatureEvaluationInput으로 변환해 ActivationRule을 평가하고,
//   우선순위(기본 규칙 → 롤아웃 오버라이드 → 전역 오버라이드 → 역할 권한 → 테넌트 권한) 결과를 반환한다.
// [확인] OpenFeatureOopTest, FeatureFlagServiceTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 인프로세스 메모리 평가 모델이므로 다중 인스턴스 실시간 핫리로드는 외부 OpenFeature Provider로 확장한다.

package com.settlebook.api.feature.infra;

import com.settlebook.api.feature.domain.ActivationRule;
import com.settlebook.api.feature.domain.EvaluationReason;
import com.settlebook.api.feature.domain.FeatureDefinitionRegistry;
import com.settlebook.api.feature.domain.FeatureEvaluationInput;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public class ProgrammableOpenFeatureProvider implements FeatureProvider, FeatureDefinitionRegistry {

	public static final String PROVIDER_NAME = "settlebook-programmable-provider";
	public static final String EXPERIMENT_ROLLOUT_OVERRIDE_PCT_ATTR =
		FeatureDefinitionRegistry.EXPERIMENT_ROLLOUT_OVERRIDE_PCT_ATTR;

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
			FeatureFlagDefinition definition = entry.getValue();
			Integer configuredRolloutPercent = rollouts.get(normalizeKey(definition.key()));
			if (configuredRolloutPercent != null && definition.category() == FeatureKey.Category.EXPERIMENT) {
				definition = new FeatureFlagDefinition(
					definition.key(),
					definition.category(),
					definition.owner(),
					definition.expiresAt(),
					new ActivationRule.PercentageRolloutRule(configuredRolloutPercent),
					definition.enabledVariant(),
					definition.disabledVariant(),
					definition.variants(),
					definition.defaultVariant(),
					definition.description(),
					definition.exposeInCapabilities()
				);
			}
			this.definitions.put(definition.key(), definition);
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
	public String providerName() {
		return PROVIDER_NAME;
	}

	@Override
	public List<Hook> getProviderHooks() {
		return providerHooks;
	}

	@Override
	public Map<String, FeatureFlagDefinition> definitions() {
		return Collections.unmodifiableMap(definitions);
	}

	@Override
	public void registerDefinition(FeatureFlagDefinition definition) {
		Objects.requireNonNull(definition, "FeatureFlagDefinition must not be null");
		definitions.put(definition.key(), definition);
	}

	@Override
	public ProviderEvaluation<Boolean> getBooleanEvaluation(
		String key,
		Boolean defaultValue,
		EvaluationContext evaluationContext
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
		PolicyResolution resolved = evaluatePolicy(definition, evaluationContext);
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
		EvaluationContext evaluationContext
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
		PolicyResolution resolved = evaluatePolicy(definition, evaluationContext);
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
		EvaluationContext evaluationContext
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
		EvaluationContext evaluationContext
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
		EvaluationContext evaluationContext
	) {
		return ProviderEvaluation.<Value>builder()
			.value(defaultValue)
			.reason(Reason.DEFAULT.name())
			.build();
	}

	private record PolicyResolution(boolean enabled, Reason reason, String matchedRule) {
	}

	private PolicyResolution evaluatePolicy(FeatureFlagDefinition definition, EvaluationContext evaluationContext) {
		FeatureEvaluationInput domainInput = toDomainInput(evaluationContext);
		ActivationRule.RuleDecision decision = definition.defaultRule().evaluate(definition.key(), domainInput);
		PolicyResolution resolved = new PolicyResolution(
			decision.matched(), toSdkReason(decision.reason()), decision.ruleName()
		);
		resolved = applyExperimentRolloutOverride(definition, evaluationContext, domainInput, resolved);
		resolved = applyGlobalOverride(definition, resolved);
		resolved = applyRoleEntitlement(definition, evaluationContext, resolved);
		return applyTenantEntitlement(definition, evaluationContext, resolved);
	}

	private PolicyResolution applyExperimentRolloutOverride(
		FeatureFlagDefinition definition,
		EvaluationContext evaluationContext,
		FeatureEvaluationInput domainInput,
		PolicyResolution current
	) {
		if (definition.category() != FeatureKey.Category.EXPERIMENT) {
			return current;
		}
		Integer rolloutOverridePercent = contextInteger(evaluationContext, EXPERIMENT_ROLLOUT_OVERRIDE_PCT_ATTR);
		if (rolloutOverridePercent == null || rolloutOverridePercent < 0 || rolloutOverridePercent > 100) {
			return current;
		}
		ActivationRule.RuleDecision overrideDecision =
			new ActivationRule.PercentageRolloutRule(rolloutOverridePercent).evaluate(definition.key(), domainInput);
		return new PolicyResolution(
			overrideDecision.matched(),
			Reason.TARGETING_MATCH,
			"tenant_rollout_override:" + rolloutOverridePercent + "%"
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
		EvaluationContext evaluationContext,
		PolicyResolution current
	) {
		String role = contextString(evaluationContext, "role");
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
		EvaluationContext evaluationContext,
		PolicyResolution current
	) {
		String tenantId = resolveEffectiveTenantId(evaluationContext);
		if (tenantId.isEmpty()) {
			return current;
		}
		Boolean tenantOverride = lookupScoped(tenantEntitlements, tenantId, definition.key());
		if (tenantOverride == null) {
			return current;
		}
		return new PolicyResolution(tenantOverride, Reason.TARGETING_MATCH, "tenant_entitlement:" + tenantId);
	}

	private static FeatureEvaluationInput toDomainInput(EvaluationContext evaluationContext) {
		if (evaluationContext == null) {
			return FeatureEvaluationInput.EMPTY;
		}
		Map<String, String> attributes = new LinkedHashMap<>();
		for (String attributeKey : evaluationContext.keySet()) {
			Value value = evaluationContext.getValue(attributeKey);
			if (value == null || value.isNull()) {
				continue;
			}
			attributes.put(attributeKey, value.isString() ? value.asString() : String.valueOf(value.asObject()));
		}
		return FeatureEvaluationInput.of(evaluationContext.getTargetingKey(), attributes);
	}

	private static Reason toSdkReason(EvaluationReason domainReason) {
		return Reason.valueOf(domainReason.name());
	}

	private static String resolveEffectiveTenantId(EvaluationContext evaluationContext) {
		String tenantId = contextString(evaluationContext, "tenantId");
		if (!tenantId.isEmpty() || evaluationContext == null || evaluationContext.getTargetingKey() == null) {
			return tenantId;
		}
		String rawTarget = evaluationContext.getTargetingKey().trim();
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

	private static String contextString(EvaluationContext evaluationContext, String key) {
		if (evaluationContext == null) {
			return "";
		}
		Value value = evaluationContext.getValue(key);
		if (value == null || value.isNull()) {
			return "";
		}
		return value.isString() ? value.asString().trim() : String.valueOf(value.asObject()).trim();
	}

	private static Integer contextInteger(EvaluationContext evaluationContext, String key) {
		if (evaluationContext == null) {
			return null;
		}
		Value value = evaluationContext.getValue(key);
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
		Map<String, Boolean> result = new ConcurrentHashMap<>();
		for (Map.Entry<String, Boolean> entry : source.entrySet()) {
			if (entry.getKey() != null && entry.getValue() != null) {
				result.put(normalizeKey(entry.getKey()), entry.getValue());
			}
		}
		return Collections.unmodifiableMap(result);
	}

	private static Map<String, Map<String, Boolean>> normalizeNestedMap(Map<String, Map<String, Boolean>> source) {
		if (source == null || source.isEmpty()) {
			return Map.of();
		}
		Map<String, Map<String, Boolean>> result = new ConcurrentHashMap<>();
		for (Map.Entry<String, Map<String, Boolean>> entry : source.entrySet()) {
			if (entry.getKey() != null && entry.getValue() != null) {
				result.put(entry.getKey().trim(), normalizeBooleanMap(entry.getValue()));
			}
		}
		return Collections.unmodifiableMap(result);
	}
}
