// ---
// title: settlebook-api/security/application/WebhookHmacValidator
// description: '원문 바이트 기반 배달 웹훅 HMAC-SHA256 서명 검증을 추상화하는 보안 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2026-12-28'
// ---
// [왜] security.application 서비스가 javax.crypto 구현체(security.infra.crypto)에 직접 결합하지 않고
//   버퍼링된 원시 웹훅의 원문 바이트 HMAC 서명을 상수 시간으로 검증할 수 있도록 포트를 분리한다.
// [동작] 평문 비밀 키, 유닉스 타임스탬프(초), 원문 바이트 배열, 제출된 서명 헤더를 받아 일치 여부를 반환한다.
// [확인] OutageResilienceAndPubSubRawBufferIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 HmacSHA256 계산과 상수 시간 바이트 비교 구현은 HmacSha256WebhookValidator가 담당한다.

package com.settlebook.api.security.application;

public interface WebhookHmacValidator {

	boolean verifySignature(String secretKey, long timestampSeconds, byte[] rawBodyBytes, String providedSignature);
}
