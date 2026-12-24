// ---
// title: settlebook-api/feature/domain/FeatureEvaluationInput
// description: '외부 OpenFeature EvaluationContext 없이 활성화 규칙 평가에 전달하는 순수 도메인 입력 값 객체'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] feature.domain의 ActivationRule이 dev.openfeature.sdk.EvaluationContext/Value에 직접 의존하지 않도록
//   불변 문자열 속성 맵 기반의 순수 도메인 평가 입력 모델을 제공한다.
// [동작] targetingKey와 불변 속성 맵을 캡슐화하고 null 안전 문자열 속성 조회(attributeString)를 제공한다.
// [확인] OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 문자열로 직렬화 가능한 속성 값만 보관하며 중첩 객체 속성은 다루지 않는다.

package com.settlebook.api.feature.domain;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record FeatureEvaluationInput(
	@Nullable String targetingKey,
	Map<String, String> attributes
) {
	public static final FeatureEvaluationInput EMPTY = new FeatureEvaluationInput(null, Map.of());

	public FeatureEvaluationInput {
		if (attributes == null || attributes.isEmpty()) {
			attributes = Map.of();
		} else {
			Map<String, String> sanitized = new LinkedHashMap<>();
			for (Map.Entry<String, String> entry : attributes.entrySet()) {
				if (entry.getKey() != null && entry.getValue() != null) {
					sanitized.put(entry.getKey(), entry.getValue());
				}
			}
			attributes = Map.copyOf(sanitized);
		}
	}

	public static FeatureEvaluationInput of(@Nullable String targetingKey, Map<String, String> attributes) {
		return new FeatureEvaluationInput(targetingKey, attributes);
	}

	public String attributeString(String attributeName) {
		if (attributeName == null) {
			return "";
		}
		String value = attributes.get(attributeName);
		return value == null ? "" : value;
	}
}
