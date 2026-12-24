// ---
// title: settlebook-api/security/infra/config/RateLimitProperties
// description: '인증·웹훅·일반 API 경로별 토큰 버킷 요청 속도 제한(Rate Limiting) 한도와 클라이언트 추적 상한 설정 프로퍼티'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-20'
// updated_date: '2026-12-24'
// ---
// [왜] 공개 Cloud Run 게이트웨이로 유입되는 로그인 무차별 대입, 웹훅 플러딩, 과도한 API 조회로부터
//   db-f1-micro(최대 연결 25개)와 1 GiB JVM 메모리를 보호하는 설정 가능한 속도 제한 기준이 필요하다.
// [동작] settlebook.rate-limit 접두사를 불변 레코드로 바인딩하며 비양수·과소 입력을 안전한 기본값으로 보정한다.
// [확인] RateLimitFilterTest 및 ArchitectureBoundaryTest로 검증한다.
// [한계] 서버리스 다중 인스턴스(최대 2대) 환경에서는 인스턴스별 메모리 버킷으로 동작하므로 엄밀한 전역 상한은 엣지 WAF와 병행한다.

package com.settlebook.api.security.infra.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "settlebook.rate-limit")
public record RateLimitProperties(
	boolean enabled,
	int authRequestsPerMinute,
	int authBurstCapacity,
	int webhookRequestsPerMinute,
	int webhookBurstCapacity,
	int apiRequestsPerMinute,
	int apiBurstCapacity,
	int maxTrackedClients
) {
	public RateLimitProperties {
		authRequestsPerMinute = defaultPositive(authRequestsPerMinute, 30);
		authBurstCapacity = defaultPositive(authBurstCapacity, 10);
		webhookRequestsPerMinute = defaultPositive(webhookRequestsPerMinute, 600);
		webhookBurstCapacity = defaultPositive(webhookBurstCapacity, 120);
		apiRequestsPerMinute = defaultPositive(apiRequestsPerMinute, 1_200);
		apiBurstCapacity = defaultPositive(apiBurstCapacity, 200);
		maxTrackedClients = maxTrackedClients < 100 ? 10_000 : maxTrackedClients;
	}

	private static int defaultPositive(int value, int fallback) {
		return value <= 0 ? fallback : value;
	}

	public static RateLimitProperties defaults() {
		return new RateLimitProperties(true, 30, 10, 600, 120, 1_200, 200, 10_000);
	}
}
