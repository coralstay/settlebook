// ---
// title: settlebook-api/security/JwksController
// description: 'RFC 7517 공개키 집합(/.well-known/jwks.json) 및 RFC 9116 취약점 공개 정책(/.well-known/security.txt) 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 다중 키 회전 환경에서 RFC 7517 공개키 집합을 표준 경로로 제공하고, RFC 9116 기준에 따라 보안 연구자·
//   고객사가 취약점 제보 연락처와 정책을 표준 /.well-known/security.txt 경로에서 즉시 확인할 수 있어야 한다.
// [동작] GET /.well-known/jwks.json에 공개키만 반환(5분 캐시)하고, GET /.well-known/security.txt에 RFC 9116
//   취약점 공개 메타데이터(24시간 캐시)를 반환한다.
// [확인] ComplianceHardeningIntegrationTest, P0AndP1HardeningIntegrationTest 및 JwtKeyConfigTest로 검증한다.
// [한계] 비즈니스 OpenAPI 스냅샷(/v3/api-docs) 오염을 막기 위해 @Hidden으로 표준 메타데이터 경로를 분리했다.

package com.settlebook.api.security;

import com.nimbusds.jose.jwk.JWKSet;
import io.swagger.v3.oas.annotations.Hidden;
import java.time.Duration;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Hidden
@RestController
@RequiredArgsConstructor
public class JwksController {

	private static final String SECURITY_TXT_BODY = """
		Contact: https://github.com/coralstay/settlebook/security/advisories/new
		Expires: 2027-12-31T23:59:59.000Z
		Preferred-Languages: ko, en
		Canonical: https://settlebook-web-nwdgfa6bwq-du.a.run.app/.well-known/security.txt
		Policy: https://github.com/coralstay/settlebook/blob/main/docs/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md
		""";

	private final JWKSet jwkSet;

	@GetMapping(path = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<Map<String, Object>> jwks() {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
			.body(jwkSet.toPublicJWKSet().toJSONObject());
	}

	@GetMapping(path = "/.well-known/security.txt", produces = MediaType.TEXT_PLAIN_VALUE)
	public ResponseEntity<String> securityTxt() {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.maxAge(Duration.ofHours(24)).cachePublic())
			.body(SECURITY_TXT_BODY);
	}
}
