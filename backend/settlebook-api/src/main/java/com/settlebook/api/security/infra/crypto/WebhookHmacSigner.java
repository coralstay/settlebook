// ---
// title: settlebook-api/security/infra/crypto/WebhookHmacSigner
// description: '웹훅 표준 헤더 상수와 상수 시간 비교 기반 HMAC-SHA256 서명 생성·검증 유틸리티'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-25'
// ---
// [왜] 외부 배달 플랫폼 웹훅 위조와 타이밍 부채널 공격을 막기 위해 타임스탬프와 원문 바이트를 결합한
//   정규 서명 규격(v1=<hex>)과 상수 시간 비교 검증 로직을 한곳에 고정해야 했다.
// [동작] 입력: 비밀 키, 유닉스 타임스탬프(초), 원문 바이트 배열, 검증 시 제출된 서명 헤더 →
//   처리: "<timestamp>.<rawBody>"를 HmacSHA256으로 계산해 "v1=" 소문자 16진수로 직렬화하고
//   MessageDigest.isEqual로 상수 시간 바이트 비교 수행 → 출력: 서명 문자열 또는 검증 결과 boolean.
// [확인] M2SecurityAndRulesIntegrationTest(위조·변조 401, 정상 202) · M3EndToEndPipelineIntegrationTest ·
//   M3HardeningAndEdgeCaseTest(./gradlew check, 2026-12-13).
// [한계] v1 단일 서명 버전만 지원하며 다중 비밀 키 동시 검증(무중단 키 회전용 복수 서명 헤더)은 지원하지 않는다.

package com.settlebook.api.security.infra.crypto;

import com.settlebook.api.kernel.WebhookSignatureHeaders;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.experimental.UtilityClass;

/**
 * Computes and verifies webhook HMAC-SHA256 signatures in constant time.
 *
 * Canonical input: "<unixTimestampSeconds>.<rawRequestBody>"
 * Signature header format: "v1=<64-char-lowercase-hex>"
 */
@UtilityClass
public class WebhookHmacSigner {

	public static final String HEADER_TENANT_CODE = WebhookSignatureHeaders.HEADER_TENANT_CODE;
	public static final String HEADER_TIMESTAMP = WebhookSignatureHeaders.HEADER_TIMESTAMP;
	public static final String HEADER_SIGNATURE = WebhookSignatureHeaders.HEADER_SIGNATURE;
	private static final String VERSION_PREFIX = "v1=";
	private static final String HMAC_ALGORITHM = "HmacSHA256";

	public static String sign(String secretKey, long timestampSeconds, byte[] rawBody) {
		try {
			Mac mac = Mac.getInstance(HMAC_ALGORITHM);
			mac.init(new SecretKeySpec(secretKey.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
			mac.update((timestampSeconds + ".").getBytes(StandardCharsets.UTF_8));
			byte[] digest = mac.doFinal(rawBody);
			return VERSION_PREFIX + HexFormat.of().formatHex(digest);
		} catch (GeneralSecurityException cryptoException) {
			throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", cryptoException);
		}
	}

	public static boolean verify(String secretKey, long timestampSeconds, byte[] rawBody, String providedSignature) {
		if (providedSignature == null || !providedSignature.startsWith(VERSION_PREFIX)) {
			return false;
		}
		String expected = sign(secretKey, timestampSeconds, rawBody);
		return MessageDigest.isEqual(
			expected.getBytes(StandardCharsets.UTF_8),
			providedSignature.getBytes(StandardCharsets.UTF_8)
		);
	}
}
