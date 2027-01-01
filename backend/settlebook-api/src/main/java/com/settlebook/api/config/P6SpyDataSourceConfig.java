// ---
// title: settlebook-api/config/P6SpyDataSourceConfig
// description: '기본 HikariCP DataSource 최상단을 P6DataSource로 안전하게 래핑하고 요청 단위 N+1 카운터 필터를 등록하는 Spring 설정'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] JDBC URL을 jdbc:p6spy:로 변경하거나 서드파티 Spring Boot 3 전용 스타터에 의존하지 않고,
//   Spring Boot 4.2 + Java 25 AOT 환경에서 JPA·jOOQ·JdbcTenantTransactionExecutor가 공유하는 기본 DataSource만
//   P6DataSource로 투명 래핑하면서 Flyway 관리자 DataSource 격리를 유지해야 한다.
// [동작] BeanPostProcessor가 'dataSource' 빈을 P6DataSource로 감싸 SettlebookP6SpyJdbcEventListener를 인스턴스 단위로 주입하고,
//   P6SpyRequestScopeFilter가 모든 HTTP 요청의 N+1 카운터 생명주기를 try/finally로 정리한다.
// [확인] P6SpySqlObservabilityIntegrationTest 및 전체 PostgreSQL 18 통합 스위트로 검증한다.
// [한계] P6Spy 비활성화(settlebook.sql-observability.p6spy.enabled=false) 시 원본 DataSource를 래핑 없이 반환한다.

package com.settlebook.api.config;

import com.p6spy.engine.spy.P6DataSource;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import javax.sql.DataSource;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Wraps the primary application DataSource with P6DataSource so JPA, jOOQ, and RLS plumbing share one safe SQL telemetry stream.
 */
@Configuration
@EnableConfigurationProperties(P6SpyObservabilityProperties.class)
public class P6SpyDataSourceConfig {

	@Bean
	P6SpySqlTelemetryRegistry p6SpySqlTelemetryRegistry(
		P6SpyObservabilityProperties properties,
		ObjectProvider<MeterRegistry> meterRegistryProvider
	) {
		return new P6SpySqlTelemetryRegistry(properties, meterRegistryProvider);
	}

	@Bean
	static BeanPostProcessor p6SpyPrimaryDataSourcePostProcessor(
		ObjectProvider<P6SpyObservabilityProperties> propertiesProvider,
		ObjectProvider<P6SpySqlTelemetryRegistry> registryProvider
	) {
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
				if (!"dataSource".equals(beanName) || !(bean instanceof DataSource rawDataSource) || bean instanceof P6DataSource) {
					return bean;
				}
				P6SpyObservabilityProperties properties = propertiesProvider.getIfAvailable();
				P6SpySqlTelemetryRegistry registry = registryProvider.getIfAvailable();
				if (properties == null || registry == null || !properties.isEnabled()) {
					return bean;
				}
				P6DataSource wrapped = new P6DataSource(rawDataSource);
				SettlebookP6SpyJdbcEventListener listener = new SettlebookP6SpyJdbcEventListener(registry);
				wrapped.setJdbcEventListenerFactory(() -> listener);
				return wrapped;
			}
		};
	}

	@Bean
	FilterRegistrationBean<OncePerRequestFilter> p6SpyRequestScopeFilterRegistration(
		P6SpySqlTelemetryRegistry telemetryRegistry
	) {
		OncePerRequestFilter scopeFilter = new OncePerRequestFilter() {
			@Override
			protected void doFilterInternal(
				HttpServletRequest request,
				HttpServletResponse response,
				FilterChain filterChain
			) throws ServletException, IOException {
				telemetryRegistry.beginRequestScope();
				try {
					filterChain.doFilter(request, response);
				} finally {
					telemetryRegistry.clearRequestScope();
				}
			}
		};
		FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(scopeFilter);
		registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
		return registration;
	}
}
