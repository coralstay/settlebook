---
title: Settlebook 기술 스택 · 공식 문서 · 오픈소스 원리 추적 허브
description: 'Settlebook의 백엔드·데이터·프론트엔드·인프라·지속적 통합(CI)·지속적 배포(CD)·관측성 전 기술 스택과 공식 문서 세부 절·오픈소스 고정 퍼머링크 추적 지도'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2026-12-19'
---

# Settlebook 기술 스택 · 공식 문서 · 오픈소스 원리 추적 허브

이 디렉터리는 `settlebook` 저장소의 **애플리케이션 · 데이터 · 프론트엔드 · 인프라 · 지속적 통합(CI) · 지속적 배포(CD)** 전 기술 스택을 **우리 코드 → 공식 문서 루트 → 공식 문서 세부 절 → 오픈소스 구현 원리·예시(고정 커밋/태그 퍼머링크)** 4단계로 추적하는 단일 정본 허브입니다.

- **단일 정본 데이터**: [`catalog.json`](catalog.json) (총 **63종 기술** · 공식 문서 세부 절 **104건** · 오픈소스 고정 퍼머링크 **94건**)
- **자동 무결성 검증**: `python3 scripts/generate_tech_stack_docs.py --check` (로컬 코드 파일 실존 · 움직이는 브랜치 금지 · 매니페스트 역방향 커버리지 · GitHub 앵커 및 마크다운 1:1 일치 검증)
- **외부 링크 실측 확인**: `python3 scripts/generate_tech_stack_docs.py --verify-links` (`HTTP 200` · HTML `#앵커` 실존 · 오픈소스 코드 슬라이스 품질 검증)
- **연계 문서**: [적용 도구 및 명령줄 인터페이스(CLI) 인벤토리](../runbooks/applied-tools-and-cli-inventory.md)
- **연계 문서**: [지속적 통합·배포 파이프라인 및 주간 코드 리뷰 운영 가이드](../runbooks/cicd-and-code-review.md)
- **연계 문서**: [아키텍처 및 기술 스택 결정 기록 (ADR-0001)](../adr/0001-architecture-and-tech-stack.md)

---

## 1. 영역별 상세 추적 문서

| 영역 문서 | 포함 기술 수 | 다루는 범위 |
| :--- | ---: | :--- |
| [01. 백엔드 · 데이터베이스 · 메시징](01-backend-and-data.md) | 17 | Java 25, Spring Boot 4.2, Spring Framework 7, Spring Security 7, JPA/Hibernate, jOOQ, Flyway, PostgreSQL 18, gRPC/Protobuf, Resilience4j, HikariCP, Gradle 등 핵심 백엔드·데이터 기술 |
| [02. 프론트엔드 · 브라우저 검증](02-frontend.md) | 12 | Next.js 16, React 19, TypeScript 6, Tailwind CSS 4, Recharts, Lucide, Ajv, gRPC-Node, Node.js 24, ESLint, Vitest, Playwright 등 웹 콘솔·계약·종단 검증 기술 |
| [03. 인프라 · 지속적 배포(CD) · 공급망](03-infra-and-cd.md) | 13 | Google Cloud Run, Cloud SQL, Artifact Registry, Secret Manager/VPC, Cloud Billing, Terraform 1.16, Docker/Compose, Helm, Argo CD, 카나리 롤아웃 엔진, Workload Identity Federation, CycloneDX SBOM, SLSA v1.0 |
| [04. 지속적 통합(CI) · 보안 · 품질 검증](04-ci-security-and-quality.md) | 18 | GitHub Actions, TFLint, Checkov, Trivy, Infracost, Gitleaks, actionlint/ShellCheck, source-header, SonarQube, Dependabot, npm audit, JUnit, ArchUnit, QuickTheories, Testcontainers, JaCoCo, PITest, k6 |
| [05. 관측성 · 추적 · 지표](05-observability.md) | 3 | OpenTelemetry, Micrometer, Prometheus 기반 분산 추적·비즈니스 지표·컨테이너 스크래핑 구성 |

---

## 2. 전체 기술 스택 한눈에 보기

| 영역 | 기술 | 버전 / 고정 기준 | 역할 요약 | 공식 문서 | 상세 추적 카드 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Java 25 (Eclipse Temurin)** | `25` | 가상 스레드(Virtual Threads), 압축 객체 헤더(Compact Object Headers), Record 불변 모델 기반 백엔드 런타임 | [공식 문서](https://docs.oracle.com/en/java/javase/25/) | [원리·오픈소스 추적](01-backend-and-data.md#java-25-eclipse-temurin-25) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Spring Boot** | `4.2.0` | 모듈화 스타터, 자동 구성, 가상 스레드, 우아한 종료, 서버리스 프로파일, ECS 구조화 로깅 통합 | [공식 문서](https://docs.spring.io/spring-boot/reference/) | [원리·오픈소스 추적](01-backend-and-data.md#spring-boot-420) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Spring Framework** | `7.x (Spring Boot 4.2.0 관리)` | 선언적 HTTP 인터페이스(@HttpExchange), RestClient, 프로그래매틱 트랜잭션(TransactionTemplate), RFC 9457 오류 응답 | [공식 문서](https://docs.spring.io/spring-framework/reference/) | [원리·오픈소스 추적](01-backend-and-data.md#spring-framework-7x-spring-boot-420-관리) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Spring Security** | `7.x (Spring Boot 4.2.0 관리)` | 이중 SecurityFilterChain(웹훅 HMAC vs API RS256 JWT), OAuth 2.0 리소스 서버, 메서드 권한 제어 | [공식 문서](https://docs.spring.io/spring-security/reference/) | [원리·오픈소스 추적](01-backend-and-data.md#spring-security-7x-spring-boot-420-관리) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Spring Data JPA & Hibernate ORM** | `Hibernate 7.x (Spring Boot 4.2.0 관리)` | 명령/질의 분리(CQS)의 명령 측 영속화, 복합키 불변 원장 엔티티, PostgreSQL JSONB 매핑, 스키마 검증 | [공식 문서](https://docs.spring.io/spring-data/jpa/reference/) | [원리·오픈소스 추적](01-backend-and-data.md#spring-data-jpa--hibernate-orm-hibernate-7x-spring-boot-420-관리) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **jOOQ** | `3.x (Spring Boot 4.2.0 관리)` | 실제 PostgreSQL 18 스키마 기반 코드 생성, 키셋 페이지네이션, SKIP LOCKED 아웃박스, 원자적 UPSERT | [공식 문서](https://www.jooq.org/doc/latest/manual/) | [원리·오픈소스 추적](01-backend-and-data.md#jooq-3x-spring-boot-420-관리) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Flyway** | `11.x (Spring Boot 4.2.0 관리)` | 버전 관리형 SQL 마이그레이션, 관리자/앱 권한 분리 실행, 롤백 내성(*:future) 지원 | [공식 문서](https://documentation.red-gate.com/flyway) | [원리·오픈소스 추적](01-backend-and-data.md#flyway-11x-spring-boot-420-관리) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **PostgreSQL** | `18 (운영 Cloud SQL · 통합 테스트)` | 불변 복식부기 원장 저장, 월별 선언적 파티셔닝, 행 수준 보안(Row-Level Security), 트랜잭션 권고 잠금 | [공식 문서](https://www.postgresql.org/docs/18/) | [원리·오픈소스 추적](01-backend-and-data.md#postgresql-18-운영-cloud-sql--통합-테스트) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **gRPC Java & Protocol Buffers** | `protoc 4.33.6 · plugin 0.9.5 · grpc-java` | 실시간 동시성 실험 스트리밍(StreamExperimentRun)과 단항 키셋 조회(ListExperimentRuns)의 바이너리 계약 | [공식 문서](https://grpc.io/docs/languages/java/) | [원리·오픈소스 추적](01-backend-and-data.md#grpc-java--protocol-buffers-protoc-4336--plugin-095--grpc-java) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Resilience4j** | `2.x (Spring Cloud 2026.0.0 관리)` | 외부 회계 ERP 장애 시 연쇄 지연 차단(COUNT_BASED 회로 차단기) 및 Micrometer 상태 지표 노출 | [공식 문서](https://resilience4j.readme.io/docs/getting-started) | [원리·오픈소스 추적](01-backend-and-data.md#resilience4j-2x-spring-cloud-202600-관리) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **springdoc-openapi** | `3.2.1` | Spring MVC 어노테이션에서 OpenAPI 3.1 JSON 자동 생성, Swagger UI 제공, 커밋된 계약 파일 드리프트 검사 | [공식 문서](https://springdoc.org/) | [원리·오픈소스 추적](01-backend-and-data.md#springdoc-openapi-321) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Spring Cloud GCP Pub/Sub** | `9.0.0` | 트랜잭션 아웃박스 릴레이 이벤트 발행·구독, 명시적 ack/nack, 로컬 에뮬레이터 자동 부트스트랩 | [공식 문서](https://googlecloudplatform.github.io/spring-cloud-gcp/reference/html/index.html) | [원리·오픈소스 추적](01-backend-and-data.md#spring-cloud-gcp-pubsub-900) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **HikariCP** | `6.x (Spring Boot 4.2.0 관리)` | 저지연 JDBC 커넥션 풀링, 누수 탐지(25초), 서버리스 Cloud SQL 소형 인스턴스 커넥션 예산 제어 | [공식 문서](https://github.com/brettwooldridge/HikariCP) | [원리·오픈소스 추적](01-backend-and-data.md#hikaricp-6x-spring-boot-420-관리) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Jackson 3 (tools.jackson)** | `3.x (Spring Boot 4.2.0 관리)` | 웹훅 페이로드·정산 규칙 JSONB·3자 대사 스냅샷 직렬화 및 불변 ObjectMapper 운용 | [공식 문서](https://github.com/FasterXML/jackson-docs) | [원리·오픈소스 추적](01-backend-and-data.md#jackson-3-toolsjackson-3x-spring-boot-420-관리) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Lombok · JSpecify · Jakarta Bean Validation** | `Boot 4.2 관리 · JSpecify 1.0 · Jakarta Validation` | 생성자/빌더 보일러플레이트 절감(@Setter/@Data 금지), @Nullable 명시적 계약, 요청 DTO 선언적 제약 검증 | [공식 문서](https://projectlombok.org/features/) | [원리·오픈소스 추적](01-backend-and-data.md#lombok--jspecify--jakarta-bean-validation-boot-42-관리--jspecify-10--jakarta-validation) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **OpenFeature Java SDK (CNCF)** | `1.23.0` | 벤더 중립 Cloud Native Computing Foundation(CNCF) 피처 플래그 표준 평가 파이프라인, 인프로세스 공급자, 생명주기 훅 및 전략 라우팅 | [공식 문서](https://openfeature.dev/docs/reference/intro/) | [원리·오픈소스 추적](01-backend-and-data.md#openfeature-java-sdk-cncf-1230) |
| 01. 백엔드 · 데이터베이스 · 메시징 | **Gradle (Kotlin DSL)** | `9.9.4` | 멀티 모듈 빌드, Java 25 툴체인 고정, Flyway+jOOQ 코드 생성 파이프라인, 런타임 라이선스 POM 수집 | [공식 문서](https://docs.gradle.org/current/userguide/userguide.html) | [원리·오픈소스 추적](01-backend-and-data.md#gradle-kotlin-dsl-994) |
| 02. 프론트엔드 · 브라우저 검증 | **Next.js** | `16.5.1` | App Router, standalone 경량 컨테이너 출력, 런타임 백엔드 리버스 프록시(proxy.ts), gRPC-to-SSE Route Handler | [공식 문서](https://nextjs.org/docs) | [원리·오픈소스 추적](02-frontend.md#nextjs-1651) |
| 02. 프론트엔드 · 브라우저 검증 | **React** | `19.3.1` | 선언적 콘솔 UI, Context 기반 단일 플라이트 인증 상태 관리, 역할·기능 플래그 가드 컴포넌트 | [공식 문서](https://react.dev/reference/react) | [원리·오픈소스 추적](02-frontend.md#react-1931) |
| 02. 프론트엔드 · 브라우저 검증 | **TypeScript** | `6.0.3` | 초엄격 타입 검사(noUncheckedIndexedAccess, exactOptionalPropertyTypes)로 프론트엔드-OpenAPI 계약 정합 보장 | [공식 문서](https://www.typescriptlang.org/docs/) | [원리·오픈소스 추적](02-frontend.md#typescript-603) |
| 02. 프론트엔드 · 브라우저 검증 | **Tailwind CSS** | `4.3.5` | CSS-first 설정(@import 'tailwindcss'), 클래스 기반 다크 모드(@custom-variant dark), 반응형 콘솔 스타일링 | [공식 문서](https://tailwindcss.com/docs) | [원리·오픈소스 추적](02-frontend.md#tailwind-css-435) |
| 02. 프론트엔드 · 브라우저 검증 | **Recharts** | `3.11.3` | 일별 매출·수수료·정산액 추이 반응형 막대 차트 및 명시적 범례 순서 보장 | [공식 문서](https://recharts.github.io/en-US/api/) | [원리·오픈소스 추적](02-frontend.md#recharts-3113) |
| 02. 프론트엔드 · 브라우저 검증 | **Lucide React** | `1.91.0` | 트리 셰이킹 지원 SVG 아이콘으로 대시보드 KPI·내비게이션·테마 토글 표현 | [공식 문서](https://lucide.dev/guide/) | [원리·오픈소스 추적](02-frontend.md#lucide-react-1910) |
| 02. 프론트엔드 · 브라우저 검증 | **Ajv & ajv-formats** | `8.20.0 · 3.0.1` | 프론트엔드 테스트 픽스처와 Playwright 모의 백엔드 요청/응답을 OpenAPI 계약에 대해 강제 검증 | [공식 문서](https://ajv.js.org/guide/getting-started.html) | [원리·오픈소스 추적](02-frontend.md#ajv--ajv-formats-8200--301) |
| 02. 프론트엔드 · 브라우저 검증 | **@grpc/grpc-js & @grpc/proto-loader** | `1.14.7 · 0.8.1` | Next.js 서버에서 백엔드 gRPC 서버 스트림을 호출해 브라우저 SSE로 안전하게 중계 | [공식 문서](https://grpc.io/docs/languages/node/) | [원리·오픈소스 추적](02-frontend.md#grpcgrpc-js--grpcproto-loader-1147--081) |
| 02. 프론트엔드 · 브라우저 검증 | **Node.js 24 & Web Streams** | `24 (node:24-alpine)` | Next.js 16 standalone 서버 실행, 표준 ReadableStream SSE 전송, npm audit 공급망 검사 | [공식 문서](https://nodejs.org/docs/latest-v24.x/api/) | [원리·오픈소스 추적](02-frontend.md#nodejs-24--web-streams-24-node24-alpine) |
| 02. 프론트엔드 · 브라우저 검증 | **ESLint & typescript-eslint** | `10.16.0 · 8.75.0` | 타입 정보 기반 엄격 린트(strictTypeChecked) 및 경고 0건(--max-warnings 0) 하드 게이트 | [공식 문서](https://eslint.org/docs/latest/) | [원리·오픈소스 추적](02-frontend.md#eslint--typescript-eslint-10160--8750) |
| 02. 프론트엔드 · 브라우저 검증 | **Vitest & Testing Library** | `5.1.2 · @testing-library/react 16.3.3` | jsdom/node 이중 환경 테스트, V8 커버리지 하한(줄 80%), 콘솔 경고 자동 실패 가드 | [공식 문서](https://vitest.dev/guide/) | [원리·오픈소스 추적](02-frontend.md#vitest--testing-library-512--testing-libraryreact-1633) |
| 02. 프론트엔드 · 브라우저 검증 | **Playwright** | `1.66.0` | 실제 Next.js standalone 서버 + Chromium(데스크톱·모바일)에서 ARIA 스냅샷·동적 계획법 경로 전수 검증 | [공식 문서](https://playwright.dev/docs/intro) | [원리·오픈소스 추적](02-frontend.md#playwright-1660) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Google Cloud Run (v2)** | `Cloud Run v2 (hashicorp/google ~> 6.12)` | 3개 서비스(web·api·simulator) 스케일-투-제로 운영, 내부 전용 인그레스 격리, 무트래픽 dev 프리뷰 및 카나리 트래픽 분할 | [공식 문서](https://cloud.google.com/run/docs) | [원리·오픈소스 추적](03-infra-and-cd.md#google-cloud-run-v2-cloud-run-v2-hashicorpgoogle--612) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Google Cloud SQL (PostgreSQL 18)** | `POSTGRES_18 · ENTERPRISE · db-f1-micro` | 사설 IP 전용(공인 IP 없음), TLS 암호화 강제, 7일 PITR, Query Insights 기반 원장 데이터베이스 운영 | [공식 문서](https://cloud.google.com/sql/docs/postgres) | [원리·오픈소스 추적](03-infra-and-cd.md#google-cloud-sql-postgresql-18-postgres_18--enterprise--db-f1-micro) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Google Artifact Registry** | `Docker Format · asia-northeast3` | 서울 리전 불변 컨테이너 이미지(@sha256) 저장 및 최근 5개 버전 유지 자동 정리 정책 | [공식 문서](https://cloud.google.com/artifact-registry/docs) | [원리·오픈소스 추적](03-infra-and-cd.md#google-artifact-registry-docker-format--asia-northeast3) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Google Cloud Secret Manager & VPC** | `GCP Managed (hashicorp/google ~> 6.12)` | DB 자격 증명·RS256 JWT 키 버전 관리 주입 및 사설 VPC/Direct VPC Egress/Private Service Access 격리 | [공식 문서](https://cloud.google.com/secret-manager/docs) | [원리·오픈소스 추적](03-infra-and-cd.md#google-cloud-secret-manager--vpc-gcp-managed-hashicorpgoogle--612) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Google Cloud Billing Budget & Catalog API** | `Billing Budgets · Catalog API v1` | 크레딧 포함 월간 예산 경보(50/80/100%)와 서울 리전 실시간 SKU 단가·주문당 원가 시뮬레이션 | [공식 문서](https://cloud.google.com/billing/docs) | [원리·오픈소스 추적](03-infra-and-cd.md#google-cloud-billing-budget--catalog-api-billing-budgets--catalog-api-v1) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Terraform (IaC · Test · Check · Drift)** | `1.16.0` | 전체 GCP 리소스 선언적 관리, GCS 원격 상태, 생명주기 조건·연속 check·오프라인 mock 테스트·일일 읽기 전용 드리프트 감지 | [공식 문서](https://developer.hashicorp.com/terraform/docs) | [원리·오픈소스 추적](03-infra-and-cd.md#terraform-iac--test--check--drift-1160) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Docker & Docker Compose** | `Multi-stage · Compose v5` | 비루트 최소 Alpine 멀티스테이지 이미지 빌드 및 로컬 PostgreSQL 18·Pub/Sub·OTEL 통합 기동 | [공식 문서](https://docs.docker.com/) | [원리·오픈소스 추적](03-infra-and-cd.md#docker--docker-compose-multi-stage--compose-v5) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Helm** | `Chart API v2 · Helm v4.3.3` | 3개 서비스 차트 템플릿화, 무중단 RollingUpdate·preStop 드레인·보안 컨텍스트·HPA·PodMonitoring 선언 | [공식 문서](https://helm.sh/docs/) | [원리·오픈소스 추적](03-infra-and-cd.md#helm-chart-api-v2--helm-v433) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Argo CD (GitOps)** | `argoproj.io/v1alpha1 · v3.x` | Git 저장소와 클러스터 상태 자동 동기화(selfHeal, prune), AppProject 권한 경계, 불변 태그 PR 릴리스 | [공식 문서](https://argo-cd.readthedocs.io/en/stable/) | [원리·오픈소스 추적](03-infra-and-cd.md#argo-cd-gitops-argoprojiov1alpha1--v3x) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Progressive Delivery & Canary Rollout (canary-rollout-lab)** | `pinned SHA 2d801cc4d86b` | 3계층 순차 카나리(1→5→25→50→100%), 30분 감시 자동 롤백, 10초 비상 수동 롤백, 파괴적 SQL 차단(S05/S06) | [공식 문서](https://github.com/coralstay/canary-rollout-lab) | [원리·오픈소스 추적](03-infra-and-cd.md#progressive-delivery--canary-rollout-canary-rollout-lab-pinned-sha-2d801cc4d86b) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **Workload Identity Federation (Keyless OIDC)** | `google-github-actions/auth v3 (SHA 고정)` | 장기 JSON 서비스 계정 키 없이 GitHub Actions OIDC 단기 토큰을 GCP IAM 단기 액세스 토큰으로 교환 | [공식 문서](https://cloud.google.com/iam/docs/workload-identity-federation) | [원리·오픈소스 추적](03-infra-and-cd.md#workload-identity-federation-keyless-oidc-google-github-actionsauth-v3-sha-고정) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **CycloneDX SBOM** | `1.6 (Trivy 생성)` | 컨테이너 3종의 OS·앱 패키지 구성 요소를 기계 판독 가능한 JSON으로 추출해 라이선스·취약점 추적 | [공식 문서](https://cyclonedx.org/docs/) | [원리·오픈소스 추적](03-infra-and-cd.md#cyclonedx-sbom-16-trivy-생성) |
| 03. 인프라 · 지속적 배포(CD) · 공급망 | **SLSA v1.0 Build Provenance** | `actions/attest-build-provenance v4` | Artifact Registry에 푸시된 @sha256 컨테이너 다이제스트에 서명된 SLSA v1.0 빌드 출처 증명서 부착 | [공식 문서](https://slsa.dev/spec/v1.0/) | [원리·오픈소스 추적](03-infra-and-cd.md#slsa-v10-build-provenance-actionsattest-build-provenance-v4) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **GitHub Actions & Ephemeral App Tokens** | `ubuntu-24.04 · 40자 SHA 고정 · 13개 워크플로` | 재사용 가능한 CI(workflow_call), 보안·비용·드리프트·주간 리포트 자동화, 최소 권한 GitHub App 단기 토큰 | [공식 문서](https://docs.github.com/en/actions) | [원리·오픈소스 추적](04-ci-security-and-quality.md#github-actions--ephemeral-app-tokens-ubuntu-2404--40자-sha-고정--13개-워크플로) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **TFLint** | `0.64.0` | 오프라인 Terraform 추천 규칙 집합으로 폐기 문법·미사용 선언·미문서화 변수 정적 차단 | [공식 문서](https://github.com/terraform-linters/tflint/blob/master/docs/user-guide/README.md) | [원리·오픈소스 추적](04-ci-security-and-quality.md#tflint-0640) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **Checkov** | `v12 (Action) · 3.3.10` | Dockerfile과 GitHub Actions 워크플로의 보안 오구성을 하드 게이트(soft_fail: false)로 차단 | [공식 문서](https://www.checkov.io/1.Welcome/What%20is%20Checkov.html) | [원리·오픈소스 추적](04-ci-security-and-quality.md#checkov-v12-action--3310) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **Trivy** | `v0.74.0 (Action v0.36.0)` | Terraform·Docker 설정 오구성 차단, 컨테이너 3종 HIGH/CRITICAL CVE 게이트, SARIF 보안 탭 업로드, CycloneDX SBOM 생성 | [공식 문서](https://trivy.dev/latest/docs/) | [원리·오픈소스 추적](04-ci-security-and-quality.md#trivy-v0740-action-v0360) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **Infracost & 오프라인 정적 비용 가드레일** | `CLI v2.24.0 / v0.10.47 + check_cost_guardrails.py` | Terraform 변경분 월간 추정 비용 산출(정가 <=$20, 실부담 <=$10) + API 키 없이 동작하는 오프라인 정적 비용 가드레일 | [공식 문서](https://www.infracost.io/docs/) | [원리·오픈소스 추적](04-ci-security-and-quality.md#infracost--오프라인-정적-비용-가드레일-cli-v2240--v01047--check_cost_guardrailspy) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **Gitleaks** | `v8.30.1 (Action v3.0.0)` | 전체 커밋 이력 및 푸시 직전 발신 커밋 범위에서 API 키·개인키·토큰 유출을 fail-closed 차단 | [공식 문서](https://github.com/gitleaks/gitleaks) | [원리·오픈소스 추적](04-ci-security-and-quality.md#gitleaks-v8301-action-v300) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **actionlint & ShellCheck** | `actionlint v1.7.12 · ShellCheck` | GitHub Actions YAML 구문·표현식 타입·권한 오류와 워크플로 내장 bash 스크립트 결함(SC 코드)을 동시 차단 | [공식 문서](https://github.com/rhysd/actionlint/blob/main/docs/usage.md) | [원리·오픈소스 추적](04-ci-security-and-quality.md#actionlint--shellcheck-actionlint-v1712--shellcheck) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **source-header** | `pinned SHA e3b8c121f6a4` | 모든 파일의 YAML 헤더와 소스·테스트 파일의 [왜][동작][확인][한계] 4절 주석을 커밋·CI에서 엄격 강제 | [공식 문서](https://github.com/coralstay/source-header) | [원리·오픈소스 추적](04-ci-security-and-quality.md#source-header-pinned-sha-e3b8c121f6a4) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **docsync** | `v1.0.2 (pinned SHA 4988408391cb)` | 실시간 매니페스트·원시 리포트 재파싱 기반 facts.v1.json 생성, README 마커 슬롯 자동 주입, 오프라인 WCAG SVG 배지 생성 및 산문 드리프트 차단 | [공식 문서](https://github.com/coralstay/docsync) | [원리·오픈소스 추적](04-ci-security-and-quality.md#docsync-v102-pinned-sha-4988408391cb) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **SonarQube Community** | `sonarqube:community · scanner-cli 11` | 매 PR마다 임시 SonarQube 서비스 컨테이너를 기동해 Java 25(JaCoCo 연동)와 TypeScript 품질 게이트 검증 | [공식 문서](https://docs.sonarsource.com/sonarqube-server/latest/) | [원리·오픈소스 추적](04-ci-security-and-quality.md#sonarqube-community-sonarqubecommunity--scanner-cli-11) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **Dependabot** | `version: 2` | Gradle·npm·Docker·Terraform·GitHub Actions 5개 생태계의 주간 그룹화 버전 업데이트 PR 자동 생성 | [공식 문서](https://docs.github.com/en/code-security/dependabot) | [원리·오픈소스 추적](04-ci-security-and-quality.md#dependabot-version-2) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **npm audit & SPDX 오픈소스 라이선스 게이트** | `npm (Node 24) · check_license_policy.py` | 프론트엔드 HIGH/CRITICAL 취약점 차단 및 Gradle·npm·CycloneDX SBOM 전체 대상 재귀 SPDX 라이선스 정책 강제 | [공식 문서](https://docs.npmjs.com/cli/v11/) | [원리·오픈소스 추적](04-ci-security-and-quality.md#npm-audit--spdx-오픈소스-라이선스-게이트-npm-node-24--check_license_policypy) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **JUnit (Jupiter API · Platform 6.1.3)** | `Platform 6.1.3 (Boot 4.2 정렬)` | 단위·WebMVC 슬라이스·실제 PostgreSQL/PubSub 통합·동시성·계약 회귀 9계층 백엔드 테스트 실행 | [공식 문서](https://docs.junit.org/current/user-guide/) | [원리·오픈소스 추적](04-ci-security-and-quality.md#junit-jupiter-api--platform-613-platform-613-boot-42-정렬) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **ArchUnit** | `1.5.1` | 바이트코드 정적 분석으로 도메인 순수성·계층 방향·JPA/jOOQ 경계·Lombok @Setter/@Data 금지 등 19개 규칙 강제 | [공식 문서](https://www.archunit.org/userguide/html/000_Index.html) | [원리·오픈소스 추적](04-ci-security-and-quality.md#archunit-151) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **QuickTheories** | `0.26` | 무작위 주문·수수료·할인 입력 2,500건 생성 및 반례 축소(Shrinking)로 복식부기 차대변 항등식 검증 | [공식 문서](https://github.com/quicktheories/QuickTheories) | [원리·오픈소스 추적](04-ci-security-and-quality.md#quicktheories-026) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **Testcontainers Java** | `Spring Boot 4.2 관리 (PostgreSQL · GCloud · Grafana)` | 임시 PostgreSQL 18·GCP Pub/Sub 에뮬레이터 컨테이너를 기동해 RLS·파티션·동시성·jOOQ 코드 생성을 실환경 검증 | [공식 문서](https://java.testcontainers.org/) | [원리·오픈소스 추적](04-ci-security-and-quality.md#testcontainers-java-spring-boot-42-관리-postgresql--gcloud--grafana) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **JaCoCo & PITest** | `JaCoCo 0.8.16 · PITest 1.19.0` | 전체 줄 >=80%·핵심 패키지 줄 >=90%/분기 >=80% 강제 + 바이트코드 변이 살상률 >=80%로 테스트 변별력 실측 | [공식 문서](https://www.jacoco.org/jacoco/trunk/doc/) | [원리·오픈소스 추적](04-ci-security-and-quality.md#jacoco--pitest-jacoco-0816--pitest-1190) |
| 04. 지속적 통합(CI) · 보안 · 품질 검증 | **Grafana k6** | `k6 (Go 기반 부하 엔진)` | 웹훅 대량 수집·24만 행 키셋 원장 조회·롤아웃 무중단 스모크 부하 시나리오 및 p95/오류율 임계치 검증 | [공식 문서](https://grafana.com/docs/k6/latest/) | [원리·오픈소스 추적](04-ci-security-and-quality.md#grafana-k6-k6-go-기반-부하-엔진) |
| 05. 관측성 · 추적 · 지표 | **OpenTelemetry Java** | `BOM 1.69.0` | W3C TraceContext 전파, HTTP/DB/gRPC 구간(Span) 추적, OTLP 내보내기 및 Spring Boot OTEL 통합 | [공식 문서](https://opentelemetry.io/docs/languages/java/) | [원리·오픈소스 추적](05-observability.md#opentelemetry-java-bom-1690) |
| 05. 관측성 · 추적 · 지표 | **Micrometer** | `1.x (Spring Boot 4.2.0 관리)` | 정산 대사·아웃박스·회로 차단기·JVM 지표를 벤더 중립 MeterRegistry로 계측해 Prometheus 포맷으로 노출 | [공식 문서](https://docs.micrometer.io/micrometer/reference/) | [원리·오픈소스 추적](05-observability.md#micrometer-1x-spring-boot-420-관리) |
| 05. 관측성 · 추적 · 지표 | **Prometheus** | `v3.1.0 (GKE Managed · 로컬 LGTM)` | /actuator/prometheus 풀(Pull) 방식 지표 수집 및 Google Managed Prometheus PodMonitoring 연동 | [공식 문서](https://prometheus.io/docs/introduction/overview/) | [원리·오픈소스 추적](05-observability.md#prometheus-v310-gke-managed--로컬-lgtm) |
