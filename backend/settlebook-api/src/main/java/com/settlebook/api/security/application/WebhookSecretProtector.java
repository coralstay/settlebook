// ---
// title: settlebook-api/security/application/WebhookSecretProtector
// description: '테넌트 웹훅 HMAC 비밀 키의 암호화·복호화·형식 판별을 추상화하는 보안 포트 인터페이스'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-24'
// updated_date: '2027-01-01'
// ---
// [왜] admin·security 응용 서비스가 javax.crypto AES-256-GCM 구현(security.infra.crypto)에 직접 결합하지 않도록
//   비밀 키 보호 계약을 security.application 포트로 분리한다.
// [동작] encrypt, decrypt, isEncryptionEnabled, isEncryptedFormat 계약을 정의한다.
// [확인] WebhookSecretCipherTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 실제 AES-256-GCM 암호화와 키 회전 구현은 security.infra.crypto.WebhookSecretCipher가 제공한다.

package com.settlebook.api.security.application;

public interface WebhookSecretProtector {

	boolean isEncryptionEnabled();

	boolean isEncryptedFormat(String storedValue);

	String encrypt(String plaintext);

	String decrypt(String storedValue);

	default boolean needsReencryption(String storedValue) {
		return false;
	}

	default String reencrypt(String storedValue) {
		return storedValue;
	}
}
