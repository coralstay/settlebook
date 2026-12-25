// ---
// title: settlebook-api/kernel/WebhookSignatureHeaders
// description: '외부 배달 웹훅 서명 검증에 사용하는 표준 HTTP 헤더 이름 상수 정본'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2026-12-25'
// ---
// [왜] ingestion.api 컨트롤러가 security.infra 암호화 구현체의 상수를 직접 참조하던 교차 모듈 infra 경계 위반을 제거하고
//   웹훅 표준 헤더 이름을 순수 공유 커널 정본으로 승격한다.
// [동작] 테넌트 코드, 타임스탬프, HMAC 서명 헤더 이름 상수를 프레임워크 무의존으로 제공한다.
// [확인] ArchitectureBoundaryTest(바이트코드 + 소스 import 검사) 및 M2SecurityAndRulesIntegrationTest로 검증한다.
// [한계] 헤더 이름 문자열 상수만 소유하며 서명 검증 로직은 security.infra.crypto.WebhookHmacSigner에 둔다.

package com.settlebook.api.kernel;

public final class WebhookSignatureHeaders {

	public static final String HEADER_TENANT_CODE = "X-Settlebook-Tenant-Code";
	public static final String HEADER_TIMESTAMP = "X-Settlebook-Timestamp";
	public static final String HEADER_SIGNATURE = "X-Settlebook-Signature";

	private WebhookSignatureHeaders() {
	}
}
