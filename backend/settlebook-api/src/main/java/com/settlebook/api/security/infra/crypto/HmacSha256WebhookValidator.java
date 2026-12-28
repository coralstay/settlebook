// ---
// title: settlebook-api/security/infra/crypto/HmacSha256WebhookValidator
// description: 'WebhookHmacValidator 포트를 WebhookHmacSigner 상수 시간 HMAC-SHA256 검증기로 구현하는 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-28'
// updated_date: '2026-12-28'
// ---
// [왜] 버퍼링된 원시 웹훅 소비자 경로에서도 동기 서블릿 필터와 동일한 HMAC-SHA256 상수 시간 검증 규칙을
//   단일 구현(WebhookHmacSigner)으로 재사용하면서 응용 계층과 암호화 인프라를 분리한다.
// [동작] 입력받은 비밀 키·타임스탬프·원문 바이트·서명 헤더를 WebhookHmacSigner.verify에 위임한다.
// [확인] OutageResilienceAndPubSubRawBufferIntegrationTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] v1 단일 서명 헤더 형식만 검증하며 다중 서명 헤더 파싱은 다루지 않는다.

package com.settlebook.api.security.infra.crypto;

import com.settlebook.api.security.application.WebhookHmacValidator;
import org.springframework.stereotype.Component;

@Component
public class HmacSha256WebhookValidator implements WebhookHmacValidator {

	@Override
	public boolean verifySignature(
		String secretKey,
		long timestampSeconds,
		byte[] rawBodyBytes,
		String providedSignature
	) {
		return WebhookHmacSigner.verify(secretKey, timestampSeconds, rawBodyBytes, providedSignature);
	}
}
