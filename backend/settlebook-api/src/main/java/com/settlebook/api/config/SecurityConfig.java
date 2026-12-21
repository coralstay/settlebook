// ---
// title: settlebook-api/config/SecurityConfig
// description: '웹훅 서명 검증 체인과 OAuth 2.0 JSON 웹 토큰 체인을 분리한 이중 Spring Security 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-21'
// ---
// [왜] 외부 배달 플랫폼 웹훅(/webhooks/**)은 테넌트별 해시 기반 메시지 인증 코드 서명과 재전송 시간
//   창으로 인증하고, 콘솔 요청(/api/v1/**)은 RS256 JSON 웹 토큰과 역할 기반 접근 제어로 인증해야
//   하므로 서로 다른 두 보안 필터 체인을 격리할 필요가 있다.
// [동작] @EnableMethodSecurity로 메서드 단위 @PreAuthorize를 활성화한다. @Order(1) 체인은
//   /webhooks/** 요청을 무상태로 처리하며 UsernamePasswordAuthenticationFilter 앞에
//   WebhookSignatureVerificationFilter를 배치해 ROLE_WEBHOOK 권한을 요구한다. @Order(2) 체인은
//   교차 출처 자원 공유와 무상태 세션을 적용하고 헬스·프로메테우스·OpenAPI·로그인·토큰 갱신·
//   로그아웃 경로만 허용한 뒤, 나머지 경로는 RS256 JSON 웹 토큰의 role 클레임을 ROLE_ 접두사 권한으로
//   변환해 인증하고 BearerTokenAuthenticationFilter 뒤에 JwtTenantContextFilter를 연결해 테넌트 문맥을
//   바인딩한다.
// [확인] M2SecurityAndRulesIntegrationTest에서 이중 필터 체인·역할 기반 접근 제어(403)·웹훅 위변조 및
//   만료 차단(401)·정상 서명 수락(202)을 검증했고, M3HardeningAndEdgeCaseTest에서 정지 테넌트 웹훅
//   차단(401)과 교차 출처 자원 공유 프리플라이트 헤더를, M4ReconciliationAndQueryOptimizationTest에서
//   공개 /v3/api-docs 접근을, ArchitectureBoundaryTest에서 보호 엔드포인트 @PreAuthorize 누락 방지를 검증함.
// [한계] 교차 사이트 요청 위조 보호가 비활성화되어 있어 HttpOnly 리프레시 쿠키 엔드포인트
//   (/api/v1/auth/refresh, /logout)의 교차 사이트 방어는 쿠키의 SameSite=Strict 정책과 허용 출처 목록에
//   의존한다. 또한 /actuator/prometheus와 /v3/api-docs가 permitAll이므로 운영 클러스터에서는 네트워크
//   정책이나 인그레스 수준 접근 통제가 병행되어야 한다.

package com.settlebook.api.config;

import com.settlebook.api.domain.auth.TenantWebhookSecretRepository;
import com.settlebook.api.domain.tenant.TenantRepository;
import com.settlebook.api.security.ApiRateLimitFilter;
import com.settlebook.api.security.JwtTenantContextFilter;
import com.settlebook.api.security.RateLimitProperties;
import com.settlebook.api.security.SecurityProperties;
import com.settlebook.api.security.WebhookSecretCipher;
import com.settlebook.api.security.WebhookSignatureVerificationFilter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Dual Spring Security filter chain architecture:
 * - Order(1): /webhooks/** -> stateless HMAC-SHA256 signature + replay window verification
 * - Order(2): /api/v1/** & ops -> OAuth 2.0 Resource Server RS256 JWT + RBAC + TenantContext binding + CORS
 */
@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(RateLimitProperties.class)
public class SecurityConfig {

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
	@Order(1)
	SecurityFilterChain webhookSecurityFilterChain(
		HttpSecurity http,
		TenantRepository tenantRepository,
		TenantWebhookSecretRepository secretRepository,
		SecurityProperties securityProperties,
		WebhookSecretCipher webhookSecretCipher,
		Clock clock,
		ApiRateLimitFilter apiRateLimitFilter
	) throws Exception {
		var webhookFilter = new WebhookSignatureVerificationFilter(
			tenantRepository, secretRepository, securityProperties, clock, webhookSecretCipher
		);
		return http
			.securityMatcher("/webhooks/**")
			.csrf(csrf -> csrf.disable())
			.headers(headers -> headers
				.httpStrictTransportSecurity(hsts -> hsts
					.includeSubDomains(true)
					.maxAgeInSeconds(63_072_000L)
					.preload(true))
				.contentTypeOptions(Customizer.withDefaults())
				.frameOptions(frame -> frame.deny())
				.referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
				.contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'")))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.addFilterBefore(webhookFilter, UsernamePasswordAuthenticationFilter.class)
			.addFilterBefore(apiRateLimitFilter, WebhookSignatureVerificationFilter.class)
			.authorizeHttpRequests(auth -> auth.anyRequest().hasRole("WEBHOOK"))
			.build();
	}

	@Bean
	@Order(2)
	SecurityFilterChain swaggerDocsSecurityFilterChain(HttpSecurity http) throws Exception {
		return http
			.securityMatcher("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
			.csrf(csrf -> csrf.disable())
			.headers(headers -> headers
				.httpStrictTransportSecurity(hsts -> hsts
					.includeSubDomains(true)
					.maxAgeInSeconds(63_072_000L)
					.preload(true))
				.contentTypeOptions(Customizer.withDefaults())
				.frameOptions(frame -> frame.deny())
				.referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
				.contentSecurityPolicy(csp -> csp.policyDirectives(
					"default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'"
				)))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
			.build();
	}

	@Bean
	@Order(3)
	SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, ApiRateLimitFilter apiRateLimitFilter) throws Exception {
		var jwtTenantFilter = new JwtTenantContextFilter();
		return http
			.cors(Customizer.withDefaults())
			.csrf(csrf -> csrf.disable())
			.headers(headers -> headers
				.httpStrictTransportSecurity(hsts -> hsts
					.includeSubDomains(true)
					.maxAgeInSeconds(63_072_000L)
					.preload(true))
				.contentTypeOptions(Customizer.withDefaults())
				.frameOptions(frame -> frame.deny())
				.referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
				.permissionsPolicyHeader(p -> p.policy("camera=(), microphone=(), geolocation=()"))
				.contentSecurityPolicy(csp -> csp.policyDirectives(
					"default-src 'none'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'"
				)))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
				.requestMatchers("/.well-known/jwks.json").permitAll()
				.requestMatchers("/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
				.anyRequest().authenticated())
			.oauth2ResourceServer(oauth2 -> oauth2
				.jwt(jwt -> jwt.jwtAuthenticationConverter(roleJwtAuthenticationConverter())))
			.addFilterBefore(apiRateLimitFilter, BearerTokenAuthenticationFilter.class)
			.addFilterAfter(jwtTenantFilter, BearerTokenAuthenticationFilter.class)
			.build();
	}

	@Bean
	CorsConfigurationSource corsConfigurationSource(
		@Value("${settlebook.cors.allowed-origins:http://localhost:5173,http://localhost:3001,http://localhost:3000,http://127.0.0.1:3000}") String allowedOriginsCsv,
		@Value("${settlebook.cors.allowed-origin-patterns:}") String allowedOriginPatternsCsv
	) {
		List<String> origins = Arrays.stream(allowedOriginsCsv.split(","))
			.map(String::trim)
			.filter(s -> !s.isBlank())
			.toList();
		List<String> originPatterns = Arrays.stream(allowedOriginPatternsCsv.split(","))
			.map(String::trim)
			.filter(s -> !s.isBlank())
			.toList();
		for (String pattern : originPatterns) {
			String normalized = pattern.toLowerCase(java.util.Locale.ROOT);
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
		config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Requested-With", "X-Settlebook-Cohort"));
		config.setExposedHeaders(List.of("X-Settlebook-Revision", "Retry-After", "X-RateLimit-Limit", "X-RateLimit-Remaining"));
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
