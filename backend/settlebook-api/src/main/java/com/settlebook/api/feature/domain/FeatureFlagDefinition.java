// ---
// title: settlebook-api/feature/domain/FeatureFlagDefinition
// description: '소유자·수명 분류·만료일·활성화 규칙·전략 변형을 품은 1급 피처 플래그 도메인 정의 레코드'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 피처 플래그를 단순 열거형 기본값이 아니라 소유자·만료일·합성 규칙·변형 맵을 갖춘
//   1급 객체로 정의해야 기술 부채 누적 방지와 전략 패턴 라우팅을 일관되게 강제할 수 있다.
// [동작] FeatureFlagDefinition 불변 레코드와 settlebook 기본 9종(Capabilities 7종 + 전략 라우터 변형 1종 + 읽기 전용 A/B 레이아웃 실험 1종)
//   표준 카탈로그(defaultCatalog)를 제공한다.
// [확인] OpenFeatureOopTest 및 FeatureFlagServiceTest로 검증한다.
// [한계] 신규 임시 출시/실험 플래그 등록 시 반드시 expiresAt을 지정해야 FlagLifecycleAuditor를 통과한다.

package com.settlebook.api.feature.domain;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record FeatureFlagDefinition(
	String key,
	FeatureKey.Category category,
	String owner,
	LocalDate expiresAt,
	ActivationRule defaultRule,
	String enabledVariant,
	String disabledVariant,
	Map<String, String> variants,
	String defaultVariant,
	String description,
	boolean exposeInCapabilities
) {
	public static final String PREVIEW_PROBE_MODE_FLAG_KEY = "preview_probe_mode";
	public static final String DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY = "dashboard_insight_layout";
	public static final String DUAL_APPROVAL_ADJUSTMENT_FLAG_KEY = "settlement_adjustment_require_dual_approval";
	private static final LocalDate DEFAULT_EXPERIMENT_EXPIRY = LocalDate.of(2027, 3, 31);

	public FeatureFlagDefinition {
		Objects.requireNonNull(key, "flag key must not be null");
		Objects.requireNonNull(category, "flag category must not be null");
		Objects.requireNonNull(defaultRule, "defaultRule must not be null");
		owner = owner == null ? "" : owner.trim();
		enabledVariant = defaultIfBlank(enabledVariant, "on");
		disabledVariant = defaultIfBlank(disabledVariant, "off");
		variants = variants == null ? Map.of() : Map.copyOf(variants);
		defaultVariant = defaultIfBlank(defaultVariant, "standard");
		description = description == null ? "" : description;
	}

	public static Map<String, FeatureFlagDefinition> defaultCatalog() {
		Map<String, FeatureFlagDefinition> catalog = new LinkedHashMap<>();
		registerBuiltinFeatureKeys(catalog);
		registerPlatformFlags(catalog);
		return Collections.unmodifiableMap(catalog);
	}

	private static void registerBuiltinFeatureKeys(Map<String, FeatureFlagDefinition> catalog) {
		for (FeatureKey item : FeatureKey.values()) {
			LocalDate expiresAt = item.category().requiresExpiration() ? DEFAULT_EXPERIMENT_EXPIRY : null;
			catalog.put(
				item.key(),
				new FeatureFlagDefinition(
					item.key(),
					item.category(),
					"settlebook-platform",
					expiresAt,
					buildDefaultRuleFor(item),
					"on",
					"off",
					Map.of(),
					"off",
					item.name(),
					true
				)
			);
		}
	}

	private static void registerPlatformFlags(Map<String, FeatureFlagDefinition> catalog) {
		catalog.put(
			PREVIEW_PROBE_MODE_FLAG_KEY,
			new FeatureFlagDefinition(
				PREVIEW_PROBE_MODE_FLAG_KEY,
				FeatureKey.Category.EXPERIMENT,
				"settlebook-platform",
				DEFAULT_EXPERIMENT_EXPIRY,
				ActivationRule.nonProductionEnvironment().or(ActivationRule.RoleRule.of("PLATFORM_ADMIN")),
				"detailed",
				"standard",
				Map.of("standard", "standard", "detailed", "detailed"),
				"standard",
				"프리뷰 프로브 응답 전략 라우터 변형(standard vs detailed)",
				false
			)
		);
		catalog.put(
			DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY,
			new FeatureFlagDefinition(
				DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY,
				FeatureKey.Category.EXPERIMENT,
				"settlebook-platform",
				DEFAULT_EXPERIMENT_EXPIRY,
				new ActivationRule.PercentageRolloutRule(50),
				"treatment",
				"control",
				Map.of("control", "control", "treatment", "treatment"),
				"control",
				"대시보드 읽기 전용 정산 인사이트 배너 A/B 실험(control vs treatment, 회계 원장 무변경)",
				true
			)
		);
		catalog.put(
			DUAL_APPROVAL_ADJUSTMENT_FLAG_KEY,
			new FeatureFlagDefinition(
				DUAL_APPROVAL_ADJUSTMENT_FLAG_KEY,
				FeatureKey.Category.OPS_KILL_SWITCH,
				"settlebook-platform",
				null,
				ActivationRule.never(),
				"dual",
				"solo",
				Map.of(),
				"solo",
				"수동 보정 전표 및 마감 해제 시 2인 승인 강제 여부 (1인 운영자 기본 false = SOLO_SELF_APPROVED)",
				false
			)
		);
	}

	private static String defaultIfBlank(String candidate, String fallback) {
		return (candidate == null || candidate.isBlank()) ? fallback : candidate;
	}

	private static ActivationRule buildDefaultRuleFor(FeatureKey item) {
		if (item.defaultProd() && item.defaultDev()) {
			return ActivationRule.always();
		}
		if (!item.defaultProd() && !item.defaultDev()) {
			return ActivationRule.never();
		}
		if (!item.defaultProd()) {
			return ActivationRule.nonProductionEnvironment();
		}
		return ActivationRule.productionEnvironment();
	}
}
