// ---
// title: settlebook-api/test/JwtKeyConfigTest
// description: 'prod 및 비데모 serverless 프로파일에서 RS256 PEM 키 누락 시 즉시 기동 실패(fail-fast)를 검증하는 단위 테스트'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] Cloud Run 서버리스 운영 환경(serverless 단독 프로파일)에서 영구 RSA PEM 키가 누락되었는데 임시 키로 폴백하면
//   인스턴스마다 서로 다른 서명 키가 생성되어 다중 인스턴스 JWT 검증이 즉시 깨진다.
// [동작] MockEnvironment로 prod·serverless 단독·serverless+demo 프로파일을 구성해 JwtKeyConfig.rsaKey()의
//   예외 차단과 비운영 임시 키 생성 분기를 검증한다.
// [확인] ./gradlew :settlebook-api:test --tests com.settlebook.api.security.JwtKeyConfigTest 실행으로 검증한다.
// [한계] 실제 Secret Manager 바인딩 여부는 Terraform 및 배포 시점 환경 변수에 의존한다.

package com.settlebook.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class JwtKeyConfigTest {

	@Test
	void failsFastWhenKeysMissingInProdOrNonDemoServerlessProfile() throws Exception {
		JwtKeyConfig config = new JwtKeyConfig();
		SecurityProperties emptyKeyProps = new SecurityProperties(null, null, null);

		MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "prod");
		prodEnv.setActiveProfiles("prod");
		assertThatThrownBy(() -> config.jwtRsaKey(emptyKeyProps, prodEnv))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Persistent RS256 PEM keys are required");

		MockEnvironment serverlessOnlyEnv = new MockEnvironment();
		serverlessOnlyEnv.setActiveProfiles("serverless");
		assertThatThrownBy(() -> config.jwtRsaKey(emptyKeyProps, serverlessOnlyEnv))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Persistent RS256 PEM keys are required");

		MockEnvironment serverlessDemoEnv = new MockEnvironment();
		serverlessDemoEnv.setActiveProfiles("serverless", "demo");
		RSAKey ephemeralKey = config.jwtRsaKey(emptyKeyProps, serverlessDemoEnv);
		assertThat(ephemeralKey.size()).isGreaterThanOrEqualTo(2048);
	}
}
