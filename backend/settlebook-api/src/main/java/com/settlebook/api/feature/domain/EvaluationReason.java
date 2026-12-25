// ---
// title: settlebook-api/feature/domain/EvaluationReason
// description: '외부 OpenFeature SDK 의존성 없이 기능 플래그 평가 사유를 표현하는 순수 도메인 열거형'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] feature.domain의 ActivationRule이 dev.openfeature.sdk.Reason에 직접 결합하지 않도록
//   순수 Java 평가 사유 모델을 도메인 내부에 소유한다.
// [동작] STATIC, TARGETING_MATCH, SPLIT, DEFAULT, DISABLED, ERROR, UNKNOWN 사유를 정의한다.
// [확인] OpenFeatureOopTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] OpenFeature SDK Reason으로의 변환은 feature.infra.ProgrammableOpenFeatureProvider가 수행한다.

package com.settlebook.api.feature.domain;

public enum EvaluationReason {
	STATIC,
	TARGETING_MATCH,
	SPLIT,
	DEFAULT,
	DISABLED,
	ERROR,
	UNKNOWN
}
