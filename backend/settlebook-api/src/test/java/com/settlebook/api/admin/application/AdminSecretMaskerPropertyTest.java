// ---
// title: settlebook-api/test/AdminSecretMaskerPropertyTest
// description: 'AdminSecretMasker의 비밀키 마스킹·256비트 hex 생성·플랫폼/매장/이메일/비밀번호 검증 불변식을 QuickTheories 500회 및 단위 테스트로 검증'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-25'
// ---
// [왜] 웹훅 HMAC 비밀키 마스킹이 원문을 노출하거나 짧은 키에서 인덱스 예외를 일으키면 안 되며,
//   매장 코드·이메일·비밀번호·플랫폼 검증 경계값은 변이 테스트(PIT)로 누락 분기가 없음을 증명해야 한다.
// [동작] QuickTheories(500회)로 임의 문자열에 대한 마스킹 안전성(중간 4글자 마스킹, 길이<=8 완전 은폐, 원문 미노출)과
//   생성된 256비트 hex 키의 형식·고유성을 검증하고, 단위 테스트로 모든 입력 검증 경계값을 확인한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.admin.domain.AdminSecretMaskerPropertyTest :settlebook-api:pitest
// [한계] 암호학적 난수 발생기(SecureRandom)의 엔트로피 품질 자체는 JVM/OS 구현에 위임한다.

package com.settlebook.api.admin.application;

import com.settlebook.api.admin.domain.AdminSecretMasker;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.quicktheories.QuickTheory.qt;
import static org.quicktheories.generators.SourceDSL.strings;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AdminSecretMaskerPropertyTest {

	@Test
	void maskSecretNeverExposesFullSecretForAnyNonBlankInputOver500Examples() {
		qt()
			.withExamples(500)
			.forAll(strings().ascii().ofLengthBetween(1, 96))
			.assuming(s -> !s.isBlank())
			.checkAssert(raw -> {
				String trimmed = raw.trim();
				String masked = AdminSecretMasker.maskSecret(raw);
				assertThat(masked).contains("****");
				if (trimmed.length() <= 8) {
					assertThat(masked).isEqualTo("****");
				} else {
					assertThat(masked).startsWith(trimmed.substring(0, 4));
					assertThat(masked).endsWith(trimmed.substring(trimmed.length() - 4));
					assertThat(masked).hasSize(12);
					assertThat(masked).isNotEqualTo(trimmed);
				}
			});
	}

	@Test
	void maskSecretRejectsNullAndBlankAndHandlesBoundaryLengths() {
		assertThatThrownBy(() -> AdminSecretMasker.maskSecret(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.maskSecret("   ")).isInstanceOf(IllegalArgumentException.class);
		assertThat(AdminSecretMasker.maskSecret("12345678")).isEqualTo("****");
		assertThat(AdminSecretMasker.maskSecret("123456789")).isEqualTo("1234****6789");
		assertThat(AdminSecretMasker.maskSecret("dev-baemin-hmac-secret")).isEqualTo("dev-****cret");
	}

	@Test
	void generateHexSecretProducesUnique64CharLowercaseHexStrings() {
		Set<String> seen = new HashSet<>();
		SecureRandom random = new SecureRandom();
		for (int i = 0; i < 32; i++) {
			String secret = AdminSecretMasker.generateHexSecret(random);
			assertThat(secret).matches("^[0-9a-f]{64}$");
			assertThat(seen.add(secret)).isTrue();
		}
		assertThat(AdminSecretMasker.generateHexSecret()).matches("^[0-9a-f]{64}$");
	}

	@ParameterizedTest
	@ValueSource(strings = {"baemin_sim", "  COUPANG_EATS_SIM ", "YOGIYO_SIM"})
	void normalizePlatformCodeAcceptsSupportedPlatforms(String raw) {
		assertThat(AdminSecretMasker.normalizeAndValidatePlatformCode(raw))
			.isIn("BAEMIN_SIM", "COUPANG_EATS_SIM", "YOGIYO_SIM");
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "   ", "UBER_EATS", "UNKNOWN"})
	void normalizePlatformCodeRejectsUnsupportedPlatforms(String raw) {
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidatePlatformCode(raw))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void normalizePlatformCodeRejectsNull() {
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidatePlatformCode(null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void normalizeStoreCodeEnforcesFormatAndLengthBoundaries() {
		assertThat(AdminSecretMasker.normalizeAndValidateStoreCode(" ck-seoul_01 ")).isEqualTo("CK-SEOUL_01");
		assertThat(AdminSecretMasker.normalizeAndValidateStoreCode("A1")).isEqualTo("A1");
		assertThat(AdminSecretMasker.normalizeAndValidateStoreCode("A".repeat(64))).hasSize(64);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateStoreCode(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateStoreCode("A")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateStoreCode("-BAD")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateStoreCode("BAD SPACE")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateStoreCode("A".repeat(65))).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void normalizeEmailAndValidateStrongPasswordEnforceBoundaries() {
		assertThat(AdminSecretMasker.normalizeAndValidateEmail("  Ops.Admin@Settlebook.DEV ")).isEqualTo("ops.admin@settlebook.dev");
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail("not-an-email")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail("a@b")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail("@domain.com")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail("bad email@domain.com")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.normalizeAndValidateEmail("a@" + "x".repeat(250) + ".com")).isInstanceOf(IllegalArgumentException.class);

		// KISA password composition rules: >= 3 classes for 8+ chars, OR 2 classes for 10+ chars
		AdminSecretMasker.validateStrongPassword("Pass2026");
		AdminSecretMasker.validateStrongPassword("lower20269");
		AdminSecretMasker.validateStrongPassword("UPPER20269");
		AdminSecretMasker.validateStrongPassword("ab!@#123");
		AdminSecretMasker.validateStrongPassword("aaabbb2026");
		AdminSecretMasker.validateStrongPassword("ab12".repeat(32));
		AdminSecretMasker.validateStrongPassword("Strong!99", "ops@settlebook.dev");
		AdminSecretMasker.validateStrongPassword("Strong!99", "   ");
		AdminSecretMasker.validateStrongPassword("Strong!99", "no-at-sign");
		AdminSecretMasker.validateStrongPassword("abcStrong!99", "abc@settlebook.dev");

		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Short1!")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("onlyletters")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("1234567890")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("lower2026")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Pass 2026!")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Pass\u00072026!")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Aaaa2026!")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("aaaa202699")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("ab12".repeat(32) + "9")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("MyAdminPass!99", "admin@settlebook.dev"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Pass_opsx_12!", "opsx@settlebook.dev"))
			.isInstanceOf(IllegalArgumentException.class);

		// NIST SP 800-63B-4 sequential runs, keyboard walks, and offline compromised password denylist
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Pass1234!")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Pass4321!")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Abcd!987")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Dcba!987")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Qwer!987")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Asdf!987")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("P@ssw0rd")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AdminSecretMasker.validateStrongPassword("Welcome123")).isInstanceOf(IllegalArgumentException.class);
	}
}
