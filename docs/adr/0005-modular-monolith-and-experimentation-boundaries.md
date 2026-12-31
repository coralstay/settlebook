---
title: ADR-0005 모듈러 모놀리스 4개 바운디드 컨텍스트 경계 및 B2B·B2C 공용 실험 아키텍처
description: '정산 핵심 도메인(DDD+JPA/jOOQ)과 비정산 영역(관리·인증·유입/A/B 분석·운영 실험실)을 4개 바운디드 컨텍스트로 격리하고 ArchUnit 경계 규칙, 순수 커널 도메인 이벤트, 양방향 문(Two-Way Door) UI 이음매 3종을 확정하는 아키텍처 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-22'
updated_date: '2027-01-01'
---

# ADR-0005: 모듈러 모놀리스(Modular Monolith) 4개 바운디드 컨텍스트 경계 및 실험 아키텍처

- **상태**: 채택 (`Accepted` · 1단계 경계 및 이벤트 버스 구현, 2~4단계 유입·실험·다중 화면 슬롯 순차 구현)
- **일자**: 2026-12-22
- **관련 코드**:
  - [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java)
  - [UserAuthenticatedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/UserAuthenticatedEvent.java)
  - [TenantOnboardedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/TenantOnboardedEvent.java)
  - [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java)
  - [TenantDirectoryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantDirectoryService.java)
  - [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java)
  - [TenantOnboardingService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **도메인 성격 차이에 따른 구조 불균형**:
   - 정산·원장·부분 환불·회계 마감·3자 대사는 복식부기 차대변 일치와 마감 불변식 같은 강한 규칙이 밀집된 핵심 도메인(Core Domain)이므로 도메인 주도 설계(Domain-Driven Design) + Java Persistence API (JPA) 쓰기 + jOOQ 읽기 분리가 필수입니다.
   - 반면 인증·관리자 CRUD(`security`, `admin`, `feature`)와 UX 태깅·유입 분석·실험 집계(`analytics`, `audit`, `maintenance`)는 성격이 다릅니다. 모든 영역에 동일한 무거운 애그리거트 패턴을 일괄 적용하면 코드가 비대해지고, 반대로 모듈 경계 강제 없이 기능을 계속 붙이면 정산 코어와 분석·실험 모듈 사이에 암묵적 결합이 증가합니다.
2. **사용자 유입 태깅과 테넌트별 A/B 실험 루프의 확장 요구**:
   - B2B 어드민과 B2B2C·B2C 공개 유입 어느 쪽으로 확장하더라도 동작할 수 있도록, 로그인 성공·신규 테넌트 온보딩 같은 인증/테넌트 사건을 분석·실험 모듈이 직접 결합 없이 구독(예: 익명 방문자 -> 로그인 사용자 신원 연결)할 수 있는 경계가 필요합니다.
3. **0원 서버리스 예산과 양방향 문(Two-Way Door) 원칙**:
   - 초기 단계에서 마이크로서비스로 물리 분리하거나 와일드카드 도메인 로드밸런서를 도입하면 비용과 운영 복잡도가 급증합니다. 단일 Cloud Run 모놀리스 안에서 논리 경계만 엄격히 강제하고 UI 표현 계층은 교체 가능한 이음매(Seam)로 열어두는 것이 합리적입니다.

---

## 2. 어떻게 동작하는가 (How · 4개 바운디드 컨텍스트 및 이음매 3종)

### 2-1. 백엔드 4개 바운디드 컨텍스트(Bounded Context)와 하위 도메인별 차등 구현

| 바운디드 컨텍스트 | 포함 패키지 (`com.settlebook.api.*`) | 내부 구현 스타일 | 허용된 외부 통신 경계 |
| :--- | :--- | :--- | :--- |
| **1. Settlement Core (정산 핵심)** | `settlement`, `ingestion`, `order`, `accounting`, `reconciliation`, `voucher`, `outbox` | 도메인 주도 설계(Domain-Driven Design) + JPA 단건 쓰기(`@Version`/`@Immutable`) + jOOQ 대량 읽기·대사 | `kernel`, `tenancy`, `feature`, `audit`, `domain.*`만 참조. `analytics`·`experiment` 참조 금지 |
| **2. Identity & Tenant (인증·테넌트)** | `security`, `admin`, `tenancy`, `feature` | 얇은 응용 서비스(Transaction Script) + PostgreSQL 행 수준 보안(Row-Level Security) + OpenFeature 포트 | 로그인·온보딩 커밋 후 순수 커널 이벤트(`UserAuthenticatedEvent`, `TenantOnboardedEvent`) 발행. `analytics`·`experiment` 직접 참조 금지 |
| **3. Growth & Experimentation (유입·실험·분석)** | `analytics` | 추가 전용(Append-Only) 수집 + 순수 jOOQ SQL 집계 + 테넌트별 실험 레지스트리 CRUD | `feature` 조회 포트·`tenancy.TenantDirectoryLookup` 읽기 전용 포트 및 `kernel.event` 구독. 정산 핵심 7개 패키지·`admin`·`experiment`·`maintenance` 및 타 컨텍스트 영속성(`domain.tenant`·`domain.settlement` 등) 직접 참조 금지 |
| **4. Ops & Lab (감사·보존·실험실)** | `audit`, `maintenance`, `experiment` | 불변 감사 원장(리프 서비스) + 제한 배치 보존 + 격리된 동시성/카오스 실험실 | `audit`은 비즈니스 컨텍스트에 일절 의존하지 않는 순수 리프(Leaf) 모듈 유지 |

### 2-2. 순수 공유 커널 도메인 이벤트 (`com.settlebook.api.kernel.event`)

- 모든 도메인 이벤트는 Java `record` 불변 값 객체로 정의하며 `java.*`와 `com.settlebook.api.kernel.*` 외 외부 프레임워크(Spring·JPA·Lombok 등)에 일절 의존하지 않습니다.
- 이벤트 페이로드에는 식별자(`UUID`)·역할·코드·발생 시각(`Instant`)만 담고 이메일·비밀번호·토큰·IP 같은 개인정보(Personally Identifiable Information)를 포함하지 않습니다.
- 발행자는 데이터베이스 트랜잭션이 **성공적으로 커밋된 직후**에만 `ApplicationEventPublisher.publishEvent(...)`를 호출해 롤백된 작업에 대한 유령 이벤트를 차단합니다.

### 2-3. 양방향 문(Two-Way Door) 얇은 이음매(Seam) 3종

1. **공개 유입 라우팅 이음매**: 테넌트별 공개 유입 페이지를 `/tenants/[tenantCode]` 경로로 고정해, 추후 서브도메인·커스텀 도메인 도입 시 Next.js `proxy.ts`의 `Host` -> `/tenants/[tenantCode]` 리라이트 약 15줄만으로 무중단 전환 가능하게 유지합니다.
2. **실험 UI 표현 이음매**: 당장은 일관된 단일 디자인 시스템 위의 지정 슬롯(`useTenantExperimentSlot`)으로 가볍게 구현하되, 실험 정의와 훅 반환 타입에 선택적 JSON `payload` 자리를 열어두어 필요 시 특정 화면만 Server-Driven UI 블록 렌더러로 점진 승격합니다.
3. **서비스 분리 이음매**: ArchUnit 4개 컨텍스트 경계와 순수 커널 이벤트 계약을 유지해, 추후 `analytics` 트래픽이 정산 코어를 압도할 경우 포트 경계 그대로 별도 서비스로 추출할 수 있게 합니다.

---

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

1. [ArchitectureBoundaryTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java)의 43개 ArchUnit 규칙(기존 37개 + 4개 컨텍스트 경계·순수 커널 이벤트·`analytics` 타 컨텍스트 영속성 차단 6개 규칙)이 빌드 시점에 위반 0건으로 통과합니다.
2. [ModularMonolithDomainEventTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ModularMonolithDomainEventTest.java)가 `UserAuthenticatedEvent`·`TenantOnboardedEvent`의 불변식 가드와 로그인·온보딩 성공 시 실제 이벤트 발행을 검증합니다.
3. 모든 신규·리팩토링 코드는 전역 서술형 명명 규칙(`descriptive-code-naming.md`)과 `source-header lint --strict .`을 통과합니다.

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **의도적 적용 경계**:
  - 물리적 마이크로서비스 분리, 외부 메시지 브로커(Kafka 등) 추가, Spring Modulith의 Event Publication Registry 테이블 도입은 현 단계에서 의도적으로 제외합니다.
  - 프로세스 중단 시에도 반드시 재전송되어야 하는 외부 ERP 전표 발송은 기존 `outbox_events` 트랜잭션 아웃박스 경로를 그대로 사용하고, `kernel.event` 인프로세스 이벤트는 모듈 간 결합 해지와 분석·신원 연결 보강 용도로 한정합니다.
- **감수하는 한계**:
  - 단일 배포 단위(Cloud Run `settlebook-api`)를 공유하므로 컨텍스트별 독립 오토스케일링은 불가합니다. `analytics` 쓰기 부하가 정산 커넥션 풀을 위협할 경우 2단계 이후 전용 Rate Limit과 독립 커넥션 풀 또는 서비스 분리로 대응합니다.
