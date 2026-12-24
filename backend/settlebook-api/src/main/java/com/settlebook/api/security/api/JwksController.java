// ---
// title: settlebook-api/security/api/JwksController
// description: 'RFC 7517 공개키 집합(/.well-known/jwks.json) 및 RFC 9116 취약점 공개 정책(/.well-known/security.txt) 컨트롤러'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-21'
// updated_date: '2026-12-24'
// ---
// [왜] 다중 키 회전 환경에서 RFC 7517 공개키 집합을 표준 경로로 제공하고, 공개 비민감 자원에 대해
//   RFC 9110 ETag 304 조건부 검증과 RFC 9213 CDN-Cache-Control·Cache-Tag 헤더를 명시해야 한다.
// [동작] GET /.well-known/jwks.json에 공개키 집합과 강한 ETag(If-None-Match 304), Cache-Control(5분 + SWR 60초),
//   CDN-Cache-Control, Cache-Tag(public-jwks)를 반환하고 GET /.well-known/security.txt에 24시간 공개 캐시를 반환한다.
// [확인] ComplianceHardeningIntegrationTest, P0AndP1HardeningIntegrationTest, CachingStrategyIntegrationTest, JwtKeyConfigTest로 검증한다.
// [한계] 비즈니스 OpenAPI 스냅샷(/v3/api-docs) 오염을 막기 위해 @Hidden으로 표준 메타데이터 경로를 분리했다.

package com.settlebook.api.security.api;

import com.nimbusds.jose.jwk.JWKSet;
import io.swagger.v3.oas.annotations.Hidden;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@Hidden
@RestController
@RequiredArgsConstructor
public class JwksController {

	private static final String JWKS_CACHE_CONTROL = "public, max-age=300, stale-while-revalidate=60";
	private static final String SECURITY_TXT_CACHE_CONTROL = "public, max-age=86400";
	private static final String SECURITY_TXT_BODY = """
		Contact: https://github.com/coralstay/settlebook/security/advisories/new
		Expires: 2027-12-31T23:59:59.000Z
		Preferred-Languages: ko, en
		Canonical: https://settlebook-web-nwdgfa6bwq-du.a.run.app/.well-known/security.txt
		Policy: https://github.com/coralstay/settlebook/blob/main/docs/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md
		""";

	private final JWKSet jwkSet;

	public ResponseEntity<Map<String, Object>> jwks() {
		return jwks(null);
	}

	@GetMapping(path = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<Map<String, Object>> jwks(
		@RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) @Nullable String ifNoneMatch
	) {
		JWKSet publicSet = jwkSet.toPublicJWKSet();
		String strongEtag = computeStrongEtag(publicSet.toString());
		if (strongEtag.equals(ifNoneMatch)) {
			return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
				.header(HttpHeaders.CACHE_CONTROL, JWKS_CACHE_CONTROL)
				.header("CDN-Cache-Control", JWKS_CACHE_CONTROL)
				.header("Cache-Tag", "public-jwks")
				.eTag(strongEtag)
				.build();
		}
		return ResponseEntity.ok()
			.header(HttpHeaders.CACHE_CONTROL, JWKS_CACHE_CONTROL)
			.header("CDN-Cache-Control", JWKS_CACHE_CONTROL)
			.header("Cache-Tag", "public-jwks")
			.eTag(strongEtag)
			.body(publicSet.toJSONObject());
	}

	@GetMapping(path = "/.well-known/security.txt", produces = MediaType.TEXT_PLAIN_VALUE)
	public ResponseEntity<String> securityTxt() {
		return ResponseEntity.ok()
			.header(HttpHeaders.CACHE_CONTROL, SECURITY_TXT_CACHE_CONTROL)
			.header("CDN-Cache-Control", SECURITY_TXT_CACHE_CONTROL)
			.header("Cache-Tag", "public-security-txt")
			.body(SECURITY_TXT_BODY);
	}

	private static String computeStrongEtag(String canonicalJson) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
				.digest(canonicalJson.getBytes(StandardCharsets.UTF_8));
			return "\"jwks-" + HexFormat.of().formatHex(digest, 0, 8) + "\"";
		} catch (NoSuchAlgorithmException unavailableAlgorithm) {
			throw new IllegalStateException("SHA-256 digest unavailable", unavailableAlgorithm);
		}
	}
}
