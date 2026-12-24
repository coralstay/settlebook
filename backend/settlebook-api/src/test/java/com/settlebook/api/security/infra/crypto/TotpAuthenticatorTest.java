// ---
// title: settlebook-api/test/TotpAuthenticatorTest
// description: 'RFC 4226·RFC 6238 공식 테스트 벡터·시간 오차 허용·단조 스텝 재전송 차단·1회용 복구코드 단위·변이 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 순수 JDK로 구현한 RFC 4226/6238 TOTP 검증기가 표준 테스트 벡터와 일치하고, 시간 오차(±30초)·
//   단조 증가 재전송 차단·Base32 인코딩·1회용 복구코드 SHA-256 소모가 변이 테스트(PIT)까지 통과함을 보장해야 한다.
// [동작] RFC 4226 Appendix D·RFC 6238 Appendix B 공식 벡터, ±1 스텝 허용 및 ±2 스텝 차단, 동일·과거 스텝 재사용
//   차단, otpauth URI 생성, 복구코드 생성·소비·재사용 차단, 비정상 입력 방어를 단위 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.security.infra.crypto.TotpAuthenticatorTest 및 pitest로 검증한다.
// [한계] 실제 DB 잠금·AES-256-GCM 암호화 연동은 ComplianceHardeningIntegrationTest가 담당한다.

package com.settlebook.api.security.infra.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TotpAuthenticatorTest {

	// Official RFC 4226 / RFC 6238 SHA-1 test vector key ("12345678901234567890")
	private static final byte[] RFC_SHA1_TEST_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

	@ParameterizedTest(name = "RFC 4226 counter={0} -> expected={1}")
	@CsvSource({
		"0, 755224",
		"1, 287082",
		"2, 359152",
		"3, 969429",
		"4, 338314",
		"5, 254676",
		"6, 287922",
		"7, 162583",
		"8, 399871",
		"9, 520489"
	})
	void matchesOfficialRfc4226AppendixDTestVectors(long counter, String expectedCode) {
		assertThat(TotpAuthenticator.computeCodeFromRawKey(RFC_SHA1_TEST_SECRET, counter))
			.isEqualTo(expectedCode);
	}

	@ParameterizedTest(name = "RFC 6238 epoch={0} -> expected6Digit={1}")
	@CsvSource({
		"59, 287082",
		"1111111109, 081804",
		"1111111111, 050471",
		"1234567890, 005924",
		"2000000000, 279037",
		"20000000000, 353130"
	})
	void matchesOfficialRfc6238AppendixBSha1TestVectors(long epochSecond, String expectedSixDigits) {
		long step = TotpAuthenticator.timeStepFor(Instant.ofEpochSecond(epochSecond));
		assertThat(TotpAuthenticator.computeCodeFromRawKey(RFC_SHA1_TEST_SECRET, step))
			.isEqualTo(expectedSixDigits);
	}

	@Test
	void verifyCodeAllowsPlusMinusOneStepAndBlocksReplayAndOutOfWindowCodes() {
		String secret = TotpAuthenticator.generateSecretBase32();
		assertThat(secret).hasSize(32);

		Instant now = Instant.parse("2026-12-21T10:00:00Z");
		long currentStep = TotpAuthenticator.timeStepFor(now);
		String prevCode = TotpAuthenticator.computeCode(secret, currentStep - 1);
		String currCode = TotpAuthenticator.computeCode(secret, currentStep);
		String nextCode = TotpAuthenticator.computeCode(secret, currentStep + 1);
		String staleCode = TotpAuthenticator.computeCode(secret, currentStep - 2);

		assertThat(TotpAuthenticator.verifyCode(secret, prevCode, now, null))
			.isEqualTo(OptionalLong.of(currentStep - 1));
		assertThat(TotpAuthenticator.verifyCode(secret, currCode, now, null))
			.isEqualTo(OptionalLong.of(currentStep));
		assertThat(TotpAuthenticator.verifyCode(secret, nextCode, now, null))
			.isEqualTo(OptionalLong.of(currentStep + 1));
		assertThat(TotpAuthenticator.verifyCode(secret, staleCode, now, null)).isEmpty();

		// Replay guard: once currentStep is used, neither currentStep nor prevCode can be accepted again
		assertThat(TotpAuthenticator.verifyCode(secret, currCode, now, currentStep)).isEmpty();
		assertThat(TotpAuthenticator.verifyCode(secret, prevCode, now, currentStep)).isEmpty();
		assertThat(TotpAuthenticator.verifyCode(secret, nextCode, now, currentStep))
			.isEqualTo(OptionalLong.of(currentStep + 1));

		// Malformed inputs fail closed
		assertThat(TotpAuthenticator.verifyCode(secret, null, now, null)).isEmpty();
		assertThat(TotpAuthenticator.verifyCode(secret, "12345", now, null)).isEmpty();
		assertThat(TotpAuthenticator.verifyCode(secret, "abcdef", now, null)).isEmpty();
		assertThat(TotpAuthenticator.verifyCode("INVALID!SECRET", currCode, now, null)).isEmpty();
	}

	@Test
	void buildOtpAuthUriAndBase32RoundTripWorkCorrectly() {
		String encoded = TotpAuthenticator.encodeBase32(RFC_SHA1_TEST_SECRET);
		assertThat(encoded).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
		assertThat(TotpAuthenticator.decodeBase32(encoded)).isEqualTo(RFC_SHA1_TEST_SECRET);

		String uri = TotpAuthenticator.buildOtpAuthUri("Settlebook", "admin@brand.test", encoded);
		assertThat(uri)
			.startsWith("otpauth://totp/")
			.contains("secret=" + encoded)
			.contains("issuer=Settlebook")
			.contains("digits=6")
			.contains("period=30");

		assertThatThrownBy(() -> TotpAuthenticator.buildOtpAuthUri(" ", "a@b.c", encoded))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> TotpAuthenticator.buildOtpAuthUri("Settlebook", " ", encoded))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> TotpAuthenticator.decodeBase32("!!!"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> TotpAuthenticator.timeStepFor(null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void backupCodesConsumeOnceAndRejectInvalidOrReusedCodes() {
		List<String> rawCodes = TotpAuthenticator.generateBackupCodes(8);
		assertThat(rawCodes).hasSize(8).allMatch(c -> c.matches("^[A-Z2-7]{4}-[A-Z2-7]{4}$"));

		List<String> hashes = rawCodes.stream().map(TotpAuthenticator::hashBackupCode).toList();
		String targetCode = rawCodes.get(3);

		// Case-insensitive & hyphen-tolerant verification consumes exactly one hash
		Optional<List<String>> afterFirstUse = TotpAuthenticator.consumeBackupCode(hashes, targetCode.toLowerCase().replace("-", " "));
		assertThat(afterFirstUse).isPresent();
		assertThat(afterFirstUse.get()).hasSize(7);

		// Reusing the same code fails
		assertThat(TotpAuthenticator.consumeBackupCode(afterFirstUse.get(), targetCode)).isEmpty();
		// Wrong or blank code fails
		assertThat(TotpAuthenticator.consumeBackupCode(hashes, "AAAA-BBBB")).isEmpty();
		assertThat(TotpAuthenticator.consumeBackupCode(hashes, "short")).isEmpty();
		assertThat(TotpAuthenticator.consumeBackupCode(List.of(), targetCode)).isEmpty();
		assertThatThrownBy(() -> TotpAuthenticator.generateBackupCodes(0))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
