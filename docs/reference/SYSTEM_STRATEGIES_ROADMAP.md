---
title: Settlebook 전 계층 시스템 아키텍처 전략 로드맵
description: '전 계층(L1~L6) 캐싱 전략과 동등한 층위에서 작동하는 15대 횡단 시스템 전략의 현재 적용 상태, 공백, 우선순위 및 추후 설계·검증 로드맵 단일 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-26'
updated_date: '2027-01-02'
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
| **02** | **동시성 제어 · 잠금 순서 · 트랜잭션 격리 전략** | `L4~L6` | 적용 완료 *(PR #119)* | **P0** | [CONCURRENCY_AND_LOCKING_STRATEGY.md](../specs/CONCURRENCY_AND_LOCKING_STRATEGY.md) · [CONCURRENCY_AND_RECONCILIATION_REPORT.md](../reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) | 전역 단방향 잠금 순서(`tenant-offboard -> admin-users -> users -> tenant_webhook_secrets`), `CyclicBarrier` 실동시 경합 `40P01` 0건 증명, `V23` 온라인 사전 인덱싱(`scripts/infra/apply_v23_indexes_online.py`) 완료 |
| **03** | **멱등성 · 중복 제거 · 역순 이벤트 수렴 전략** | `L1, L4~L6` | 적용 완료 *(PR #119)* | **P0** | [IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md](../specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md) · [ADR-0003](../adr/0003-http-rfc-and-rest-api-design.md) · [ADR-0004](../adr/0004-two-tier-external-ground-truth-reconciliation.md) | 역순 `ORDER_CANCELLED` Pub/Sub 재시도 수렴(유예 창 0 키 회전 교차 검증 포함), `OrderCoreFingerprint` 원문 지문 중복 일치(`vatExempt` 위조 `409`·소급 쿠폰 규칙 변경 허용), 부분 환불 `±1d` 교차일 멱등성 및 `>1d` 충돌 `409` 완료 |
| **04** | **과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 전략** | `L1~L6` | 적용 완료 *(PR #119 · #120)* | **P0** | [OVERLOAD_AND_RESILIENCE_STRATEGY.md](../specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md) · [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | `LogSanitizer`(CWE-117), gRPC 실시간 세션 회수·`UNAVAILABLE` 매핑, `google_oidc` 빈 Audience 기본 차단, 상용 벤치마크 기본 차단(`403`)·대상 테넌트 `CHAOS_SIMULATOR` 강제, 엣지 스트리밍 `256 KiB` 본문 상한 완료; 향후 Tier 1/2 분산 속도 제한 전환 |
| **05** | **데이터 일관성 · 복제 지연 격리 · 읽기/쓰기 분리 전략** | `L4~L6` | 부분 적용 *(Cycle 3 보강)* | **P1** | [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md) · [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | `Cycle 3`에서 `Tier 2` Managed Connection Pooling(`6432?prepareThreshold=0`) + `SPRING_FLYWAY_URL`(`5432`) 분리, PgJDBC `StartupMessage options` 제거(`database_flags` + `set_config` 이관), `UxAnalyticsRepository` `REPEATABLE READ` 스냅샷 고정 완료; 잔여: `READ_POOL_INSTANCE` 읽기 라우팅 |
| **06** | **저장소 수명주기 · 파티셔닝 · 아카이브 · 무중단 스키마 진화 전략** | `L5~L6` | 부분 적용 *(Cycle 2·3 보강)* | **P1** | [ADR-0002](../adr/0002-postgresql-partitioning-and-keyset-benchmark.md) | `Cycle 2` 해지 테넌트 보존 정리 + `Cycle 3` `V22` 스케일 복합·커버링 인덱스 4종, Cloud SQL `FORCE RLS` 호환 `DEFAULT` 파티션 오염 격리(`EXCEPTION WHEN check_violation`)·감시(`count_default_partition_rows`), `settlebook_app` 권한 감사(`is_app_role_overprivileged`) 완료; 잔여: 상법 10년 콜드 아카이브 |
| **07** | **다중 테넌트 격리 · 시끄러운 이웃 차단 · 테넌트 수명주기 전략** | `L2~L6` | 부분 적용 *(Cycle 2 보강)* | **P1** | [SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | `Cycle 2`에서 테넌트 오프보딩 시 `BEFORE_COMMIT` `cache_versions` 에포크 증가 + `AFTER_COMMIT` 즉시 L4/Valkey 4종 퇴출·Cloud CDN 포털 태그 퍼지 및 하이픈 `tenantCode` 포털 해석 완료; 잔여: 테넌트 공정 쿼터(Noisy Neighbor) |
| **08** | **제로 트러스트 보안 · 인증/인가 · 키 회전 · 개인정보 보호 전략** | `L1~L6` | 적용 완료 *(Cycle 2~4 · CodeQL · 이중 키 회전)* | **P0** | [owasp-audit-report.md](../security/owasp-audit-report.md) | `Cycle 2~4` + `CodeQL` 4개 언어(`java-kotlin`·`javascript-typescript`·`python`·`actions`, `security-extended`) + `npm audit --audit-level=moderate` + `Checkstyle` 보안 위생(`java.util.Random`·빈 `catch` 차단) + `AES-256-GCM` `k1->k2` 재암호화(`SecretEnvelopeReencryptionService`)·`HMAC` 유예 창 이중 키 회전 + `OwaspTop10AdversarialSecurityIntegrationTest` 완료 |
| **09** | **트래픽 라우팅 · 점진적 배포 · 카나리 · 기능 플래그 수명주기 전략** | `L2~L6` | 적용 완료 *(Cycle 3 · Issue #94 · PR #106)* | **P2** | [DEPLOYMENT_STRATEGY.md](../specs/DEPLOYMENT_STRATEGY.md) · [ADR-0012](../adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md) | `Cycle 3` 상용 프로필 보존·공유 DB `dev` 차단 + `Issue #94` `/health` 프로브 전환 + `PR #106` Terraform 서명 Git 태그(`infra-prod-*`) 격리 worktree 롤백·3단계 파괴적 변경 안전성 게이트(`terraform-ref-rollback.yml`) 완료 |
| **10** | **관찰 가능성 · 오류 예산 · 저소음 경보 · 분산 추적 전략** | `L1~L6` | 부분 적용 *(Cycle 3 보강)* | **P1** | [SRE_OPERATIONS_STANDARD.md](SRE_OPERATIONS_STANDARD.md) | `Cycle 3`에서 `otlp_endpoint_url` 명시 배선·외부 OTLP/ERP용 조건부 Cloud NAT·`monitoring.tf` 계층별 DB 연결 상한 동적 반영 완료; 잔여: 다중 창 소진율 경보 자동화 및 테일 샘플링 |
| **11** | **재해 복구 · 백업 복원 검증 · 카오스 엔지니어링 전략** | `L4~L6` | 적용 완료 *(PR #108 · 4대 영역 20종 카오스 스위트)* | **P1** | [DR_AND_CHAOS_ENGINEERING_STRATEGY.md](../specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) · [ADR-0014](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | `PR #108` Pub/Sub 내구 버퍼 + 3대 장애 실스택 훈련 + 1차 공식 카오스 표준 8종(`references/docs/chaos-engineering/`) 기반 `Chaos Toolkit` 오픈 API 4대 영역 20종 실험([`experiments.json`](../specs/chaos/experiments.json))·`scripts/verification/run_chaos_suite.py`·`ChaosFailurePacketAndRulesetIntegrationTest` 구축 완료 |
| **12** | **비용 거버넌스 · FinOps · 양방향 탄력적 용량 확장 전략** | `L2, L4~L6` | 부분 적용 | **P2** | [SLA_SLO_CONTRACT.md](SLA_SLO_CONTRACT.md) | 주문 1건·테넌트 1곳당 단위 원가 계측, 로그·추적·네트워크 이그레스 비용 상한선, `evaluate_capacity_tier.py` 실 메트릭 연동 |
| **13** | **API 계약 진화 · 대량 조회 · 비동기 장시간 작업 · 스트리밍 전략** | `L1, L3~L6` | 부분 적용 *(PR #121 호환성 게이트)* | **P2** | [ADR-0003](../adr/0003-http-rfc-and-rest-api-design.md) | `scripts/ci/check_openapi_compat.py` + `contracts/openapi/breaking-allowlist.json` CI OpenAPI 3.1 Breaking-Change Diff 게이트 적용 완료; 잔여: 대량 CSV 비동기 작업(`202 Accepted`) 및 아웃바운드 웹훅 |
| **14** | **프론트엔드 렌더링 · 번들 분할 · 상태 동기화 · 웹 바이탈 전략** | `L1~L3` | 적용 완료 *(Cycle 4 · PR #120)* | **P2** | [ADR-0008](../adr/0008-ddd-and-bulletproof-react-structure.md) | `Cycle 4` + `PR #120` Recharts 동적 분할(`/` 초기 JS `156.7 KiB`, `recharts_in_initial=False`), `sideEffects` 트리 셰이킹, 5종 훅 비동기 경합 차단, `scripts/ci/check_frontend_bundle_budget.py` CI 번들 예산 게이트 및 `frontend/e2e/web-vitals-budget.spec.ts` `CLS`/`LCP` 게이트 완료 |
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

## 4. 전략별 현황 포인터 및 미완 백로그 상세

### 4.1 적용 완료 전략 단일 정본 포인터 (중복 서술 제거)

이미 독립 명세와 자동 검증 게이트로 승격 완료된 9개 전략의 상세 원리(`Why · How · Verify · Limit`)는 각 단일 정본 문서에 위임하며, 여기서는 잔여 장기 과제만 기록한다.

| 번호 | 전략 영역 | 단일 정본 문서 | 잔여 장기 과제 |
| :---: | :--- | :--- | :--- |
| **01** | 전 계층 캐싱 및 데이터 신선도 | [`CACHING_STRATEGY.md`](../specs/CACHING_STRATEGY.md) · [`ADR-0007`](../adr/0007-end-to-end-caching-strategy.md) | Tier 1/2 관리형 Memorystore for Valkey + Cloud CDN 장기 Soak 실부하 측정 |
| **02** | 동시성 제어 · 잠금 순서 · 트랜잭션 격리 | [`CONCURRENCY_AND_LOCKING_STRATEGY.md`](../specs/CONCURRENCY_AND_LOCKING_STRATEGY.md) · [`ADR-0017`](../adr/0017-runtime-concurrency-convergence-online-index-and-contract-budget-gates.md) | 없음 (전역 단방향 락·`40P01` 0건·`V23` 온라인 인덱싱 완료) |
| **03** | 멱등성 · 중복 제거 · 역순 이벤트 수렴 | [`IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md`](../specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md) · [`ADR-0003`](../adr/0003-http-rfc-and-rest-api-design.md) | 없음 (역순 취소 Pub/Sub 수렴·지문 `409`·부분 환불 교차일 멱등성 완료) |
| **04** | 과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 | [`OVERLOAD_AND_RESILIENCE_STRATEGY.md`](../specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md) | Tier 1/2 다중 인스턴스 분산 속도 제한 전환 |
| **08** | 제로 트러스트 보안 · 키 회전 · 개인정보 보호 | [`owasp-audit-report.md`](../security/owasp-audit-report.md) · [`ADR-0010`](../adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md) · [`ADR-0015`](../adr/0015-zero-trust-sast-owasp-adversarial-suite-and-dual-key-rotation.md) | Tier 1/2 조건부 `INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER` 전환 시 Cloud Armor 우회 차단 검증 |
| **09** | 점진적 배포 · 카나리 · 기능 플래그 수명주기 | [`DEPLOYMENT_STRATEGY.md`](../specs/DEPLOYMENT_STRATEGY.md) · [`ADR-0012`](../adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md) | `N-1` 구버전 앱 호환 롤백 CI 테스트 및 OpenFeature 30일 만료 플래그 정리 규칙 |
| **11** | 재해 복구 · 백업 복원 · 카오스 엔지니어링 | [`DR_AND_CHAOS_ENGINEERING_STRATEGY.md`](../specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) · [`ADR-0014`](../adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | 분기별 PITR 복원 직후 차대변 `0 KRW` 자동 검증 파이프라인 및 다중 리전 전환선 명세 |
| **14** | 프론트엔드 렌더링 · 번들 · 웹 바이탈 | [`ADR-0008`](../adr/0008-ddd-and-bulletproof-react-structure.md) · [`ADR-0017`](../adr/0017-runtime-concurrency-convergence-online-index-and-contract-budget-gates.md) | 독립 프론트엔드 성능 명세 승격(번들·`CLS`/`LCP` CI 게이트 완료) |
| **15** | 반증 · 반례 탐색 · 변이 · 성능 회귀 | [`ZERO_ONE_KRW_PROOF.md`](../specs/ZERO_ONE_KRW_PROOF.md) · [`ADR-0011`](../adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md) · [`00_full_dependency_blueprint.md`](../anatomy/00_full_dependency_blueprint.md) | `k6` 기준선 자동 회귀 비교 게이트(`EXPLAIN ANALYZE`·변이·차분·증분 게이트 완료) |

### 4.2 미완 · 부분 적용 백로그 상세 (`05`, `06`, `07`, `10`, `12`, `13`)

#### 05. 데이터 일관성 · 복제 지연 격리 · 읽기/쓰기 분리 전략 (`P1`)

- **왜 필요한가**: `Tier 2` 확장 시 `Cloud SQL Read Pool`로 읽기를 분산하면 비동기 복제 지연 때문에 쓰기 직후 구버전을 읽는 Read-Your-Writes 위반이 발생할 수 있다.
- **잔여 백로그**: `AbstractRoutingDataSource` 읽기 풀 라우팅 연결, 엔드포인트별 일관성 등급(`Strong/Primary`, `Session Read-Your-Writes`, `Bounded Stale Read Pool`), 쓰기 직후 `3~5초` 또는 LSN 기반 Primary 고정 라우팅 및 통합 테스트.
- **1차 참고 문헌**: *DDIA* Ch. 5 · Ch. 12, Google Cloud SQL *Enterprise Plus Read Pools*.

#### 06. 저장소 수명주기 · 파티셔닝 · 아카이브 · 무중단 스키마 진화 전략 (`P1`)

- **왜 필요한가**: 상법·국세기본법 5~10년 보존 의무로 원장·감사가 무한 증가하므로 핫/웜/콜드 계층 분리와 무잠금 스키마 진화가 필요하다.
- **잔여 백로그**: 미래 3~6개월 파티션 사전 생성 스케줄러, 경과 파티션 `DETACH PARTITION CONCURRENTLY` + `SHA-256` `GCS Archive` 이관, 대형 테이블 `Autovacuum`/Wraparound 지표 경보, `sql_migration_guard.py`의 `NOT VALID`/`CONCURRENTLY` 미사용 DDL 차단 강화.
- **1차 참고 문헌**: PostgreSQL 18 *Table Partitioning (§5.12)* · *Routine Vacuuming (§24.1)*, *Refactoring Databases*.

#### 07. 다중 테넌트 격리 · 시끄러운 이웃 차단 · 테넌트 수명주기 전략 (`P1`)

- **왜 필요한가**: 특정 테넌트의 대량 웹훅이나 무거운 리포트 조회가 공유 풀·캐시를 독점(Noisy Neighbor)해도 타 정상 테넌트의 정산 SLO를 보호해야 한다.
- **잔여 백로그**: 테넌트별 공정 쿼터(Per-Tenant Fair Queuing / Rate Quota), 대형 테넌트 Bridge/Silo 승격 기준 명세, 테넌트 A `200 RPS` 폭주 중 테넌트 B `p95` 유지 검증 `k6` 시나리오.
- **1차 참고 문헌**: *AWS SaaS Factory (Silo/Pool/Bridge)*, PostgreSQL 18 *Row Security Policies (§5.9)*.

#### 10. 관찰 가능성 · 오류 예산 · 저소음 경보 · 분산 추적 전략 (`P1`)

- **왜 필요한가**: 브라우저부터 아웃박스 비동기 재시도·외부 ERP까지 단일 추적 컨텍스트가 이어져야 지연 원인을 즉시 규명할 수 있다.
- **잔여 백로그**: 브라우저(`L1`) → Next.js(`L3`) → API(`L4`) → Outbox → ERP(`L5`) 단일 `W3C traceparent` 종단 회귀 테스트, 다중 창 소진율 경보(Fast Burn `1h/5m` + Slow Burn `6h/30m`) Terraform 자동화, 고카디널리티 메트릭 라벨 정적 차단.
- **1차 참고 문헌**: *Google SRE Workbook Ch. 5*, *Observability Engineering*, *W3C Trace Context*.

#### 12. 비용 거버넌스 · FinOps · 양방향 탄력적 용량 확장 전략 (`P2`)

- **왜 필요한가**: 트래픽 증가 시 확장만큼 트래픽 감소 시 안전 축소와 숨은 로그·이그레스 비용 상한 통제가 필수다.
- **잔여 백로그**: 주문 1,000건당·활성 테넌트 1곳당 단위 인프라 원가 산출 모델, `Cloud Logging`/`Trace`/`NAT` 숨은 비용 상한 경보, `scripts/infra/evaluate_capacity_tier.py`의 `Cloud Monitoring` 실측 연동 및 주간 리포트 반영.
- **1차 참고 문헌**: *Cloud FinOps 2nd Ed.*, *Google Cloud Architecture Framework — Cost Optimization*.

#### 13. API 계약 진화 · 대량 조회 · 비동기 장시간 작업 · 스트리밍 전략 (`P2`)

- **왜 필요한가**: 수십만 건 월간 원장 CSV 추출을 동기 HTTP 스트리밍으로 처리하면 프록시 타임아웃과 DB 읽기 커넥션 고갈을 유발한다.
- **잔여 백로그**: 대량 정산서/CSV 비동기 작업 계약(`202 Accepted` → 상태 폴링 → 만료 서명 URL 다운로드) 프로토타입, 아웃바운드 웹훅 서명·재시도·구독 해지 표준(하위 호환성 Diff 게이트 `scripts/ci/check_openapi_compat.py`는 완료).
- **1차 참고 문헌**: *Google AIP-151 / AIP-158 / AIP-180*, *RFC 9457*, *Stripe API Versioning*.

---

## 5. 전략별 신규 문서 작성 규칙 (승격 기준)

향후 위 2~15번 전략 중 하나를 착수할 때는 [CACHING_STRATEGY.md](../specs/CACHING_STRATEGY.md)와 동일한 품질 기준을 적용해 아래 5종 산출물을 세트로 완성한다.

1. **전략 정본 문서 (`docs/specs/<STRATEGY_NAME>.md`)**: `Why · How(L1~L6 흐름도) · Verify(정량 기준표) · Limit(적용 경계와 대가)` 4단 구조 + 1차 표준·도서·공식 문서 근거 연결(`docs/` 루트 평탄 배치 금지, `UNCLASSIFIED_ROOT_DOC` 게이트 강제).
2. **아키텍처 결정 기록 (`docs/adr/NNNN-*.md`)**: 복수 대안 비교와 채택·기각 사유 기록.
3. **정적·동적 불변식 게이트**: `ArchUnit` 또는 정적 가드 + 반례 재현 자동 테스트.
4. **기계 실측 수치**: `k6`, `EXPLAIN (ANALYZE, BUFFERS)`, 카오스 주입, 또는 실 클라우드/컨테이너 검증 로그.
5. **색인 및 정합성 통과**: [`docs/README.md`](../README.md) 색인 등록 및 `docsync check --strict .` · `source-header lint --strict .` 통과.
