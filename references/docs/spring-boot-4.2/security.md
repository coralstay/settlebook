---
title: "Spring Boot 4.2 — Spring Security"
category: "spring-boot-4.2"
source_url: "https://docs.spring.io/spring-boot/reference/web/spring-security.html"
fetched_at: "2026-12-13T10:17:59Z"
http_status: 200
---

# Spring Boot 4.2 — Spring Security

> 원문 공식 문서: https://docs.spring.io/spring-boot/reference/web/spring-security.html (수집 시각: 2026-12-13T10:17:59Z)

Spring Security :: Spring Boot


   Search


   Edit this Page    GitHub Project    Stack Overflow


# Spring Security


If Spring Security is on the classpath, then web applications are secured by default. This includes securing Spring Boot’s `/error` endpoint. Spring Boot relies on Spring Security’s content-negotiation strategy to determine whether to use `httpBasic` or `formLogin`. To add method-level security to a web application, you can also add `@EnableMethodSecurity` with your desired settings. Additional information can be found in the Spring Security Reference Guide.


The default `UserDetailsService` has a single user. The user name is `user`, and the password is random and is printed at WARN level when the application starts, as shown in the following example:


```
Using generated security password: 78fa095d-3f4c-48b1-ad50-e24c31d5cf35

This generated password is for development use only. Your security configuration must be updated before running your application in production.
```


     If you fine-tune your logging configuration, ensure that the `org.springframework.boot.security.autoconfigure` category is set to log `WARN`-level messages. Otherwise, the default password is not printed.


You can change the username and password by providing a `spring.security.user.name` and `spring.security.user.password`.


The basic features you get by default in a web application are:


-
A `UserDetailsService` (or `ReactiveUserDetailsService` in case of a WebFlux application) bean with in-memory store and a single user with a generated password (see `SecurityProperties.User` for the properties of the user).

-
Form-based login or HTTP Basic security (depending on the `Accept` header in the request) for the entire application (including actuator endpoints if actuator is on the classpath).

-
A `DefaultAuthenticationEventPublisher` for publishing authentication events.


You can provide a different `AuthenticationEventPublisher` by adding a bean for it.


## MVC Security


The default security configuration is implemented in `ServletWebSecurityAutoConfiguration` and `UserDetailsServiceAutoConfiguration`.


To completely switch off the default web application security configuration, including Actuator security, or to combine multiple Spring Security components such as OAuth2 Client and Resource Server, add a bean of type `SecurityFilterChain` (doing so does not disable the `UserDetailsService` configuration). To also switch off the `UserDetailsService` configuration, add a bean of type `UserDetailsService`, `AuthenticationProvider`, or `AuthenticationManager`.


The auto-configuration of a `UserDetailsService` will also back off when any of the following Spring Security modules is on the classpath:


-
`spring-security-oauth2-client`

-
`spring-security-oauth2-resource-server`

-
`spring-security-saml2-service-provider`


To use `UserDetailsService` in addition to one or more of these dependencies, define your own `InMemoryUserDetailsManager` bean.


Access rules can be overridden by adding a custom `SecurityFilterChain` bean. Spring Boot provides convenience methods that can be used to override access rules for actuator endpoints and static resources. `EndpointRequest` can be used to create a `RequestMatcher` that is based on the `management.endpoints.web.base-path` property. `PathRequest` can be used to create a `RequestMatcher` for resources in commonly used locations.


## WebFlux Security


Similar to Spring MVC applications, you can secure your WebFlux applications by adding the `spring-boot-starter-security` dependency. The default security configuration is implemented in `ReactiveWebSecurityAutoConfiguration` and `ReactiveUserDetailsServiceAutoConfiguration`. In addition to reactive web applications, the latter is also auto-configured when RSocket is in use. `ReactiveWebSecurityAutoConfiguration` imports `WebFluxSecurityConfiguration` for web security. `ReactiveUserDetailsServiceAutoConfiguration` auto-configures authentication.


To completely switch off the default web application security configuration, including Actuator security, add a bean of type `WebFilterChainProxy` (doing so does not disable the `ReactiveUserDetailsService` configuration). To also switch off the `ReactiveUserDetailsService` configuration, add a bean of type `ReactiveUserDetailsService` or `ReactiveAuthenticationManager`.


The auto-configuration of a `ReactiveUserDetailsService` will also back off when any of the following Spring Security modules is on the classpath:


-
`spring-security-oauth2-client`

-
`spring-security-oauth2-resource-server`

-
`spring-security-saml2-service-provider`


To use `ReactiveUserDetailsService` in addition to one or more of these dependencies, define your own `MapReactiveUserDetailsService` bean.


Access rules and the use of multiple Spring Security components such as OAuth 2 Client and Resource Server can be configured by adding a custom `SecurityWebFilterChain` bean. Spring Boot provides convenience methods that can be used to override access rules for actuator endpoints and static resources. `EndpointRequest` can be used to create a `ServerWebExchangeMatcher` that is based on the `management.endpoints.web.base-path` property.


`PathRequest` can be used to create a `ServerWebExchangeMatcher` for resources in commonly used locations.


For example, you can customize your security configuration by adding something like:


```
import org.springframework.boot.security.autoconfigure.web.reactive.PathRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;

import static org.springframework.security.config.Customizer.withDefaults;

@Configuration(proxyBeanMethods = false)
public class MyWebFluxSecurityConfiguration {

	@Bean
	public SecurityWebFilterChain springSecurityFilterChain(ServerHttpSecurity http) {
		http.authorizeExchange((exchange) -> {
			exchange.matchers(PathRequest.toStaticResources().atCommonLocations()).permitAll();
			exchange.pathMatchers("/foo", "/bar").authenticated();
		});
		http.formLogin(withDefaults());
		return http.build();
	}

}
```


## OAuth2


OAuth2 is a widely used authorization framework. For details of how to configure and use OAuth2 with your web applications, see the “OAuth2” section of under “Security”.


## SAML 2.0


SAML v2.0 is a widely adopted framework for exchanging security information between online business partners. For details of how to configure and use SAML 2.0 with your web applications, see the “SAML 2.0” section under “Security”.


-
 Spring Boot

   Stable
-   4.2.0
-   4.1.3
-   4.0.10
-   3.5.16
-   3.4.13
-   3.3.13

   Snapshot
-   4.2.1-SNAPSHOT
-   4.1.4-SNAPSHOT
-   4.0.11-SNAPSHOT

-  Related Spring Documentation
-   Spring Boot
-   Spring Framework
-   Spring Cloud
-   Spring Cloud Build
-   Spring Cloud Bus
-   Spring Cloud Circuit Breaker
-   Spring Cloud Commons
-   Spring Cloud Config
-   Spring Cloud Consul
-   Spring Cloud Contract
-   Spring Cloud Function
-   Spring Cloud Gateway
-   Spring Cloud Kubernetes
-   Spring Cloud Netflix
-   Spring Cloud OpenFeign
-   Spring Cloud Stream
-   Spring Cloud Task
-   Spring Cloud Vault
-   Spring Cloud Zookeeper
-   Spring Data
-   Spring Data Cassandra
-   Spring Data Commons
-   Spring Data Couchbase
-   Spring Data Elasticsearch
-   Spring Data JPA
-   Spring Data KeyValue
-   Spring Data LDAP
-   Spring Data MongoDB
-   Spring Data Neo4j
-   Spring Data Redis
-   Spring Data JDBC & R2DBC
-   Spring Data REST
-   Spring Integration
-   Spring Batch
-    Spring Security
-   Spring Authorization Server
-   Spring LDAP
-   Spring Security Kerberos
-   Spring Session
-   Spring Vault
-   Spring AI
-   Spring AMQP
-   Spring CLI
-   Spring GraphQL
-   Spring for Apache Kafka
-   Spring Modulith
-   Spring for Apache Pulsar
-   Spring Shell    All Docs...


 Search in all Spring Docs
