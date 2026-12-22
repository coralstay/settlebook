---
title: ADR-0001 핵심 아키텍처 및 기술 스택 결정
description: 'Settlebook 런타임·함수형 코어·불변 복식부기 원장·비동기 파이프라인 결정 기록'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2026-12-22'
---

# ADR-0001: Settlebook 핵심 아키텍처 및 기술 스택 결정 기록

- **상태**: 확정 (`Accepted`, 2026-12-22 `V12` 정산 무결성·`ArchUnit 37규칙`·프론트엔드 기계적 가드레일 반영)
- **일자**: 2026-12-13 (개정 2026-12-22)

## 1. 왜 필요한가 (Why · 문제와 배경)
외식 프랜차이즈·다점포 환경에서는 복수 배달 플랫폼(상이한 `JSON` 구조, 중복·지연 콜백)에서 유입되는 매출 데이터를 고객사별 정산 규칙(영업일 마감 시각, 수수료, 쿠폰 분담, 구간 누진 로열티, 부가가치세 처리)으로 계산하고, 금전 오차 없이 복식부기 원장 생성 및 회계 전사적 자원 관리 시스템 전표 전송·차액 대사까지 자동화해야 합니다.

## 2. 결정 사항 (How · 핵심 설계)
1. **백엔드 런타임**: `Java 25 (장기 지원 버전)` + `Spring Boot 4.2.0` + `Gradle 9.9.4` (`Kotlin` 빌드 스크립트) + `Java` 가상 스레드 활성화
2. **도메인 주도 설계(DDD) + Jakarta Persistence API(JPA) + jOOQ 3계층 책임 분리 및 `ArchUnit` 37규칙 강제**:
   - **도메인 주도 설계(도메인 규칙 보호)**: 무의존 공유 커널(`kernel`), 순수 정산 코어(`settlement.engine`·`settlement.rule` 1급 전략 빈 6종), 데이터와 행위를 함께 캡슐화한 풍부한 도메인 모델(`LedgerDraft`, `AccountingVoucher`, `OutboxMessage`, `NormalizedOrder`, `DailySettlementDelta`, `ReconciliationSnapshot`, `PartialRefundCalculator`)은 영속·웹·프레임워크 의존성 `0`을 강제합니다.
   - **Spring Data JPA / Hibernate 7(단건 상태·잠금·낙관적 버전·트랜잭션 쓰기)**: 모든 19개 `@Entity`는 공통 상위 클래스 `AssignedIdEntity<ID>`(`Persistable<ID>` 0-SELECT 직접 삽입 + Hibernate 프록시 안전 `equals`/`hashCode`)를 상속합니다. 가변 엔티티 8종은 모두 `@Version` 낙관적 잠금을 선언하고, 추가 전용 엔티티 10종은 모두 `@org.hibernate.annotations.Immutable`로 불필요한 더티 체킹을 건너뜁니다. `ddl-auto=validate`, `open-in-view=false`, `FetchType.LAZY`, `reWriteBatchedInserts=true`, `default_batch_fetch_size=50`, `fail_on_pagination_over_collection_fetch=true`, `@Transactional(readOnly = true)` 읽기 경계를 일관 적용하며 `domain` 패키지의 `jOOQ`/`Web` 의존과 `JpaRepository`의 `nativeQuery=true`를 전면 차단합니다.
   - **jOOQ(대량 3자 대사 및 집합 쿼리 · PostgreSQL 전용 연산)**: 다중 테이블 3자 차액 대사 집계(`ReconciliationRepository`, `FILTER (WHERE ...)`로 17개→4개 쿼리 축소), 점포·플랫폼 일별 리포트(`SettlementReportRepository`), 월별 파티션 키셋 페이지네이션(`reconciliation.LedgerQueryRepository`), 전표 다건 조인 목록(`VoucherRepository.listViews`), 비차단 배치 선점(`FOR UPDATE SKIP LOCKED`, `OutboxMessageRepository.claimPendingBatch`), 웹훅 중복 흡수(`ON CONFLICT DO NOTHING`) 및 읽기 투영 원자 증감(`ON CONFLICT DO UPDATE`), 월간 사용량 미터링(`AdminRepository.fetchTenantUsageMeter`), 파티션 점검(`Routines.*`)만 컴파일 타임 타입 안전 `jOOQ`(원시 `DSL.sql`/`DSL.field(String)` 0건)로 수행합니다.
   - **원시 SQL + 린터 단독 대체안을 기각한 이유**: 원시 SQL 문자열과 SQL 린터 조합은 문법·스타일은 점검하지만, `Flyway` 스키마 변경 시 Java 컴파일 타임 컬럼·타입 불일치 탐지, 단건 애그리거트 더티 체킹·낙관적/비관적 잠금 일관성, 도메인 불변식 강제를 보장하지 못합니다. `DDD + JPA + jOOQ`를 정본으로 고정하되 `Flyway` 마이그레이션 파일에는 정적 파괴적 SQL 차단기(`sql_migration_guard.py`)를 병행 적용합니다.
   - **아키텍처 피트니스**: `ArchitectureBoundaryTest`(`ArchUnit 1.5.1`) **37개 규칙**으로 응용 서비스·워커·리스너·시더·필터의 `DSLContext`·`JdbcTemplate`·`EntityManager` 우회 차단, 서블릿 필터의 리포지토리 직접 주입 차단(`WebhookCredentialResolver` 단일 읽기 전용 트랜잭션 위임), 컨트롤러의 JPA 엔티티 누출 차단, `Persistable`/`@Version`/`@Immutable`/`equals·hashCode` 강제, `@Modifying(clearAutomatically=true, flushAutomatically=true)` 강제, `nativeQuery=true` 및 원시 jOOQ SQL 문자열 차단, 순환 의존성 `0`을 빌드 시점에 강제합니다.
3. **데이터베이스 및 격리**: `PostgreSQL 18` + `Flyway`(스키마 단일 정본) + 비슈퍼유저 역할(`settlebook_app`, `NOBYPASSRLS`) 기반 강제 행 수준 보안(`Row-Level Security`). 저수준 `SET LOCAL ROLE`·`set_config`·`pg_advisory_xact_lock`은 `TenantTransactionExecutor` 단일 경계에만 격리합니다.
4. **불변 복식부기 원장**: 수정 덮어쓰기 대신 역분개(`REVERSAL`)를 추가하고, `PostgreSQL` 지연 제약 트리거(`DEFERRABLE INITIALLY DEFERRED`)로 `COMMIT` 시점 차변 합계 = 대변 합계를 엔진 수준에서 강제합니다.
5. **비동기 연동 및 회복 탄력성**: `PostgreSQL` 트랜잭션 아웃박스(단건 적재·상태 전이 `JPA`, 배치 `FOR UPDATE SKIP LOCKED` 선점 `jOOQ`) → `Google Cloud Pub/Sub` → 선언형 `@HttpExchange` + `Resilience4j` 회로 차단기로 데이터베이스 트랜잭션과 외부 `HTTP` 통신을 엄격히 분리합니다.
6. **클라우드 네이티브 컴퓨팅 재단(`CNCF`) `OpenFeature` 객체지향 피처 플래그 표준 고정**: `dev.openfeature:sdk:1.23.0` 공식 표준 위에서 `$0/월` 인프로세스 `ProgrammableOpenFeatureProvider`, Java 25 `sealed interface ActivationRule`(논리곱·논리합·부정 및 `SHA-256` 단조 비율 버킷팅), `AuditTelemetryHook`(`SLF4J` + `Micrometer`), `FeatureStrategyRouter<T>`(Toggle Router + GoF Strategy 패턴), `FlagLifecycleAuditor`(임시 플래그 만료일 강제)를 운영합니다.
7. **프론트엔드 아키텍처(Lauren Tan 스타일 기계적 가드레일) 및 배포·관측성·보안**:
   - **프론트엔드**: `Next.js 16 + React 19 + TypeScript` `standalone` 배포 위에 기계적 ESLint 가드레일(`eslint.config.mjs`: UI 계층의 원시 `fetch`·`eval`·`http-core`/`grpc` 직접 참조·`Math.random` 금지)과 `frontend-architecture.test.ts`(7개 정적 불변식, UI 컴포넌트 450줄 상한), React 19 Compiler 순수 훅(`useAsyncResource`, `useAsyncAction`), 도메인 분할 타입(`api/types/{auth,settlement,admin,experiment}.ts`), 외부 요청 없는 순수 TypeScript 오프라인 ISO/IEC 18004 QR SVG 인코더(`src/lib/qr-svg.ts`)를 적용합니다.
   - **인프라·관측성**: `OpenTelemetry` + `Micrometer` + `Cloud Monitoring`, **기본 서버리스 `Google Cloud Run v2` (스케일-투-제로, `min=0`, `api_max_concurrency=16`) + 비공개 `Cloud SQL PostgreSQL 18` + `$0 Direct VPC Egress` + `Secret Manager` + `GitHub Actions` 수동 승인 게이트(`production` Environment) 및 `canary-rollout-lab` 3계층 순차 카나리**(선택 레거시 `GKE Autopilot` + `Helm` + `Argo CD`는 `deploy_mode = "gke"`로 보존).

## 3. 데이터베이스 정규화 상한 결정 (제3정규형, Third Normal Form)

### 3.1 왜 필요한가 (Why)
외식 프랜차이즈 매출 정산 및 복식부기 원장 데이터베이스는 **데이터 중복으로 인한 갱신 이상(Update Anomaly)을 차단**하되, 보이스-코드 정규형(Boyce-Codd Normal Form)이나 제4정규형(Fourth Normal Form)·제5정규형(Fifth Normal Form)까지 과도하게 테이블을 쪼개면 정산 조회·감사 원장 재구성 시 불필요한 다중 조인(Multi-Way Join) 비용과 스키마 복잡도가 급증합니다. 따라서 `Settlebook`의 관계형 데이터베이스 설계 상한을 **제3정규형(Third Normal Form, 3NF)**으로 명시 고정합니다.

### 3.2 어떻게 적용했는가 (How · 전 테이블 19종 정규화 판정)
`Flyway` 마이그레이션(`V1`~`V12`: `V11` TOTP 2차 인증·세션 메타데이터, `V12` 가변 테이블 8종 낙관적 잠금 `version`·`accounting_periods.sequence_no` 단조 시퀀스·독립 부분 환불 원천 불변 테이블 `order_refund_events`·`accounting_vouchers` 배치 컬럼 정합 `CHECK`·파티션 점검 SQL 함수) 전수 점검 결과, 19개 테이블 모두 제1~3정규형 상한 내에서 운영되며 보이스-코드·제4·제5정규형 분해를 도입하지 않았습니다.

| 테이블 | 정규화 수준 | 제3정규형 상한 유지 및 의도적 운영 경계 |
| :--- | :--- | :--- |
| `tenants` | **3NF** | 단일 기본키(`id`)에 모든 비키 속성이 완전 함수 종속. |
| `users` | **3NF** | `role`을 단일 열거 `CHECK`로 유지하고 불필요한 `roles`/`user_roles` 4NF 분해 배제. |
| `stores` | **3NF** | `UNIQUE(tenant_id, store_code)`로 가맹점 정본 속성만 보유. |
| `tenant_settlement_rules` | **3NF 상한** | 플랫폼별 수수료·구간 로열티·쿠폰 분담을 10여 개 개체-속성-값(EAV) 또는 4NF 테이블로 분해하지 않고 버전 불변 스냅샷 `rule_spec (JSONB)`으로 고정. |
| `raw_delivery_events` | **3NF 상한** | 상이한 배달 플랫폼 원문을 불변 감사 증거(`payload JSONB`)로 보존하며, 월별 범위 파티셔닝 제약을 위해 `PRIMARY KEY(id, business_date)` 사용. |
| `normalized_orders` | **3NF + 보안 경계** | `tenant_id`는 `store_id` 경유 유도 가능하나 `PostgreSQL` 행 수준 보안(`Row-Level Security`) 정책을 타 테이블 조인 없이 단일 행으로 평가하기 위해 의도 유지. |
| `ledger_entries` | **3NF + 무결성 경계** | `total_debit_krw`·`total_credit_krw`는 커밋 시점 지연 제약 트리거(`verify_ledger_entry_balance`)가 라인 합계와 교차 검증하는 회계 불변식 수단. |
| `ledger_lines` | **3NF + 감사 스냅샷** | `account_name`을 별도 `chart_of_accounts` 마스터로 분리하지 않고 분개 시점 명칭을 불변 스냅샷으로 보존(후속 계정명 개편 시 과거 원장 오염 방지). |
| `outbox_events` | **3NF** | 발행 단위 메시지 1건이 단일 기본키 `id`에 완전 종속. |
| `accounting_vouchers` | **3NF** | 전표 전송 상태·외부 전표 번호·멱등키를 추적하며 `DAILY_STORE_BATCH` 합산 전표 시 합산 금액·라인 JSONB를 불변 스냅샷으로 보존. |
| `voucher_ledger_links` | **3NF** | 일별 매장 합산 전표 1건과 복수 원장 분개 간 N:1 불변 매핑(`UNIQUE(ledger_entry_id, business_date)` + `prevent_immutable_audit_mutation`). |
| `daily_store_settlements` | **읽기 전용 집계 투영** | 정규화된 원장 정본과 분리된 명령-조회 책임 분리(`CQRS`) 읽기 전용 일별 집계 테이블(대시보드 조회 성능용 의도적 파생 테이블). |
| `reconciliation_runs` | **3NF** | 3자 대사 실행 시점의 불변 감사 스냅샷 기록. |
| `refresh_tokens` | **3NF** | `family_id` 회전·재사용 이력을 단일 테이블로 유지(`token_families` 별도 분해 배제). |
| `tenant_webhook_secrets` | **3NF** | 고객사·플랫폼별 서명 키 이력을 단일 테이블 + 활성 키 부분 고유 인덱스(`WHERE active = TRUE`)로 관리. |
| `accounting_periods` | **3NF** | 회계 기간 마감·재개방 변경 이력을 단일 불변 감사 원장으로 기록. |
| `external_reconciliation_diffs` | **3NF** | 2계층 외부 정본 대사 실행 시점의 누락·초과·차액 집계와 상세 JSONB를 불변 감사 스냅샷으로 보존. |
| `security_audit_logs` | **3NF** | 개인정보 안전성 확보조치 제5·8조 준수용 불변 접속·권한변경·다운로드 감사 기록(`FORCE RLS` + `prevent_immutable_audit_mutation`). |
| `order_refund_events` | **3NF** | 부분 환불 발생 시점의 상품/배달비 환불액을 원장 테이블과 독립된 불변 원천으로 기록(`V12`, `FORCE RLS`, 3자 대사 자기참조 제거). |

### 3.3 무엇으로 확인하는가 (Verify)
- `Flyway` `V1~V9` 마이그레이션 → `Spring Data JPA` `ddl-auto=validate` → 실제 `PostgreSQL 18` 기반 `jOOQ` 코드 생성 일치 확인.
- `M1FoundationIntegrationTest`~`M4ReconciliationAndQueryOptimizationTest` 및 `ArchitectureBoundaryTest`(`ArchUnit` 23개 규칙)로 행 수준 보안 격리·지연 대차 균형 제약·파티션 프루닝(`EXPLAIN ANALYZE`)·`DDD + JPA + jOOQ` 경계를 자동 검증.

### 3.4 경계 및 대가 (Limit & Trade-off)
- **의도적 반정규화 4곳의 동기화 책임**: `tenant_id` 중복(`Row-Level Security` 단일 행 평가), `ledger_entries.total_*_krw`(지연 트리거 교차 검증), `ledger_lines.account_name`(불변 감사 스냅샷), `daily_store_settlements`(읽기 집계 투영)는 각각 데이터베이스 트리거·트랜잭션 내 원자적 업서트·불변성 정책으로 정합성을 관리하며, 그 외 일반 마스터/트랜잭션 테이블에는 반정규화를 허용하지 않습니다.
- **배달 플랫폼 코드 테이블 미분리**: `platform_code`는 코드 문자열로 유지하며, 향후 플랫폼별 정산 메타데이터(정산 주기, 세금계산서 발행 주체 등)가 독립적으로 관리되어야 할 시점에만 별도 마스터 테이블 도입을 검토합니다.

## 4. 전체 아키텍처 검증 기준 (Verify · 9계층 테스트 피라미드)
- **L1 단위 + 속성 기반(`QuickTheories`)**: `DomainModelInvariantTest`·`SettlementCalculationEngine*Test` + `SettlementPropertyBasedTest` 5개 속성 × 500회(총 `2,500`건 자동 축소 검증)
- **L2 아키텍처 피트니스(`ArchUnit`)**: 23개 경계 규칙 자동 검증 통과 (공유 커널 무외부의존, 도메인 모델 무영속성, 응용 서비스 원시 `DSLContext`·`JdbcTemplate`·`EntityManager` 차단, `LedgerPostingRepository` 순수 `JPA` 쓰기, 저장소 `JdbcTemplate` 차단, `OpenFeature` 영속성 격리, 엔티티·도메인 캡슐화 및 `private` 필드 강제, `JPA` 연관관계 `FetchType.LAZY` 강제 포함)
- **L3 초고속 HTTP 슬라이스(`MockMvc`)**: `WebMvcSliceTest` (컨테이너 없이 `RFC 9110/9111/8288/9457` 헤더·쿠키·`ETag 304` 검증)
- **L4 계약 스냅샷(`OpenAPI 3`)**: `OpenApiContractSnapshotTest` (`contracts/openapi/settlebook-v1.openapi.json` 16개 경로·25개 스키마 회귀 차단)
- **L5 통합 + 동시성(`Testcontainers PostgreSQL 18` + `Pub/Sub Emulator`)**: `M1~M4` + `ConcurrencyStressIntegrationTest` 9건 + `AccountingErpSimulatorTests` 20스레드 CAS 포함 멀티스레드 동시성 11종 통과
- **L6 종단 간(`HTTPS`)**: 실운영 `https://settlebook.8-232-76-212.sslip.io` 7단계 검증 통과
- **L7 비기능·보안·비용**: `gitleaks`(0건), `Trivy`(이미지 3종·IaC 25대상 `HIGH/CRITICAL 0건`), `k6` 실운영 `HTTPS`(`335` 요청, `100%`, `p(95) 27.51 ms`), 오프라인·`Infracost` `$10` 실부담 비용 게이트(`.github/workflows/cost.yml`) + `GCP` 실부담 `15,000 KRW` 예산 경보
- **L8 변이 테스트(`PIT / Pitest 1.19.0`)**: 핵심 금융·도메인 모델 `316`개 변이 중 **`288`개 사멸 (`91%`, 하한 `80%`, 변이 대상 줄 커버리지 `98%`)** — 기계 생성 리포트: [docs/reports/VERIFICATION_REPORT.md](../reports/VERIFICATION_REPORT.md)
- **L9 커버리지 게이트(`JaCoCo 0.8.16`)**: 전체 줄 **`86.41%`**(하한 `80%`), `kernel` `100%`/`100%`, `settlement.engine` `98.4%`/`92.7%`, `settlement.rule` `98.2%`/`93.2%` 통과

## 5. 전체 경계 및 대가 (Limit & Trade-off)
- 실제 상용 배달사·회계사의 비공개 가맹점 인증 정보가 없으므로 독립 컨테이너(`external-simulator`)로 상이한 전문·장애 패턴(`HTTP 503`/`429`/타임아웃)을 재현하고, 포트·어댑터 인터페이스로 추후 실제 파트너 교체 가능성을 보장합니다.
- `spring-cloud-gcp-dependencies:9.0.0`과 `Spring Boot 4.2.0` 간 `opentelemetry-api` 버전 충돌을 방지하기 위해 `io.opentelemetry:opentelemetry-bom:1.68.0`을 명시적으로 고정했습니다.
