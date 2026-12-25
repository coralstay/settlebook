---
title: ADR-0008 백엔드 DDD-1 4계층(api/application/domain/infra) 및 프론트엔드 Bulletproof React F1 구조 표준
description: '백엔드 도메인 주도 설계 4계층(api/application/domain/infra)·Khononov 하위 도메인 차등 적용·ArchUnit 의존성 역전 규칙 46~52(external-simulator 포함) 및 프론트엔드 Bulletproof React(features/{components,hooks,model,index.ts}) 구조와 대표 오픈소스 참조 사례를 기록하는 아키텍처 결정 문서'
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
  - 백엔드: [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java) (ArchUnit 규칙 1~52, DDD-1 계층·순수성·소스 임포트·생성자 상한 규칙 46~52), [ExternalSimulatorArchitectureTest.java](../../backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java)
  - 프론트엔드: [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts), [eslint.config.mjs](../../frontend/eslint.config.mjs)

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

### 2-1. 백엔드: DDD-1 4계층(`api / application / domain / infra`) + Vlad Khononov 하위 도메인 차등 적용

각 모듈 내부는 다음 4개 역할 계층으로 분리하되, 해당 역할 파일이 없는 지원·일반 하위 도메인에는 빈 폴더를 억지로 만들지 않는다.

- **`api/`**: HTTP 표현 경계(`@RestController`, HTTP 요청·응답 어댑터). `application/`과 `domain/`만 참조하며 `infra/` 직접 호출 금지.
- **`application/`**: 유스케이스 응용 서비스(`@Service`), 트랜잭션 조율, CQRS 읽기 모델(`*Views`, `*Criteria`), 정책 조정자.
- **`domain/`**: 순수 도메인 모델·계산 엔진·전략 규칙·값 객체·아웃바운드 포트 인터페이스(`settlement/domain/{engine,rule}`, `order/domain`, `ingestion/domain`, `reconciliation/domain`, `voucher/domain`, `outbox/domain`, `feature/domain`, `caching/domain`, `tenancy/domain`, `admin/domain`, `security/domain`). 외부 `api`/`application`/`infra` 및 Spring·JPA·jOOQ·OpenAPI·Validation·Jackson·OpenFeature SDK 의존 `0`건.
- **`infra/`**: 영속성 어댑터(jOOQ/JPA 리포지토리), 외부 HTTP·ERP·Valkey·CDN·Pub/Sub 어댑터, 서블릿 필터·암호화·설정(`security/infra/{filter,crypto,config,jwt}`), `tenancy/infra`, `analytics/infra/persistence`, `audit/infra/persistence`, 실험실 시나리오·gRPC(`experiment/infra/{persistence,scenario,grpc,http}`). `external-simulator`의 `chaos`/`delivery`/`erp`도 동일한 DDD-1 4계층을 적용한다. 타 모듈에서의 직접 참조 전면 차단.
- **공유 영속성 엔티티(`com.settlebook.api.domain.*`) 유지 경계**: `domain/ledger`, `domain/settlement`, `domain/order`, `domain/voucher`, `domain/outbox`, `domain/tenant`, `domain/auth`는 정산 핵심 컨텍스트 내 다수 모듈이 단일 데이터베이스 ACID 트랜잭션에서 공유하므로 최상위 공유 `domain/`에 유지하고, 단일 바운디드 컨텍스트 전용 엔티티인 `analytics`와 `audit`은 각 모듈의 `infra/persistence/`로 격리한다.

```text
api (Presentation) ──▶ application (Use Case / CQRS Views) ──▶ domain (Pure Model / Ports)
                                      │                                  ▲
                                      ▼                                  │ (Implements / Uses)
                               infra (jOOQ / ERP / Valkey / gRPC / Filters)
```

### 2-2. 프론트엔드: Bulletproof React F1 + 얇은 Next.js 16 App Router

- **`src/app/`**: Next.js 16 App Router 라우트 파일(`page.tsx`, `layout.tsx`, `route.ts`)과 앱 전역 조립 셸(`src/app/_components/console-shell.tsx`)을 둔다. 모든 `src/app/**/page.tsx`는 100줄 이하 얇은 진입점으로 유지하고, 각 기능은 공개 배럴 `@/features/<domain>`을 통해서만 임포트한다.
- **`src/features/<domain>/`**: 15개 도메인 기능(`admin`, `analytics`, `auth`, `caching-lab`, `concurrency-lab`, `labs`, `ledgers`, `orders`, `overview`, `reconciliation`, `rules`, `security`, `simulator`, `tenants`, `vouchers`)을 다음 세그먼트로 분리한다.
  - `components/`: `.tsx` React UI 컴포넌트 전용 (`*Console` 최상위 콘솔 포함)
  - `hooks/`: `use-*.ts` 커스텀 훅 전용
  - `model/`: 순수 TypeScript 도메인 로직·카탈로그·뷰 매퍼·화면별 `context-guide.ts` 전용 (`overview-aggregates.ts`, `sample-size.ts`, `web-vitals.ts` 포함)
  - `index.ts`: Bulletproof React Public API 배럴 (외부 모듈은 내부 세그먼트 직접 임포트 금지, 최소 공개 표면만 노출)
- **`src/components/`**: 앱 전역 재사용 프레젠테이션 셸·프로바이더·공통 UI만 3개 하위 폴더로 정리(`layout/`, `providers/`, `common/`). 루트에 평탄 파일 `0`건.
- **`src/components/**`, `src/hooks/`, `src/lib/`, `src/api/`**: 공용 기반 계층으로 `src/features/` 및 `src/app/` 역참조 `0`건 강제 (`ConsoleShell`은 `src/app/_components/`로, `TenantSwitcher`는 `src/features/auth/components/`로, `useStableAccessToken`은 `src/hooks/`로 귀속).

---

## 3. 무엇으로 확인하는가 (Verify · 기계적 경계 게이트)

1. **백엔드 ArchUnit 규칙 46~52 ([ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java)) 및 시뮬레이터 ArchUnit ([ExternalSimulatorArchitectureTest.java](../../backend/external-simulator/src/test/java/com/settlebook/simulator/ExternalSimulatorArchitectureTest.java))**:
   - 규칙 46 (`moduleDomainLayersMustStayPureAndEnforceDependencyInversion`): 모든 모듈 내부 `com.settlebook.api.*.domain..`은 `api`/`application`/`infra`, 공유 `domain`, Spring·JPA·jOOQ·OpenAPI·Validation·Jackson·OpenFeature SDK 의존 0건.
   - 규칙 47 (`crossModuleInfrastructureAdaptersMustRemainEncapsulated`): `config` 조립 루트를 제외한 어떤 모듈도 타 모듈의 `..infra..` 직접 참조 금지.
   - 규칙 48 (`apiAndInfraLayersMustNotDependDirectlyOnEachOther`): `..api..`는 `..infra..` 직접 호출 금지.
   - 규칙 49 (`infraAdaptersMustNotDependOnPresentationApiLayer`): `..infra..`는 `..api..` 역참조 금지.
   - 규칙 50 (`moduleApplicationLayersMustNotDependOnTransportServletCryptoOrSdkInfra`): `..application..`은 서블릿(`jakarta.servlet`), `RestClient`, Pub/Sub, `javax.crypto`, Caffeine, `FeatureProvider`, `JwtEncoder` 직접 의존 금지.
   - 규칙 51 (`sourceImportsMustRespectCrossModuleInfraAndDomainBoundaries`): `src/main/java` 소스 임포트 전수 스캔으로 컴파일 타임 상수 인라이닝을 통한 타 모듈 `infra` 참조 우회 차단.
   - 규칙 52 (`springServiceAndControllerConstructorsMustStayBounded`): 모든 `@Service`·`@RestController` 생성자 파라미터 8개 이하 강제.
2. **프론트엔드 아키텍처 테스트 18규칙 ([frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts)) 및 ESLint 가드레일 2B·2C·2D ([eslint.config.mjs](../../frontend/eslint.config.mjs))**:
   - 정적·상대·동적 `import()` 전 경로에서 타 기능·`src/app`의 `@/features/<X>/(components|hooks|model)/...` 딥 임포트 0건 (`index.ts` 배럴 경유 강제).
   - 공용 계층 전체(`components/**`, `hooks`, `lib`, `api`)에서 `@/features/*` 및 `@/app/*` 역참조 0건 (ESLint 2B + Vitest 규칙 12·13 이중 강제).
   - 모든 `src/app/**/page.tsx` 100줄 이하 얇은 진입점 유지, 피처 간 순환 의존성 0건, 동일 `@/` 배럴 중복 임포트 0건, 소스 헤더 `src/...` 깨진 경로 참조 0건 (규칙 6·16·17·18).
   - `src/components/` 루트 평탄 파일 0건 및 `src/features/*/{components,hooks,model}` 세그먼트 파일 유형 순수성 100% 검증.
   - ESLint 기계적 가드레일 2B·2C·2D(`no-restricted-imports`)로 공용 계층·`src/app`·개별 피처 경계를 편집기/린트 시점에 즉시 차단.
3. **전체 무캐시 회귀 검증**: 백엔드 `./backend/gradlew -p backend check pitest --rerun-tasks --no-build-cache`, 프론트엔드 `npm --prefix frontend run verify` 및 Playwright E2E 전체 통과.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **적용 경계**:
  - `com.settlebook.api.domain.*` 공유 JPA 엔티티는 Settlement Core 내 단일 ACID 트랜잭션과 무순환 모듈 경계 유지를 위해 최상위 공유 `domain/`에 유지했다. 향후 개별 바운디드 컨텍스트를 물리 마이크로서비스로 분리할 때 해당 컨텍스트별 스키마·엔티티 분리로 진화한다.
  - 프론트엔드 `src/api/`와 `src/api/types/`는 OpenAPI 3.1.0 계약 1:1 검증(`builders.contract.test.ts`, `contract.test.ts`)의 단일 정본으로 유지했다.
- **대가**:
  - Java 하위 패키지 분리로 인해 모듈 내부 `application -> infra` 간 호출되는 리포지토리·어댑터 타입은 `package-private` 대신 `public`으로 공개된다. 대신 ArchUnit 규칙 47이 타 모듈에서의 접근을 빌드 시점에 동일하게 차단한다.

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
| **Vlad Khononov *Learning Domain-Driven Design* (O'Reilly)** | https://www.oreilly.com/library/view/learning-domain-driven-design/9781098100124/ | Core Subdomain(풍부한 Domain Model)과 Supporting/Generic Subdomain(경량 Transaction Script)의 전략적 차등 적용 기준 |

### 5-2. React · Next.js App Router 구조 참조 구현

| 참조 사례 | 출처 링크 | 핵심 구조 및 참고 지점 |
| :--- | :--- | :--- |
| **Bulletproof React (`alan2207/bulletproof-react`)** | https://github.com/alan2207/bulletproof-react | `src/features/<feature>/{components,hooks,model,index.ts}` 기능 단위 격리, 단방향 의존성 및 Public API 배럴 패턴 |
| **Next.js App Router 공식 프로젝트 구조 문서** | https://nextjs.org/docs/app/getting-started/project-structure | 얇은 `src/app/` 라우팅 계층 분리 및 `src/` 기반 `@/*` 경로 별칭 구성 |
