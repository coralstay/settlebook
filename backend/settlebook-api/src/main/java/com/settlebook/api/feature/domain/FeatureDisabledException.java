// ---
// title: settlebook-api/feature/domain/FeatureDisabledException
// description: '비활성화되거나 권한이 없는 기능 엔드포인트 호출 시 403 응답을 생성하기 위한 도메인 예외'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-24'
// ---
// [왜] 프론트엔드에서 숨긴 기능을 외부 클라이언트가 직접 호출할 때 서버 경계에서 명확한 403 ProblemDetail로 차단해야 한다.
// [동작] 차단된 FeatureKey를 보관하고 GlobalExceptionHandler가 RFC 9457 403 응답으로 변환할 수 있게 전달한다.
// [확인] FeatureFlagServiceTest 슬라이스 테스트로 검증한다.
// [한계] 내부 구현 세부 정보는 노출하지 않고 기능 키와 표준 거부 사유만 반환한다.

package com.settlebook.api.feature.domain;

public class FeatureDisabledException extends RuntimeException {

	private final FeatureKey featureKey;

	public FeatureDisabledException(FeatureKey featureKey) {
		super("Feature '" + featureKey.key() + "' is not enabled for this environment or tenant");
		this.featureKey = featureKey;
	}

	public FeatureKey featureKey() {
		return featureKey;
	}
}
