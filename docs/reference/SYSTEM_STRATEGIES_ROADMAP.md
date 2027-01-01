---
title: Settlebook 전 계층 시스템 아키텍처 전략 로드맵
description: '전 계층(L1~L6) 캐싱 전략과 동등한 층위에서 작동하는 15대 횡단 시스템 전략의 현재 적용 상태, 공백, 우선순위 및 추후 설계·검증 로드맵 단일 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-26'
updated_date: '2027-01-01'
---

# Settlebook 전 계층 시스템 아키텍처 전략 로드맵

<!-- [왜] 캐싱 전략(docs/specs/CACHING_STRATEGY.md)과 동일한 횡단 층위(L1 브라우저~L6 데이터베이스·인프라)에서 시스템의 정합성·가용성·성능·보안·비용을 좌우하는 나머지 아키텍처 전략들을 체계적으로 나열하고, 추후 설계·구현·실측할 단일 로드맵이 필요하다. -->
<!-- [동작] 15대 동등 층위 시스템 전략에 대해 기준선 대비 현재 구현 상태, L1~L6 적용 계층, 확인된 공백, 우선순위(P0~P3), 추후 설계·검증 백로그, 1차 표준·도서 근거를 한 문서에 정리한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict . 및 ~/githubs/bin/source-header lint --strict . 실행으로 문서 색인 링크와 메타데이터 정합성을 확인한다. -->
<!-- [한계] 본 문서는 추후 순차 수행할 전략 목록과 설계 청사진이며, 각 전략별 상세 명세서·아키텍처 결정 기록(ADR)·실측 증거는 개별 전략 착수 시 별도 문서와 테스트로 승격한다. -->

- **기준선 전략 정본**: [전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서](../specs/CACHING_STRATEGY.md)
- **연계 운영 · 용량 · 규제 정본**: [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](SLA_SLO_CONTRACT.md) · [사이트 신뢰성 공학(SRE) 운영 기준 명세서](SRE_OPERATIONS_STANDARD.md) · [서버리스 배포 전략](../specs/DEPLOYMENT_STRATEGY.md) · [SaaS B2B 납품·보안·규제 준수 명세서](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)

---

## 1. 전략 층위의 정의 (캐싱 전략과 동등한 횡단 아키텍처 기준)

본 로드맵이 다루는 "동등한 층위의 시스템 전략"은 개별 기능이나 단일 프레임워크 설정이 아니라 다음 4가지 조건을 모두 만족하는 **횡단(Cross-Cutting) 엔지니어링 전략**을 의미한다.

1. **다계층 관통 (`L1 ~ L6`)**: 브라우저(`L1`), 콘텐츠 전송 네트워크·엣지(`L2`), 프록시·서버 렌더링(`L3`), 애플리케이션 런타임(`L4`), 공유 상태·캐시·큐·외부 연동(`L5`), 데이터베이스·클라우드 인프라(`L6`) 중 최소 3개 계층 이상이 협동해야 성립한다.
2. **명시적 트레이드오프 경계**: 지연 시간, 일관성, 처리량, 가용성, 보안, 비용 사이의 상충 관계를 문서와 코드로 고정한다.
3. **계량 판정 기준과 자동 검증 게이트**: 추상 원칙이 아니라 `ArchUnit`, 통합 테스트, 부하 테스트(`k6`), 장애 주입, 인프라 정적 검사 등으로 위반 시 자동 차단한다.
4. **용량 계층 진화 규칙 (`Tier 0 -> Tier 1 -> Tier 2`)**: 저비용 단일 서버리스 환경에서 상용 고가용성·다중 인스턴스 환경으로 넘어갈 때 깨지는 지점과 전환 조건을 미리 정의한다.

---

## 2. 15대 시스템 전략 총괄 매트릭스

| 번호 | 전략 영역 | 관통 계층 | 현재 상태 | 착수 우선순위 | 기존 관련 정본 | 핵심 공백 요약 |
| :---: | :--- | :---: | :---: | :---: | :--- | :--- |
| **01** | **전 계층 캐싱 및 데이터 신선도 전략** *(기준선)* | `L1~L6` | 적용 완료 *(Cycle 1 견고화)* | 유지·보강 | [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md) | `Cycle 1`으로 사설 CA TLS·클러스터·재기동 `0->1` 오염·Fail-Open 유실·손상 JSON 자가 복구·마감 월 TOCTOU/`>500` 절단 해소 완료; 향후 Tier 1/2 장기 Soak 실측 |
| **02** | **동시성 제어 · 잠금 순서 · 트랜잭션 격리 전략** | `L4~L6` | 적용 완료 *(PR #119)* | **P0** | [CONCURRENCY_AND_LOCKING_STRATEGY.md](../specs/CONCURRENCY_AND_LOCKING_STRATEGY.md) · [CONCURRENCY_AND_RECONCILIATION_REPORT.md](../reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) | 전역 단방향 잠금 순서(`tenant-offboard -> admin-users -> users -> tenant_webhook_secrets`), `CyclicBarrier` 실동시 경합 `40P01` 0건 증명, `V23` 온라인 사전 인덱싱(`scripts/apply_v23_indexes_online.py`) 완료 |
| **03** | **멱등성 · 중복 제거 · 역순 이벤트 수렴 전략** | `L1, L4~L6` | 적용 완료 *(PR #119)* | **P0** | [IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md](../specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md) · [ADR-0003](../adr/0003-http-rfc-and-rest-api-design.md) · [ADR-0004](../adr/0004-two-tier-external-ground-truth-reconciliation.md) | 역순 `ORDER_CANCELLED` Pub/Sub 재시도 수렴(유예 창 0 키 회전 교차 검증 포함), `OrderCoreFingerprint` 원문 지문 중복 일치(`vatExempt` 위조 `409`·소급 쿠폰 규칙 변경 허용), 부분 환불 `±1d` 교차일 멱등성 및 `>1d` 충돌 `409` 완료 |
| **04** | **과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 전략** | `L1~L6` | 적용 완료 *(PR #119 · #120)* | **P0** | [OVERLOAD_AND_RESILIENCE_STRATEGY.md](../specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md) · [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | `LogSanitizer`(CWE-117), gRPC 실시간 세션 회수·`UNAVAILABLE` 매핑, `google_oidc` 빈 Audience 기본 차단, 상용 벤치마크 기본 차단(`403`)·대상 테넌트 `CHAOS_SIMULATOR` 강제, 엣지 스트리밍 `256 KiB` 본문 상한 완료; 향후 Tier 1/2 분산 속도 제한 전환 |
| **05** | **데이터 일관성 · 복제 지연 격리 · 읽기/쓰기 분리 전략** | `L4~L6` | 부분 적용 *(Cycle 3 보강)* | **P1** | [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md) · [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | `Cycle 3`에서 `Tier 2` Managed Connection Pooling(`6432?prepareThreshold=0`) + `SPRING_FLYWAY_URL`(`5432`) 분리, PgJDBC `StartupMessage options` 제거(`database_flags` + `set_config` 이관), `UxAnalyticsRepository` `REPEATABLE READ` 스냅샷 고정 완료; 잔여: `READ_POOL_INSTANCE` 읽기 라우팅 |
| **06** | **저장소 수명주기 · 파티셔닝 · 아카이브 · 무중단 스키마 진화 전략** | `L5~L6` | 부분 적용 *(Cycle 2·3 보강)* | **P1** | [ADR-0002](../adr/0002-postgresql-partitioning-and-keyset-benchmark.md) | `Cycle 2` 해지 테넌트 보존 정리 + `Cycle 3` `V22` 스케일 복합·커버링 인덱스 4종, Cloud SQL `FORCE RLS` 호환 `DEFAULT` 파티션 오염 격리(`EXCEPTION WHEN check_violation`)·감시(`count_default_partition_rows`), `settlebook_app` 권한 감사(`is_app_role_overprivileged`) 완료; 잔여: 상법 10년 콜드 아카이브 |
| **07** | **다중 테넌트 격리 · 시끄러운 이웃 차단 · 테넌트 수명주기 전략** | `L2~L6` | 부분 적용 *(Cycle 2 보강)* | **P1** | [SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | `Cycle 2`에서 테넌트 오프보딩 시 `BEFORE_COMMIT` `cache_versions` 에포크 증가 + `AFTER_COMMIT` 즉시 L4/Valkey 4종 퇴출·Cloud CDN 포털 태그 퍼지 및 하이픈 `tenantCode` 포털 해석 완료; 잔여: 테넌트 공정 쿼터(Noisy Neighbor) |
| **08** | **제로 트러스트 보안 · 인증/인가 · 키 회전 · 개인정보 보호 전략** | `L1~L6` | 적용 완료 *(Cycle 2~4 · CodeQL · 이중 키 회전)* | **P0** | [owasp-audit-report.md](../security/owasp-audit-report.md) | `Cycle 2~4` + `CodeQL` 4개 언어(`java-kotlin`·`javascript-typescript`·`python`·`actions`, `security-extended`) + `npm audit --audit-level=moderate` + `Checkstyle` 보안 위생(`java.util.Random`·빈 `catch` 차단) + `AES-256-GCM` `k1->k2` 재암호화(`SecretEnvelopeReencryptionService`)·`HMAC` 유예 창 이중 키 회전 + `OwaspTop10AdversarialSecurityIntegrationTest` 완료 |
| **09** | **트래픽 라우팅 · 점진적 배포 · 카나리 · 기능 플래그 수명주기 전략** | `L2~L6` | 적용 완료 *(Cycle 3 · Issue #94 · PR #106)* | **P2** | [DEPLOYMENT_STRATEGY.md](../specs/DEPLOYMENT_STRATEGY.md) · [ADR-0012](../adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md) | `Cycle 3` 상용 프로필 보존·공유 DB `dev` 차단 + `Issue #94` `/health` 프로브 전환 + `PR #106` Terraform 서명 Git 태그(`infra-prod-*`) 격리 worktree 롤백·3단계 파괴적 변경 안전성 게이트(`terraform-ref-rollback.yml`) 완료 |
| **10** | **관찰 가능성 · 오류 예산 · 저소음 경보 · 분산 추적 전략** | `L1~L6` | 부분 적용 *(Cycle 3 보강)* | **P1** | [SRE_OPERATIONS_STANDARD.md](SRE_OPERATIONS_STANDARD.md) | `Cycle 3`에서 `otlp_endpoint_url` 명시 배선·외부 OTLP/ERP용 조건부 Cloud NAT·`monitoring.tf` 계층별 DB 연결 상한 동적 반영 완료; 잔여: 다중 창 소진율 경보 자동화 및 테일 샘플링 |
| **11** | **재해 복구 · 백업 복원 검증 · 카오스 엔지니어링 전략** | `L4~L6` | 적용 완료 *(PR #108 · 4대 영역 20종 카오스 스위트)* | **P1** | [DR_AND_CHAOS_ENGINEERING_STRATEGY.md](../specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) · [ADR-0014](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | `PR #108` Pub/Sub 내구 버퍼 + 3대 장애 실스택 훈련 + 1차 공식 카오스 표준 8종(`references/docs/chaos-engineering/`) 기반 `Chaos Toolkit` 오픈 API 4대 영역 20종 실험([`experiments.json`](../specs/chaos/experiments.json))·`scripts/run_chaos_suite.py`·`ChaosFailurePacketAndRulesetIntegrationTest` 구축 완료 |
| **12** | **비용 거버넌스 · FinOps · 양방향 탄력적 용량 확장 전략** | `L2, L4~L6` | 부분 적용 | **P2** | [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | 주문 1건·테넌트 1곳당 단위 원가 계측, 로그·추적·네트워크 이그레스 비용 상한선, `evaluate_capacity_tier.py` 실 메트릭 연동 |
| **13** | **API 계약 진화 · 대량 조회 · 비동기 장시간 작업 · 스트리밍 전략** | `L1, L3~L6` | 부분 적용 *(PR #121 호환성 게이트)* | **P2** | [ADR-0003](../adr/0003-http-rfc-and-rest-api-design.md) | `scripts/check_openapi_compat.py` + `contracts/openapi/breaking-allowlist.json` CI OpenAPI 3.1 Breaking-Change Diff 게이트 적용 완료; 잔여: 대량 CSV 비동기 작업(`202 Accepted`) 및 아웃바운드 웹훅 |
| **14** | **프론트엔드 렌더링 · 번들 분할 · 상태 동기화 · 웹 바이탈 전략** | `L1~L3` | 적용 완료 *(Cycle 4 · PR #120)* | **P2** | [ADR-0008](../adr/0008-ddd-and-bulletproof-react-structure.md) | `Cycle 4` + `PR #120` Recharts 동적 분할(`/` 초기 JS `156.7 KiB`, `recharts_in_initial=False`), `sideEffects` 트리 셰이킹, 5종 훅 비동기 경합 차단, `scripts/check_frontend_bundle_budget.py` CI 번들 예산 게이트 및 `frontend/e2e/web-vitals-budget.spec.ts` `CLS`/`LCP` 게이트 완료 |
| **15** | **반증 · 반례 탐색 · 변이 검증 · 성능 회귀 자동화 전략** | `L1~L6` | 적용 완료 *(Cycle 5·6 · PR #119)* | **P1** | [00_full_dependency_blueprint.md](../anatomy/00_full_dependency_blueprint.md) · [ZERO_ONE_KRW_PROOF.md](../specs/ZERO_ONE_KRW_PROOF.md) | `Cycle 5·6` + `ZeroOneKrwSetTheoreticProofTest` + `PR #107` GitHub Pages 엄격 동기화 + `PR #119` `V23` 인덱스 및 기본 플래너 `ExplainAnalyzeQueryPlanRegressionIntegrationTest`(`EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` 무순차 스캔·파티션 프루닝) 완료; 잔여: `k6` 기준선 자동 비교 |

---

## 3. 전략 간 의존성 및 권장 실행 순서

```mermaid
flowchart LR
    S01["01. 캐싱 전략 (완료 기준선)"]
    S02["02. 동시성 · 잠금 · 격리 (P0)"]
    S03["03. 멱등성 · 역순 이벤트 (P0)"]
    S04["04. 과부하 · 역압 · 회복탄력성 (P0)"]
    S08["08. 제로 트러스트 · 키 회전 (P0)"]
    S05["05. 일관성 · 읽기/쓰기 분리 (P1)"]
    S06["06. 저장소 수명주기 · 무중단 진화 (P1)"]
    S07["07. 다중 테넌트 · 공정 쿼터 (P1)"]
    S10["10. 관찰 가능성 · 저소음 경보 (P1)"]
    S11["11. 재해 복구 · 카오스 훈련 (P1)"]
    S15["15. 반증 · 반례 · 성능 회귀 (P1)"]
    S09["09. 점진적 배포 · 플래그 수명주기 (P2)"]
    S12["12. 비용 거버넌스 · FinOps (P2)"]
    S13["13. API 진화 · 비동기 대량 작업 (P2)"]
    S14["14. 프론트엔드 렌더링 · 웹 바이탈 (P2)"]

    S01 --> S04
    S01 --> S05
    S02 --> S03
    S02 --> S04
    S03 --> S05
    S04 --> S07
    S04 --> S10
    S08 --> S07
    S05 --> S06
    S10 --> S11
    S10 --> S12
    S02 --> S15
    S04 --> S15
    S11 --> S15
    S06 --> S09
    S05 --> S13
    S01 --> S14
```

- **1차 구간 (`P0` — 정합성·생존성·보안 경계)**: `02 동시성·잠금` -> `03 멱등성·역순 이벤트` -> `04 과부하·역압` -> `08 제로 트러스트·인그레스·키 회전`
- **2차 구간 (`P1` — 상용 확장·운영 자동화·반증 체계)**: `05 일관성·읽기 풀` -> `06 파티션·아카이브·무중단 진화` -> `07 테넌트 공정 쿼터` -> `10 관찰 가능성` -> `11 카오스·DR` -> `15 반증·성능 회귀 게이트`
- **3차 구간 (`P2` — 제품 진화·원가 최적화·프론트엔드 성능)**: `09 N-1 호환 배포·플래그 정리` -> `12 단위 원가 FinOps` -> `13 비동기 대량 추출·API 진화` -> `14 웹 바이탈·번들 게이트`

---

## 4. 전략별 상세 명세 및 추후 작업 백로그

### 01. 전 계층 캐싱 및 데이터 신선도 전략 (기준선 · 완료)

- **왜 필요한가**: 금융 데이터의 브라우저·공유 캐시 유출을 차단하면서 저변동 설정·불변 마감 월 조회를 `ms` 단위로 처리하고 스탬피드 시 데이터베이스 커넥션 고갈을 막아야 한다.
- **관통 계층**: `L1 브라우저` -> `L2 Cloud CDN` -> `L3 Next.js` -> `L4a Caffeine / L4b Valkey Lua O(1)` -> `L6 PostgreSQL 18`.
- **현재 상태**: 단일 정본([CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md))·`ADR-0007`·`ArchUnit #44/#45`·`k6` 4종 실측·라이브 검증 `8/8` 완료. **Cycle 1 비정상 경로 견고화**로 아래 4종 공백을 코드·Terraform·실컨테이너 테스트로 닫았다.
  - `ValkeyClientFactory` + `ValkeySharedKeyValueCacheAdapter` + `valkey.tf`: Memorystore 관리형 사설 CA PEM 신뢰 저장소(`SslVerifyMode.CA`, 실 `valkey:8-alpine` TLS 테스트 검증), Tier 2 `RedisClusterClient` + `{tenantId}` 해시 태그 슬롯별 `MGET` + `CONNECTION_TYPE_DISCOVERY`/`PRIMARY` 필터, `ReentrantLock.tryLock` 락 호송 차단, `MGET` 단일 왕복 조회.
  - `CentralValkeyGenerationCoordinator`: Fail-Open 기간 미전파 바닥값 복구(`pendingGenerationFloors`), Valkey 재기동 `0->1` 오염 차단(`putIfGenerationMatches` 조건부 Lua + `knownMinimumGenerations` + 영속 PG `cache_versions`), 손상된 JSON 자가 복구 퇴출.
  - `ClosedMonthSummaryService`: 단일 읽기 트랜잭션 내 `closedThroughDate` 원자 재검증(동시 재개방 TOCTOU 차단) + `5,000`건 상한 초과 시 캐시 우회(`558`건 월 무음 절단 해소) + 결정적 3열 정렬.
- **잔여 백로그**:
  - 실제 Google Cloud Platform `Tier 1` / `Tier 2` 관리형 Memorystore for Valkey + Cloud CDN 앞단 장기 Soak 실부하 측정.

---

### 02. 동시성 제어 · 잠금 순서 · 트랜잭션 격리 전략 (`P0`)

- **왜 필요한가**: 복식부기 정산 원장에서 누진 로열티 구간 계산, 부분 환불, 회계 기간 마감, 외부 회계 전표 발행이 동시에 일어나면 쓰기 스큐(Write Skew), 교착 상태(Deadlock), 커넥션 풀 자기 교착(Pool Self-Deadlock)이 발생할 수 있다.
- **관통 계층**: `L4 JVM 가상 스레드(Virtual Thread) · Spring @Transactional · HikariCP` -> `L5 분산 캐시/외부 연동` -> `L6 PostgreSQL MVCC · 행/권고 잠금`.
- **현재 상태와 공백**:
  - `TIERED_PROGRESSIVE` `stores` 행 `FOR NO KEY UPDATE`, `REPEATABLE READ` 대사 스냅샷, 아웃박스 `FOR UPDATE SKIP LOCKED`, 낙관적 잠금 `@Version`은 구현되어 있다.
  - **공백**: ① `HikariCP pool=4` 환경에서 `REQUIRES_NEW` 중첩 트랜잭션이 외부 트랜잭션 커넥션을 잡은 채 두 번째 커넥션을 대기하는 풀 자기 교착 전수 감사 미완료, ② Java 25 가상 스레드에서 `synchronized` 내부 입출력으로 인한 캐리어 스레드 고정(Pinning) 실측 미완료, ③ 다중 테이블 잠금 획득 전역 순서 불변식(Lock Ordering Contract) 문서화 및 교착 재시도 정책 분리 미완료.
- **완료된 정본 및 검증**:
  - [CONCURRENCY_AND_LOCKING_STRATEGY.md](../specs/CONCURRENCY_AND_LOCKING_STRATEGY.md): 전역 단방향 잠금 계층(`tenant-offboard -> admin-users -> users -> tenant_webhook_secrets`), `REQUIRES_NEW` 비중첩, `V23` 온라인 사전 인덱싱([`scripts/apply_v23_indexes_online.py`](../../scripts/apply_v23_indexes_online.py)) 및 `SET LOCAL lock_timeout = '3s'` 안전망 고정.
  - `Strategy020304SecurityConcurrencyRegressionIntegrationTest`(`CyclicBarrier` 3라운드 동시 재암호화 대 오프보딩 교착 `40P01` 0건), `PoolSaturationAndForwardedIpIntegrationTest`, `ConcurrencyStressIntegrationTest`.
- **1차 참고 문헌**: Martin Kleppmann *Designing Data-Intensive Applications (DDIA)* Ch. 7 (Transactions), PostgreSQL 18 공식 문서 *Concurrency Control (Ch. 13)*, *Java Concurrency in Practice*.

---

### 03. 멱등성 · 중복 제거 · 역순 이벤트 수렴 전략 (`P0`)

- **왜 필요한가**: 배달 플랫폼 웹훅과 결제 게이트웨이 이벤트는 네트워크 재전송으로 중복 도착하거나, 취소·부분 환불 웹훅이 원본 승인 웹훅보다 먼저 도착(Out-of-Order)할 수 있다. 외부 회계 시스템 전송 역시 타임아웃 시 반영 여부를 알 수 없는 모호한 실패(Ambiguous Failure)를 만든다.
- **관통 계층**: `L1 클라이언트 멱등 키` -> `L4 웹훅 수집·상태 전이 머신·Outbox 릴레이` -> `L5 외부 ERP` -> `L6 유일 제약(UNIQUE)·멱등 저장소`.
- **현재 상태와 공백**:
  - `Idempotency-Key`, `ON CONFLICT DO NOTHING`, 외부 정본 3자 대사, `Read-Before-Retry` 패턴은 적용되어 있다.
  - **공백**: ① 승인 이벤트보다 취소·환불 이벤트가 선도착했을 때 보류 큐(Holding Buffer) 또는 단조 상태 머신(Monotonic State Machine) 수렴 규약 미정비, ② 멱등 키 저장소의 보관 기간(TTL)·페이로드 해시 불일치(`422/409`) 거절 규칙과 주기적 정리 작업 부재, ③ 영구 실패 아웃박스 독성 메시지(Poison Pill) 격리(Dead-Letter Queue)와 운영자 수동 재처리(Replay) 감사 로그 표준 미완성.
- **완료된 정본 및 검증**:
  - [IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md](../specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md): 역순 `ORDER_CANCELLED` Pub/Sub 재시도 수렴(수신 시점 회전 키 검증 포함), 원문 지문(`OrderCoreFingerprint`) 중복 검증, 부분 환불 영업일 충돌(`409`) 계약 고정.
  - `Strategy020304SecurityConcurrencyRegressionIntegrationTest`, `OutageResilienceAndPubSubRawBufferIntegrationTest`, `P0AndP1HardeningIntegrationTest`.
- **1차 참고 문헌**: *Stripe Idempotent Requests* (`references/docs/caching-strategy/`), *Adyen Idempotency*, *RFC 9110 §9.2.2*, *Enterprise Integration Patterns* (Idempotent Receiver · Dead Letter Channel).

---

### 04. 과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 전략 (`P0`)

- **왜 필요한가**: 트래픽 폭주나 하위 데이터베이스·외부 회계 지연 시 모든 요청을 끝까지 붙잡고 있으면 큐가 쌓여 전체 인스턴스가 연쇄 붕괴(Cascading Failure)한다. 특히 `HikariCP connection-timeout=1,000 ms`·`pool=4` 설정이 쓰기 폭주와 동시 실행될 때 정상 트래픽까지 동반 탈락하는지 실측 제어선이 필요하다.
- **관통 계층**: `L1 클라이언트 백오프` -> `L2 Cloud Armor` -> `L3 프록시 타임아웃` -> `L4 속도 제한·병합·회로 차단기·벌크헤드` -> `L5 Valkey` -> `L6 DB 타임아웃·커넥션 풀`.
- **현재 상태와 공백**:
  - `ApiRateLimitFilter`, `Cloud Armor`, `InFlightReadCoalescer`, `Resilience4j` 회로 차단기/벌크헤드, `connection-timeout=1,000 ms` + 읽기 `statement_timeout=1,000 ms` -> `503 Retry-After: 2`가 구현되어 있다.
  - **공백**: ① `ApiRateLimitFilter`가 단일 인스턴스 인메모리 버킷이라 `Cloud Run` 다중 인스턴스(`N`대)에서 허용량이 `N`배로 팽창하며, 신뢰 프록시 헤더(`X-Forwarded-For`) 경계 검증이 취약할 수 있음, ② 중요도별 부하 차단(예: 웹훅 원장 쓰기 최우선 보존 vs 대시보드·실험실 조회 우선 차단) 부재, ③ `connection-timeout=1,000 ms` 변경 이후 `k6` 쓰기 폭주(`pool=4`, `20 -> 200 RPS`) 재실측 미수행, ④ 클라이언트의 지터(Jitter) 없는 동시 재시도 폭풍 차단 규약 미정리.
- **완료된 정본 및 검증**:
  - [OVERLOAD_AND_RESILIENCE_STRATEGY.md](../specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md): 전 계층 타임아웃 예산표, 3등급 우선순위 차단(상용 벤치마크 기본 `403`·대상 테넌트 `CHAOS_SIMULATOR` 강제), 스트리밍 `256 KiB` 엣지 본문 상한, `Tier 1/2` 분산 속도 제한 승격 조건 고정.
  - `Strategy020304SecurityConcurrencyRegressionIntegrationTest`, `PoolSaturationAndForwardedIpIntegrationTest`, `RateLimitFilterTest`, `scripts/run_chaos_suite.py`.
- **1차 참고 문헌**: *Google SRE Book Ch. 21 (Handling Overload)*, *Google SRE Book Ch. 22 (Addressing Cascading Failures)*, *AWS Builders' Library — Timeouts, Retries, and Backoff with Jitter*, *Release It! 2nd Ed.* (Stability Patterns).

---

### 05. 데이터 일관성 · 복제 지연 격리 · 읽기/쓰기 분리 전략 (`P1`)

- **왜 필요한가**: `Tier 2` 확장 시 읽기 부하를 `Cloud SQL Read Pool`로 분산하면 비동기 복제 지연(Replication Lag) 때문에 방금 주문이나 회계 마감을 실행한 운영자가 직후 화면에서 구버전 데이터를 보는 Read-Your-Writes 위반이 발생한다.
- **관통 계층**: `L1 UI 새로고침 모델` -> `L4 라우팅 데이터소스·트랜잭션 경계` -> `L5 중앙 Valkey` -> `L6 Cloud SQL Primary + Read Pool`.
- **현재 상태와 공백**:
  - Terraform `cloudsql.tf`에 `Tier 2` `postgres_read_pool` 리소스가 선언되어 있으나, 애플리케이션 `DataSource` 라우팅(`AbstractRoutingDataSource` 또는 전용 읽기 풀)이 연결되지 않아 실제 트래픽이 읽기 풀로 흐르지 않는다.
  - `DDIA Ch. 12`의 적시성(Timeliness: 조회·리포트)과 무결성(Integrity: 원장·대사·마감) 경계에 따른 엔드포인트별 Primary 강제 vs Read Pool 허용 매트릭스가 코드로 강제되지 않았다.
- **추후 작업 백로그**:
  - `docs/specs/DATA_CONSISTENCY_AND_READ_WRITE_SPLIT_STRATEGY.md` (추후 작성 예정): 엔드포인트별 일관성 등급(`Strong/Primary`, `Session Read-Your-Writes`, `Bounded Stale Read Pool`), 복제 지연 임계치 초과 시 Primary 자동 폴백 규칙.
  - 쓰기 트랜잭션 직후 테넌트/세션 단위로 일정 창(예: `3~5초`) 또는 LSN(Log Sequence Number) 추적으로 Primary 고정 라우팅 구현 및 통합 테스트 검증.
- **1차 참고 문헌**: *DDIA* Ch. 5 (Replication — Reading Your Own Writes, Monotonic Reads) · Ch. 12 (Timeliness vs Integrity), Google Cloud SQL *Enterprise Plus Read Pools* 공식 문서.

---

### 06. 저장소 수명주기 · 파티셔닝 · 아카이브 · 무중단 스키마 진화 전략 (`P1`)

- **왜 필요한가**: 정산 원장·웹훅 원문·감사 로그는 상법·국세기본법상 5~10년 보존 의무가 있어 무한 증가한다. 파티션 사전 생성 누락은 월초 첫 주문 실패로 직결되고, 잠금을 유발하는 스키마 변경(`ALTER TABLE` 배타 잠금)은 무중단 배포 중 장애를 일으킨다.
- **관통 계층**: `L4 Flyway 마이그레이션·보존 배치` -> `L5 Cloud Storage Archive(콜드 저장소)` -> `L6 PostgreSQL 18 월별 RANGE 파티션·Autovacuum`.
- **현재 상태와 공백**:
  - `V9` 월별 `RANGE` 파티셔닝과 `canary-rollout-lab` 고정 엔진 `sql_migration_guard.py`(`make sql-guard`) 기본 정적 가드가 존재한다.
  - **공백**: ① 미래 3~6개월 파티션을 자동 사전 생성하고 누락 시 경보를 울리는 자동화 스케줄러 부재, ② 보존 기한 경과 파티션을 `DETACH PARTITION CONCURRENTLY`로 분리해 무결성 해시(`SHA-256`)와 함께 `GCS Archive`로 이관하는 아카이브 파이프라인 미구현, ③ 대형 테이블 `Autovacuum` 튜닝·데드 튜플 비율·트랜잭션 ID 소진(Wraparound) 모니터링 지표 부재, ④ 확장-수축(Expand-Contract) 3단계 무중단 마이그레이션 규약과 `N-1` 구버전 앱 호환 검증 미자동화.
- **추후 작업 백로그**:
  - `docs/specs/STORAGE_LIFECYCLE_AND_SCHEMA_EVOLUTION_STRATEGY.md` (추후 작성 예정): 데이터 분류별 핫(Hot 13개월)/웜(Warm 3년)/콜드(Cold 10년) 보존 정책, 월별 파티션 자동 관리 설계, 확장-수축 체크리스트.
  - `sql_migration_guard.py` 강화: `NOT VALID` 없는 외래키·체크 제약 추가, `CONCURRENTLY` 없는 인덱스 생성, 기본값 없는 비널(`NOT NULL`) 열 추가 등 잠금 유발 DDL 정적 차단.
- **1차 참고 문헌**: PostgreSQL 18 공식 문서 *Table Partitioning (§5.12)* · *Routine Vacuuming (§24.1)*, Pramod Sadalage & Scott Ambler *Refactoring Databases*, *Cloud Native Patterns*.

---

### 07. 다중 테넌트 격리 · 시끄러운 이웃 차단 · 테넌트 수명주기 전략 (`P1`)

- **왜 필요한가**: B2B SaaS 환경에서 한 프랜차이즈 본사의 대량 웹훅이나 무거운 리포트 조회가 공유 데이터베이스 커넥션 풀·Valkey 메모리·API 스레드를 독점(Noisy Neighbor)하면 다른 정상 테넌트의 정산과 대시보드가 함께 멈춘다. 또한 행 수준 보안(`RLS`)이 단 한 경로라도 빠지면 타사 매출·정산 금액 유출 사고로 이어진다.
- **관통 계층**: `L2 테넌트별 CDN 태그` -> `L4 테넌트 컨텍스트·공정 쿼터·캐시 키 네임스페이스` -> `L5 Valkey` -> `L6 PostgreSQL FORCE RLS`.
- **현재 상태와 공백**:
  - `PostgreSQL FORCE RLS`, `TenantTransactionExecutor`, 테넌트 네임스페이스 캐시 키, 테넌트 격리 통합 테스트가 구현되어 있다.
  - **공백**: ① 모든 JDBC/JPA/jOOQ 진입점이 반드시 `TenantTransactionExecutor`를 경유하도록 강제하는 `ArchUnit` 및 DB 롤 권한(`NOBYPASSRLS`) 이중 검증 점검 필요, ② 테넌트별 동시 실행 수·속도 제한·캐시 바이트 공정 할당(Per-Tenant Fair Queuing / Quota) 미구현, ③ 테넌트 온보딩/일시 정지/해지 오프보딩(전체 데이터 아카이브 내보내기 + 개인정보 파기 증명) 워크플로 미정비.
- **추후 작업 백로그**:
  - `docs/specs/MULTI_TENANT_ISOLATION_STRATEGY.md` (추후 작성 예정): 풀(Pool) 모델에서 대형 엔터프라이즈 테넌트용 브리지/사일로(Silo) 승격 기준, 테넌트 공정 쿼터 설계, 오프보딩 파기 절차.
  - 테넌트 A에 `200 RPS` 폭주를 주입하는 동안 테넌트 B의 `p95` 지연과 성공률이 SLO 이내로 유지되는지 확인하는 시끄러운 이웃(Noisy Neighbor) `k6` 시나리오 추가.
- **1차 참고 문헌**: *SaaS Architecture Patterns* (AWS SaaS Factory — Silo/Pool/Bridge & Tenant Isolation), PostgreSQL 18 *Row Security Policies (§5.9)*.

---

### 08. 제로 트러스트 보안 · 인증/인가 · 키 회전 · 개인정보 보호 전략 (`P0`)

- **왜 필요한가**: 정산 시스템은 재무 원장, 가맹점 정보, 웹훅 비밀키, 암호화 키를 다룬다. 암호 키·서명 키가 정적으로 고정되거나, 공개 `*.run.app` 엔드포인트가 `Cloud Armor`를 우회해 직접 호출될 수 있으면 방어 심층(Defense-in-Depth)이 무너진다.
- **관통 계층**: `L1 HttpOnly 쿠키 · CSP Nonce` -> `L2 Cloud Armor WAF · TLS` -> `L3 Next.js 프록시` -> `L4 RS256 JWKS · TOTP · RBAC · AES-256-GCM · HMAC` -> `L5 Secret Manager / KMS` -> `L6 RLS · 감사 로그`.
- **현재 상태와 공백**:
  - `RS256` 다중 `JWKS`, `TOTP` 2단계 인증, `AES-256-GCM` 웹훅 비밀 암호화, `CSP Nonce`, `OWASP` 감사 조치 6건이 반영되어 있다.
  - **공백**: ① `Tier 1/2` HTTPS 로드 밸런서 활성 시 `settlebook-web` `ingress`가 `INGRESS_TRAFFIC_ALL`로 열려 있으면 `*.run.app` 직접 호출로 `Cloud Armor` 우회 가능, ② `AES-256-GCM` 데이터 암호화 키·웹훅 `HMAC` 시크릿·`JWT` 서명 키의 무중단 이중 키 회전(Dual-Key Rotation) 및 재암호화(Re-encryption) 검증 절차 미완성, ③ 비밀번호 변경·권한 강등·계정 탈취 시 기존 액세스/리프레시 토큰 즉시 무효화(Revocation) 경계 점검 필요, ④ 비인증·관리자 엔드포인트 전체의 인가 경계 적대적 검증 루프 필요.
- **추후 작업 백로그**:
  - `docs/specs/ZERO_TRUST_SECURITY_AND_KEY_ROTATION_STRATEGY.md` (추후 작성 예정): 네트워크 인그레스 경계, 모든 비밀·키별 회전 주기·이중 유효 창·폐기 절차, 세션 철회 모델, 개인정보 수집·마스킹·파기 표.
  - `Tier 1/2` 조건부 `INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER` 적용 및 Terraform 테스트 추가, `HMAC`/`AES-GCM`/`JWKS` 이중 키 회전 자동 통합 테스트 구현.
- **1차 참고 문헌**: *NIST SP 800-207 (Zero Trust Architecture)*, *NIST SP 800-57 (Key Management)*, *OWASP ASVS v4.0.3*, *OWASP API Security Top 10:2023*, *KISA 제로트러스트 가이드라인 2.0* (`references/docs/`).

---

### 09. 트래픽 라우팅 · 점진적 배포 · 카나리 · 기능 플래그 수명주기 전략 (`P2`)

- **왜 필요한가**: 코드·인프라·데이터베이스 스키마 변경을 한 번에 100% 반영하면 결함이 전 고객에 즉시 전파된다. 반대로 기능 플래그와 배포 리비전을 정리하지 않고 방치하면 기술 부채와 상태 조합 폭발이 발생한다.
- **관통 계층**: `L1 클라이언트 버전` -> `L2 Cloud CDN 정적 자산` -> `L3 Next.js` -> `L4 Cloud Run 리비전·OpenFeature` -> `L6 Flyway 스키마`.
- **현재 상태와 공백**:
  - [DEPLOYMENT_STRATEGY.md](../specs/DEPLOYMENT_STRATEGY.md)에 3계층 카나리(`1% -> 5% -> 25% -> 50%`), 자동 워치독, 블루-그린 전환, 10~20초 `prev-stable` 롤백이 정립되어 있다.
  - **공백**: ① 배포 후 직전 리비전(`N-1`)으로 즉시 롤백해도 최신 Flyway 스키마(`N`)에서 깨지지 않음을 검증하는 CI 호환성 테스트 부재, ② `OpenFeature` 실험/기능 플래그의 소유자·만료일·자동 부채 경보(Stale Flag Cleanup) 규칙 부재, ③ 프론트엔드 신규 배포 직후 구버전 브라우저 탭이 구 청크(Chunk)를 요청할 때의 복구 UX(`ChunkLoadError` 대응) 검증 필요.
- **추후 작업 백로그**:
  - `docs/specs/DEPLOYMENT_STRATEGY.md` 보강 또는 `docs/specs/PROGRESSIVE_DELIVERY_AND_FLAG_LIFECYCLE.md` (추후 작성 예정): `N-1` 롤백 호환성 검증 단계, 플래그 수명주기(생성 -> 실험 -> 승격 -> 코드 정리 30일 상한) 정책 추가.
- **1차 참고 문헌**: Martin Fowler *Feature Toggles*, *Continuous Delivery* (Jez Humble & David Farley), *Accelerate* (DORA).

---

### 10. 관찰 가능성 · 오류 예산 · 저소음 경보 · 분산 추적 전략 (`P1`)

- **왜 필요한가**: 지표가 너무 많으면 경보 피로로 실제 장애를 놓치고, 추적 컨텍스트가 끊기면 "왜 이 매장의 이 주문이 1.8초 걸렸는가"를 원인 계층까지 역추적할 수 없다.
- **관통 계층**: `L1 브라우저 오류·지연` -> `L2 CDN 적중 헤더` -> `L3 Next.js` -> `L4 Spring Boot Micrometer/OTel` -> `L5 Valkey·ERP` -> `L6 PostgreSQL pg_stat_statements`.
- **현재 상태와 공백**:
  - 3대 캐시/용량 제어 지표(`cache_fallthrough_ratio`, `db_saturation`, `shed_rate`), [SRE_OPERATIONS_STANDARD.md](SRE_OPERATIONS_STANDARD.md), `Cloud Monitoring` 경보가 구축되어 있다.
  - **공백**: ① 브라우저(`L1`) -> Next.js(`L3`) -> API(`L4`) -> Outbox 비동기 재시도 -> 외부 시뮬레이터(`L5`)까지 단일 `W3C traceparent`로 이어지는 종단간 추적 회귀 테스트 미완료, ② `Google SRE Workbook Ch. 5` 기반 2창 다중 소진율 경보(Fast Burn 1h/5m Page + Slow Burn 6h/30m Ticket)의 Terraform 완전 구현 여부 점검 필요, ③ 구조화 로그에서 개인정보·토큰·웹훅 서명이 절대 출력되지 않음을 검증하는 자동 테스트 보강, ④ 고카디널리티(High-Cardinality) 라벨(예: `orderId`를 메트릭 태그에 넣는 실수) 정적 차단 필요.
- **추후 작업 백로그**:
  - `docs/specs/OBSERVABILITY_AND_ALERTING_STRATEGY.md` (추후 작성 예정): 메트릭 카디널리티 예산, `W3C Trace Context` 전파 계약, 경보 심각도별 호출(Page) vs 티켓(Ticket) 기준, 로그 보존·샘플링 비용 모델.
  - 로그 민감정보 마스킹 자동 검증 및 `traceId` 종단간 전파 통합 테스트 추가.
- **1차 참고 문헌**: *Google SRE Workbook Ch. 5 (Alerting on SLOs)*, Charity Majors et al. *Observability Engineering*, *W3C Trace Context Specification*, *OpenTelemetry Semantic Conventions*.

---

### 11. 재해 복구 · 백업 복원 검증 · 카오스 엔지니어링 전략 (`P1`)

- **왜 필요한가**: 검증하지 않은 백업은 백업이 아니며, 정상 상태에서 통과한 아키텍처는 부분 장애(Partial Failure — Valkey 응답 지연, DB 일시 단절, ERP 503 폭주) 시 예상치 못한 재시도·교착·오염을 일으킨다.
- **관통 계층**: `L4 회복 탄력성·Fail-Open` -> `L5 Valkey·외부 ERP` -> `L6 Cloud SQL PITR·다중 존 HA`.
- **현재 상태와 공백**:
  - `scripts/run_cloudsql_restore_drill.py` 1회 라이브 `PITR` 실측(`485.8초`), `PR #108` Google Cloud Pub/Sub 원시 웹훅 내구 버퍼(A안, [ADR-0014](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md)), 실 Docker 3대 장애(Valkey·PostgreSQL 18·`settlebook-api`) 강제 종료 훈련 CLI(`scripts/run_outage_resilience_drills.py`, [`latest.json`](../reports/outage-drills/latest.json) `verdict=PASS` 3/3) 및 장애 대응 런북 2.5절 유즈케이스·시퀀스 다이어그램([incident-response.md](../runbooks/incident-response.md))을 구축했다.
  - **잔여 공백**: ① `PITR` 복원 직후 데이터 무결성(복식부기 합계 `0 KRW`, 마지막 커밋 시점 대조) 자동 검증 단계 보강, ② 단일 리전 완전 장애 시 다중 리전 전환 의사결정선과 비용 경계 명세, ③ Valkey OOM·네트워크 지연(`tc`/`toxiproxy`)까지 확장한 정기 카오스 루프.
- **추후 작업 백로그**:
  - `docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md` 작성: 분기별 `PITR` 복원 정합성 자동 검증 및 다중 리전 전환 기준 고정.
- **1차 참고 문헌**: *Chaos Engineering* (Casey Rosenthal & Nora Jones), *Google SRE Book Ch. 17 (Testing for Reliability)*, *AWS Well-Architected Reliability Pillar*.

---

### 12. 비용 거버넌스 · FinOps · 양방향 탄력적 용량 확장 전략 (`P2`)

- **왜 필요한가**: 클라우드 인프라가 트래픽 증가 시 자동으로 확장(Scale-Out/Up)만 되고 트래픽 감소 시 안전하게 축소(Scale-In/Down)되지 않으면 고정비가 누적된다. 반대로 비용만 줄이면 피크 시간대 SLO를 위반한다.
- **관통 계층**: `L2 CDN 이그레스` -> `L4 Cloud Run 오토스케일` -> `L5 Valkey 계층` -> `L6 Cloud SQL 티어 · 모니터링 수집량`.
- **현재 상태와 공백**:
  - `capacity_tier` (`tier0/1/2`), `scripts/evaluate_capacity_tier.py`(히스테리시스 기반 양방향 승격/강등 판정기), `infra/terraform/check_cost_guardrails.py`, `Infracost` 연동이 구현되어 있다.
  - **공백**: ① 주문 1,000건당·활성 테넌트 1곳당 단위 인프라 원가(Unit Economics) 산출 모델 부재, ② `Cloud Logging`·`Cloud Trace`·`NAT/Egress` 숨은 비용 상한선 및 알림 정책 미정비, ③ `evaluate_capacity_tier.py`를 실제 `Cloud Monitoring` 시계열 조회와 연결해 주간 용량-비용 리포트를 자동 생성하는 파이프라인 미연결.
- **추후 작업 백로그**:
  - `docs/specs/FINOPS_AND_ELASTIC_CAPACITY_STRATEGY.md` (추후 작성 예정): 단위 원가 공식, Fast Loop(초~분) vs Slow Loop(시간~일) 거버넌스, 숨은 클라우드 비용 차단 체크리스트.
  - `ops-reports` 주간 리포트에 `evaluate_capacity_tier.py` 판정 결과와 단위 원가 추세 포함.
- **1차 참고 문헌**: *Cloud FinOps 2nd Ed.* (J.R. Storment & Mike Fuller), *FinOps Foundation Framework*, *Google Cloud Architecture Framework — Cost Optimization*.

---

### 13. API 계약 진화 · 대량 조회 · 비동기 장시간 작업 · 스트리밍 전략 (`P2`)

- **왜 필요한가**: 정산 시스템이 성장해 수십만 건의 월간 원장을 CSV/엑셀로 추출할 때 동기 HTTP 스트리밍으로 처리하면 프록시 타임아웃(`Cloud Run` 요청 상한)과 DB 읽기 커넥션을 장시간 점유해 다른 요청을 압박한다. 또한 외부 연동 클라이언트가 붙은 뒤에는 무통보 스키마 변경이 장애를 유발한다.
- **관통 계층**: `L1 다운로드 UX` -> `L3 Next.js 프록시` -> `L4 API 버전·비동기 작업 큐` -> `L5 객체 스토리지(서명 URL)` -> `L6 DB 키셋 커서`.
- **현재 상태와 공백**:
  - `OpenAPI 3.1` 계약 스냅샷(`DtoContractGuardTest`), `RFC 9457 Problem Details`, 키셋 페이지네이션, CSV 전용 스트리밍 읽기(`15,000 ms`) 및 수식 주입 방어가 구현되어 있다.
  - **공백**: ① PR 단계에서 기존 `OpenAPI` 대비 하위 호환성 파괴(필드 삭제·타입 변경·필수 조건 강화)를 자동 탐지하는 Breaking Change Diff 게이트 부재, ② 대량 정산서/CSV 추출을 비동기 작업(`202 Accepted` -> 작업 상태 폴링 -> 만료 서명 URL 다운로드)으로 전환하는 패턴 미구현, ③ 향후 가맹점·외부 ERP로 나가는 아웃바운드 웹훅의 서명·재시도·구독 해지 표준 미정비.
- **추후 작업 백로그**:
  - `docs/specs/API_EVOLUTION_AND_ASYNC_JOBS_STRATEGY.md` (추후 작성 예정): 버전 정책(Additive-Only 우선 vs `/v2` 분기 기준), 장시간 작업 비동기 계약(`202` + `Location` + `Retry-After`), 대량 내보내기 아키텍처.
  - `scripts/check_openapi_compat.py` OpenAPI 3.1 하위 호환성 Diff 게이트 적용 완료; 대량 내보내기 비동기 프로토타입 설계 예정.
- **1차 참고 문헌**: *Google AIP (API Improvement Proposals — AIP-151 Long-Running Operations, AIP-158 Pagination, AIP-180 Backwards Compatibility)*, *RFC 9457*, *Stripe API Versioning*.

---

### 14. 프론트엔드 렌더링 · 번들 분할 · 상태 동기화 · 웹 바이탈 전략 (`P2`)

- **왜 필요한가**: 정산·대사 대시보드가 커질수록 초기 JavaScript 번들 크기와 하이드레이션 비용이 커져 첫 화면 표시(`LCP`)와 입력 반응성(`INP`)이 악화된다. 또한 서버 상태와 클라이언트 상태가 뒤섞이면 새로고침·테넌트 전환·세션 만료 시 잘못된 테넌트의 구버전 수치가 화면에 잠시 노출될 수 있다.
- **관통 계층**: `L1 브라우저 렌더링·메모리·웹 바이탈` -> `L2 Cloud CDN 정적 번들` -> `L3 Next.js 16 SSR/Proxy` -> `L4 API 응답 헤더`.
- **현재 상태와 공백**:
  - `/login` 분리, `Bulletproof React` 피처 구조(`ADR-0008`), `SnapshotRefreshControl` 3초 쿨다운, 정적 자산 `CDN` 업로드 워크플로가 구축되어 있다.
  - **공백**: ① CI에서 페이지별 초기 JS 번들 크기(예: First Load JS 상한)와 `Lighthouse` / Core Web Vitals(`LCP <= 2.5s`, `INP <= 200ms`, `CLS <= 0.1`)를 자동 계측·차단하는 게이트 부재, ② 테넌트 스위처 전환 및 로그아웃 시 메모리 내 조회 상태 즉시 비우기(Zero Cross-Tenant Flash) 검증 보강, ③ 네트워크 단절·`503 Retry-After`·`401` 세션 만료 시 사용자 입력 보존 및 일관 복구 전략 문서화 미완료.
- **완료 항목 및 잔여 백로그**:
  - `PR #120` 완료: Recharts 동적 분할(`next/dynamic`), `sideEffects` 트리 셰이킹, 5종 훅 비동기 경합 차단, `scripts/check_frontend_bundle_budget.py` CI 번들 상한 게이트, `frontend/e2e/web-vitals-budget.spec.ts` `CLS`/`LCP` 자동 검증.
  - 잔여: `docs/specs/FRONTEND_PERFORMANCE_AND_STATE_STRATEGY.md` (추후 작성 예정) 별도 독립 명세 승격.
- **1차 참고 문헌**: *web.dev Core Web Vitals (`LCP`, `INP`, `CLS`)*, *Next.js Production Checklist & Caching*, *Bulletproof React*.

---

### 15. 반증 · 반례 탐색 · 변이 검증 · 성능 회귀 자동화 전략 (`P1`)

- **왜 필요한가**: "정상 시나리오가 통과한다"는 사실은 "치명적 반례가 없다"는 증거가 되지 못한다. 경계 조건 조합, 동시성 인터리빙, 인덱스 미사용 쿼리 실행 계획 퇴행, 커넥션 풀 시간 초과 변화는 반증 중심의 자동화 루프가 없으면 배포 이후에야 드러난다.
- **관통 계층**: `L1~L6` 전체(도메인 코어 -> API -> 데이터베이스 실행 계획 -> 캐시 -> 인프라 Terraform -> 클라우드 런타임).
- **현재 상태와 공백**:
  - `ArchUnit 54규칙`(+ 시뮬레이터 8규칙), `Cycle 5` 5대 고급 검증 기법(`jqwik` 속성·`ActionChain` 상태 머신·메타모픽 MR-1~6 + `fast-check` v5 프론트엔드 속성 검증 + `PITest 94%(임계치 90%)` + 실 PostgreSQL 18 7테이블 롤백/배리어 동시성/ERP `[503, 504-커밋후타임아웃, 200]`·Valkey 장애 주입), `Cycle 6` **차분·증분 테스팅**(독립 BigDecimal·집합 오라클 3,000+건, `2026_11->2026_12` 파티션 경계 PostgreSQL 18 SQL 차분 대조, 15단계 증분 델타 `f(S_t)-f(S_{t-1})` + 스크래치 10컬럼 동치 + k-분할 vs 일괄 환불 쌍둥이 동치, 프론트엔드 연도 경계·실존 달력 차분/증분 검증 및 운영 결함 4건 봉쇄), `k6` 부하 스크립트 3종, `anatomy/` 반증 해부도가 구축되어 있다.
  - **공백**: ① 핵심 조회 쿼리(`Ledger`, `DailySettlement`, `Reconciliation`, `ClosedMonth`)의 `EXPLAIN (ANALYZE, BUFFERS)` 실행 계획 회귀 차단, ② `k6` 기준선 자동 비교 게이트.
- **완료 항목 및 잔여 백로그**:
  - `PR #119` 완료: `V23__query_plan_and_fk_indexes.sql` 및 `ExplainAnalyzeQueryPlanRegressionIntegrationTest`(기본 플래너 `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` 무순차 스캔·월별 파티션 프루닝 검증).
  - 잔여: `k6` 기준선 자동 비교 게이트 및 `docs/specs/FALSIFICATION_AND_PERFORMANCE_GATE_STRATEGY.md` (추후 작성 예정) 별도 문서화.
- **1차 참고 문헌**: John Hughes *QuickCheck / Stateful Property-Based Testing*, Brendan Gregg *Systems Performance 2nd Ed.* (USE Method · Flame Graphs), *Code Complete 2nd Ed.* (Defensive Programming & Testing).

---

## 5. 전략별 신규 문서 작성 규칙 (승격 기준)

향후 위 2~15번 전략 중 하나를 착수할 때는 [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md)와 동일한 품질 기준을 적용해 아래 5종 산출물을 세트로 완성한다.

1. **전략 정본 문서 (`docs/specs/<STRATEGY_NAME>.md`)**: `Why · How(L1~L6 흐름도) · Verify(정량 기준표) · Limit(적용 경계와 대가)` 4단 구조 + 1차 표준·도서·공식 문서 근거 연결(`docs/` 루트 평탄 배치 금지, `UNCLASSIFIED_ROOT_DOC` 게이트 강제).
2. **아키텍처 결정 기록 (`docs/adr/NNNN-*.md`)**: 복수 대안 비교와 채택·기각 사유 기록.
3. **정적·동적 불변식 게이트**: `ArchUnit` 또는 정적 가드 + 반례 재현 자동 테스트.
4. **기계 실측 수치**: `k6`, `EXPLAIN (ANALYZE, BUFFERS)`, 카오스 주입, 또는 실 클라우드/컨테이너 검증 로그.
5. **색인 및 정합성 통과**: [`docs/README.md`](../README.md) 색인 등록 및 `docsync check --strict .` · `source-header lint --strict .` 통과.
