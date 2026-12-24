// ---
// title: settlebook-api/feature/domain/ActivationRule
// description: 'CNCF OpenFeature EvaluationContext 위에서 합성 가능한 Java 25 sealed 객체지향 활성화 규칙 계층'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 환경·역할·테넌트·점진적 비율 조건이 결합될 때 절차적 if 분기 대신 불변 규칙 객체와
//   불 대수 합성자(and/or/negate)로 정책을 선언하면 테스트 용이성과 확장성이 크게 높아진다.
// [동작] Java 25 sealed interface ActivationRule과 Always/Never/Environment/Role/TenantAllowlist/
//   PercentageRollout(SHA-256 단조 버킷팅)/AttributeEquals/And/Or/Not 레코드 구현체를 제공한다.
// [확인] OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 시간 창(TimeWindow)이나 외부 실시간 저장소 기반 동적 세그먼트 규칙은 추후 permits에 추가 확장한다.

package com.settlebook.api.feature.domain;

import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.Reason;
import dev.openfeature.sdk.Value;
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

	record RuleDecision(boolean matched, Reason reason, String ruleName) {
	}

	RuleDecision evaluate(String flagKey, EvaluationContext context);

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
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 algorithm unavailable in JVM", ex);
		}
	}

	private static String attributeString(EvaluationContext context, String attribute) {
		if (context == null) {
			return "";
		}
		Value value = context.getValue(attribute);
		if (value == null || value.isNull()) {
			return "";
		}
		if (value.isString()) {
			return value.asString();
		}
		return String.valueOf(value.asObject());
	}

	record AlwaysRule() implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			return new RuleDecision(true, Reason.STATIC, "always");
		}
	}

	record NeverRule() implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			return new RuleDecision(false, Reason.STATIC, "never");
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
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			String env = attributeString(context, "environment").trim().toLowerCase(Locale.ROOT);
			boolean matched = allowedEnvironments.contains(env);
			return new RuleDecision(
				matched,
				matched ? Reason.TARGETING_MATCH : Reason.DEFAULT,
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
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			String role = attributeString(context, "role").trim().toUpperCase(Locale.ROOT);
			boolean matched = allowedRoles.contains(role);
			return new RuleDecision(
				matched,
				matched ? Reason.TARGETING_MATCH : Reason.DEFAULT,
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
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			String tenantId = resolveTenantId(context);
			boolean matched = !tenantId.isEmpty() && allowedTenants.contains(tenantId);
			return new RuleDecision(
				matched,
				matched ? Reason.TARGETING_MATCH : Reason.DEFAULT,
				"tenant_allowlist"
			);
		}

		private static String resolveTenantId(EvaluationContext context) {
			String tenantId = attributeString(context, "tenantId").trim();
			if (!tenantId.isEmpty() || context == null || context.getTargetingKey() == null) {
				return tenantId;
			}
			String fallbackKey = context.getTargetingKey().trim();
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
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			if (percentage == 0) {
				return new RuleDecision(false, Reason.SPLIT, "percentage(0%)");
			}
			if (percentage == 100) {
				return new RuleDecision(true, Reason.SPLIT, "percentage(100%)");
			}
			String targetingKey = context == null || context.getTargetingKey() == null
				? attributeString(context, "tenantId")
				: context.getTargetingKey();
			String trimmed = targetingKey.trim();
			if (trimmed.isEmpty()) {
				return new RuleDecision(false, Reason.DEFAULT, "percentage(" + percentage + "%:no-key)");
			}
			int bucket = computeRolloutBucket(flagKey, trimmed);
			return new RuleDecision(
				bucket < percentage,
				Reason.SPLIT,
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
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			String actual = attributeString(context, attribute);
			boolean matched = !actual.isEmpty() && allowedValues.contains(actual);
			return new RuleDecision(
				matched,
				matched ? Reason.TARGETING_MATCH : Reason.DEFAULT,
				"attr(" + attribute + ")"
			);
		}
	}

	record AndRule(ActivationRule left, ActivationRule right) implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			RuleDecision leftRes = left.evaluate(flagKey, context);
			if (!leftRes.matched()) {
				return new RuleDecision(false, leftRes.reason(), "(" + leftRes.ruleName() + " AND ...)");
			}
			RuleDecision rightRes = right.evaluate(flagKey, context);
			Reason combinedReason = (leftRes.reason() == Reason.SPLIT || rightRes.reason() == Reason.SPLIT)
				? Reason.SPLIT
				: rightRes.reason();
			return new RuleDecision(
				rightRes.matched(),
				combinedReason,
				"(" + leftRes.ruleName() + " AND " + rightRes.ruleName() + ")"
			);
		}
	}

	record OrRule(ActivationRule left, ActivationRule right) implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			RuleDecision leftRes = left.evaluate(flagKey, context);
			if (leftRes.matched()) {
				return new RuleDecision(true, leftRes.reason(), "(" + leftRes.ruleName() + " OR ...)");
			}
			RuleDecision rightRes = right.evaluate(flagKey, context);
			return new RuleDecision(
				rightRes.matched(),
				rightRes.reason(),
				"(" + leftRes.ruleName() + " OR " + rightRes.ruleName() + ")"
			);
		}
	}

	record NotRule(ActivationRule inner) implements ActivationRule {
		@Override
		public RuleDecision evaluate(String flagKey, EvaluationContext context) {
			RuleDecision res = inner.evaluate(flagKey, context);
			boolean matched = !res.matched();
			Reason reason = res.reason() == Reason.STATIC
				? Reason.STATIC
				: (matched ? Reason.TARGETING_MATCH : Reason.DEFAULT);
			return new RuleDecision(matched, reason, "NOT(" + res.ruleName() + ")");
		}
	}
}
