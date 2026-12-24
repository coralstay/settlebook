// ---
// title: settlebook-api/feature/application/FeatureStrategyRouter
// description: 'Martin Fowler Toggle Router + GoF Strategy 패턴을 CNCF OpenFeature Client에 결합한 제네릭 전략 라우터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 도메인 서비스와 컨트롤러 곳곳에 `if (featureFlagService.isEnabled(...))` 분기를 흩뿌리면
//   개방-폐쇄 원칙이 무너지고 플래그 제거 비용이 급증한다. OpenFeature Client로 전략 변형을 판정해
//   구체 Strategy 구현체를 다형성으로 반환하는 Toggle Router로 분기를 격리한다.
// [동작] 제네릭 FeatureStrategyRouter<T>(문자열 다변형 ofString 및 불리언 2분기 forBoolean 지원)와
//   /api/v1/capabilities/preview-probe 응답용 PreviewProbePayloadStrategy(Standard/Detailed)를 제공한다.
// [확인] OpenFeatureOopTest 및 FeatureFlagServiceTest로 검증한다.
// [한계] 미등록 변형 문자열이 반환될 때는 항상 사전에 검증된 defaultVariant 전략으로 안전 폴백한다.

package com.settlebook.api.feature.application;

import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.EvaluationContext;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class FeatureStrategyRouter<T> {

	public record ResolvedStrategy<T>(String variant, T strategy) {
	}

	private final Client client;
	private final String flagKey;
	private final Map<String, T> strategies;
	private final String defaultVariant;
	private final boolean booleanMode;
	private final String enabledVariant;
	private final String disabledVariant;

	private FeatureStrategyRouter(
		Client client,
		String flagKey,
		Map<String, T> strategies,
		String defaultVariant,
		boolean booleanMode,
		String enabledVariant,
		String disabledVariant
	) {
		this.client = Objects.requireNonNull(client, "OpenFeature client must not be null");
		this.flagKey = Objects.requireNonNull(flagKey, "flagKey must not be null");
		this.strategies = Map.copyOf(Objects.requireNonNull(strategies, "strategies must not be null"));
		if (!this.strategies.containsKey(defaultVariant)) {
			throw new IllegalArgumentException("defaultVariant '" + defaultVariant + "' does not exist in strategies");
		}
		this.defaultVariant = defaultVariant;
		this.booleanMode = booleanMode;
		this.enabledVariant = enabledVariant;
		this.disabledVariant = disabledVariant;
	}

	public static <T> FeatureStrategyRouter<T> ofString(
		Client client,
		String flagKey,
		Map<String, T> strategies,
		String defaultVariant
	) {
		return new FeatureStrategyRouter<>(client, flagKey, strategies, defaultVariant, false, "on", "off");
	}

	public static <T> FeatureStrategyRouter<T> forBoolean(
		Client client,
		String flagKey,
		T whenEnabled,
		T whenDisabled,
		boolean defaultEnabled
	) {
		return new FeatureStrategyRouter<>(
			client,
			flagKey,
			Map.of("on", whenEnabled, "off", whenDisabled),
			defaultEnabled ? "on" : "off",
			true,
			"on",
			"off"
		);
	}

	public ResolvedStrategy<T> resolveWithVariant(EvaluationContext context) {
		String selectedKey;
		if (booleanMode) {
			boolean defaultBool = defaultVariant.equals(enabledVariant);
			boolean enabled = client.getBooleanValue(flagKey, defaultBool, context);
			selectedKey = enabled ? enabledVariant : disabledVariant;
		} else {
			selectedKey = client.getStringValue(flagKey, defaultVariant, context);
		}
		String safeKey = strategies.containsKey(selectedKey) ? selectedKey : defaultVariant;
		return new ResolvedStrategy<>(safeKey, strategies.get(safeKey));
	}

	public T resolve(EvaluationContext context) {
		return resolveWithVariant(context).strategy();
	}

	public interface PreviewProbePayloadStrategy {
		Map<String, Object> buildPayload(FeatureFlagService.CapabilitiesView view, String providerName);
	}

	public static final class StandardPreviewProbeStrategy implements PreviewProbePayloadStrategy {
		@Override
		public Map<String, Object> buildPayload(FeatureFlagService.CapabilitiesView view, String providerName) {
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("status", "enabled");
			body.put("environment", view.environment());
			body.put("role", view.role());
			body.put("tenantId", view.tenantId() == null ? "none" : view.tenantId());
			return Map.copyOf(body);
		}
	}

	public static final class DetailedPreviewProbeStrategy implements PreviewProbePayloadStrategy {
		@Override
		public Map<String, Object> buildPayload(FeatureFlagService.CapabilitiesView view, String providerName) {
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("status", "enabled");
			body.put("environment", view.environment());
			body.put("role", view.role());
			body.put("tenantId", view.tenantId() == null ? "none" : view.tenantId());
			body.put("featureEngine", "openfeature");
			body.put("featureProvider", providerName);
			body.put("releaseFlags", view.releaseFlags());
			return Map.copyOf(body);
		}
	}
}
