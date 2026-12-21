// ---
// title: settlebook-api/security/JwksController
// description: 'RFC 7517 표준 공개키 집합(/.well-known/jwks.json) 노출 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-21'
// ---
// [왜] 다중 키 회전 환경에서 내부 게이트웨이·외부 검증 클라이언트가 활성·이전 RS256 공개키와 kid를
//   표준 RFC 7517 형식으로 조회할 수 있어야 하며, 개인키 파라미터는 절대 노출되지 않아야 한다.
// [동작] GET /.well-known/jwks.json 요청에 JWKSet.toPublicJWKSet().toJSONObject()와 5분 공개 캐시 헤더를 반환한다.
// [확인] JwtKeyConfigTest 및 P0AndP1HardeningIntegrationTest(/.well-known/jwks.json 응답·개인키 미포함 검증)로 확인한다.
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

	private final JWKSet jwkSet;

	@GetMapping(path = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<Map<String, Object>> jwks() {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
			.body(jwkSet.toPublicJWKSet().toJSONObject());
	}
}
