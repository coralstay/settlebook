---
title: 00. 전체 파일 의존성 역추적 해부도 (3단계 목표)
description: 'Settlebook 백엔드·시뮬레이터·프론트엔드·인프라·배포·부하·자동화 코드베이스를 1차·2차·3차 목표 의존성 순서로 분류한 전체 해부도'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2027-01-02'
---

# 00. 전체 파일 의존성 역추적 해부도 (1차 목표 -> 2차 목표 -> 3차 목표)

> 백엔드(`settlebook-api` · `external-simulator`), Flyway `V1~V24`, 프론트엔드(`frontend/src` · `e2e`), Terraform, 배포 매니페스트, `k6` 부하 스크립트 및 자동 검증 스크립트를 의존성 순서 3단계 목표로 묶은 전체 해부 지도다.
> 액터·관점별 5분 진입과 12개 수직 슬라이스(비즈니스·Spring·PostgreSQL 27테이블·통계 쿼리·Cloud Native CI/CD·횡단 정책) 단일 정본은 [액터·관점·수직 슬라이스 온보딩 허브](../specs/slices/README.md)를 참조한다.

---

## 왜 이 순서로 읽어야 하는가 (사람을 위한 코드 읽기 경로)

코드를 무작정 위에서 아래로 훑으면 컨트롤러·필터·캐시·인프라가 서로 얽혀 원인을 파악하기 어렵다. Settlebook 코드베이스는 **바깥의 기술 세부사항이 안쪽의 금융 불변식에 의존하는 단방향 구조**이므로 아래 4단계 순서로 읽을 때 인지 부하가 가장 낮다.

1. **먼저 불변식부터 읽는다 (1차 목표 · 01~02장)**: 외부 라이브러리 의존성이 0개인 `kernel/`과 `settlement/domain/`에서 원화 정수 계산·차대변 균형·포화 탐지 규칙을 확인한 뒤, `V1~V24` PostgreSQL 스키마와 JPA 쓰기 / jOOQ 읽기 경계로 내려간다.
2. **다음으로 경계와 방어선을 읽는다 (2차 목표 · 03~06장)**: 다중 테넌트 인증·전역 자문 락·`RemoteIpValve` 프록시 IP 신뢰 경계, Bulletproof React 프론트엔드, 그리고 금융 `no-store` 불변식을 지키는 단일 권위 계층(A안) 캐싱·읽기 Fail-Fast를 확인한다.
3. **마지막으로 깨지는 지점과 확장 사다리를 읽는다 (3차 목표 · 07~09장)**: `k6` 부하 포화점, `Tier 0 -> Tier 1 -> Tier 2` Terraform 비용·용량 사다리, 그리고 실제 비정상 경로(Unhappy Path) 파괴·견고화 반증 실험(08장)과 자가 점검 문항(09장)으로 이해를 고정한다.
4. **횡단 전략 청사진과 연결한다**: 캐싱 전략과 동등한 층위(L1~L6)의 15대 시스템 전략은 [전 계층 시스템 아키텍처 전략 로드맵](../reference/SYSTEM_STRATEGIES_ROADMAP.md)에서 전체 백로그와 우선순위를 한눈에 볼 수 있다.

---

## 3단계 목표 총괄표

| 목표 단계 | 담당 영역 | 진입 장 | 핵심 판정 게이트 |
| :--- | :--- | :--- | :--- |
| **1차 목표 · 백엔드 코어·영속성** | 순수 커널 · 정산 규칙/엔진 · Flyway `V1~V24` · JPA 애그리거트 · 웹훅 수집 · 주문/환불 · 아웃박스 · 전표 · 회계 마감 · 3자 대사 · 외부 시뮬레이터 | [01장](01_core_pure_domain_and_ddd.md) · [02장](02_persistence_jpa_jooq_and_schema.md) | `JUnit 5` `605/605`(API `578` + Sim `27`), `ArchUnit 54규칙`(+ 시뮬레이터 8규칙), `PITest 94%(임계치 >= 90%)`, `jqwik` 속성·상태머신·메타모픽·차분 + PG 18 SQL 차분·15단계 증분, `Checkstyle CC<=7` |
| **2차 목표 · 보안·프론트엔드·6계층 캐싱** | 인증/TOTP/속도제한/`RemoteIpValve` · B2B 온보딩/계량 · OpenFeature · UX 텔레메트리/A/B · L1~L6 단일 권위 캐싱(A안) · Next.js 16 운영 7메뉴/실험실 5메뉴 · Playwright E2E | [03장](03_security_compliance_ab_and_tenancy.md) · [04장](04_frontend_bulletproof_and_guardrails.md) · [05장](05_frontend_labs_ux_ab_and_seo_geo.md) · [06장](06_end_to_end_caching_and_fail_fast.md) | `Vitest 382/382`(`fast-check` 속성·차분·증분 포함), `ESLint 0`, `OpenAPI 76경로`, `Valkey 8 TLS·Fail-Open·실스택 8/8` |
| **3차 목표 · 인프라·부하·적대적 반증** | GCP Terraform(`Tier 0/1/2`, `$0~$10/월` 가드) · Cloud Run 카나리/Helm/Argo CD · `k6` 120~1,000 RPS 부하 · 비정상 경로 파괴 반증 루프 · 정적 쇼케이스 검증 CLI | [07장](07_loadtest_scaleout_and_terraform.md) · [08장](08_adversarial_falsification_experiments.md) · [09장](09_full_codebase_reconstruction_guide.md) | `Terraform 16/16`, `Helm 3/3`, `Trivy 0/0`, `Gitleaks 0`, `site-check PASS` |

---

## 1차 목표: 백엔드 순수 코어 · 영속성 · 정산·전표·대사 파이프라인

### 1-1. 순수 함수형 코어 (외부 의존성 0개)

| 패키지 | 대표 진입 파일 | 역할 |
| :--- | :--- | :--- |
| `kernel/` | [MoneyKrw.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/MoneyKrw.java) · [BasisPoints.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/BasisPoints.java) · [ContractGuards.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/ContractGuards.java) · [CsvCellSanitizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/CsvCellSanitizer.java) · [DatabaseSaturationDetector.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java) · [PrincipalAccessChangedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/PrincipalAccessChangedEvent.java) | 원화 오버플로 차단, 만분율 경계, CSV 수식 주입 중화, DB 풀 고갈·잠금 타임아웃 순수 분류기, 순수 커널 이벤트(`UserAuthenticatedEvent`·`PrincipalAccessChangedEvent`·`AccountingPeriodChangedEvent`) |
| `settlement/domain/` | [SettlementCalculationEngine.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/engine/SettlementCalculationEngine.java) · [SettlementRuleSpec.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java) · [TieredProgressiveRoyaltyStrategy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/TieredProgressiveRoyaltyStrategy.java) | 복식부기 차대변 균형 계산, 반올림·로열티 전략 패턴 |
| `order/domain/` | [PartialRefundCalculator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/order/domain/PartialRefundCalculator.java) | 누적 비례 차감(Cumulative Proration) 0원 잔차 보존 |

### 1-2. 데이터베이스 스키마 · 테넌시 · JPA 쓰기 / jOOQ 읽기 경계

| 영역 | 대표 진입 파일 | 역할 |
| :--- | :--- | :--- |
| `db/migration/` | [V1__init_settlement_ledger.sql](../../backend/settlebook-api/src/main/resources/db/migration/V1__init_settlement_ledger.sql) ~ [V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql](../../backend/settlebook-api/src/main/resources/db/migration/V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql) | 월별 `RANGE` 파티션, `FORCE RLS`, 추가 전용 트리거, 낙관적 잠금, A/B·유입·UI 프로필·캐시 에포크·스케일 커버링 인덱스·`DEFAULT` 오염 격리 (`22`개 SQL) |
| `tenancy/` | [TenantContext.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantContext.java) · [TenantTransactionExecutor.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/application/TenantTransactionExecutor.java) · [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) | 트랜잭션별 `set_config('app.current_tenant_id')`, 전역 자문 락, `1,000 ms` 읽기 Fail-Fast |
| `domain/` | [AssignedIdEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/AssignedIdEntity.java) · [NormalizedOrderEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/order/NormalizedOrderEntity.java) · [LedgerEntryEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/ledger/LedgerEntryEntity.java) | JPA `@Version` 쓰기 애그리거트 및 `@Immutable` 복식부기 원장 |
| 정산 파이프라인 | [DeliveryEventIngestionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) · [OutboxRelayWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) · [VoucherDispatchService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) · [DeferredVoucherRecoveryWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/DeferredVoucherRecoveryWorker.java) · [ReconciliationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) | 3사 웹훅 수집 -> 원장·아웃박스 원자 기록 -> `SKIP LOCKED` 전표 발송·`HALF_OPEN` 읽기 전용 헬스 프로브 자동 복구 -> 4축·외부 2계층 3자 대사 |
| `external-simulator` | [DeliveryWebhookDispatchService.java](../../backend/external-simulator/src/main/java/com/settlebook/simulator/delivery/application/DeliveryWebhookDispatchService.java) · [AccountingErpApplicationService.java](../../backend/external-simulator/src/main/java/com/settlebook/simulator/erp/application/AccountingErpApplicationService.java) · [ChaosControlState.java](../../backend/external-simulator/src/main/java/com/settlebook/simulator/chaos/domain/ChaosControlState.java) | 배달 플랫폼 HMAC-SHA256 웹훅 발신 및 외부 회계 ERP 장애(503/504/삭제/고아) 시뮬레이터 |

---

## 2차 목표: 보안 · B2B 운영 · 6계층 캐싱 · 프론트엔드 콘솔

### 2-1. 보안 · 규제 준수 · 실험 · 6계층 캐싱 백엔드

| 패키지 | 대표 진입 파일 | 역할 |
| :--- | :--- | :--- |
| `security/` · `audit/` | [SecurityConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) · [SecurityRequestPathNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java) · [AccessTokenPrincipalVerifier.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java) · [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [TotpAuthenticator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/TotpAuthenticator.java) · [SecurityAuditService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditService.java) | RS256 다중 JWKS·`sid`/`pwd_ver` 실시간 회수·`PathContainer` 퍼센트 인코딩 정규화, TOTP MFA 원자 복구코드 소진, 웹훅 HMAC 검증, 속도 제한, 불변 보안 감사 로그 |
| `admin/` · `feature/` · `analytics/` | [TenantOnboardingService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java) · [FeatureFlagService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java) · [UxAnalyticsService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java) · [AbExperimentStatistics.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) | B2B 온보딩·오프보딩·사용량 계량, OpenFeature 코호트, 유입 귀속·SRM 검정 |
| `caching/` · `experiment/` | [CacheKeyPolicy.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/domain/CacheKeyPolicy.java) · [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) · [TenantOffboardingCacheInvalidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TenantOffboardingCacheInvalidator.java) · [CentralValkeyGenerationCoordinator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java) · [ValkeyClientFactory.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java) · [ValkeySharedKeyValueCacheAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) · [CachingLabService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/application/CachingLabService.java) | 허용 4종 단일 권위 계층(A안: 로컬 Caffeine OR 중앙 Valkey 8 단일 RTT MGET·사설 CA TLS·클러스터·조건부 Lua 적재·오프보딩 `BEFORE_COMMIT`/`AFTER_COMMIT` 즉시 퇴출) + 동시성·캐싱 실험실 API |

### 2-2. Bulletproof React F1 프론트엔드 (`frontend/`)

| 영역 | 대표 진입 파일 | 역할 |
| :--- | :--- | :--- |
| 가드레일 · Proxy | [eslint.config.mjs](../../frontend/eslint.config.mjs) · [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts) · [proxy.ts](../../frontend/src/proxy.ts) · [runtime-proxy.ts](../../frontend/src/lib/runtime-proxy.ts) | 복잡도 상한(`TS<=7`/`TSX<=8`), 300줄 상한, Nonce CSP, 경로 탈출·비활성 플래그 차단 |
| 공용 훅 · API 계약 | [use-async-resource.ts](../../frontend/src/hooks/use-async-resource.ts) · [http-core.ts](../../frontend/src/api/http-core.ts) · [types.ts](../../frontend/src/api/types.ts) · [settlebook-v1.openapi.json](../../contracts/openapi/settlebook-v1.openapi.json) | AbortController 수명 주기 격리, 단일 비행 토큰 재발급, OpenAPI 3.1 계약 동기화 |
| 운영 · 실험실 기능 | [nav-config.ts](../../frontend/src/components/layout/nav-config.ts) · [console-shell.tsx](../../frontend/src/app/_components/console-shell.tsx) · [caching-lab-console.tsx](../../frontend/src/features/caching-lab/components/caching-lab-console.tsx) · [dp-exhaustive-paths.spec.ts](../../frontend/e2e/dp-exhaustive-paths.spec.ts) | 운영 7메뉴·실험실 5메뉴, 공개 유입 포털, UX/A/B 콘솔, SEO/GEO, Playwright 오일러 순회 |

---

## 3차 목표: 인프라 · 부하 테스트 · 자동 검증 · 정적 쇼케이스

| 영역 | 대표 진입 파일 | 역할 |
| :--- | :--- | :--- |
| `infra/terraform/` | [cloudrun.tf](../../infra/terraform/cloudrun.tf) · [cloudsql.tf](../../infra/terraform/cloudsql.tf) · [valkey.tf](../../infra/terraform/valkey.tf) · [monitoring.tf](../../infra/terraform/monitoring.tf) · [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) · [check_cost_guardrails.py](../../infra/terraform/check_cost_guardrails.py) | `Tier 0/1/2` 탄력적 용량 프리셋, Cloud Run v2 + Direct VPC Egress + Cloud SQL 18 + Memorystore Valkey(사설 CA·Cluster), 오프라인 16종 테스트 및 `$10` 비용 상한 |
| `deploy/` | [rollout.json](../../deploy/rollout.json) · [pipeline.yaml](../../deploy/clouddeploy/pipeline.yaml) · [applications.yaml](../../deploy/argocd/applications.yaml) · [Chart.yaml](../../deploy/helm/settlebook-api/Chart.yaml) | 3계층 카나리(`1->5->25->50->100%`)·블루-그린·Helm 프로덕션 차트 3종 |
| `loadtest/k6/` | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) · [ledger-keyset-query-load.js](../../loadtest/k6/ledger-keyset-query-load.js) · [zero-downtime-smoke.js](../../loadtest/k6/zero-downtime-smoke.js) | 4종 부하 모드(`120 RPS`), HikariCP 병목 실측, 부하 직후 3자 대사 `0 KRW` 판정 |
| `scripts/` | [check_prod_cutover_readiness.py](../../scripts/infra/check_prod_cutover_readiness.py) · [terraform_tag_rollback.py](../../scripts/infra/terraform_tag_rollback.py) · [run_outage_resilience_drills.py](../../scripts/verification/run_outage_resilience_drills.py) · [verify_caching_strategy_live.py](../../scripts/ops/verify_caching_strategy_live.py) · [generate_verification_reports.py](../../scripts/reports/generate_verification_reports.py) · [build_site.py](../../scripts/docs/build_site.py) | 프로덕션 전환 게이트, Terraform 서명 태그 롤백 CLI, 3대 장애 강제 종료 실스택 훈련, 캐싱 실스택 8항목 프로브, SHA-256 기계 리포트, GitHub Pages 쇼케이스 생성·OWASP ASVS·문서 경계 엄격 검증 |

---

- **다음 장**: [01. 백엔드 순수 코어와 도메인 주도 설계](01_core_pure_domain_and_ddd.md)
