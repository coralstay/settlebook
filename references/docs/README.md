# 확정 기술 스택 공식 문서 로컬 스냅샷 목차 (48건)

> 모든 문서는 `references/manifest.json` 기준으로 `references/sync_references.py --docs`로 수집되었으며, 각 파일 상단에 원문 주소(`source_url`)와 수집 시각(`fetched_at`)이 기록되어 있습니다.

## `spring-boot-4.2` (8건)
- [web-servlet.md](spring-boot-4.2/web-servlet.md) — Spring Boot 4.2 서블릿 웹 개발
- [spring-application.md](spring-boot-4.2/spring-application.md) — SpringApplication 및 가상 스레드
- [data-sql.md](spring-boot-4.2/data-sql.md) — 관계형 데이터베이스 (`Spring Data JPA`, `jOOQ`, `Flyway`)
- [rest-client.md](spring-boot-4.2/rest-client.md) — `RestClient` 및 선언형 `HTTP` 인터페이스
- [security.md](spring-boot-4.2/security.md) — Spring Boot `Spring Security` 통합
- [actuator-metrics.md](spring-boot-4.2/actuator-metrics.md) — `Actuator` 지표 및 `Prometheus`
- [actuator-tracing.md](spring-boot-4.2/actuator-tracing.md) — 분산 추적 및 `OpenTelemetry`
- [testcontainers.md](spring-boot-4.2/testcontainers.md) — `Testcontainers` 통합 테스트

## `spring-framework-7` (3건)
- [rest-clients.md](spring-framework-7/rest-clients.md) — `RestClient` 및 `@HttpExchange` 선언형 클라이언트
- [resilience.md](spring-framework-7/resilience.md) — `Spring Framework 7` 내장 회복 탄력성 (`@Retryable`, `@ConcurrencyLimit`)
- [transactions.md](spring-framework-7/transactions.md) — 선언적·프로그래밍 방식 트랜잭션 관리

## `spring-security-7` (2건)
- [oauth2-resource-server-jwt.md](spring-security-7/oauth2-resource-server-jwt.md) — `OAuth 2.0` 리소스 서버 제이슨 웹 토큰 검증
- [servlet-architecture.md](spring-security-7/servlet-architecture.md) — 서블릿 다중 보안 필터 체인 아키텍처

## `java-gradle` (3건)
- [java-25-virtual-threads.md](java-gradle/java-25-virtual-threads.md) — `Java 25` 가상 스레드 가이드
- [gradle-multi-project.md](java-gradle/gradle-multi-project.md) — `Gradle` 멀티 모듈 빌드 구성
- [gradle-kotlin-dsl.md](java-gradle/gradle-kotlin-dsl.md) — `Gradle` `Kotlin` 도메인 특화 언어 입문

## `postgresql` (6건)
- [partitioning.md](postgresql/partitioning.md) — 테이블 범위 파티셔닝(`RANGE`)
- [row-level-security.md](postgresql/row-level-security.md) — 행 수준 보안 정책(`Row-Level Security`)
- [using-explain.md](postgresql/using-explain.md) — `EXPLAIN (ANALYZE, BUFFERS)` 실행 계획 분석
- [explicit-locking.md](postgresql/explicit-locking.md) — 명시적 잠금 및 `FOR UPDATE SKIP LOCKED`
- [datatype-json.md](postgresql/datatype-json.md) — `JSON` 및 이진 제이슨(`JSONB`) 자료형
- [indexes-multicolumn.md](postgresql/indexes-multicolumn.md) — 복합 인덱스 설계 규칙

## `jooq-flyway` (4건)
- [jooq-in-7-steps.md](jooq-flyway/jooq-in-7-steps.md) — `jOOQ` `DSLContext` 시작 가이드
- [jooq-code-generation.md](jooq-flyway/jooq-code-generation.md) — `jOOQ` 스키마 기반 코드 생성
- [flyway-migrations.md](jooq-flyway/flyway-migrations.md) — `Flyway` 버전·반복 마이그레이션 개념
- [flyway-postgresql.md](jooq-flyway/flyway-postgresql.md) — `Flyway` `PostgreSQL` 드라이버·문법 지원

## `resilience-pubsub` (4건)
- [spring-cloud-circuitbreaker-resilience4j.md](resilience-pubsub/spring-cloud-circuitbreaker-resilience4j.md) — `Spring Cloud Circuit Breaker` `Resilience4j` 통합
- [resilience4j-circuitbreaker.md](resilience-pubsub/resilience4j-circuitbreaker.md) — `Resilience4j` 회로 차단기 가이드
- [resilience4j-ratelimiter.md](resilience-pubsub/resilience4j-ratelimiter.md) — `Resilience4j` 요청 속도 제한기 가이드
- [spring-cloud-gcp-pubsub.md](resilience-pubsub/spring-cloud-gcp-pubsub.md) — `Spring Framework on Google Cloud` `Pub/Sub` 레퍼런스

## `testcontainers` (2건)
- [postgresql-module.md](testcontainers/postgresql-module.md) — `Testcontainers` `PostgreSQL` 모듈
- [gcloud-module.md](testcontainers/gcloud-module.md) — `Testcontainers` `Google Cloud Pub/Sub Emulator` 모듈

## `observability-k6` (4건)
- [opentelemetry-java.md](observability-k6/opentelemetry-java.md) — `OpenTelemetry` `Java` 계측 가이드
- [micrometer-overview.md](observability-k6/micrometer-overview.md) — `Micrometer` 관측성 개요
- [prometheus-instrumentation.md](observability-k6/prometheus-instrumentation.md) — `Prometheus` 지표 계측 모범 사례
- [k6-thresholds.md](observability-k6/k6-thresholds.md) — `Grafana k6` 부하 테스트 임계치 및 합불 판정

## `gcp-kubernetes-gitops` (9건)
- [gke-autopilot-overview.md](gcp-kubernetes-gitops/gke-autopilot-overview.md) — `Google Kubernetes Engine Autopilot` 개요
- [cloud-sql-from-gke.md](gcp-kubernetes-gitops/cloud-sql-from-gke.md) — `Google Kubernetes Engine`에서 `Cloud SQL (PostgreSQL)` 연결
- [pubsub-dead-letter-topics.md](gcp-kubernetes-gitops/pubsub-dead-letter-topics.md) — `Google Cloud Pub/Sub` 실패 메시지 보관 토픽
- [workload-identity-federation.md](gcp-kubernetes-gitops/workload-identity-federation.md) — `Google Cloud` 워크로드 신원 연합
- [github-actions-oidc-gcp.md](gcp-kubernetes-gitops/github-actions-oidc-gcp.md) — `GitHub Actions` 오픈아이디 커넥트 구글 클라우드 인증
- [argocd-helm.md](gcp-kubernetes-gitops/argocd-helm.md) — `Argo CD` `Helm` 차트 배포 가이드
- [argocd-auto-sync.md](gcp-kubernetes-gitops/argocd-auto-sync.md) — `Argo CD` 자동 동기화 및 자가 치유 정책
- [helm-best-practices.md](gcp-kubernetes-gitops/helm-best-practices.md) — `Helm` 차트 모범 사례
- [terraform-language.md](gcp-kubernetes-gitops/terraform-language.md) — `Terraform` 구성 언어 공식 문서

## `frontend` (3건)
- [vite-guide.md](frontend/vite-guide.md) — `Vite` 시작 가이드
- [react-learn.md](frontend/react-learn.md) — `React` 핵심 개념
- [typescript-handbook.md](frontend/typescript-handbook.md) — `TypeScript` 공식 핸드북
