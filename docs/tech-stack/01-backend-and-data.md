---
title: settlebook 기술 스택 추적 — 01. 백엔드 · 데이터베이스 · 메시징
description: 'Java 25, Spring Boot 4.2, Spring Framework 7, Spring Security 7, JPA/Hibernate, jOOQ, Flyway, PostgreSQL 18, gRPC/Protobuf, Resilience4j, HikariCP, Gradle 등 핵심 백엔드·데이터 기술'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-02'
---

# 01. 백엔드 · 데이터베이스 · 메시징 (`settlebook`)

> 상위 지도: [`docs/tech-stack/README.md`](README.md) · 단일 정본: [`catalog.json`](catalog.json)

Java 25, Spring Boot 4.2, Spring Framework 7, Spring Security 7, JPA/Hibernate, jOOQ, Flyway, PostgreSQL 18, gRPC/Protobuf, Resilience4j, HikariCP, Gradle 등 핵심 백엔드·데이터 기술

## 목차

- [Java 25 (Eclipse Temurin) (`25` — 런타임 · 언어)](#java-25-eclipse-temurin-25)
- [Spring Boot (`4.2.0` — 애플리케이션 프레임워크)](#spring-boot-420)
- [Spring Framework (`7.x (Spring Boot 4.2.0 관리)` — 코어 컨테이너 · 웹 · 트랜잭션)](#spring-framework-7x-spring-boot-420-관리)
- [Spring Security (`7.x (Spring Boot 4.2.0 관리)` — 인증 · 인가 · 웹 보안)](#spring-security-7x-spring-boot-420-관리)
- [Spring Data JPA & Hibernate ORM (`Hibernate 7.x (Spring Boot 4.2.0 관리)` — 객체 관계 매핑 (ORM · 명령 모델))](#spring-data-jpa--hibernate-orm-hibernate-7x-spring-boot-420-관리)
- [jOOQ (`3.x (Spring Boot 4.2.0 관리)` — 타입 안전 SQL DSL (질의 · 고성능 쓰기))](#jooq-3x-spring-boot-420-관리)
- [Flyway (`11.x (Spring Boot 4.2.0 관리)` — 데이터베이스 스키마 마이그레이션)](#flyway-11x-spring-boot-420-관리)
- [PostgreSQL (`18 (운영 Cloud SQL · 통합 테스트)` — 관계형 데이터베이스)](#postgresql-18-운영-cloud-sql--통합-테스트)
- [gRPC Java & Protocol Buffers (`protoc 4.33.6 · plugin 0.9.5 · grpc-java` — 원격 프로시저 호출 · 직렬화)](#grpc-java--protocol-buffers-protoc-4336--plugin-095--grpc-java)
- [Resilience4j (`2.x (Spring Cloud 2026.0.0 관리)` — 회복 탄력성 · 장애 격리)](#resilience4j-2x-spring-cloud-202600-관리)
- [springdoc-openapi (`3.2.1` — API 명세 · 계약 자동화)](#springdoc-openapi-321)
- [Spring Cloud GCP Pub/Sub (`9.0.0` — 비동기 메시징 (GKE 선택 모드))](#spring-cloud-gcp-pubsub-900)
- [HikariCP (`6.x (Spring Boot 4.2.0 관리)` — JDBC 커넥션 풀)](#hikaricp-6x-spring-boot-420-관리)
- [Jackson 3 (tools.jackson) (`3.x (Spring Boot 4.2.0 관리)` — JSON 직렬화 · 역직렬화)](#jackson-3-toolsjackson-3x-spring-boot-420-관리)
- [Lombok · JSpecify · Jakarta Bean Validation (`Boot 4.2 관리 · JSpecify 1.0 · Jakarta Validation` — 컴파일 타임 코드 생성 · 널 안전성 · 입력 검증)](#lombok--jspecify--jakarta-bean-validation-boot-42-관리--jspecify-10--jakarta-validation)
- [OpenFeature Java SDK (CNCF) (`1.23.0` — 피처 플래그 표준 · 런타임 토글 라우팅)](#openfeature-java-sdk-cncf-1230)
- [Gradle (Kotlin DSL) (`9.9.4` — JVM 빌드 자동화)](#gradle-kotlin-dsl-994)
- [Caffeine (`3.3.1` — JVM 로컬 인메모리 캐시)](#caffeine-331)
- [Lettuce (Valkey / Redis Client) (`7.8.0.RELEASE` — 분산 캐시 · Key-Only Pub/Sub 클라이언트)](#lettuce-valkey--redis-client-780release)

---

## Java 25 (Eclipse Temurin) (`25`)

- **분류 · 역할**: `런타임 · 언어` — 가상 스레드(Virtual Threads), 압축 객체 헤더(Compact Object Headers), 사전 컴파일 캐시(Ahead-of-Time Cache), Record 불변 모델 기반 백엔드 런타임
- **왜 사용했는가 (Why)**: 서버리스(1 vCPU) 환경의 콜드 스타트 단축(AOT Cache), 저메모리 힙 밀도(Compact Object Headers), 고동시성 I/O(Virtual Threads)를 단일 장기 지원 런타임에서 확보하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 빌드 시 unpacked JAR과 -XX:AOTCacheOutput으로 클래스·메서드 프로파일을 사전 컴파일하고, 런타임에 가상 스레드와 64비트 압축 객체 헤더로 요청을 처리한다.
- **한계 · 대가 (Limit)**: AOT 학습 시점과 런타임의 GC(-XX:+UseG1GC)·객체 헤더 플래그가 일치해야 하며, 컨테이너 이미지가 약 35~40 MiB 증가한다.
- **공식 문서 루트**: [https://docs.oracle.com/en/java/javase/25/](https://docs.oracle.com/en/java/javase/25/)
- **오픈소스 저장소 (고정 기준 `jdk-25+36`)**: [https://github.com/openjdk/jdk](https://github.com/openjdk/jdk)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | Gradle Java 25 툴체인(JavaLanguageVersion.of(25)) 고정 |
| [`backend/settlebook-api/Dockerfile`](../../backend/settlebook-api/Dockerfile) | eclipse-temurin:25-jre-alpine + Spring Boot unpacked 레이아웃 + -XX:+UseCompactObjectHeaders -XX:+UseG1GC -XX:AOTCache=/app/app.aot 콜드 스타트 단축 |
| [`backend/settlebook-api/src/main/resources/application.yaml`](../../backend/settlebook-api/src/main/resources/application.yaml) | spring.threads.virtual.enabled: true 전역 가상 스레드 활성화 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) | record DTO 및 SequencedCollection.getLast() 활용 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **가상 스레드 (Virtual Threads · JEP 444)** | [바로가기](https://openjdk.org/jeps/444) | 입출력 대기 시 플랫폼 스레드를 반납하고 힙의 연속체(Continuation)로 언마운트해 높은 동시성 처리 |
| **압축 객체 헤더 (Compact Object Headers · JEP 519)** | [바로가기](https://openjdk.org/jeps/519) | HotSpot 객체 헤더를 128비트에서 64비트로 축소해 Cloud Run 소형 메모리 컨테이너 힙 밀도 개선 |
| **사전 컴파일 캐시 및 메서드 프로파일링 (Ahead-of-Time Cache · JEP 514/515)** | [바로가기](https://openjdk.org/jeps/514) | 빌드 시 단일 명령(-XX:AOTCacheOutput)으로 로드·링크된 클래스와 핫 메서드 프로파일을 아카이브해 서버리스 콜드 스타트 단축 |
| **레코드 클래스 (Record Classes · JEP 395)** | [바로가기](https://openjdk.org/jeps/395) | 얕은 불변 데이터 전달 객체(DTO)의 생성자·equals·hashCode를 컴파일러가 결정론적으로 생성 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **VirtualThread 스케줄링 상태 머신 (VirtualThread.java)** | [소스 코드 보기](https://github.com/openjdk/jdk/blob/jdk-25+36/src/java.base/share/classes/java/lang/VirtualThread.java#L63-L98) | ForkJoinPool 캐리어 스레드 위에서 가상 스레드를 mount/unmount하는 핵심 상태 전이 구현 |
| **HotSpot 객체 마크 워드 레이아웃 (markWord.hpp)** | [소스 코드 보기](https://github.com/openjdk/jdk/blob/jdk-25+36/src/hotspot/share/oops/markWord.hpp#L77-L107) | UseCompactObjectHeaders 활성화 시 클래스 포인터와 잠금 비트를 단일 64비트 워드에 압축 배치 |

---

## Spring Boot (`4.2.0`)

- **분류 · 역할**: `애플리케이션 프레임워크` — 모듈화 스타터, 자동 구성, 가상 스레드, 우아한 종료, 서버리스 프로파일, ECS 구조화 로깅 통합
- **왜 사용했는가 (Why)**: 보안·데이터·관측·우아한 종료·서버리스 프로파일을 모듈화 스타터와 선언적 설정으로 표준화해 보일러플레이트를 줄이기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 자동 구성(AutoConfiguration)과 프로파일(dev/serverless/demo)로 가상 스레드, Actuator 헬스 프로브, SIGTERM 우아한 종료, ECS 구조화 로깅을 배선한다.
- **한계 · 대가 (Limit)**: 리플렉션·자동 구성 초기화로 순수 경량 런타임보다 기동 시간이 길어 Java 25 AOT Cache와 unpacked 레이아웃 보완이 필요하다.
- **공식 문서 루트**: [https://docs.spring.io/spring-boot/reference/](https://docs.spring.io/spring-boot/reference/)
- **오픈소스 저장소 (고정 기준 `v4.2.0`)**: [https://github.com/spring-projects/spring-boot](https://github.com/spring-projects/spring-boot)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | Spring Boot 4.2.0 플러그인 및 webmvc/restclient/opentelemetry/flyway 스타터 |
| [`backend/external-simulator/build.gradle.kts`](../../backend/external-simulator/build.gradle.kts) | 독립 시뮬레이터 서비스 Spring Boot 4.2.0 구성 |
| [`backend/settlebook-api/src/main/resources/application.yaml`](../../backend/settlebook-api/src/main/resources/application.yaml) | 우아한 종료(graceful), HTTP/2, 구조화 콘솔 로깅, Actuator 프로브 설정 |
| [`backend/settlebook-api/src/main/resources/application-serverless.yaml`](../../backend/settlebook-api/src/main/resources/application-serverless.yaml) | Cloud Run 스케일-투-제로용 serverless 프로파일(풀 4개, 스케줄러·Pub/Sub 비활성) |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **가상 스레드 및 애플리케이션 실행** | [바로가기](https://docs.spring.io/spring-boot/reference/features/spring-application.html) | spring.threads.virtual.enabled 설정으로 Tomcat·TaskExecutor를 가상 스레드 실행기로 자동 전환 |
| **내장 웹 서버 우아한 종료 (Graceful Shutdown)** | [바로가기](https://docs.spring.io/spring-boot/reference/web/graceful-shutdown.html) | SIGTERM 수신 시 신규 요청을 차단하고 진행 중 트랜잭션이 끝날 때까지 유예 기간 대기 |
| **프로덕션 Actuator 헬스 프로브** | [바로가기](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html) | Liveness/Readiness 상태 그룹을 노출해 Cloud Run·Kubernetes 무중단 롤아웃 판정 근거 제공 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **TaskExecutionAutoConfiguration 자동 구성** | [소스 코드 보기](https://github.com/spring-projects/spring-boot/blob/v4.2.0/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutionAutoConfiguration.java#L31-L38) | 조건부 빈 등록으로 애플리케이션 작업 실행기와 가상 스레드 실행기 선택을 자동 배선 |
| **GracefulShutdownCallback 인터페이스** | [소스 코드 보기](https://github.com/spring-projects/spring-boot/blob/v4.2.0/module/spring-boot-web-server/src/main/java/org/springframework/boot/web/server/GracefulShutdownCallback.java#L15-L23) | 임베디드 서블릿 컨테이너가 활성 요청 소진 완료 또는 타임아웃 결과를 콜백으로 보고하는 계약 |

---

## Spring Framework (`7.x (Spring Boot 4.2.0 관리)`)

- **분류 · 역할**: `코어 컨테이너 · 웹 · 트랜잭션` — 선언적 HTTP 인터페이스(@HttpExchange), RestClient, 프로그래매틱 트랜잭션(TransactionTemplate), RFC 9457 오류 응답
- **왜 사용했는가 (Why)**: 선언적 HTTP 클라이언트(@HttpExchange), 프로그래매틱 트랜잭션(TransactionTemplate), RFC 9457 표준 오류 응답을 단일 코어 모델로 통합하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: IoC 컨테이너와 TransactionTemplate으로 테넌트 RLS 컨텍스트를 트랜잭션 단위로 묶고, RestClient와 ResponseEntityExceptionHandler로 외부 통신·오류 규격을 일관화한다.
- **한계 · 대가 (Limit)**: 프록시 기반 선언적 @Transactional의 자기 호출(self-invocation) 함정 때문에 핵심 테넌트 경계는 명시적 TransactionTemplate 실행기로 강제한다.
- **공식 문서 루트**: [https://docs.spring.io/spring-framework/reference/](https://docs.spring.io/spring-framework/reference/)
- **오픈소스 저장소 (고정 기준 `v6.2.1`)**: [https://github.com/spring-projects/spring-framework](https://github.com/spring-projects/spring-framework)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/AccountingErpClient.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/AccountingErpClient.java) | @HttpExchange·@PostExchange·@GetExchange 선언적 외부 ERP 클라이언트 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java) | RestClient + JdkClientHttpRequestFactory + HttpServiceProxyFactory 배선 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) | @RestControllerAdvice + RFC 9457 ProblemDetail 표준 오류 직렬화 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java) | TransactionTemplate 기반 REQUIRES_NEW·REPEATABLE_READ 격리 실행 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **RestClient 및 선언적 HTTP Interface (@HttpExchange)** | [바로가기](https://docs.spring.io/spring-framework/reference/integration/rest-clients.html) | 인터페이스 메서드 시그니처를 동적 프록시로 변환해 타입 안전 동기 HTTP 호출 수행 |
| **트랜잭션 관리 (TransactionTemplate)** | [바로가기](https://docs.spring.io/spring-framework/reference/data-access/transaction.html) | 프록시 자가 호출 함정 없이 트랜잭션 경계·격리 수준·전파 속성을 명시적으로 제어 |
| **RFC 9457 ProblemDetail 오류 응답** | [바로가기](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html) | ResponseEntityExceptionHandler가 예외를 표준 application/problem+json 구조로 통일 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **HttpServiceProxyFactory 동적 프록시 생성기** | [소스 코드 보기](https://github.com/spring-projects/spring-framework/blob/v6.2.1/spring-web/src/main/java/org/springframework/web/service/invoker/HttpServiceProxyFactory.java#L55-L85) | @HttpExchange 메타데이터를 파싱해 RestClient 호출 어댑터에 위임하는 프록시 팩토리 |
| **TransactionTemplate.execute() 경계 제어** | [소스 코드 보기](https://github.com/spring-projects/spring-framework/blob/v6.2.1/spring-tx/src/main/java/org/springframework/transaction/support/TransactionTemplate.java#L130-L165) | PlatformTransactionManager에서 트랜잭션을 시작하고 예외 시 rollbackOnException 후 전파 |
| **ProblemDetail 모델 구현** | [소스 코드 보기](https://github.com/spring-projects/spring-framework/blob/v6.2.1/spring-web/src/main/java/org/springframework/http/ProblemDetail.java#L52-L87) | type·title·status·detail·instance 및 확장 properties 필드를 보관하는 RFC 9457 값 객체 |

---

## Spring Security (`7.x (Spring Boot 4.2.0 관리)`)

- **분류 · 역할**: `인증 · 인가 · 웹 보안` — 이중 SecurityFilterChain(웹훅 HMAC vs API RS256 JWT), OAuth 2.0 리소스 서버, 메서드 권한 제어
- **왜 사용했는가 (Why)**: 외부 배달 웹훅(HMAC-SHA256)과 콘솔 API(RS256 JWT + 실시간 회수)를 물리적으로 분리된 보안 필터 체인으로 격리하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 이중 SecurityFilterChain(@Order)과 메서드 단위 @PreAuthorize, PathContainer 경로 정규화, 다중 JWKS kid 회전으로 요청 인증·인가를 수행한다.
- **한계 · 대가 (Limit)**: 필터 순서나 permitAll 패턴이 잘못되면 권한 우회 위험이 커 ArchUnit 규칙 #10과 Z3 RBAC 6정리 정형 증명으로 상시 감시한다.
- **공식 문서 루트**: [https://docs.spring.io/spring-security/reference/](https://docs.spring.io/spring-security/reference/)
- **오픈소스 저장소 (고정 기준 `6.4.2`)**: [https://github.com/spring-projects/spring-security](https://github.com/spring-projects/spring-security)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) | @Order(1) /webhooks/** HMAC 체인 + @Order(2) /api/v1/** 무상태 JWT 리소스 서버 체인 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/config/JwtKeyConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/config/JwtKeyConfig.java) | RSA 2048비트 NimbusJwtEncoder/Decoder 및 발급자 검증기 구성 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/security/application/JwtTokenService.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/JwtTokenService.java) | RS256 액세스 토큰 발급 및 32바이트 SecureRandom 리프레시 토큰 SHA-256 해싱 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java) | 테넌트별 HMAC-SHA256 서명 검증 및 재전송(Replay) 타임스탬프 창 차단 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Servlet 보안 필터 체인 아키텍처** | [바로가기](https://docs.spring.io/spring-security/reference/servlet/architecture.html) | FilterChainProxy가 요청 경로에 최초로 일치하는 SecurityFilterChain 하나만 선택해 실행 |
| **OAuth 2.0 Resource Server JWT 검증** | [바로가기](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html) | Bearer 토큰의 RS256 서명·만료·발급자(iss)를 검증해 JwtAuthenticationToken으로 변환 |
| **메서드 단위 인가 (@EnableMethodSecurity)** | [바로가기](https://docs.spring.io/spring-security/reference/servlet/authorization/method-security.html) | AOP 인터셉터로 컨트롤러·서비스 진입 전에 역할(Role) 표현식을 강제 검증 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **FilterChainProxy 다중 체인 라우팅 (getFilters)** | [소스 코드 보기](https://github.com/spring-projects/spring-security/blob/6.4.2/web/src/main/java/org/springframework/security/web/FilterChainProxy.java#L241-L276) | 등록된 SecurityFilterChain 목록을 순서대로 매칭해 첫 일치 체인의 필터만 적용 |
| **JwtAuthenticationProvider.authenticate()** | [소스 코드 보기](https://github.com/spring-projects/spring-security/blob/6.4.2/oauth2/oauth2-resource-server/src/main/java/org/springframework/security/oauth2/server/resource/authentication/JwtAuthenticationProvider.java#L86-L121) | JwtDecoder로 서명을 검증한 뒤 JwtAuthenticationConverter로 GrantedAuthority 목록 생성 |

---

## Spring Data JPA & Hibernate ORM (`Hibernate 7.x (Spring Boot 4.2.0 관리)`)

- **분류 · 역할**: `객체 관계 매핑 (ORM · 명령 모델)` — 명령/질의 분리(CQS)의 명령 측 영속화, 복합키 불변 원장 엔티티, PostgreSQL JSONB 매핑, 스키마 검증
- **왜 사용했는가 (Why)**: 주문·원장·규칙·사용자 같은 쓰기 애그리거트의 영속성 생명주기와 낙관적 잠금(@Version)을 객체 모델로 안전하게 관리하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: open-in-view=false와 Persistable/@Immutable/@Version 규약 아래 단건 상태 전이·배치 삽입(batch_size=50)만 담당하고 대량 읽기는 jOOQ에 위임한다.
- **한계 · 대가 (Limit)**: 대량 집계·키셋 페이지네이션·복잡 조인에서는 N+1과 1차 캐시 메모리 팽창 위험이 있어 ArchUnit으로 읽기 쿼리 용도를 제한한다.
- **공식 문서 루트**: [https://docs.spring.io/spring-data/jpa/reference/](https://docs.spring.io/spring-data/jpa/reference/)
- **오픈소스 저장소 (고정 기준 `6.6.4`)**: [https://github.com/hibernate/hibernate-orm](https://github.com/hibernate/hibernate-orm)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/resources/application.yaml`](../../backend/settlebook-api/src/main/resources/application.yaml) | open-in-view: false, ddl-auto: validate, JDBC 배치 50건 설정 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerEntryEntity.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerEntryEntity.java) | 복합 @EmbeddedId 및 updatable=false 불변 월별 파티션 원장 엔티티 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantSettlementRuleEntity.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantSettlementRuleEntity.java) | Hibernate @JdbcTypeCode(SqlTypes.JSON) 기반 PostgreSQL jsonb 매핑 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantSettlementRuleRepository.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantSettlementRuleRepository.java) | JpaRepository 및 유효 시각 기준 최신 정산 규칙 조회 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Spring Boot SQL & JPA 설정** | [바로가기](https://docs.spring.io/spring-boot/reference/data/sql.html) | OSIV(open-in-view) 비활성화로 뷰 렌더링 중 커넥션 점유를 차단하고 ddl-auto=validate로 드리프트 방지 |
| **Hibernate ORM 사용자 가이드 (JSON 타입 매핑)** | [바로가기](https://docs.hibernate.org/orm/current/userguide/html_single/Hibernate_User_Guide.html) | SqlTypes.JSON 애그리게이트 JDBC 타입을 통해 도메인 JSON 구조를 PostgreSQL jsonb로 바인딩 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Hibernate JsonJdbcType 구현 (JsonJdbcType.java)** | [소스 코드 보기](https://github.com/hibernate/hibernate-orm/blob/6.6.4/hibernate-core/src/main/java/org/hibernate/type/descriptor/jdbc/JsonJdbcType.java#L28-L63) | Java 객체를 FormatMapper로 직렬화해 데이터베이스 네이티브 JSON/JSONB 바인더로 전달 |
| **Hibernate SessionImpl 영속성 컨텍스트** | [소스 코드 보기](https://github.com/hibernate/hibernate-orm/blob/6.6.4/hibernate-core/src/main/java/org/hibernate/internal/SessionImpl.java#L202-L232) | 1차 캐시·더티 체킹·쓰기 지연(ActionQueue) 플러시 주기를 관리하는 핵심 세션 구현 |

---

## jOOQ (`3.x (Spring Boot 4.2.0 관리)`)

- **분류 · 역할**: `타입 안전 SQL DSL (질의 · 고성능 쓰기)` — 실제 PostgreSQL 18 스키마 기반 코드 생성, 키셋 페이지네이션, SKIP LOCKED 아웃박스, 원자적 UPSERT
- **왜 사용했는가 (Why)**: 3자 대사 집계, 월별 파티션 키셋 페이지네이션, FOR UPDATE SKIP LOCKED 아웃박스 릴레이를 컴파일 타임 타입 안전 SQL로 작성하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 빌드 시 Flyway가 적용된 실제 PostgreSQL 18 스키마에서 테이블·컬럼 메타데이터를 생성하고, DSLContext로 원시 SQL 문자열 없이 쿼리를 조립한다.
- **한계 · 대가 (Limit)**: 스키마 변경 시 코드 생성 파이프라인 재실행이 필요하며, 허용된 18개 어댑터 외부의 무분별한 DSLContext 사용은 ArchUnit으로 금지한다.
- **공식 문서 루트**: [https://www.jooq.org/doc/latest/manual/](https://www.jooq.org/doc/latest/manual/)
- **오픈소스 저장소 (고정 기준 `version-3.21.10`)**: [https://github.com/jOOQ/jOOQ](https://github.com/jOOQ/jOOQ)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java`](../../backend/settlebook-api/src/jooqCodegen/java/com/settlebook/api/codegen/JooqCodegenRunner.java) | Testcontainers PostgreSQL 18 + Flyway 실행 후 GenerationTool 코드 자동 생성 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) | DSL.row(BUSINESS_DATE, ID).lt(...) 키셋 페이지네이션 및 N+1 없는 IN 배치 조회 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/OutboxMessageRepository.java) | FOR UPDATE SKIP LOCKED 비차단 아웃박스 배치 점유 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/DeliveryEventIngestionRepository.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/infra/DeliveryEventIngestionRepository.java) | ON CONFLICT DO NOTHING 멱등 수집 및 ON CONFLICT DO UPDATE 원자적 정산 델타 누적 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **SEEK / 키셋 페이지네이션 절** | [바로가기](https://www.jooq.org/doc/latest/manual/sql-building/sql-statements/select-statement/seek-clause/) | OFFSET의 선형 스캔 비용 없이 튜플 비교로 복합 인덱스에서 O(log N) 탐색 |
| **FOR UPDATE SKIP LOCKED 행 잠금** | [바로가기](https://www.jooq.org/doc/latest/manual/sql-building/sql-statements/select-statement/for-update-clause/) | 다중 워커가 이미 잠긴 아웃박스 행을 건너뛰어 경합과 데드락 없이 병렬 처리 |
| **jOOQ 코드 생성기 (Code Generation)** | [바로가기](https://www.jooq.org/doc/latest/manual/code-generation/) | 컴파일 시점에 테이블·컬럼 타입 불일치를 검출해 런타임 SQL 오타를 원천 제거 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **SelectSeekStepN 키셋 DSL 인터페이스** | [소스 코드 보기](https://github.com/jOOQ/jOOQ/blob/version-3.21.10/jOOQ/src/main/java/org/jooq/SelectSeekStepN.java#L85-L115) | 복합 정렬 키를 튜플 비교 조건(row value expression)으로 조립하는 플루언트 API 계약 |
| **SelectForUpdateWaitStep.skipLocked()** | [소스 코드 보기](https://github.com/jOOQ/jOOQ/blob/version-3.21.10/jOOQ/src/main/java/org/jooq/SelectForUpdateWaitStep.java#L140-L149) | PostgreSQL FOR UPDATE SKIP LOCKED 구문을 AST 노드로 렌더링하는 단계 인터페이스 |
| **GenerationTool 코드 생성 진입점** | [소스 코드 보기](https://github.com/jOOQ/jOOQ/blob/version-3.21.10/jOOQ-codegen/src/main/java/org/jooq/codegen/GenerationTool.java#L123-L158) | JDBC 메타데이터를 읽어 테이블·레코드·키 Java 클래스를 출력하는 코드 생성 엔진 |

---

## Flyway (`11.x (Spring Boot 4.2.0 관리)`)

- **분류 · 역할**: `데이터베이스 스키마 마이그레이션` — 버전 관리형 SQL 마이그레이션, 관리자/앱 권한 분리 실행, 롤백 내성(*:future) 지원
- **왜 사용했는가 (Why)**: PostgreSQL 18 파티션·RLS·트리거·인덱스 스키마 변경을 버전 이력과 체크섬으로 재현 가능하게 관리하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 관리자 계정으로 V1~V23 SQL을 순차 적용하고, *:future 설정(S06)과 Expand-and-Contract 가드(S05)로 카나리 롤백 호환성을 유지한다.
- **한계 · 대가 (Limit)**: PostgreSQL 자문 락 트랜잭션 안에서 CREATE INDEX CONCURRENTLY 실행 시 자기 교착이 발생하므로 온라인 인덱스는 별도 사전 스크립트로 분리한다.
- **공식 문서 루트**: [https://documentation.red-gate.com/flyway](https://documentation.red-gate.com/flyway)
- **오픈소스 저장소 (고정 기준 `flyway-13.15.0`)**: [https://github.com/flyway/flyway](https://github.com/flyway/flyway)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/resources/application.yaml`](../../backend/settlebook-api/src/main/resources/application.yaml) | 특권 마이그레이션 계정 분리 및 ignore-migration-patterns: '*:future' 롤백 내성 |
| [`backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) | 12개 3NF 테이블, 월별 파티션, 복식부기 차대변 균형 트리거 정의 |
| [`backend/settlebook-api/src/main/resources/db/migration/V4__production_resilience_indexes_and_default_partitions.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V4__production_resilience_indexes_and_default_partitions.sql) | 2028~2029 파티션, DEFAULT 안전망 파티션 및 부분 복합 인덱스 추가 |
| [`backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V5__security_rls_child_partitions_and_immutability.sql) | 자식 파티션 RLS 강제·직접 DML 차단·불변 원장 트리거 하드닝 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **버전형 마이그레이션 및 체크섬 검증** | [바로가기](https://documentation.red-gate.com/fd/migrations-277578916.html) | flyway_schema_history에 적용 이력과 CRC32 체크섬을 기록해 과거 SQL 변조를 차단 |
| **ignoreMigrationPatterns (*:future 무중단 롤백)** | [바로가기](https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-ignore-migration-patterns-setting) | 카나리/비상 롤백 시 구버전 바이너리가 신버전 스키마 이력 때문에 기동 실패하는 사고 방지 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **DbMigrate 순차 적용 엔진 (DbMigrate.java)** | [소스 코드 보기](https://github.com/flyway/flyway/blob/flyway-13.15.0/flyway-core/src/main/java/org/flywaydb/core/internal/command/DbMigrate.java#L53-L88) | 스키마 히스토리 테이블에 분산 잠금을 획득하고 미적용 버전 SQL을 트랜잭션별로 실행 |
| **DbValidate 체크섬·이력 검증기 (DbValidate.java)** | [소스 코드 보기](https://github.com/flyway/flyway/blob/flyway-13.15.0/flyway-core/src/main/java/org/flywaydb/core/internal/command/DbValidate.java#L51-L86) | 로컬 마이그레이션 파일과 DB 이력의 상태·체크섬·ignoreMigrationPatterns 규칙을 대조 |

---

## PostgreSQL (`18 (운영 Cloud SQL · 통합 테스트)`)

- **분류 · 역할**: `관계형 데이터베이스` — 불변 복식부기 원장 저장, 월별 선언적 파티셔닝, 행 수준 보안(Row-Level Security), 트랜잭션 권고 잠금
- **왜 사용했는가 (Why)**: 불변 복식부기 원장의 ACID 원자성, 월별 RANGE 파티셔닝, 비슈퍼유저 FORCE RLS, 지연 균형 트리거, 트랜잭션 자문 락을 단일 엔진에서 보장하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 모든 운영 27테이블을 WAL 활성(LOGGED) 상태로 저장하고, set_config 기반 행 수준 보안과 복합 인덱스·키셋 탐색으로 다중 테넌트 격리와 저지연 조회를 달성한다.
- **한계 · 대가 (Limit)**: Tier 0 단일 존 db-f1-micro는 커넥션 수와 CPU 한계가 작아 pool=4·1초 읽기 타임아웃·503 부하 차단으로 보호하며, 대규모 워크로드는 Tier 1/2 승격이 필요하다.
- **공식 문서 루트**: [https://www.postgresql.org/docs/18/](https://www.postgresql.org/docs/18/)
- **오픈소스 저장소 (고정 기준 `REL_17_2`)**: [https://github.com/postgres/postgres](https://github.com/postgres/postgres)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) | 월별 RANGE 선언적 파티셔닝 + DEFERRABLE INITIALLY DEFERRED 복식부기 균형 트리거 |
| [`backend/settlebook-api/src/main/resources/db/migration/V2__enable_row_level_security.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V2__enable_row_level_security.sql) | NOBYPASSRLS 앱 역할(settlebook_app) + fail-closed current_app_tenant_id() RLS 정책 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/infra/JdbcTenantTransactionExecutor.java) | SET LOCAL ROLE settlebook_app + set_config('app.current_tenant_id', ?, true) |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) | pg_try_advisory_xact_lock(hashtextextended(...)) 트랜잭션 단위 동시 대사 직렬화 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **행 수준 보안 (Row-Level Security)** | [바로가기](https://www.postgresql.org/docs/18/ddl-rowsecurity.html) | 테이블·자식 파티션에 FORCE RLS 정책을 강제해 앱 버그가 있어도 타 테넌트 행 접근 불가 |
| **선언적 테이블 파티셔닝 (Declarative Partitioning)** | [바로가기](https://www.postgresql.org/docs/18/ddl-partitioning.html) | business_date 범위 조건으로 불필요한 월 파티션을 계획·실행 단계에서 프루닝해 스캔량 축소 |
| **권고 잠금 (Advisory Locks)** | [바로가기](https://www.postgresql.org/docs/18/explicit-locking.html#ADVISORY-LOCKS) | 행이 아직 없는 집계 구간을 해시 키 기반 트랜잭션 잠금으로 상호 배제하고 커밋 시 자동 해제 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **행 수준 보안 질의 재작성기 (rowsecurity.c)** | [소스 코드 보기](https://github.com/postgres/postgres/blob/REL_17_2/src/backend/rewrite/rowsecurity.c#L16-L56) | get_row_security_policies()가 대상 테이블의 RLS 조건식을 Query 트리에 강제 주입하는 원리 |
| **파티션 프루닝 엔진 (partprune.c)** | [소스 코드 보기](https://github.com/postgres/postgres/blob/REL_17_2/src/backend/partitioning/partprune.c#L750-L785) | prune_append_rel_partitions()가 WHERE 절 상수·매개변수로 스캔 대상 파티션 비트맵만 선별 |
| **트랜잭션 권고 잠금 (lockfuncs.c)** | [소스 코드 보기](https://github.com/postgres/postgres/blob/REL_17_2/src/backend/utils/adt/lockfuncs.c#L714-L744) | pg_try_advisory_xact_lock_int8()가 비차단으로 64비트 키 잠금을 시도해 즉시 불리언 반환 |
| **B-Tree 복합 인덱스 탐색 (nbtsearch.c)** | [소스 코드 보기](https://github.com/postgres/postgres/blob/REL_17_2/src/backend/access/nbtree/nbtsearch.c#L75-L110) | _bt_search()가 루트에서 리프까지 키셋 스캔 키로 직접 하강해 OFFSET 풀스캔 제거 |

---

## gRPC Java & Protocol Buffers (`protoc 4.33.6 · plugin 0.9.5 · grpc-java`)

- **분류 · 역할**: `원격 프로시저 호출 · 직렬화` — 실시간 동시성 실험 스트리밍(StreamExperimentRun)과 단항 키셋 조회(ListExperimentRuns)의 바이너리 계약
- **왜 사용했는가 (Why)**: 동시성 실험실의 실시간 진행 스트리밍과 강타입 바이너리 계약을 HTTP/2 다중화 위에서 저오버헤드로 제공하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: contracts/proto/experiment_lab.proto 단일 정의에서 Java 스텁을 생성하고, Bearer JWT 검증 인터셉터를 거쳐 서버 스트리밍 RPC를 노출한다.
- **한계 · 대가 (Limit)**: 브라우저에서 직접 호출할 수 없어 Next.js 서버 Route Handler가 gRPC 스트림을 Server-Sent Events(SSE)로 변환해 중계한다.
- **공식 문서 루트**: [https://grpc.io/docs/languages/java/](https://grpc.io/docs/languages/java/)
- **오픈소스 저장소 (고정 기준 `v1.86.0`)**: [https://github.com/grpc/grpc-java](https://github.com/grpc/grpc-java)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`contracts/proto/experiment_lab.proto`](../../contracts/proto/experiment_lab.proto) | proto3 ExperimentLabGrpcService(서버 스트리밍 + 키셋 단항 호출) 계약 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/ExperimentGrpcServerLifecycle.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/ExperimentGrpcServerLifecycle.java) | Spring SmartLifecycle 연동 내장 NettyServerBuilder(포트 9091, 5초 우아한 드레인) |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/JwtGrpcServerInterceptor.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/JwtGrpcServerInterceptor.java) | gRPC Metadata Bearer RS256 JWT 검증 후 Context.Key 전파 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/ExperimentLabGrpcEndpoint.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/infra/grpc/ExperimentLabGrpcEndpoint.java) | Context.current().isCancelled() 취소 전파 포함 서버 스트리밍 구현 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **gRPC HTTP/2 핵심 개념 및 서버 스트리밍** | [바로가기](https://grpc.io/docs/what-is-grpc/core-concepts/) | 단일 HTTP/2 스트림으로 프레임 다중화·흐름 제어·데드라인·취소 전파를 수행 |
| **Protocol Buffers v3 언어 명세** | [바로가기](https://protobuf.dev/programming-guides/proto3/) | 필드 태그 번호 기반 가변 길이 정수(Varint) 인코딩으로 스키마 하위 호환성과 소형 페이로드 보장 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **NettyServerBuilder HTTP/2 서버 구성** | [소스 코드 보기](https://github.com/grpc/grpc-java/blob/v1.86.0/netty/src/main/java/io/grpc/netty/NettyServerBuilder.java#L77-L112) | Netty 이벤트 루프와 HTTP/2 프레임 코덱을 gRPC 서버 전송 계층에 결합하는 빌더 |
| **ServerInterceptor 요청 가로채기 계약** | [소스 코드 보기](https://github.com/grpc/grpc-java/blob/v1.86.0/api/src/main/java/io/grpc/ServerInterceptor.java#L44-L64) | Metadata 헤더 검증과 Context 바인딩을 서비스 로직과 분리하는 인터셉터 파이프라인 |
| **Protobuf CodedInputStream 바이너리 디코더** | [소스 코드 보기](https://github.com/protocolbuffers/protobuf/blob/v37.0/java/core/src/main/java/com/google/protobuf/CodedInputStream.java#L41-L71) | 와이어 타입과 Varint 필드를 제로카피 버퍼로 순차 디코딩하는 핵심 스트림 구현 |

---

## Resilience4j (`2.x (Spring Cloud 2026.0.0 관리)`)

- **분류 · 역할**: `회복 탄력성 · 장애 격리` — 외부 회계 ERP 장애 시 연쇄 지연 차단(COUNT_BASED 회로 차단기) 및 Micrometer 상태 지표 노출
- **왜 사용했는가 (Why)**: 외부 회계 ERP 장애(503/504)가 정산 API 스레드와 DB 커넥션 풀 전체로 전파되는 연쇄 장애를 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: COUNT_BASED 회로 차단기와 상태 전이 지표를 전표 발송 경계에 적용하고, 개방(OPEN) 시 재시도 예산을 소모하지 않는 일시 유예로 전환한다.
- **한계 · 대가 (Limit)**: 회로 상태는 JVM 인스턴스 로컬 메모리 기준이므로 다중 인스턴스 간 공유 차단은 아웃박스 백오프와 DB 락이 보완한다.
- **공식 문서 루트**: [https://resilience4j.readme.io/docs/getting-started](https://resilience4j.readme.io/docs/getting-started)
- **오픈소스 저장소 (고정 기준 `v2.4.0`)**: [https://github.com/resilience4j/resilience4j](https://github.com/resilience4j/resilience4j)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java) | COUNT_BASED CircuitBreaker + TaggedCircuitBreakerMetrics + 공정 Semaphore 벌크헤드 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) | 트랜잭션 밖 executeSupplier 호출 및 CallNotPermittedException 시 시도 횟수 보존 지연 |
| [`backend/settlebook-api/src/main/resources/application.yaml`](../../backend/settlebook-api/src/main/resources/application.yaml) | 슬라이딩 윈도 4건·실패율 50%·개방 대기 30초 외부화 설정 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **회로 차단기(CircuitBreaker) 상태 머신** | [바로가기](https://resilience4j.readme.io/docs/circuitbreaker) | CLOSED → OPEN → HALF_OPEN 상태 전이로 장애 중인 외부 의존성 호출을 즉시 차단해 스레드 고갈 방지 |
| **Micrometer 회로 차단기 지표 연동** | [바로가기](https://resilience4j.readme.io/docs/micrometer) | 회로 상태·실패율·호출 지연 분포를 Prometheus 스크래핑 지표로 자동 노출 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **CircuitBreakerStateMachine 상태 전이 구현** | [소스 코드 보기](https://github.com/resilience4j/resilience4j/blob/v2.4.0/resilience4j-circuitbreaker/src/main/java/io/github/resilience4j/circuitbreaker/internal/CircuitBreakerStateMachine.java#L56-L91) | 원자적 상태 참조(AtomicReference)와 링 버퍼 슬라이딩 윈도로 실패율 임계치를 무잠금 판정 |
| **TaggedCircuitBreakerMetrics 지표 바인더** | [소스 코드 보기](https://github.com/resilience4j/resilience4j/blob/v2.4.0/resilience4j-micrometer/src/main/java/io/github/resilience4j/micrometer/tagged/TaggedCircuitBreakerMetrics.java#L29-L59) | CircuitBreaker 이벤트와 상태를 Micrometer Gauge/Counter 태그로 등록하는 어댑터 |

---

## springdoc-openapi (`3.2.1`)

- **분류 · 역할**: `API 명세 · 계약 자동화` — Spring MVC 어노테이션에서 OpenAPI 3.1 JSON 자동 생성, Swagger UI 제공, 커밋된 계약 파일 드리프트 검사
- **왜 사용했는가 (Why)**: 백엔드 Spring MVC 컨트롤러 코드가 OpenAPI 3.1 계약 문서의 단일 정본(SSOT)이 되도록 자동 추출하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 런타임 어노테이션과 Java Record 타입을 분석해 /v3/api-docs JSON을 생성하고, OpenApiContractSnapshotTest로 커밋된 계약 파일과 필드 단위 일치 여부를 검증한다.
- **한계 · 대가 (Limit)**: 상용 고객사 전환 시 공개 문서 노출 위험을 막기 위해 public-docs-enabled=false 설정으로 관리자 인증 뒤에 격리해야 한다.
- **공식 문서 루트**: [https://springdoc.org/](https://springdoc.org/)
- **오픈소스 저장소 (고정 기준 `v3.3.0`)**: [https://github.com/springdoc/springdoc-openapi](https://github.com/springdoc/springdoc-openapi)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/config/OpenApiConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/OpenApiConfig.java) | OpenAPI 메타데이터 및 bearerAuth(JWT) 보안 스키마 빈 정의 |
| [`backend/settlebook-api/src/test/java/com/settlebook/api/OpenApiContractSnapshotTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/OpenApiContractSnapshotTest.java) | 실서버 /v3/api-docs 출력과 contracts/openapi/settlebook-v1.openapi.json 1:1 회귀 검증 |
| [`contracts/openapi/settlebook-v1.openapi.json`](../../contracts/openapi/settlebook-v1.openapi.json) | 백엔드·프론트엔드 Ajv 양쪽이 공유하는 버전 관리 OpenAPI 계약 정본 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Spring WebMVC OpenAPI 3 자동 생성** | [바로가기](https://springdoc.org/#Introduction) | 컨트롤러·@Schema·Jakarta Validation 메타데이터를 런타임에 OpenAPI JSON으로 합성 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **OpenApiWebMvcResource /v3/api-docs 엔드포인트** | [소스 코드 보기](https://github.com/springdoc/springdoc-openapi/blob/v3.3.0/springdoc-openapi-starter-webmvc-api/src/main/java/org/springdoc/webmvc/api/OpenApiWebMvcResource.java#L55-L85) | RequestMappingHandlerMapping을 순회해 경로·요청·응답 스키마를 조립하는 WebMVC 컨트롤러 |

---

## Spring Cloud GCP Pub/Sub (`9.0.0`)

- **분류 · 역할**: `비동기 메시징 (GKE 선택 모드)` — 트랜잭션 아웃박스 릴레이 이벤트 발행·구독, 명시적 ack/nack, 로컬 에뮬레이터 자동 부트스트랩
- **왜 사용했는가 (Why)**: DB·WAS 장애 시에도 배달 웹훅 원문과 전표 발행 이벤트를 0건 유실로 버퍼링·재시도·DLT 격리하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 엣지에서 원시 웹훅을 Pub/Sub 토픽에 선적재하고, 워커가 명시적 ACK/NACK과 5회 실패 후 Dead-Letter Topic(DLT)으로 비동기 소비한다.
- **한계 · 대가 (Limit)**: 최소 1회(at-least-once) 전달 및 역순 도착이 가능하므로 수신 측 복합 유니크 멱등 키와 역순 취소 수렴 로직이 필수다.
- **공식 문서 루트**: [https://googlecloudplatform.github.io/spring-cloud-gcp/reference/html/index.html](https://googlecloudplatform.github.io/spring-cloud-gcp/reference/html/index.html)
- **오픈소스 저장소 (고정 기준 `v9.0.0`)**: [https://github.com/GoogleCloudPlatform/spring-cloud-gcp](https://github.com/GoogleCloudPlatform/spring-cloud-gcp)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherEventPublisher.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherEventPublisher.java) | PubSubTemplate.publish() + tenantId/voucherId 속성 부여 및 10초 발행 확인 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherSubscriber.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherSubscriber.java) | ApplicationReadyEvent 구독 등록 및 일시 오류/독성 메시지 명시적 ack/nack |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/config/GcpEmulatorConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GcpEmulatorConfig.java) | 로컬 Pub/Sub 에뮬레이터용 NoCredentialsProvider 및 토픽·구독 멱등 생성 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Spring Framework on Google Cloud Pub/Sub 가이드** | [바로가기](https://googlecloudplatform.github.io/spring-cloud-gcp/reference/html/index.html#cloud-pubsub) | PubSubTemplate이 비동기 발행 Future와 수동 AckablePubsubMessage 수신 흐름을 추상화 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **PubSubTemplate 발행·구독 핵심 구현** | [소스 코드 보기](https://github.com/GoogleCloudPlatform/spring-cloud-gcp/blob/v9.0.0/spring-cloud-gcp-pubsub/src/main/java/com/google/cloud/spring/pubsub/core/PubSubTemplate.java#L43-L78) | PublisherFactory·SubscriberFactory와 Jackson/메시지 변환기를 조율하는 템플릿 클래스 |

---

## HikariCP (`6.x (Spring Boot 4.2.0 관리)`)

- **분류 · 역할**: `JDBC 커넥션 풀` — 저지연 JDBC 커넥션 풀링, 누수 탐지(25초), 서버리스 Cloud SQL 소형 인스턴스 커넥션 예산 제어
- **왜 사용했는가 (Why)**: Cloud SQL 소형 인스턴스(db-f1-micro)의 제한된 커넥션 예산을 초과하지 않으면서 낮은 획득 지연과 누수 감지를 보장하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 서버리스 프로파일에서 pool=4·connectionTimeout·leak-detection-threshold(25s)를 고정하고, 풀 고갈 시 500 대신 503 Retry-After: 2로 빠르게 부하를 차단한다.
- **한계 · 대가 (Limit)**: pool=4 환경에서 REQUIRES_NEW 중첩 트랜잭션이 발생하면 즉시 자기 교착 위험이 있어 중첩 금지 불변식과 부하 테스트로 상시 차단한다.
- **공식 문서 루트**: [https://github.com/brettwooldridge/HikariCP](https://github.com/brettwooldridge/HikariCP)
- **오픈소스 저장소 (고정 기준 `a4d93f4f85517f90e632b795486d7102e933d7ff`)**: [https://github.com/brettwooldridge/HikariCP](https://github.com/brettwooldridge/HikariCP)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/resources/application.yaml`](../../backend/settlebook-api/src/main/resources/application.yaml) | leak-detection-threshold: 25000 및 PostgreSQL statement_timeout/lock_timeout 적용 |
| [`backend/settlebook-api/src/main/resources/application-serverless.yaml`](../../backend/settlebook-api/src/main/resources/application-serverless.yaml) | db-f1-micro(최대 25 커넥션) 안전 예산용 maximum-pool-size: 4, minimum-idle: 0 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **HikariCP 풀 크기 산정 원리 (About Pool Sizing)** | [바로가기](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing) | 과도한 커넥션 풀이 컨텍스트 스위칭과 DB 메모리 고갈을 유발하므로 코어·인스턴스 한도에 맞춰 최소화 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **HikariPool.getConnection() 대여·누수 추적** | [소스 코드 보기](https://github.com/brettwooldridge/HikariCP/blob/a4d93f4f85517f90e632b795486d7102e933d7ff/src/main/java/com/zaxxer/hikari/pool/HikariPool.java#L140-L175) | ConcurrentBag에서 ThreadLocal 우선으로 커넥션을 대여하고 leakDetectionThreshold 타이머를 예약 |

---

## Jackson 3 (tools.jackson) (`3.x (Spring Boot 4.2.0 관리)`)

- **분류 · 역할**: `JSON 직렬화 · 역직렬화` — 웹훅 페이로드·정산 규칙 JSONB·3자 대사 스냅샷 직렬화 및 불변 ObjectMapper 운용
- **왜 사용했는가 (Why)**: 배달 웹훅 JSON, 정산 규칙 JSONB, 3자 대사 스냅샷, RFC 9457 오류 본문을 엄격하고 불변적인 ObjectMapper로 직렬화하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: Spring Boot 4.2 기본 tools.jackson 엔진으로 Java Record DTO와 JSONB 컬럼을 매핑하고 알 수 없는 속성·날짜 직렬화 규약을 통일한다.
- **한계 · 대가 (Limit)**: 대용량 비신뢰 JSON 페이로드는 메모리 고갈 위험이 있어 프록시·서블릿 필터에서 256 KiB 상한으로 선차단한다.
- **공식 문서 루트**: [https://github.com/FasterXML/jackson-docs](https://github.com/FasterXML/jackson-docs)
- **오픈소스 저장소 (고정 기준 `92e377d5fdb09351aa6d60dd4f2c2afa8acdd36c`)**: [https://github.com/FasterXML/jackson-databind](https://github.com/FasterXML/jackson-databind)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) | tools.jackson.databind.ObjectMapper 및 비검사 JacksonException 처리 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAuditRepository.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAuditRepository.java) | 대사 감사 스냅샷 JSONB 직렬화·역직렬화 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Jackson 3 (tools.jackson) 마이그레이션 및 불변 설계** | [바로가기](https://github.com/FasterXML/jackson/blob/main/jackson3/MIGRATING_TO_JACKSON_3.md) | 패키지를 tools.jackson으로 이전하고 빌더 기반 불변 ObjectMapper와 비검사 예외 모델 도입 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Jackson 3 ObjectMapper 핵심 클래스** | [소스 코드 보기](https://github.com/FasterXML/jackson-databind/blob/92e377d5fdb09351aa6d60dd4f2c2afa8acdd36c/src/main/java/tools/jackson/databind/ObjectMapper.java#L94-L124) | 불변 설정 객체(SerializationConfig/DeserializationConfig)로 스레드 안전 직렬화 수행 |

---

## Lombok · JSpecify · Jakarta Bean Validation (`Boot 4.2 관리 · JSpecify 1.0 · Jakarta Validation`)

- **분류 · 역할**: `컴파일 타임 코드 생성 · 널 안전성 · 입력 검증` — 생성자/빌더 보일러플레이트 절감(@Setter/@Data 금지), @Nullable 명시적 계약, 요청 DTO 선언적 제약 검증
- **왜 사용했는가 (Why)**: 불변 도메인 모델의 생성자·로그 보일러플레이트를 줄이면서 JSpecify @Nullable과 Jakarta Bean Validation으로 널·입력 경계를 명시하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: @RequiredArgsConstructor·@Slf4j만 허용하고 @Setter/@Data는 ArchUnit으로 금지하며, 모든 요청 DTO에 @Valid와 @Nullable 계약을 강제한다.
- **한계 · 대가 (Limit)**: 어노테이션 프로세서 의존성이 있어 IDE·Gradle 컴파일 설정이 필요하며, 과도한 Lombok 사용을 막기 위해 허용 어노테이션을 엄격 제한한다.
- **공식 문서 루트**: [https://projectlombok.org/features/](https://projectlombok.org/features/)
- **오픈소스 저장소 (고정 기준 `effbae9382a9c5e93d141446287af82d50cda53f`)**: [https://github.com/projectlombok/lombok](https://github.com/projectlombok/lombok)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/lombok.config`](../../backend/lombok.config) | addLombokGeneratedAnnotation=true(JaCoCo/PITest 제외) 및 @NonNull IllegalArgumentException 매핑 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/api/AuthController.java) | JSpecify @Nullable + Jakarta @Valid/@NotBlank/@Email/@Size 조합 |
| [`backend/external-simulator/src/main/java/com/settlebook/simulator/erp/api/AccountingErpController.java`](../../backend/external-simulator/src/main/java/com/settlebook/simulator/erp/api/AccountingErpController.java) | 중첩 @Valid·@NotEmpty·@Min(1) 외부 시뮬레이터 요청 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Lombok @Builder 및 javac AST 변환** | [바로가기](https://projectlombok.org/features/Builder) | 컴파일 타임 어노테이션 프로세서가 추상 구문 트리에 빌더와 @Generated 표식을 직접 주입 |
| **JSpecify @Nullable 표준 널 가능성 명세** | [바로가기](https://jspecify.dev/docs/user-guide/) | Spring 7·OpenAPI 스키마와 일관되게 널 허용 필드를 타입 사용 위치에서 선언 |
| **Jakarta Bean Validation 명세** | [바로가기](https://jakarta.ee/specifications/bean-validation/) | 도메인 경계 진입 전 제약 어노테이션으로 잘못된 입력을 일괄 거부 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Lombok HandleBuilder AST 핸들러** | [소스 코드 보기](https://github.com/projectlombok/lombok/blob/effbae9382a9c5e93d141446287af82d50cda53f/src/core/lombok/javac/handlers/HandleBuilder.java#L88-L118) | javac 내부 AST를 조작해 불변 빌더 클래스와 toBuilder 메서드를 컴파일 시 생성 |
| **JSpecify @Nullable 타입 어노테이션 정의** | [소스 코드 보기](https://github.com/jspecify/jspecify/blob/v1.0.1/src/main/java/org/jspecify/annotations/Nullable.java#L145-L148) | TYPE_USE 타깃으로 제네릭·반환값·필드의 널 허용 계약을 표준화 |
| **Jakarta Bean Validation Validator 인터페이스** | [소스 코드 보기](https://github.com/jakartaee/validation/blob/4.0.0-M1/src/main/java/jakarta/validation/Validator.java#L23-L53) | 객체 그래프의 제약 위반 집합(Set<ConstraintViolation>)을 산출하는 핵심 검증 계약 |

---

## OpenFeature Java SDK (CNCF) (`1.23.0`)

- **분류 · 역할**: `피처 플래그 표준 · 런타임 토글 라우팅` — 벤더 중립 Cloud Native Computing Foundation(CNCF) 피처 플래그 표준 평가 파이프라인, 인프로세스 공급자, 생명주기 훅 및 전략 라우팅
- **왜 사용했는가 (Why)**: A/B 실험과 카나리·시뮬레이터 기능 토글을 특정 SaaS 벤더에 종속되지 않는 CNCF 표준 API로 평가하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 인프로세스 공급자와 DB 오버라이드(experiment_rollout_overrides)를 통해 테넌트·세션 단위 결정론적 변형(control/treatment)을 평가한다.
- **한계 · 대가 (Limit)**: 전용 외부 플래그 서버 없이 DB·캐시 기반으로 동작하므로 초저지연 전역 실시간 킬스위치는 캐시 무효화 전파 지연(수 초 이내)을 감수한다.
- **공식 문서 루트**: [https://openfeature.dev/docs/reference/intro/](https://openfeature.dev/docs/reference/intro/)
- **오픈소스 저장소 (고정 기준 `v1.23.0`)**: [https://github.com/open-feature/java-sdk](https://github.com/open-feature/java-sdk)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | dev.openfeature:sdk:1.23.0 의존성 선언 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/OpenFeatureConfig.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/OpenFeatureConfig.java) | OpenFeatureAPI 공급자 등록, AuditTelemetryHook 바인딩 및 Client 빈 구성 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/ProgrammableOpenFeatureProvider.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/ProgrammableOpenFeatureProvider.java) | Java 25 sealed ActivationRule 기반 $0/월 인프로세스 FeatureProvider 구현 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java) | EvaluationContext 조합·Boolean 평가·클라이언트 역량 응답 제공 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **OpenFeature 플래그 평가 API 개념 (Evaluation API)** | [바로가기](https://openfeature.dev/docs/reference/concepts/evaluation-api/) | 애플리케이션 코드가 벤더 구현 대신 Client와 EvaluationContext에만 의존하도록 표준 평가 계약을 정의 |
| **OpenFeature 평가 생명주기 훅 (Hooks)** | [바로가기](https://openfeature.dev/docs/reference/concepts/hooks/) | before·after·error·finally 단계에 감사 로깅과 Micrometer 메트릭 횡단 관심사를 분리 주입 |
| **OpenFeature Java Server SDK 레퍼런스** | [바로가기](https://openfeature.dev/docs/reference/sdks/server/java) | OpenFeatureAPI 도메인별 공급자 등록, 불변 EvaluationContext 생성, 타입 안전 플래그 조회 방식 규정 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **OpenFeatureClient 훅 파이프라인 및 공급자 평가 실행** | [소스 코드 보기](https://github.com/open-feature/java-sdk/blob/v1.23.0/src/main/java/dev/openfeature/sdk/OpenFeatureClient.java#L190-L244) | before 훅 실행, 공급자 상태 단락 검사, 타입별 평가 호출, after/error/finally 훅 보장을 단일 경로로 직렬화 |
| **OpenFeatureAPI 격리 인스턴스 및 싱글톤 레지스트리** | [소스 코드 보기](https://github.com/open-feature/java-sdk/blob/v1.23.0/src/main/java/dev/openfeature/sdk/OpenFeatureAPI.java#L67-L96) | 전역 싱글톤과 테스트·멀티테넌트용 createIsolated() 독립 레지스트리를 AutoCloseableReentrantReadWriteLock으로 보호 |

---

## Gradle (Kotlin DSL) (`9.9.4`)

- **분류 · 역할**: `JVM 빌드 자동화` — 멀티 모듈 빌드, Java 25 툴체인 고정, Flyway+jOOQ 코드 생성 파이프라인, 런타임 라이선스 POM 수집
- **왜 사용했는가 (Why)**: 백엔드 멀티 모듈(settlebook-api, external-simulator)의 Java 25 툴체인 고정, jOOQ 코드 생성, 9계층 검증, 런타임 라이선스 추출을 선언적으로 통합하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: Kotlin DSL 빌드 스크립트로 checkstyleMain, test, jacocoTestCoverageVerification, pitest, exportRuntimeLicenses를 단일 check 파이프라인으로 연결한다.
- **한계 · 대가 (Limit)**: 로컬·CI 첫 실행 시 의존성·Testcontainers 이미지 캐시 예열 시간이 필요하며, Gradle 데몬 메모리 관리에 유의해야 한다.
- **공식 문서 루트**: [https://docs.gradle.org/current/userguide/userguide.html](https://docs.gradle.org/current/userguide/userguide.html)
- **오픈소스 저장소 (고정 기준 `v9.9.4`)**: [https://github.com/gradle/gradle](https://github.com/gradle/gradle)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/gradle/wrapper/gradle-wrapper.properties`](../../backend/gradle/wrapper/gradle-wrapper.properties) | Gradle 9.9.4 Wrapper 버전 고정 |
| [`backend/build.gradle.kts`](../../backend/build.gradle.kts) | XXE 방어 적용 exportRuntimeLicenses 커스텀 태스크(직접·부모 POM 크롤링) |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | generateJooq -> compileJava 의존 그래프 및 JaCoCo·PITest·JUnit 6.1.3 정렬 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **JVM 툴체인 (Java Toolchains)** | [바로가기](https://docs.gradle.org/current/userguide/toolchains.html) | 실행 호스트 JDK와 무관하게 선언된 Java 25 컴파일러·런타임으로 재현 가능한 빌드 보장 |
| **증분 빌드 및 태스크 입출력 캐시** | [바로가기](https://docs.gradle.org/current/userguide/incremental_build.html) | generateJooq의 inputs.dir/outputs.dir 선언으로 마이그레이션 미변경 시 코드 생성 생략 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **DefaultJavaToolchainService 툴체인 탐색** | [소스 코드 보기](https://github.com/gradle/gradle/blob/v9.9.4/platforms/jvm/toolchains-jvm/src/main/java/org/gradle/jvm/toolchain/internal/DefaultJavaToolchainService.java#L34-L64) | JavaToolchainSpec 요구 사양에 일치하는 JDK를 로컬 탐색·프로비저닝해 컴파일러에 주입 |

---

## Caffeine (`3.3.1`)

- **분류 · 역할**: `JVM 로컬 인메모리 캐시` — W-TinyLFU 퇴출·±15% TTL 지터·2초 Negative Cache·Single-Flight 기반 L4a 허용 4종 캐시
- **왜 사용했는가 (Why)**: Tier 0($0~$10/월)에서 유료 분산 캐시 없이도 허용 4종 비금융 읽기(UI 프로필·A/B·규칙·마감 월)의 DB 부하를 서브 밀리초로 흡수하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: W-TinyLFU 퇴출 정책, ±15% TTL 지터, 2초 Negative Cache, Single-Flight 병합과 V21 8B PostgreSQL 에포크 검증으로 로컬 캐시를 운영한다.
- **한계 · 대가 (Limit)**: JVM 힙 로컬 상태이므로 인스턴스가 3대 이상 늘어나면 미스율이 증가하며, 이때 Tier 1 중앙 Valkey 8 단독 권위로 전환한다.
- **공식 문서 루트**: [https://github.com/ben-manes/caffeine/wiki](https://github.com/ben-manes/caffeine/wiki)
- **오픈소스 저장소 (고정 기준 `v3.3.1`)**: [https://github.com/ben-manes/caffeine](https://github.com/ben-manes/caffeine)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | com.github.ben-manes.caffeine:caffeine 런타임 의존성 선언 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) | 네임스페이스별 Caffeine.newBuilder().maximumSize().expireAfter(Expiry).recordStats() 관리 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **W-TinyLFU 크기 기반 퇴출 및 만료 (Eviction)** | [바로가기](https://github.com/ben-manes/caffeine/wiki/Eviction) | Window-TinyLFU 빈도 스케치와 커스텀 Expiry로 항목별 지터 만료와 높은 적중률 유지 |
| **통계 계측 (Statistics)** | [바로가기](https://github.com/ben-manes/caffeine/wiki/Statistics) | recordStats()로 hitCount·missCount·hitRate·evictionCount를 실시간 관측 및 /labs/caching 노출 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Caffeine 빌더 및 Expiry 설정 진입점 (Caffeine.java)** | [소스 코드 보기](https://github.com/ben-manes/caffeine/blob/v3.3.1/caffeine/src/main/java/com/github/benmanes/caffeine/cache/Caffeine.java#L440-L475) | expireAfter(Expiry)로 키별 동적 만료 시각(지터·네거티브 캐시)을 캐시 인스턴스에 바인딩 |

---

## Lettuce (Valkey / Redis Client) (`7.8.0.RELEASE`)

- **분류 · 역할**: `분산 캐시 · Key-Only Pub/Sub 클라이언트` — Netty 비동기 RESP3 기반 L4b Valkey/Redis 공유 캐시·MGET 배치 풀링·50ms 타임아웃·Key-Only 무효화 전파
- **왜 사용했는가 (Why)**: 다중 인스턴스 스케일아웃(Tier 1/2) 시 단일 권위 중앙 캐시와 Key-Only 무효화 전파를 비동기 논블로킹으로 제공하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: Netty 기반 RESP3 클라이언트로 단일 RTT MGET 배치 조회, 50ms 타임아웃, 사설 CA TLS 검증, 장애 시 Fail-Open(DB 직행)을 구현한다.
- **한계 · 대가 (Limit)**: Tier 0에서는 월 $10 비용 상한 준수를 위해 클라우드 Memorystore를 프로비저닝하지 않고 로컬 실스택·Testcontainers로만 검증한다.
- **공식 문서 루트**: [https://redis.github.io/lettuce/](https://redis.github.io/lettuce/)
- **오픈소스 저장소 (고정 기준 `7.8.0.RELEASE`)**: [https://github.com/redis/lettuce](https://github.com/redis/lettuce)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`backend/settlebook-api/build.gradle.kts`](../../backend/settlebook-api/build.gradle.kts) | io.lettuce:lettuce-core 런타임 의존성 선언 |
| [`backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java`](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) | 50ms RedisURI 타임아웃·Resilience4j Fail-Open 회로 차단기·MGET·Key-Only Pub/Sub 구현 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Lettuce 기본 연결 및 타임아웃 제어** | [바로가기](https://redis.github.io/lettuce/user-guide/connecting-redis/) | 단일 공유 StatefulRedisConnection 멀티플렉싱과 명령 타임아웃으로 커넥션 폭주 차단 |
| **Pub/Sub 비동기 무효화 채널** | [바로가기](https://redis.github.io/lettuce/user-guide/pubsub/) | 전용 StatefulRedisPubSubConnection으로 0바이트 페이로드 키 무효화 신호만 구독·전파 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **RedisClient 데이터·Pub/Sub 연결 진입점 (RedisClient.java)** | [소스 코드 보기](https://github.com/redis/lettuce/blob/7.8.0.RELEASE/src/main/java/io/lettuce/core/RedisClient.java#L245-L280) | RedisURI 타임아웃과 Netty EventLoop를 공유하는 데이터 및 Pub/Sub 연결 생성 구현 |
