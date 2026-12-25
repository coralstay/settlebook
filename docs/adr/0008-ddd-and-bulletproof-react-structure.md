---
title: ADR-0008 백엔드 DDD-1 4계층(api/application/domain/infra) 및 프론트엔드 Bulletproof React F1 구조 표준
description: '백엔드 전 모듈 균일 도메인 주도 설계 4계층(api/application/domain/infra)·ArchUnit 규칙 46~54(external-simulator 8규칙 포함) 및 프론트엔드 전 피처 균일 Bulletproof React(features/{components,hooks,model,index.ts})·19규칙 구조 표준을 기록하는 아키텍처 결정 문서'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-24'
updated_date: '2026-12-25'
---

# ADR-0008: 백엔드 DDD-1 4계층(`api / application / domain / infra`) 및 프론트엔드 Bulletproof React F1 구조 표준

- **상태**: 채택 (`Accepted`)
- **일자**: 2026-12-24
- **관련 문서**:
  - [ADR-0005: 모듈러 모놀리스 4컨텍스트 및 실험 경계](0005-modular-monolith-and-experimentation-boundaries.md)
  - [ADR-0006: 코드 복잡도·인지 부하 상한 기준 및 정적 게이트](0006-code-complexity-and-cognitive-load-standards.md)
  - [통합 레퍼런스 허브 (`references/README.md`)](../../references/README.md)
- **기계적 경계 검증**:
  - 백엔드: [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java) (ArchUnit 규칙 1~54, 균일 DDD-1 계층·순수성·소스 임포트·생성자 상한·응용→API 역의존 차단 규칙 46~54), [ExternalSimulatorArchitectureTest.java](../../backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java) (8규칙)
  - 프론트엔드: [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts) (19규칙), [eslint.config.mjs](../../frontend/eslint.config.mjs)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **백엔드 평탄 패키지와 DDD 계층 불일치 해소**:
   - 기존 `com.settlebook.api.*` 하위에서 `settlement/`만 `api/engine/rule/service`로 나뉘어 있었고, `experiment`(29개), `security`(21개), `feature`(18개), `analytics`(17개), `ingestion`(17개), `caching`(13개), `reconciliation`(13개), `voucher`(11개), `admin`(10개), `order`(10개), `outbox`(10개)는 컨트롤러·서비스·도메인 모델·영속성 어댑터가 한 폴더에 평탄하게 혼재되어 탐색 부하가 컸다.
   - 단순 Spring MVC 3계층(`controller/service/repository/dto`)은 Domain-Driven Design (도메인 주도 설계)의 의존성 역전 원칙과 충돌하므로, 핵심 정산 도메인의 순수 모델과 인프라 어댑터를 명확히 구분하는 DDD 표준 4계층(`api / application / domain / infra`)이 필요하다.
2. **프론트엔드 평탄 `src/components/` 구조 해소**:
   - 기존 `frontend/src/components/` 루트에 15개 파일이 평탄하게 놓여 있었고, `components/analytics`(17개), `components/admin`(15개), `components/reconciliation`(10개) 등 15개 도메인 폴더에 UI 컴포넌트(`.tsx`), 커스텀 훅(`use-*.ts`), 순수 모델(`*-catalog.ts`, `*-helpers.ts`)이 한 층에 섞여 있었다.
   - 또한 `src/lib/overview-aggregates.ts`가 `src/components/overview/*`를 역참조하고 `src/components/shell/toast-stack.tsx`가 `auth-provider.tsx`를 역참조하는 계층 역전이 존재했다.

---

## 2. 어떻게 동작하는가 (How · 채택 구조 및 의존성 방향)

### 2-1. 백엔드: 전 모듈 균일 DDD-1 4계층(`api / application / domain / infra`) 강제

파일 수가 적은 지원·일반 하위 도메인(`maintenance`, `audit`, `accounting`, `analytics`, `experiment`, `external-simulator/chaos`)이라 하더라도 예외 없이 동일한 DDD 4계층을 적용해 향후 기능 확장 시 구조 재편 비용을 없앤다.

- **`api/`**: HTTP 표현 경계(`@RestController`, HTTP 요청·응답 어댑터). `application/`과 `domain/`만 참조하며 `infra/` 직접 호출 금지. HTTP 진입점이 없는 내부·배경 모듈(`audit`, `caching`, `outbox`, `tenancy`)만 제외한다.
- **`application/`**: 유스케이스 응용 서비스(`@Service`), 트랜잭션 조율, CQRS 읽기 모델(`*Views`, `*Criteria`), 정책 조정자. 19개 비즈니스 모듈(`settlebook-api` 16개 + `external-simulator` 3개) 모두 필수 구비.
- **`domain/`**: 순수 도메인 모델·계산 엔진·전략 규칙·값 객체·아웃바운드 포트 인터페이스. 19개 비즈니스 모듈 모두 필수 구비하며 외부 `api`/`application`/`infra` 및 Spring·JPA·jOOQ·OpenAPI·Validation·Jackson·OpenFeature SDK 의존 `0`건.
- **`infra/`**: 영속성 어댑터(jOOQ/JPA 리포지토리), 외부 HTTP·ERP·Valkey·CDN·Pub/Sub 어댑터, 서블릿 필터·암호화·설정(`security/infra/{filter,crypto,config,jwt}`), `tenancy/infra`, `analytics/infra/persistence`, `audit/infra/persistence`, 실험실 시나리오·gRPC(`experiment/infra/{persistence,scenario,grpc,http}`). 19개 비즈니스 모듈 모두 필수 구비하며 타 모듈에서의 직접 참조 전면 차단.
- **공유 커널 이벤트(`com.settlebook.api.kernel.event`)**: 컨텍스트 간 도메인 이벤트 4종(`AccountingPeriodChangedEvent`, `OutboxFlushRequestedEvent`, `TenantOnboardedEvent`, `UserAuthenticatedEvent`)은 모두 `kernel/event/` 하위 불변 Java `record`로 통일한다.
- **공유 영속성 엔티티(`com.settlebook.api.domain.*`) 유지 경계**: `domain/ledger`, `domain/settlement`, `domain/order`, `domain/voucher`, `domain/outbox`, `domain/tenant`, `domain/auth`는 정산 핵심 컨텍스트 내 다수 모듈이 단일 데이터베이스 ACID 트랜잭션에서 공유하므로 최상위 공유 `domain/`에 유지하고, 단일 바운디드 컨텍스트 전용 엔티티인 `analytics`와 `audit`은 각 모듈의 `infra/persistence/`로 격리한다.

```text
api (Presentation) ──▶ application (Use Case / CQRS Views) ──▶ domain (Pure Model / Ports)
                                      │                                  ▲
                                      ▼                                  │ (Implements / Uses)
                               infra (jOOQ / ERP / Valkey / gRPC / Filters)
```

### 2-2. 프론트엔드: Bulletproof React F1 + 얇은 Next.js 16 App Router

- **`src/app/`**: Next.js 16 App Router 라우트 파일(`page.tsx`, `layout.tsx`, `route.ts`)과 앱 전역 조립 셸(`src/app/_components/console-shell.tsx`)을 둔다. 모든 `src/app/**/page.tsx`는 100줄 이하 얇은 진입점으로 유지하고, 각 기능은 공개 배럴 `@/features/<domain>`을 통해서만 임포트한다.
- **`src/features/<domain>/`**: 15개 도메인 기능(`admin`, `analytics`, `auth`, `caching-lab`, `concurrency-lab`, `labs`, `ledgers`, `orders`, `overview`, `reconciliation`, `rules`, `security`, `simulator`, `tenants`, `vouchers`)은 파일 수와 무관하게 모두 `components/`·`model/`·`index.ts`를 필수 구비한다(상태·부수효과가 있는 14개 기능은 `hooks/` 포함).
  - `components/`: `.tsx` React UI 컴포넌트 전용 (`*Console` 최상위 콘솔 포함)
  - `hooks/`: `use-*.ts` 커스텀 훅 전용
  - `model/`: 순수 TypeScript 도메인 로직·정책·카탈로그·뷰 매퍼·화면별 `context-guide.ts` 전용 (`auth-policy.ts`, `totp-policy.ts`, `public-portal-view.ts`, `overview-aggregates.ts`, `sample-size.ts`, `web-vitals.ts` 포함)
  - `index.ts`: Bulletproof React Public API 배럴 (외부 모듈은 내부 세그먼트 직접 임포트 금지, 최소 공개 표면만 노출)
- **`src/components/`**: 앱 전역 재사용 프레젠테이션 셸·프로바이더·공통 UI만 3개 하위 폴더로 정리(`layout/`, `providers/`, `common/`). 루트에 평탄 파일 `0`건.
- **`src/components/**`, `src/hooks/`, `src/lib/`, `src/api/`**: 공용 기반 계층으로 `src/features/` 및 `src/app/` 역참조 `0`건 강제 (`ConsoleShell`은 `src/app/_components/`로, `TenantSwitcher`는 `src/features/auth/components/`로, `useStableAccessToken`은 `src/hooks/`로 귀속).

### 2-3. 왜 파일 수가 적은 모듈에도 예외 없이 균일 계층을 강제하는가 (빌드·정적 분석·장애 대응 근거)

소규모 모듈에서 `domain/`이나 `application/`, 프론트엔드 `model/`을 생략하면 단기 파일 수는 줄지만, 아래 세 축의 자동화·운영 이점을 잃는다. 따라서 하위 도메인별 차등은 **폴더 생략이 아니라 `domain/` 내부 모델 복잡도**(핵심 도메인은 풍부한 계산 엔진·불변식, 지원·일반 도메인은 간결한 순수 정책·아웃바운드 포트)로만 조절하고, 외부 계층 구조는 전 모듈에 100% 균일하게 고정한다.

1. **빌드 경로·컴파일 경계·선택 실행 (Build Path, Compilation Boundary & Granular Scoping)**
   - 전 모듈이 동일한 `*/api/`, `*/application/`, `*/domain/`, `*/infra/` 경로를 가지면 Gradle 멀티 프로젝트 승격·컴파일 회피(Compile Avoidance)·소스셋 분리, Bazel 패키지 단위 가시성(`visibility`) 및 `glob()` 경계, `JaCoCo`·`PITest`·`Checkstyle`·`ESLint` 경로 필터를 모듈별 예외 목록(Allowlist) 없이 일괄 적용할 수 있다.
   - 소규모 모듈(`maintenance`, `audit`, `chaos`, `tenants`)이 성장해 독립 서브모듈이나 별도 서비스로 분리될 때도 패키지 경로·임포트·빌드 스크립트 대량 재작성을 피할 수 있다.
2. **정적 분석·자동 아키텍처 적합도 함수 (Static Analysis & Evolutionary Architecture Fitness Functions)**
   - ArchUnit 패키지 와일드카드(`com.settlebook.api.*.domain..`, `..infra..`), Semgrep 경로 범위 규칙(`paths: include/exclude`), CodeQL 경로 기반 시맨틱 쿼리, ESLint `no-restricted-imports`, GitHub `CODEOWNERS` 경로 소유권 매핑이 예외 분기 없이 단일 전역 규칙으로 동작한다.
   - *Software Engineering at Google*("Style Guides and Rules", "Static Analysis")는 코드베이스 전체의 균일성(Uniformity)이 정적 분석기·자동 포매터·대규모 기계적 변경(Large-Scale Changes)이 예외 없이 확장되기 위한 선행 조건임을 명시한다.
   - *Building Evolutionary Architectures*의 아키텍처 적합도 함수(Architectural Fitness Function) 원칙에 따라, 소규모 모듈에 계층 예외를 허용하면 경계 드리프트(Architecture Drift)의 우회 통로가 생기므로 ArchUnit 규칙 53·시뮬레이터 8규칙·프론트엔드 규칙 19로 전 모듈 균일 구조를 빌드 시점에 자동 강제한다.
3. **장애 대응·스택트레이스 즉시 격리·인지 부하 절감 (Incident Response, Stack-Trace Triage & Cognitive Load)**
   - 심각도 `SEV-1`/`SEV-2` 장애 대응 중 스택트레이스의 패키지 경로만으로 장애 발생 계층을 즉시 분리 판정할 수 있다: `*.api.*`(HTTP 요청 검증·역직렬화·권한 경계), `*.application.*`(트랜잭션 경계·유스케이스 오케스트레이션), `*.domain.*`(순수 업무 불변식·정산 규칙 위반), `*.infra.*`(PostgreSQL/jOOQ·외부 ERP·Valkey·네트워크 입출력 장애).
   - Google Site Reliability Engineering Book(Ch. 9 *Simplicity*, Ch. 12 *Effective Troubleshooting*, Ch. 14 *Managing Incidents*)과 *Software Engineering at Google*이 근거로 제시하듯, 모듈 간 구조적 동질성(Uniformity/Homogeneity)은 온콜 담당자가 낯선 모듈에 진입할 때의 인지 부하(Cognitive Load)를 낮추고 영향 반경(Blast Radius) 격리를 가속해 평균 완화 시간(Mean Time to Mitigate)을 줄인다.

---

## 3. 무엇으로 확인하는가 (Verify · 기계적 경계 게이트)

1. **백엔드 ArchUnit 규칙 46~54 ([ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java)) 및 시뮬레이터 ArchUnit 8규칙 ([ExternalSimulatorArchitectureTest.java](../../backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java))**:
   - 규칙 46 (`moduleDomainLayersMustStayPureAndEnforceDependencyInversion`): 모든 모듈 내부 `com.settlebook.api.*.domain..`은 `api`/`application`/`infra`, 공유 `domain`, Spring·JPA·jOOQ·OpenAPI·Validation·Jackson·OpenFeature SDK 의존 0건.
   - 규칙 47 (`crossModuleInfrastructureAdaptersMustRemainEncapsulated`): `config` 조립 루트를 제외한 어떤 모듈도 타 모듈의 `..infra..` 직접 참조 금지.
   - 규칙 48 (`apiAndInfraLayersMustNotDependDirectlyOnEachOther`): `..api..`는 `..infra..` 직접 호출 금지.
   - 규칙 49 (`infraAdaptersMustNotDependOnPresentationApiLayer`): `..infra..`는 `..api..` 역참조 금지.
   - 규칙 50 (`moduleApplicationLayersMustNotDependOnTransportServletCryptoOrSdkInfra`): `..application..`은 서블릿(`jakarta.servlet`), `RestClient`, Pub/Sub, `javax.crypto`, Caffeine, `FeatureProvider`, `JwtEncoder` 직접 의존 금지.
   - 규칙 51 (`sourceImportsMustRespectCrossModuleInfraAndDomainBoundaries`): `src/main/java` 소스 임포트 전수 스캔으로 컴파일 타임 상수 인라이닝을 통한 타 모듈 `infra` 참조 우회 차단.
   - 규칙 52 (`springServiceAndControllerConstructorsMustStayBounded`): 모든 `@Service`·`@RestController` 생성자 파라미터 8개 이하 강제.
   - 규칙 53 (`everyBusinessModuleMustDeclareUniformDddLayersWithZeroFlatClasses`): 파일 수와 무관하게 `settlebook-api` 모든 비즈니스 모듈(16개)에 `application/`·`domain/`·`infra/` 필수 존재 및 루트 평탄 `.java` 파일 0건 강제. `external-simulator` 3개 모듈(`chaos`/`delivery`/`erp`) 역시 `api/`·`application/`·`domain/`·`infra/` 4계층 모두 필수 존재 및 `application -> api` 역의존 0건 강제.
   - 규칙 54 (`moduleApplicationLayersMustNotDependOnApiControllers`): `com.settlebook.api.*.application..`이 `com.settlebook.api.*.api..` 컨트롤러·HTTP 계층에 역의존하는 것을 빌드 시점에 차단.
2. **프론트엔드 아키텍처 테스트 19규칙 ([frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts)) 및 ESLint 가드레일 2B·2C·2D ([eslint.config.mjs](../../frontend/eslint.config.mjs))**:
   - 정적·상대·동적 `import()` 전 경로에서 타 기능·`src/app`의 `@/features/<X>/(components|hooks|model)/...` 딥 임포트 0건 (`index.ts` 배럴 경유 강제).
   - 공용 계층 전체(`components/**`, `hooks`, `lib`, `api`)에서 `@/features/*` 및 `@/app/*` 역참조 0건 (ESLint 2B + Vitest 규칙 12·13 이중 강제).
   - 모든 `src/app/**/page.tsx` 100줄 이하 얇은 진입점 유지, 피처 간 순환 의존성 0건, 동일 `@/` 배럴 중복 임포트 0건, 소스 헤더 `src/...` 깨진 경로 참조 0건 (규칙 6·16·17·18).
   - `src/components/` 루트 평탄 파일 0건, `src/features/*/{components,hooks,model}` 세그먼트 파일 유형 순수성 100% 검증, 및 규칙 19로 15개 전 피처의 `index.ts` + `components/` + `model/` 균일 계층 구비와 루트 평탄 파일 0건 강제.
   - ESLint 기계적 가드레일 2B·2C·2D(`no-restricted-imports`)로 공용 계층·`src/app`·개별 피처 경계를 편집기/린트 시점에 즉시 차단.
3. **전체 무캐시 회귀 검증**: 백엔드 `./backend/gradlew -p backend check pitest --rerun-tasks --no-build-cache`, 프론트엔드 `npm --prefix frontend run verify` 및 Playwright E2E 전체 통과.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **적용 경계**:
  - `com.settlebook.api.domain.*` 공유 JPA 엔티티는 Settlement Core 내 단일 ACID 트랜잭션과 무순환 모듈 경계 유지를 위해 최상위 공유 `domain/`에 유지했다. 향후 개별 바운디드 컨텍스트를 물리 마이크로서비스로 분리할 때 해당 컨텍스트별 스키마·엔티티 분리로 진화한다.
  - 프론트엔드 `src/api/`와 `src/api/types/`는 OpenAPI 3.1.0 계약 1:1 검증(`builders.contract.test.ts`, `contract.test.ts`)의 단일 정본으로 유지했다.
- **대가**:
  - Java 하위 패키지 분리로 인해 모듈 내부 `application -> infra` 간 호출되는 리포지토리·어댑터 타입은 `package-private` 대신 `public`으로 공개된다. 대신 ArchUnit 규칙 47이 타 모듈에서의 접근을 빌드 시점에 동일하게 차단한다.
  - 파일 3~4개 규모의 소규모 모듈(`maintenance`, `chaos`, `tenants`)에도 `domain/`·`application/`·`model/` 폴더와 최소 1개 파일이 생성되어 초기 파일 수와 디렉터리 깊이가 소폭 증가한다. 이는 빌드·정적 분석·장애 대응의 전 모듈 균일성을 확보하기 위해 의도적으로 감수하는 트레이드오프다.

---

## 5. 외부 참조 구현 및 공식 근거 링크

### 5-1. Domain-Driven Design (도메인 주도 설계) · Spring Boot 대표 참조 구현

| 참조 사례 | 출처 링크 | 핵심 구조 및 참고 지점 |
| :--- | :--- | :--- |
| **Eric Evans 공식 DDD 참조 구현 (`citerus/dddsample-core`)** | https://github.com/citerus/dddsample-core | `interfaces` / `application` / `domain.model` / `infrastructure` 4계층과 도메인 중심 의존성 역전 원본 사례 |
| **Vaughn Vernon *Implementing Domain-Driven Design* (`VaughnVernon/IDDD_Samples`)** | https://github.com/VaughnVernon/IDDD_Samples | 바운디드 컨텍스트별 최상위 격리와 `domain.model` / `application` / `port.adapter` 포트·어댑터 구조 |
| **현대 Java · Spring Boot DDD 참조 구현 (`ddd-by-examples/library`)** | https://github.com/ddd-by-examples/library | 바운디드 컨텍스트 및 애그리거트 단위 `model`(프레임워크 무의존 순수 모델) / `application` / `infrastructure` 분리 |
| **최범균 *도메인 주도 개발 시작하기* (`madvirus/ddd-start2`)** | https://github.com/madvirus/ddd-start2 | 국내 Spring Boot DDD 실무 표준 4계층(`ui` / `application` / `domain` / `infra`) 및 CQRS 조회·명령 분리 |
| **Kamil Grzybek 모듈러 모놀리스 + DDD (`kgrzybek/modular-monolith-with-ddd`)** | https://github.com/kgrzybek/modular-monolith-with-ddd | 모듈별 `API` / `Application` / `Domain` / `Infrastructure` 분리 및 아키텍처 테스트 기반 경계 자동 검증 |
| **Spring 공식 모듈러 모놀리스 (`spring-projects/spring-modulith`)** | https://github.com/spring-projects/spring-modulith | Spring Boot 공식 모듈 경계 검증 및 내부 구현 은닉 원칙 |
| **Vlad Khononov *Learning Domain-Driven Design* (O'Reilly)** | https://www.oreilly.com/library/view/learning-domain-driven-design/9781098100124/ | Core Subdomain(풍부한 Domain Model)과 Supporting/Generic Subdomain(간결한 정책·포트)의 내부 모델 복잡도 차등 적용 기준 |

### 5-2. 균일 계층의 빌드·정적 분석·장애 대응 1차 근거

| 분야 | 출처 및 공식 링크 | 핵심 근거 |
| :--- | :--- | :--- |
| **코드베이스 균일성 · 정적 분석** | Titus Winters, Tom Manshreck, Hyrum Wright, *Software Engineering at Google* (Abseil 무료 온라인판: https://abseil.io/resources/swe-book/html — *Style Guides and Rules*, *Static Analysis*, *Build Systems and Build Philosophy*) | 코드베이스 전체의 균일성(Uniformity)과 일관된 디렉터리·명명 규약이 정적 분석기(Tricorder), 대규모 기계적 변경(Large-Scale Changes), 온콜/리뷰 인지 부하 절감의 선행 조건 |
| **아키텍처 적합도 함수** | Neal Ford, Rebecca Parsons, Patrick Kua, *Building Evolutionary Architectures* (https://evolutionaryarchitecture.com/) | 패키지·계층 경계를 문서가 아닌 CI 자동 적합도 함수(Fitness Function)로 고정해 아키텍처 드리프트와 빅 볼 오브 머드(Big Ball of Mud) 퇴화를 차단 |
| **바이트코드 계층·슬라이스 정적 검증** | ArchUnit 공식 사용자 가이드 (https://www.archunit.org/userguide/html/000_Index.html) | 균일한 패키지 표현식(`..api..`, `..application..`, `..domain..`, `..infra..`)과 슬라이스 규칙으로 예외 없는 계층 의존성·무순환 자동 검증 |
| **경로 기반 정적 분석 범위 제어** | Semgrep 공식 규칙 문법 — `paths` (`include`/`exclude`) (https://semgrep.dev/docs/writing-rules/rule-syntax/) | 일관된 디렉터리 계층 경로 글롭만으로 보안·영속성 격리 정적 분석 규칙을 전 저장소에 일괄 적용 |
| **빌드 경로·가시성·멀티 프로젝트 경계** | Gradle 공식 매뉴얼 *Multi-Project Builds* (https://docs.gradle.org/current/userguide/multi_project_builds.html) · Bazel 공식 문서 *Visibility* (https://bazel.build/concepts/visibility) | 일관된 패키지·모듈 경계가 빌드 분석 단계의 정적 가시성 검증, 컴파일 회피(Compile Avoidance), 향후 멀티 모듈/서비스 승격 비용 최소화의 기반 |
| **장애 대응·트러블슈팅·단순성** | Google *Site Reliability Engineering* Book — Ch. 9 *Simplicity*, Ch. 12 *Effective Troubleshooting*, Ch. 14 *Managing Incidents* (https://sre.google/sre-book/table-of-contents/) | 구조적 단순성·동질성(Homogeneity)이 장애 대응 시 가설 검증과 스택트레이스·영향 반경 격리를 가속하고 온콜 인지 부하와 완화 시간을 절감 |
| **경로 기반 코드 소유권·리뷰 게이트** | GitHub 공식 문서 *About code owners* (https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/about-code-owners) | `CODEOWNERS`가 디렉터리 경로 패턴으로 변경 리뷰 책임을 매핑하므로 균일 계층 경로가 보안·정산 민감 계층(`domain/`, `infra/`) 보호에 직접 유리 |

### 5-3. React · Next.js App Router 구조 참조 구현

| 참조 사례 | 출처 링크 | 핵심 구조 및 참고 지점 |
| :--- | :--- | :--- |
| **Bulletproof React (`alan2207/bulletproof-react`)** | https://github.com/alan2207/bulletproof-react | `src/features/<feature>/{components,hooks,model,index.ts}` 기능 단위 격리, 단방향 의존성 및 Public API 배럴 패턴 |
| **Next.js App Router 공식 프로젝트 구조 문서** | https://nextjs.org/docs/app/getting-started/project-structure | 얇은 `src/app/` 라우팅 계층 분리 및 `src/` 기반 `@/*` 경로 별칭 구성 |
