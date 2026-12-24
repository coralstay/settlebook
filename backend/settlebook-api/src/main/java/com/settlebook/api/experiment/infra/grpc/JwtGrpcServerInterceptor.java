// ---
// title: settlebook-api/experiment/infra/grpc/JwtGrpcServerInterceptor
// description: 'gRPC Metadata의 RS256 Bearer 토큰을 Spring JwtDecoder로 검증해 역할·테넌트를 gRPC Context에 바인딩하는 인터셉터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] gRPC 서버는 Spring Security HTTP 필터 체인을 거치지 않으므로 REST API와 동일한 RS256 공개키 검증 및
//   역할·테넌트 컨텍스트 바인딩을 gRPC 인터셉터 계층에서 강제해야 한다.
// [동작] Metadata의 authorization 헤더에서 Bearer JWT를 추출해 JwtDecoder로 서명·만료를 검증하고,
//   실패 시 Status.UNAUTHENTICATED로 즉시 종료하며 성공 시 role·tenantId를 Context.Key에 바인딩해 호출을 이어간다.
// [확인] ExperimentGrpcIntegrationTest(무토큰·위조 토큰 UNAUTHENTICATED, 정상 토큰 인가)로 검증한다.
// [한계] 상호 전송 계층 보안(mTLS) 클라이언트 인증서 검증은 포함하지 않으며 OAuth 2.0 Bearer RS256 JWT 기준으로 인증한다.

package com.settlebook.api.experiment.infra.grpc;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * Authenticates gRPC requests using the exact same RS256 JwtDecoder as the Spring Security HTTP chain.
 */
@Component
@RequiredArgsConstructor
class JwtGrpcServerInterceptor implements ServerInterceptor {

	static final Metadata.Key<String> AUTHORIZATION_KEY =
		Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
	static final Context.Key<String> ROLE_CTX_KEY = Context.key("settlebook.grpc.role");
	static final Context.Key<UUID> TENANT_CTX_KEY = Context.key("settlebook.grpc.tenantId");

	private final JwtDecoder jwtDecoder;

	@Override
	public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
		ServerCall<ReqT, RespT> call,
		Metadata headers,
		ServerCallHandler<ReqT, RespT> next
	) {
		String authHeader = headers.get(AUTHORIZATION_KEY);
		if (authHeader == null || !authHeader.startsWith("Bearer ") || authHeader.length() <= 7) {
			call.close(Status.UNAUTHENTICATED.withDescription("Missing Bearer JWT in gRPC metadata"), new Metadata());
			return new ServerCall.Listener<>() {};
		}

		String rawToken = authHeader.substring(7).trim();
		Jwt jwt;
		try {
			jwt = jwtDecoder.decode(rawToken);
		} catch (JwtException jwtException) {
			call.close(Status.UNAUTHENTICATED.withDescription("Invalid or expired JWT"), new Metadata());
			return new ServerCall.Listener<>() {};
		}

		String role = jwt.getClaimAsString("role");
		if (role == null || role.isBlank()) {
			call.close(Status.UNAUTHENTICATED.withDescription("Missing role claim in JWT"), new Metadata());
			return new ServerCall.Listener<>() {};
		}

		UUID tenantId = parseUuidClaim(jwt.getClaimAsString("tenant_id"));
		Context grpcContext = Context.current()
			.withValue(ROLE_CTX_KEY, role)
			.withValue(TENANT_CTX_KEY, tenantId);
		return Contexts.interceptCall(grpcContext, call, headers, next);
	}

	private static UUID parseUuidClaim(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		try {
			return UUID.fromString(raw);
		} catch (IllegalArgumentException parseException) {
			return null;
		}
	}
}
