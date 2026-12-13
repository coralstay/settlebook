package com.togi.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * M1 baseline security configuration (secure-by-default).
 * Expanded in M2 into dual filter chains: JWT + RBAC for /api/v1/** and HMAC signature verification for /webhooks/**.
 */
@Configuration
public class SecurityConfig {

	@Bean
	SecurityFilterChain baselineSecurityFilterChain(HttpSecurity http) throws Exception {
		return http
			.csrf(csrf -> csrf.disable())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
				.anyRequest().authenticated())
			.build();
	}
}
