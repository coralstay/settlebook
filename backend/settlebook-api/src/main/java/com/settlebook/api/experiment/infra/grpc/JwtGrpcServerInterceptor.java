// ---
// title: settlebook-api/experiment/infra/grpc/JwtGrpcServerInterceptor
// description: 'gRPC Metadata의 RS256 Bearer 토큰을 Spring JwtDecoder로 검증해 역할·테넌트를 gRPC Context에 바인딩하는 인터셉터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2027-01-01'
// ---
// [왜] gRPC 서버는 Spring Security HTTP 필터 체인을 거치지 않으므로 REST API와 동일한 RS256 공개키 검증 및
//   역할·테넌트 컨텍스트 바인딩을 gRPC 인터셉터 계층에서 강제해야 한다.
// [동작] Metadata의 authorization 헤더에서 Bearer JWT를 추출해 JwtDecoder로 서명·만료를 검증하고,
//   실패 시 Status.UNAUTHENTICATED로 즉시 종료하며 성공 시 role·tenantId를 Context.Key에 바인딩해 호출을 이어간다.
// [확인] ExperimentGrpcIntegrationTest(무토큰·위조 토큰 UNAUTHENTICATED, 정상 토큰 인가)로 검증한다.
// [한계] 상호 전송 계층 보안(mTLS) 클라이언트 인증서 검증은 포함하지 않으며 OAuth 2.0 Bearer RS256 JWT 기준으로 인증한다.

package com.settlebook.api.experiment.infra.grpc;

import com.settlebook.api.kernel.DatabaseSaturationDetector;
import com.settlebook.api.security.application.AccessTokenPrincipalVerifier;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * Authenticates gRPC requests using the exact same RS256 JwtDecoder and live AccessTokenPrincipalVerifier as HTTP.
 */
@Component
@RequiredArgsConstructor
class JwtGrpcServerInterceptor implements ServerInterceptor {

	static final Metadata.Key<String> AUTHORIZATION_KEY =
		Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
	static final Context.Key<String> ROLE_CTX_KEY = Context.key("settlebook.grpc.role");
	static final Context.Key<UUID> TENANT_CTX_KEY = Context.key("settlebook.grpc.tenantId");

	private final JwtDecoder jwtDecoder;
	private final AccessTokenPrincipalVerifier principalVerifier;

	@Override
	public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
		ServerCall<ReqT, RespT> call,
		Metadata headers,
		ServerCallHandler<ReqT, RespT> next
	) {
		String authHeader = headers.get(AUTHORIZATION_KEY);
		if (authHeader == null || !authHeader.startsWith("Bearer ") || authHeader.length() <= 7) {
			return closeWithStatus(call, Status.UNAUTHENTICATED.withDescription("Missing Bearer JWT in gRPC metadata"));
		}

		Jwt jwt = decodeJwtOrNull(authHeader.substring(7).trim());
		if (jwt == null) {
			return closeWithStatus(call, Status.UNAUTHENTICATED.withDescription("Invalid or expired JWT"));
		}

		ParsedGrpcClaims claims = parseClaimsOrNull(jwt);
		if (claims == null) {
			return closeWithStatus(call, Status.UNAUTHENTICATED.withDescription("Invalid or missing JWT claims"));
		}

		Status revocationStatus = verifyLivePrincipal(claims);
		if (revocationStatus != null) {
			return closeWithStatus(call, revocationStatus);
		}

		Context grpcContext = Context.current()
			.withValue(ROLE_CTX_KEY, claims.role())
			.withValue(TENANT_CTX_KEY, claims.tenantId());
		return Contexts.interceptCall(grpcContext, call, headers, next);
	}

	private @Nullable Jwt decodeJwtOrNull(String rawToken) {
		try {
			return jwtDecoder.decode(rawToken);
		} catch (JwtException jwtException) {
			return null;
		}
	}

	private @Nullable ParsedGrpcClaims parseClaimsOrNull(Jwt jwt) {
		String role = jwt.getClaimAsString("role");
		UUID userId = parseRequiredUuid(jwt.getSubject());
		if (role == null || role.isBlank() || userId == null) {
			return null;
		}
		OptionalClaim<UUID> tenantId = parseOptionalUuidClaim(jwt, "tenant_id");
		OptionalClaim<UUID> sessionFamilyId = parseOptionalUuidClaim(jwt, "sid");
		OptionalClaim<Long> passwordVersionMillis = parseOptionalLongClaim(jwt, "pwd_ver");
		if (!tenantId.valid() || !sessionFamilyId.valid() || !passwordVersionMillis.valid()) {
			return null;
		}
		return new ParsedGrpcClaims(
			userId,
			tenantId.value(),
			sessionFamilyId.value(),
			role,
			passwordVersionMillis.value()
		);
	}

	private @Nullable Status verifyLivePrincipal(ParsedGrpcClaims claims) {
		try {
			AccessTokenPrincipalVerifier.VerificationResult verification = principalVerifier.verifyActivePrincipal(
				claims.userId(),
				claims.tenantId(),
				claims.sessionFamilyId(),
				claims.role(),
				claims.passwordVersionMillis(),
				true
			);
			return verification.active()
				? null
				: Status.UNAUTHENTICATED.withDescription("Access token is no longer active");
		} catch (RuntimeException lookupException) {
			if (DatabaseSaturationDetector.isDatabaseSaturation(lookupException)) {
				return Status.UNAVAILABLE.withDescription("Database temporarily busy; please retry shortly");
			}
			return Status.INTERNAL.withDescription("Unable to verify live session state");
		}
	}

	private static <ReqT, RespT> ServerCall.Listener<ReqT> closeWithStatus(ServerCall<ReqT, RespT> call, Status status) {
		call.close(status, new Metadata());
		return new ServerCall.Listener<>() {};
	}

	private static @Nullable UUID parseRequiredUuid(@Nullable String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		try {
			return UUID.fromString(raw.trim());
		} catch (IllegalArgumentException parseException) {
			return null;
		}
	}

	private static OptionalClaim<UUID> parseOptionalUuidClaim(Jwt jwt, String claimName) {
		Object rawClaim = jwt.getClaim(claimName);
		if (rawClaim == null) {
			return OptionalClaim.absent();
		}
		if (!(rawClaim instanceof String rawText) || rawText.isBlank()) {
			return OptionalClaim.invalid();
		}
		UUID parsed = parseRequiredUuid(rawText);
		return parsed != null ? OptionalClaim.present(parsed) : OptionalClaim.invalid();
	}

	private static OptionalClaim<Long> parseOptionalLongClaim(Jwt jwt, String claimName) {
		Object rawValue = jwt.getClaim(claimName);
		if (rawValue == null) {
			return OptionalClaim.absent();
		}
		if (rawValue instanceof Integer || rawValue instanceof Long) {
			return OptionalClaim.present(((Number) rawValue).longValue());
		}
		if (rawValue instanceof String stringValue && !stringValue.isBlank()) {
			try {
				return OptionalClaim.present(Long.parseLong(stringValue.trim()));
			} catch (NumberFormatException parseException) {
				return OptionalClaim.invalid();
			}
		}
		return OptionalClaim.invalid();
	}

	private record OptionalClaim<T>(boolean valid, @Nullable T value) {
		static <T> OptionalClaim<T> absent() {
			return new OptionalClaim<>(true, null);
		}

		static <T> OptionalClaim<T> present(T value) {
			return new OptionalClaim<>(true, value);
		}

		static <T> OptionalClaim<T> invalid() {
			return new OptionalClaim<>(false, null);
		}
	}

	private record ParsedGrpcClaims(
		UUID userId,
		@Nullable UUID tenantId,
		@Nullable UUID sessionFamilyId,
		String role,
		@Nullable Long passwordVersionMillis
	) {
	}
}
