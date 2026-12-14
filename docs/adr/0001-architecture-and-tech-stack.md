---
title: ADR-0001 핵심 아키텍처 및 기술 스택 결정
description: 'Settlebook 런타임·함수형 코어·불변 복식부기 원장·비동기 파이프라인 결정 기록'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2026-12-14'
---

# ADR-0001: Settlebook 핵심 아키텍처 및 기술 스택 결정 기록

- **상태**: 확정 (`Accepted`)
- **일자**: 2026-12-13

## 1. 왜 필요한가 (Why · 문제와 배경)
외식 프랜차이즈·다점포 환경에서는 복수 배달 플랫폼(상이한 `JSON` 구조, 중복·지연 콜백)에서 유입되는 매출 데이터를 고객사별 정산 규칙(영업일 마감 시각, 수수료, 쿠폰 분담, 구간 누진 로열티, 부가가치세 처리)으로 계산하고, 금전 오차 없이 복식부기 원장 생성 및 회계 전사적 자원 관리 시스템 전표 전송·차액 대사까지 자동화해야 합니다.

## 2. 결정 사항 (How · 핵심 설계)
1. **백엔드 런타임**: `Java 25 (장기 지원 버전)` + `Spring Boot 4.2.0` + `Gradle 9.9.4` (`Kotlin` 빌드 스크립트) + `Java` 가상 스레드 활성화
2. **도메인 모델 · 함수형 코어 · 명령형 셸 경계 + `ArchUnit` 16규칙 강제**: 무의존 공유 커널(`kernel`: `MoneyKrw`, `BasisPoints`, `EntrySide`, `EntryType`, `VoucherStatus`, `OutboxStatus`, `OrderStatus`, `ReconciliationStatus`)과 순수 정산 코어(`settlement.engine`·`settlement.rule` 1급 전략 빈 6종), 데이터와 행위를 함께 캡슐화한 도메인 모델(`LedgerDraft`, `AccountingVoucher`, `OutboxMessage`, `NormalizedOrder`, `DailySettlementDelta`, `ReconciliationSnapshot`, 마틴 파울러 *PoEAA* p.122·톰 홈버그 *만들면서 배우는 클린 아키텍처* p.48·최범균 *도메인 주도 개발 시작하기* 1장 기준)을 영속·웹·프레임워크와 완전 분리하고, `jOOQ` SQL은 육각형 영속 어댑터(`@Repository`)에만 격리합니다. `ArchitectureBoundaryTest`(`ArchUnit 1.5.1`) 16개 규칙(`JPA` 연관관계 `FetchType.LAZY` 강제 포함)으로 빌드 단계에서 자동 강제합니다.
3. **데이터베이스 및 접근 계층**: `PostgreSQL 18` + `Flyway`(스키마 단일 정본) + `Spring Data JPA`(`Hibernate 7`, `ddl-auto=validate`, `open-in-view=false`, 애그리거트 간 `UUID` 식별자 참조 및 `FetchType.LAZY` 강제) + `jOOQ`(실제 `PostgreSQL 18` 기반 자동 코드 생성). 모든 고객사 스코프 테이블에 비슈퍼유저 역할(`settlebook_app`, `NOBYPASSRLS`) 기반 행 수준 보안(`Row-Level Security`)을 적용합니다.
4. **불변 복식부기 원장**: 수정 덮어쓰기 대신 역분개(`REVERSAL`)를 추가하고, `PostgreSQL` 지연 제약 트리거(`DEFERRABLE INITIALLY DEFERRED`)로 `COMMIT` 시점 차변 합계 = 대변 합계를 엔진 수준에서 강제합니다.
5. **비동기 연동 및 회복 탄력성**: `PostgreSQL` 트랜잭션 아웃박스(`FOR UPDATE SKIP LOCKED`) → `Google Cloud Pub/Sub` → 선언형 `@HttpExchange` + `Resilience4j` 회로 차단기로 데이터베이스 트랜잭션과 외부 `HTTP` 통신을 엄격히 분리합니다.
6. **배포·관측성·보안**: `Next.js 16 + React 19 + TypeScript` `standalone` 분리 배포, `OpenTelemetry` + `Micrometer` + `Managed Service for Prometheus` + `Cloud Monitoring` + `Grafana`, `Google Kubernetes Engine Autopilot` + `Cloud SQL PostgreSQL 18` + `Secret Manager` + `Cloud Armor` + `Cloud Build` + `Cloud Deploy` + `Infrastructure Manager` + `Terraform` + `Helm` + `Argo CD`.

## 3. 데이터베이스 정규화 상한 결정 (제3정규형, Third Normal Form)

### 3.1 왜 필요한가 (Why)
외식 프랜차이즈 매출 정산 및 복식부기 원장 데이터베이스는 **데이터 중복으로 인한 갱신 이상(Update Anomaly)을 차단**하되, 보이스-코드 정규형(Boyce-Codd Normal Form)이나 제4정규형(Fourth Normal Form)·제5정규형(Fifth Normal Form)까지 과도하게 테이블을 쪼개면 정산 조회·감사 원장 재구성 시 불필요한 다중 조인(Multi-Way Join) 비용과 스키마 복잡도가 급증합니다. 따라서 `Settlebook`의 관계형 데이터베이스 설계 상한을 **제3정규형(Third Normal Form, 3NF)**으로 명시 고정합니다.

### 3.2 어떻게 적용했는가 (How · 전 테이블 14종 정규화 판정)
`Flyway` 마이그레이션(`V1__init_settlement_ledger.sql` 12개 테이블, `V2__enable_row_level_security.sql` 행 수준 보안, `V3__auth_and_webhook_security.sql` 2개 테이블, `V4__production_resilience_indexes_and_default_partitions.sql` 운영 인덱스·기본 파티션, `V5__security_rls_child_partitions_and_immutability.sql` 자식 파티션 행 수준 보안·불변성) 전수 점검 결과, 14개 테이블 모두 제1정규형(원자값)·제2정규형(부분 함수 종속 제거)·제3정규형(이행 함수 종속 제거) 선에서 정지하며 보이스-코드·제4·제5정규형 분해를 도입하지 않았습니다.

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
| `accounting_vouchers` | **3NF** | 전표 전송 상태·외부 전표 번호·멱등키를 원장 1건과 1:1로 추적. |
| `daily_store_settlements` | **읽기 전용 집계 투영** | 정규화된 원장 정본과 분리된 명령-조회 책임 분리(`CQRS`) 읽기 전용 일별 집계 테이블(대시보드 조회 성능용 의도적 파생 테이블). |
| `reconciliation_runs` | **3NF** | 3자 대사 실행 시점의 불변 감사 스냅샷 기록. |
| `refresh_tokens` | **3NF** | `family_id` 회전·재사용 이력을 단일 테이블로 유지(`token_families` 별도 분해 배제). |
| `tenant_webhook_secrets` | **3NF** | 고객사·플랫폼별 서명 키 이력을 단일 테이블 + 활성 키 부분 고유 인덱스(`WHERE active = TRUE`)로 관리. |

### 3.3 무엇으로 확인하는가 (Verify)
- `Flyway` `V1~V5` 마이그레이션 → `Spring Data JPA` `ddl-auto=validate` → 실제 `PostgreSQL 18` 기반 `jOOQ` 코드 생성 일치 확인.
- `M1FoundationIntegrationTest`~`M4ReconciliationAndQueryOptimizationTest` 및 `ArchitectureBoundaryTest`(`ArchUnit` 16개 규칙)로 행 수준 보안 격리·지연 대차 균형 제약·파티션 프루닝(`EXPLAIN ANALYZE`)을 자동 검증.

### 3.4 경계 및 대가 (Limit & Trade-off)
- **의도적 반정규화 4곳의 동기화 책임**: `tenant_id` 중복(`Row-Level Security` 단일 행 평가), `ledger_entries.total_*_krw`(지연 트리거 교차 검증), `ledger_lines.account_name`(불변 감사 스냅샷), `daily_store_settlements`(읽기 집계 투영)는 각각 데이터베이스 트리거·트랜잭션 내 원자적 업서트·불변성 정책으로 정합성을 관리하며, 그 외 일반 마스터/트랜잭션 테이블에는 반정규화를 허용하지 않습니다.
- **배달 플랫폼 코드 테이블 미분리**: `platform_code`는 코드 문자열로 유지하며, 향후 플랫폼별 정산 메타데이터(정산 주기, 세금계산서 발행 주체 등)가 독립적으로 관리되어야 할 시점에만 별도 마스터 테이블 도입을 검토합니다.

## 4. 전체 아키텍처 검증 기준 (Verify · 9계층 테스트 피라미드)
- **L1 단위 + 속성 기반(`QuickTheories`)**: `DomainModelInvariantTest`·`SettlementCalculationEngine*Test` + `SettlementPropertyBasedTest` 5개 속성 × 500회(총 `2,500`건 자동 축소 검증)
- **L2 아키텍처 피트니스(`ArchUnit`)**: 16개 경계 규칙 자동 검증 통과 (공유 커널 무외부의존, 도메인 모델 무영속성, 응용 서비스 원시 `DSLContext` 차단, `JPA` 연관관계 `FetchType.LAZY` 강제 포함)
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
