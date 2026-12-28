// ---
// title: settlebook-api/config/SecurityConfig
// description: '웹훅 서명 검증 체인·OpenAPI 문서 체인·OAuth 2.0 RS256 JWT API 체인을 분리하고 보안 헤더(HSTS·COOP·CORP·CSP·Permissions-Policy·no-store)를 강제하는 Spring Security 설정'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-28'
// ---
// [왜] 외부 배달 플랫폼 웹훅(/webhooks/**), OpenAPI 문서(/v3/api-docs/**), 콘솔 REST API(/api/v1/**)는
//   서로 다른 인증 수단과 콘텐츠 보안 정책을 요구하므로 3개 필터 체인으로 격리하고, 모든 응답에 OWASP·KISA 기준
//   보안 헤더(HSTS preload·COOP·CORP·Permissions-Policy·API 기본 Cache-Control: no-store, private)를 일관 적용해야 한다.
// [동작] @Order(1) 웹훅 체인은 HMAC-SHA256 서명·재전송 창·IP 속도 제한을 강제하고, @Order(2) 문서 체인은
//   settlebook.security.public-docs-enabled 토글에 따라 공개 또는 관리자 권한을 적용하며, @Order(3) API 체인은
//   RS256 JWT·역할 기반 접근 제어·JwtTenantContextFilter·기본 no-store, private 캐시 제어와 /.well-known/{jwks.json,security.txt}를 제공한다.
// [확인] M2SecurityAndRulesIntegrationTest, M3HardeningAndEdgeCaseTest, ComplianceHardeningIntegrationTest 및
//   ArchitectureBoundaryTest(./gradlew check)로 검증한다.
// [한계] 교차 사이트 요청 위조 방어는 HttpOnly·Secure·SameSite=Strict 리프레시 쿠키와 명시적 CORS 허용 출처 목록에 의존한다.

package com.settlebook.api.config;

import com.settlebook.api.security.application.AccessTokenPrincipalVerifier;
import com.settlebook.api.security.infra.filter.ApiRateLimitFilter;
import com.settlebook.api.security.infra.filter.JwtTenantContextFilter;
import com.settlebook.api.security.infra.config.RateLimitProperties;
import com.settlebook.api.security.infra.config.SecurityProperties;
import com.settlebook.api.security.application.WebhookCredentialResolver;
import com.settlebook.api.security.infra.filter.PubSubPushAuthenticationFilter;
import com.settlebook.api.security.infra.filter.WebhookSignatureVerificationFilter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Three-chain Spring Security architecture:
 * - Order(1): /webhooks/** -> stateless HMAC-SHA256 signature + replay window + rate limit
 * - Order(2): /v3/api-docs/** & /swagger-ui/** -> configurable public or admin-only OpenAPI docs
 * - Order(3): /api/v1/** & ops -> OAuth 2.0 RS256 JWT + RBAC + TenantContext + strict security headers
 */
@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(RateLimitProperties.class)
public class SecurityConfig {

	private static final long HSTS_MAX_AGE_SECONDS = 63_072_000L; // 2 years (preload standard)
	private static final String STRICT_PERMISSIONS_POLICY =
		"camera=(), microphone=(), geolocation=(), payment=(), usb=()";
	private static final String STRICT_API_CSP =
		"default-src 'none'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'";
	private static final String SWAGGER_CSP =
		"default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
			+ "img-src 'self' data:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'";

	@Bean
	ApiRateLimitFilter apiRateLimitFilter(
		RateLimitProperties rateLimitProperties,
		Clock clock,
		MeterRegistry meterRegistry
	) {
		return new ApiRateLimitFilter(rateLimitProperties, clock, meterRegistry);
	}

	@Bean
	FilterRegistrationBean<ApiRateLimitFilter> disableAutoServletRegistrationForRateLimitFilter(
		ApiRateLimitFilter apiRateLimitFilter
	) {
		FilterRegistrationBean<ApiRateLimitFilter> registration = new FilterRegistrationBean<>(apiRateLimitFilter);
		registration.setEnabled(false);
		return registration;
	}

	@Bean
	JwtTenantContextFilter jwtTenantContextFilter(
		AccessTokenPrincipalVerifier accessTokenPrincipalVerifier,
		MeterRegistry meterRegistry
	) {
		return new JwtTenantContextFilter(accessTokenPrincipalVerifier, meterRegistry);
	}

	@Bean
	FilterRegistrationBean<JwtTenantContextFilter> disableAutoServletRegistrationForJwtTenantFilter(
		JwtTenantContextFilter jwtTenantContextFilter
	) {
		FilterRegistrationBean<JwtTenantContextFilter> registration = new FilterRegistrationBean<>(jwtTenantContextFilter);
		registration.setEnabled(false);
		return registration;
	}

	@Bean
	@Order(0)
	SecurityFilterChain pubSubPushSecurityFilterChain(
		HttpSecurity http,
		@Value("${settlebook.pubsub.push-auth-mode:disabled}") String pushAuthMode,
		@Value("${settlebook.pubsub.push-verification-token:}") String pushVerificationToken,
		@Value("${settlebook.pubsub.push-expected-service-account:}") String pushExpectedServiceAccount,
		@Value("${settlebook.pubsub.push-expected-audience:}") String pushExpectedAudience,
		@Value("${settlebook.pubsub.push-google-jwks-uri:https://www.googleapis.com/oauth2/v3/certs}") String googleJwksUri
	) throws Exception {
		var pubSubPushFilter = new PubSubPushAuthenticationFilter(
			pushAuthMode,
			pushVerificationToken,
			pushExpectedServiceAccount,
			pushExpectedAudience,
			googleJwksUri
		);
		return http
			.securityMatcher("/internal/pubsub/**")
			.csrf(csrf -> csrf.disable())
			.headers(headers -> applyCommonHardeningHeaders(headers, STRICT_API_CSP, true))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.addFilterBefore(pubSubPushFilter, UsernamePasswordAuthenticationFilter.class)
			.authorizeHttpRequests(auth -> auth.anyRequest().hasRole("PUBSUB_PUSH"))
			.build();
	}

	@Bean
	@Order(1)
	SecurityFilterChain webhookSecurityFilterChain(
		HttpSecurity http,
		WebhookCredentialResolver credentialResolver,
		SecurityProperties securityProperties,
		Clock clock,
		MeterRegistry meterRegistry,
		ApiRateLimitFilter apiRateLimitFilter
	) throws Exception {
		var webhookFilter = new WebhookSignatureVerificationFilter(
			credentialResolver, securityProperties, clock, meterRegistry
		);
		return http
			.securityMatcher("/webhooks/**")
			.csrf(csrf -> csrf.disable())
			.headers(headers -> applyCommonHardeningHeaders(headers, STRICT_API_CSP, true))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.addFilterBefore(webhookFilter, UsernamePasswordAuthenticationFilter.class)
			.addFilterBefore(apiRateLimitFilter, WebhookSignatureVerificationFilter.class)
			.authorizeHttpRequests(auth -> auth.anyRequest().hasRole("WEBHOOK"))
			.build();
	}

	@Bean
	@Order(2)
	SecurityFilterChain swaggerDocsSecurityFilterChain(
		HttpSecurity http,
		ApiRateLimitFilter apiRateLimitFilter,
		JwtTenantContextFilter jwtTenantFilter,
		@Value("${settlebook.security.public-docs-enabled:true}") boolean publicDocsEnabled
	) throws Exception {
		return http
			.securityMatcher("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
			.csrf(csrf -> csrf.disable())
			.headers(headers -> applyCommonHardeningHeaders(headers, SWAGGER_CSP, false))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> {
				if (publicDocsEnabled) {
					auth.anyRequest().permitAll();
				} else {
					auth.anyRequest().hasAnyRole("SUPER_ADMIN", "TENANT_ADMIN");
				}
			})
			.oauth2ResourceServer(oauth2 -> oauth2
				.jwt(jwt -> jwt.jwtAuthenticationConverter(roleJwtAuthenticationConverter())))
			.addFilterBefore(apiRateLimitFilter, BearerTokenAuthenticationFilter.class)
			.addFilterAfter(jwtTenantFilter, BearerTokenAuthenticationFilter.class)
			.build();
	}

	@Bean
	@Order(3)
	SecurityFilterChain apiSecurityFilterChain(
		HttpSecurity http,
		ApiRateLimitFilter apiRateLimitFilter,
		JwtTenantContextFilter jwtTenantFilter
	) throws Exception {
		return http
			.cors(Customizer.withDefaults())
			.csrf(csrf -> csrf.disable())
			.headers(headers -> applyCommonHardeningHeaders(headers, STRICT_API_CSP, true))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
				.requestMatchers("/.well-known/jwks.json", "/.well-known/security.txt").permitAll()
				.requestMatchers("/api/v1/public/**").permitAll()
				.requestMatchers("/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
				.anyRequest().authenticated())
			.oauth2ResourceServer(oauth2 -> oauth2
				.jwt(jwt -> jwt.jwtAuthenticationConverter(roleJwtAuthenticationConverter())))
			.addFilterBefore(apiRateLimitFilter, BearerTokenAuthenticationFilter.class)
			.addFilterAfter(jwtTenantFilter, BearerTokenAuthenticationFilter.class)
			.build();
	}

	private static void applyCommonHardeningHeaders(
		HeadersConfigurer<HttpSecurity> headers,
		String cspPolicy,
		boolean enforcePrivateNoStoreFallback
	) {
		headers
			.httpStrictTransportSecurity(hsts -> hsts
				.includeSubDomains(true)
				.maxAgeInSeconds(HSTS_MAX_AGE_SECONDS)
				.preload(true))
			.contentTypeOptions(Customizer.withDefaults())
			.frameOptions(frame -> frame.deny())
			.referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
			.permissionsPolicyHeader(permissionsPolicy -> permissionsPolicy.policy(STRICT_PERMISSIONS_POLICY))
			.contentSecurityPolicy(csp -> csp.policyDirectives(cspPolicy))
			.addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Opener-Policy", "same-origin"))
			.addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Resource-Policy", "same-origin"));

		if (enforcePrivateNoStoreFallback) {
			headers.cacheControl(cache -> cache.disable());
			headers.addHeaderWriter(defaultPrivateNoStoreWriter());
		}
	}

	private static HeaderWriter defaultPrivateNoStoreWriter() {
		return (request, response) -> {
			if (!response.containsHeader(HttpHeaders.CACHE_CONTROL)) {
				response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store, private");
				response.setHeader(HttpHeaders.PRAGMA, "no-cache");
			}
			if (!response.containsHeader("CDN-Cache-Control")) {
				response.setHeader("CDN-Cache-Control", "no-store");
			}
		};
	}

	@Bean
	CorsConfigurationSource corsConfigurationSource(
		@Value("${settlebook.cors.allowed-origins:http://localhost:5173,http://localhost:3001,http://localhost:3000,http://127.0.0.1:3000}") String allowedOriginsCsv,
		@Value("${settlebook.cors.allowed-origin-patterns:}") String allowedOriginPatternsCsv
	) {
		List<String> origins = Arrays.stream(allowedOriginsCsv.split(","))
			.map(String::trim)
			.filter(trimmedOrigin -> !trimmedOrigin.isBlank())
			.toList();
		List<String> originPatterns = Arrays.stream(allowedOriginPatternsCsv.split(","))
			.map(String::trim)
			.filter(trimmedPattern -> !trimmedPattern.isBlank())
			.toList();
		for (String pattern : originPatterns) {
			String normalized = pattern.toLowerCase(Locale.ROOT);
			if ("*".equals(normalized) || "http://*".equals(normalized) || "https://*".equals(normalized)) {
				throw new IllegalArgumentException(
					"Wildcard CORS origin pattern is forbidden with allowCredentials=true: " + pattern
				);
			}
		}
		CorsConfiguration config = new CorsConfiguration();
		config.setAllowedOrigins(origins);
		if (!originPatterns.isEmpty()) {
			config.setAllowedOriginPatterns(originPatterns);
		}
		config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
		config.setAllowedHeaders(List.of(
			"Authorization",
			"Content-Type",
			"X-Requested-With",
			"X-Settlebook-Cohort",
			"X-Settlebook-Visitor"
		));
		config.setExposedHeaders(List.of(
			"X-Settlebook-Revision",
			"Retry-After",
			"X-RateLimit-Limit",
			"X-RateLimit-Remaining",
			"Cache-Status",
			"Server-Timing"
		));
		config.setAllowCredentials(true);
		config.setMaxAge(3600L);

		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/api/**", config);
		return source;
	}

	private JwtAuthenticationConverter roleJwtAuthenticationConverter() {
		JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
		converter.setJwtGrantedAuthoritiesConverter(jwt -> {
			String role = jwt.getClaimAsString("role");
			if (role == null || role.isBlank()) {
				return List.of();
			}
			return List.of(new SimpleGrantedAuthority("ROLE_" + role));
		});
		return converter;
	}
}
