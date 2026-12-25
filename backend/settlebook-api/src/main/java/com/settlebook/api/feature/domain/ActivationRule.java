// ---
// title: settlebook-api/feature/domain/ActivationRule
// description: '순수 도메인 FeatureEvaluationInput 위에서 합성 가능한 Java 25 sealed 객체지향 활성화 규칙 계층'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] 환경·역할·테넌트·점진적 비율 조건이 결합될 때 외부 OpenFeature SDK 타입 없이 불변 규칙 객체와
//   불 대수 합성자(and/or/negate)로 정책을 선언해 도메인 순수성과 테스트 용이성을 높인다.
// [동작] Java 25 sealed interface ActivationRule과 Always/Never/Environment/Role/TenantAllowlist/
//   PercentageRollout(SHA-256 단조 버킷팅)/AttributeEquals/And/Or/Not 레코드 구현체를 제공한다.
// [확인] OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] OpenFeature SDK EvaluationContext/Reason 변환은 feature.infra.ProgrammableOpenFeatureProvider가 담당한다.

package com.settlebook.api.feature.domain;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public sealed interface ActivationRule permits
	ActivationRule.AlwaysRule,
	ActivationRule.NeverRule,
	ActivationRule.EnvironmentRule,
	ActivationRule.RoleRule,
	ActivationRule.TenantAllowlistRule,
	ActivationRule.PercentageRolloutRule,
	ActivationRule.AttributeEqualsRule,
	ActivationRule.AndRule,
	ActivationRule.OrRule,
	ActivationRule.NotRule {

	record RuleDecision(boolean matched, EvaluationReason reason, String ruleName) {
	}

	RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput);

	default ActivationRule and(ActivationRule other) {
		return new AndRule(this, Objects.requireNonNull(other, "other rule must not be null"));
	}

	default ActivationRule or(ActivationRule other) {
		return new OrRule(this, Objects.requireNonNull(other, "other rule must not be null"));
	}

	default ActivationRule negate() {
		return new NotRule(this);
	}

	static ActivationRule always() {
		return new AlwaysRule();
	}

	static ActivationRule never() {
		return new NeverRule();
	}

	static EnvironmentRule productionEnvironment() {
		return EnvironmentRule.of("prod", "production");
	}

	static ActivationRule nonProductionEnvironment() {
		return productionEnvironment().negate();
	}

	static int computeRolloutBucket(String flagKey, String targetingKey) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest((flagKey + ":" + targetingKey).getBytes(StandardCharsets.UTF_8));
			long unsignedPrefix = ByteBuffer.wrap(hash, 0, Long.BYTES).getLong();
			return (int) Long.remainderUnsigned(unsignedPrefix, 100L);
		} catch (NoSuchAlgorithmException digestException) {
			throw new IllegalStateException("SHA-256 algorithm unavailable in JVM", digestException);
		}
	}

	private static String attributeString(FeatureEvaluationInput evaluationInput, String attributeName) {
		return evaluationInput == null ? "" : evaluationInput.attributeString(attributeName);
	}

	record AlwaysRule() implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			return new RuleDecision(true, EvaluationReason.STATIC, "always");
		}
	}

	record NeverRule() implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			return new RuleDecision(false, EvaluationReason.STATIC, "never");
		}
	}

	record EnvironmentRule(Set<String> allowedEnvironments) implements ActivationRule {
		public EnvironmentRule {
			allowedEnvironments = allowedEnvironments == null
				? Set.of()
				: allowedEnvironments.stream()
					.filter(Objects::nonNull)
					.map(item -> item.trim().toLowerCase(Locale.ROOT))
					.filter(item -> !item.isBlank())
					.collect(Collectors.toUnmodifiableSet());
		}

		public static EnvironmentRule of(String... environments) {
			return new EnvironmentRule(Set.of(environments));
		}

		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			String environment = attributeString(evaluationInput, "environment").trim().toLowerCase(Locale.ROOT);
			boolean matched = allowedEnvironments.contains(environment);
			return new RuleDecision(
				matched,
				matched ? EvaluationReason.TARGETING_MATCH : EvaluationReason.DEFAULT,
				"environment(" + String.join(",", allowedEnvironments.stream().sorted().toList()) + ")"
			);
		}
	}

	record RoleRule(Set<String> allowedRoles) implements ActivationRule {
		public RoleRule {
			allowedRoles = allowedRoles == null
				? Set.of()
				: allowedRoles.stream()
					.filter(Objects::nonNull)
					.map(item -> item.trim().toUpperCase(Locale.ROOT))
					.filter(item -> !item.isBlank())
					.collect(Collectors.toUnmodifiableSet());
		}

		public static RoleRule of(String... roles) {
			return new RoleRule(Set.of(roles));
		}

		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			String role = attributeString(evaluationInput, "role").trim().toUpperCase(Locale.ROOT);
			boolean matched = allowedRoles.contains(role);
			return new RuleDecision(
				matched,
				matched ? EvaluationReason.TARGETING_MATCH : EvaluationReason.DEFAULT,
				"role(" + String.join(",", allowedRoles.stream().sorted().toList()) + ")"
			);
		}
	}

	record TenantAllowlistRule(Set<String> allowedTenants) implements ActivationRule {
		public TenantAllowlistRule {
			allowedTenants = allowedTenants == null
				? Set.of()
				: allowedTenants.stream()
					.filter(Objects::nonNull)
					.map(String::trim)
					.filter(item -> !item.isBlank())
					.collect(Collectors.toUnmodifiableSet());
		}

		public static TenantAllowlistRule of(Collection<String> tenantIds) {
			return new TenantAllowlistRule(Set.copyOf(tenantIds));
		}

		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			String tenantId = resolveTenantId(evaluationInput);
			boolean matched = !tenantId.isEmpty() && allowedTenants.contains(tenantId);
			return new RuleDecision(
				matched,
				matched ? EvaluationReason.TARGETING_MATCH : EvaluationReason.DEFAULT,
				"tenant_allowlist"
			);
		}

		private static String resolveTenantId(FeatureEvaluationInput evaluationInput) {
			String tenantId = attributeString(evaluationInput, "tenantId").trim();
			if (!tenantId.isEmpty() || evaluationInput == null || evaluationInput.targetingKey() == null) {
				return tenantId;
			}
			String fallbackKey = evaluationInput.targetingKey().trim();
			if (fallbackKey.startsWith("cohort:") || fallbackKey.startsWith("role:")) {
				return "";
			}
			return fallbackKey;
		}
	}

	record PercentageRolloutRule(int percentage) implements ActivationRule {
		public PercentageRolloutRule {
			if (percentage < 0 || percentage > 100) {
				throw new IllegalArgumentException("percentage must be in 0..100: " + percentage);
			}
		}

		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			if (percentage == 0) {
				return new RuleDecision(false, EvaluationReason.SPLIT, "percentage(0%)");
			}
			if (percentage == 100) {
				return new RuleDecision(true, EvaluationReason.SPLIT, "percentage(100%)");
			}
			String targetingKey = evaluationInput == null || evaluationInput.targetingKey() == null
				? attributeString(evaluationInput, "tenantId")
				: evaluationInput.targetingKey();
			String trimmed = targetingKey.trim();
			if (trimmed.isEmpty()) {
				return new RuleDecision(false, EvaluationReason.DEFAULT, "percentage(" + percentage + "%:no-key)");
			}
			int bucket = computeRolloutBucket(flagKey, trimmed);
			return new RuleDecision(
				bucket < percentage,
				EvaluationReason.SPLIT,
				"percentage(" + percentage + "%:bucket=" + bucket + ")"
			);
		}
	}

	record AttributeEqualsRule(String attribute, Set<String> allowedValues) implements ActivationRule {
		public AttributeEqualsRule {
			Objects.requireNonNull(attribute, "attribute must not be null");
			allowedValues = allowedValues == null ? Set.of() : Set.copyOf(allowedValues);
		}

		public static AttributeEqualsRule of(String attribute, String... values) {
			return new AttributeEqualsRule(attribute, Set.of(values));
		}

		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			String actual = attributeString(evaluationInput, attribute);
			boolean matched = !actual.isEmpty() && allowedValues.contains(actual);
			return new RuleDecision(
				matched,
				matched ? EvaluationReason.TARGETING_MATCH : EvaluationReason.DEFAULT,
				"attr(" + attribute + ")"
			);
		}
	}

	record AndRule(ActivationRule left, ActivationRule right) implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			RuleDecision leftDecision = left.evaluate(flagKey, evaluationInput);
			if (!leftDecision.matched()) {
				return new RuleDecision(false, leftDecision.reason(), "(" + leftDecision.ruleName() + " AND ...)");
			}
			RuleDecision rightDecision = right.evaluate(flagKey, evaluationInput);
			EvaluationReason combinedReason =
				(leftDecision.reason() == EvaluationReason.SPLIT || rightDecision.reason() == EvaluationReason.SPLIT)
					? EvaluationReason.SPLIT
					: rightDecision.reason();
			return new RuleDecision(
				rightDecision.matched(),
				combinedReason,
				"(" + leftDecision.ruleName() + " AND " + rightDecision.ruleName() + ")"
			);
		}
	}

	record OrRule(ActivationRule left, ActivationRule right) implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			RuleDecision leftDecision = left.evaluate(flagKey, evaluationInput);
			if (leftDecision.matched()) {
				return new RuleDecision(true, leftDecision.reason(), "(" + leftDecision.ruleName() + " OR ...)");
			}
			RuleDecision rightDecision = right.evaluate(flagKey, evaluationInput);
			return new RuleDecision(
				rightDecision.matched(),
				rightDecision.reason(),
				"(" + leftDecision.ruleName() + " OR " + rightDecision.ruleName() + ")"
			);
		}
	}

	record NotRule(ActivationRule inner) implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, FeatureEvaluationInput evaluationInput) {
			RuleDecision innerDecision = inner.evaluate(flagKey, evaluationInput);
			boolean matched = !innerDecision.matched();
			EvaluationReason reason = innerDecision.reason() == EvaluationReason.STATIC
				? EvaluationReason.STATIC
				: (matched ? EvaluationReason.TARGETING_MATCH : EvaluationReason.DEFAULT);
			return new RuleDecision(matched, reason, "NOT(" + innerDecision.ruleName() + ")");
		}
	}
}
