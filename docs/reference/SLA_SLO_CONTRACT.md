---
title: Settlebook 서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서
description: 'ISO/IEC 20000-1·ISO/IEC 25010·Google SRE·Little의 법칙·Google Cloud 직렬 가용성 상한에 기반한 Settlebook 등급별 SLA/SLO 계약 및 실측 용량 한계 단일 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-21'
updated_date: '2027-01-02'
---

# Settlebook 서비스 수준 계약(SLA) · 목표(SLO) 및 용량 한계 명세서

<!-- [왜] 서비스가 실제로 어느 수준의 트래픽·동시성·장애까지 버틸 수 있는지 실측 수치와 수학적 상한으로 증명하고,
  내부 운영 목표(SLO)와 외부 고객 계약(SLA)·크레딧 보상·제외 조항을 산업 표준 형식으로 분리 고정해야 한다. -->
<!-- [동작] ISO/IEC 20000-1(서비스 수준 관리), ISO/IEC 25010(품질 특성), Google SRE(SLI/SLO/SLA·다중 창 소진율),
  리틀의 법칙(L = λW), Google Cloud 인프라 직렬 가용성 법칙을 적용해 Tier 0(서버리스 데모)과 Tier 1·2(상용 HA)의
  용량 한계, 지표·목표·계약 매트릭스, 크레딧 표, 장애 등급별 대응 시간을 명세한다. -->
<!-- [확인] loadtest/k6 실측, docs/reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md, docs/ops-reports/summary.json,
  scripts/infra/run_cloudsql_restore_drill.py 라이브 PITR 실측 및 docsync check --strict로 수치와 링크 정합성을 검증한다. -->
<!-- [한계] Tier 0(db-f1-micro 단일 존)은 실측과 코드 상한을 기준으로 기술하며, Tier 1·2 상용 고가용성 수치는
  Google Cloud 공식 인프라 SLA와 리틀의 법칙 기반 이론 산출치(상용 클러스터 실부하 미검증)로 분리 표기한다. -->

- **적용 표준 및 로컬 근거 원문 (`references/docs/`)**:
  - 서비스 관리·품질 모델: `ISO/IEC 20000-1:2018` (서비스 수준 관리) · [ISO/IEC 25010 품질 모델](../../references/docs/sla-sre-standards/iso-iec-25010-quality-model.md) · [과기정통부 클라우드컴퓨팅서비스 품질·성능에 관한 기준](../../references/docs/korean-laws-saas/cloud-service-quality-performance-standard.md)
  - 사이트 신뢰성 공학: [Google SRE Book Ch. 3 (위험 수용)](../../references/docs/sla-sre-standards/google-sre-book-ch03-embracing-risk.md) · [Ch. 4 (SLO)](../../references/docs/sla-sre-standards/google-sre-book-ch04-service-level-objectives.md) · [Ch. 6 (모니터링)](../../references/docs/sla-sre-standards/google-sre-book-ch06-monitoring-distributed-systems.md) · [Ch. 21 (과부하 제어)](../../references/docs/sla-sre-standards/google-sre-book-ch21-handling-overload.md) · [SRE Workbook Ch. 2 (SLO 구현)](../../references/docs/sla-sre-standards/google-sre-workbook-ch02-implementing-slos.md) · [Ch. 5 (다중 창 소진율 경보)](../../references/docs/sla-sre-standards/google-sre-workbook-ch05-alerting-on-slos.md) · [Appendix B (오류 예산 정책)](../../references/docs/sla-sre-standards/google-sre-workbook-appendix-b-error-budget-policy.md)
  - 하위 클라우드 인프라 공식 SLA: [Google Cloud Run SLA](../../references/docs/sla-sre-standards/gcp-cloud-run-sla.md) · [Cloud SQL SLA](../../references/docs/sla-sre-standards/gcp-cloud-sql-sla.md) · [Secret Manager SLA](../../references/docs/sla-sre-standards/gcp-secret-manager-sla.md)
  - 한국 SaaS 계약·법령 근거: [클라우드컴퓨팅법](../../references/docs/korean-laws-saas/cloud-computing-act.md) · [약관규제법](../../references/docs/korean-laws-saas/standard-contracts-regulation-act.md) · [SaaS B2B 납품·보안·규제 준수 명세서](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)
- **연계 운영 정본**: [사이트 신뢰성 공학(SRE) 운영 기준 명세서](SRE_OPERATIONS_STANDARD.md) · [서버리스 배포 전략](../specs/DEPLOYMENT_STRATEGY.md) · [운영 장애 대응 런북](../runbooks/incident-response.md) · [동시성·3자 대사 실측 리포트](../reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md)

---

## 1. 서비스 등급 경계 (Why · 현행 포트폴리오 구성과 상용 SLA의 분리)

`Google Site Reliability Engineering (사이트 신뢰성 공학)`과 `ISO/IEC 20000-1` 원칙에 따라, **하위 클라우드 인프라가 보증하지 않는 가용성을 상위 서비스가 계약으로 약속하지 않습니다.** 본 문서는 현재 운영 중인 `$10` 예산 가드레일 서버리스 구성(**Tier 0**)과 상용 고객사 계약 구성(**Tier 1 · Tier 2**)을 명확히 분리합니다.

| 구분 | Tier 0: 서버리스 데모 · 포트폴리오 (현행 배포) | Tier 1: 상용 Standard (단일 리전 고가용성) | Tier 2: 상용 Enterprise (고부하·분리 워커) |
| :--- | :--- | :--- | :--- |
| **목적 · 계약 성격** | 기능 검수·자동화 검증·월 실부담 `$10` 이하 유지 (**외부 상용 SLA 미적용**) | 외식 프랜차이즈 실운영 표준 계약 (**상용 SLA 적용**) | 대형 멀티 브랜드·피크 집중 환경 (**강화 상용 SLA 적용**) |
| **Cloud Run 구성** | `min=0, max=2`, `1 vCPU / 1 GiB` (`api`), `512 MiB` (`web`), `cpu_idle=true` | `min=2, max=10`, `2 vCPU / 2 GiB`, `cpu_idle=false`, `restrict_internal_run_invoker=true` | `min=4, max=30`, `2~4 vCPU / 4 GiB`, 전용 `Pub/Sub` 비동기 워커 분리 |
| **Cloud SQL 구성** | `db-f1-micro` (공유 vCPU, `614 MiB`), **`ZONAL` (단일 존)**, `PD_SSD 20 GB` | `db-custom-2-8192` (`2 vCPU, 8 GiB`), **`REGIONAL` (다중 존 HA)**, `PD_SSD 100 GB+` | `db-custom-4-16384` 이상, **`REGIONAL` HA + 읽기 전용 복제본**, `PD_SSD 500 GB+` |
| **프로필 · 보안** | `serverless,demo`, `SIM_MUTATION_REQUIRE_AUTH=true` | `enable_demo_profile=false` (`serverless` 단독), 영구 `RS256` 다중 `JWKS` + `AES-256-GCM` 웹훅 암호화 + 삭제 보호 `true` | Tier 1 전체 + `Cloud Armor` 전용 도메인 + `OTLP` 전량 수집 + `KMS` 키 래핑 |
| **복합 인프라 SLA 상한** | **보증 불가** (`Cloud SQL Zonal`은 Google Cloud SLA 비대상) | **`99.85%`** (`0.9995^3`, Cloud Run × Cloud SQL HA × Secret Manager) | **`99.85%`** (단일 리전 상한; `99.95%+` 요구 시 다중 리전 전환 필수) |
| **내부 운영 SLO (가용성)** | `99.50%` (월 오류 예산 `3시간 36분`) | `99.80%` (월 오류 예산 `1시간 26분`) | `99.85%` 이하 운영 목표 `99.82%` (월 오류 예산 `1시간 17분`) |
| **외부 계약 SLA (가용성)** | 해당 없음 (`Best-Effort`) | **`99.50%`** (SLO 대비 `0.30%p` 안전 마진) | **`99.80%`** (단일 리전 상한 이내) |

---

## 2. 이 서비스는 얼마나 버티는가 (Capacity Envelope & Bottleneck Analysis)

### 2.1 실측 근거 요약 (직접 측정된 데이터)

| 측정 항목 | 측정 환경 및 조건 | 실측 결과 | 근거 출처 |
| :--- | :--- | :--- | :--- |
| **웹훅 수집 지속 부하 (`k6` VU 루프)** | 로컬 전체 스택 (`PostgreSQL 18`), `10 -> 30 -> 0 VU`, `60s` | 총 `6,248`건 (`~104.1 req/s`), `p95 = 151.84 ms`, 실패 `0.00%` | [webhook-ingestion-load.js](../../loadtest/k6/webhook-ingestion-load.js) |
| **단계별 도착률 부하 — 정액제 멀티매장 (`pool=10`)** | 로컬 `PostgreSQL 18` + `external-simulator` + `settlebook-api` (`serverless,demo`), `20 -> 50 -> 100 -> 150 -> 200 RPS`, `40s` | `3,980`건 처리 (`90.06 req/s` 평균, 실패 `0.00%`, 5xx `0`건), `p50 = 40.23 ms`, `p95 = 920.20 ms`, `p99 = 1,418.80 ms`; `HikariCP 10/10` 포화(`pending=154`, CPU `30.7%`, Heap `155.1 MiB`); 종료 후 대사 **`0 KRW`** | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) |
| **단계별 도착률 부하 — Tier 0 풀(`pool=4`) 비교** | 동일 워크로드(`20 -> 200 RPS`), **`HIKARI_MAX_POOL_SIZE=4`** (Cloud Run 단일 복제본 풀 크기 동일) | `3,741`건 처리 (`84.44 req/s`, 실패 `0.00%`, 5xx `0`건, drop `358`), `p50 = 406.10 ms`(10배 상승), `p95 = 1,896.61 ms`(2.1배 상승), `HikariCP 4/4`(`pending=196`, CPU `28.2%`); 누적 `10,084`건(`319,971,000 KRW`) 대사 **`0 KRW`** | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) |
| **단계별 도착률 부하 — 누진제 단일매장 경합 (`pool=10`)** | `TIERED_PROGRESSIVE` 규칙, 단일 매장(`CK-GANGNAM`) 집중 `10 -> 15 -> 30 -> 50 -> 75 RPS`, `40s` (`FOR NO KEY UPDATE`) | `1,374`건 처리 (`31.74 req/s` 평균, 피크 `75 req/s`, drop `0`, 실패 `0.00%`), `p50 = 22.03 ms`, `p95 = 52.32 ms`, `p99 = 131.65 ms`; `HikariCP 4/10`(`pending=0`, CPU `11.9%`); 종료 후 대사 **`0 KRW`** | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) |
| **단계별 도착률 부하 — 80:20 혼합 워크로드 (`pool=10`)** | 80% 인증 키셋 원장·일별정산 읽기(`readOnly=true`) + 20% 서명 웹훅 쓰기, `30 -> 60 -> 120 -> 180 -> 240 RPS`, `40s` | `4,949`건 처리 (`114.62 req/s` 평균, 피크 `240 req/s`, drop `0`, 실패 `0.00%`), 읽기 **`p50 = 2.90 ms · p95 = 4.78 ms · p99 = 9.78 ms`**, 쓰기 **`p50 = 20.34 ms · p95 = 27.67 ms · p99 = 54.71 ms`**; `HikariCP 2/10`(`pending=0`, CPU `9.3%`); 종료 후 대사 **`0 KRW`** | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) |
| **단계별 도착률 부하 — UX 태깅·A/B 리포트 + 정산 웹훅 혼합 (`pool=10`)** | 60% 퍼스트파티 UX 배치 수집(`3건/요청`) + 20% OpenFeature A/B z-검정 리포트 조회 + 20% 서명 정산 웹훅, `20 -> 40 -> 80 -> 120 RPS`, `30s` | `1,899`건 처리 (피크 `120 req/s`, drop `0`, 실패 `0.00%`), UX 수집 **`p50 = 5.53 ms · p95 = 9.56 ms`**, A/B 리포트 **`p50 = 6.34 ms · p95 = 9.76 ms`**, 정산 웹훅 **`p50 = 30.65 ms · p95 = 50.75 ms`**; 종료 후 3자 대사 **`0 KRW`**, A/A 균형 검증(`3,420`건 · `669`세션, `control 57.45%` vs `treatment 57.34%`, `p = 0.9774`) | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) |
| **캐싱 실측 — L4 허용 4종 읽기 (`pool=4`, Valkey 8, PR `#89`)** | 로컬 `PostgreSQL 18` + `Valkey 8` + `HIKARI_MAX_POOL_SIZE=4`, 규칙 스냅샷 50% + 마감 월 정산 50%, `100 -> 1,000 RPS`, `40s` | **`20,498`건 처리 (피크 `1,000 req/s` · 평균 `506.3 req/s`, drop `0`, 실패 `0.00%`)**, **`p50 = 0.52 ms · p95 = 2.02 ms · p99 = 3.70 ms · max = 36.73 ms`**; L4a 적중 `100%`, `pgActiveBackends = 2` | [caching-and-coalescing-capacity.js](../../loadtest/k6/caching-and-coalescing-capacity.js) |
| **캐싱 실측 — 열린 금융 동시 새로고침 병합 (`pool=4`, `no-store`)** | 동일 스택(`pool=4`), 미마감 일별 정산 `50 -> 400 RPS`, `40s` (`InFlightReadCoalescer` 0ms 무저장) | **`8,249`건 처리 (피크 `400 req/s` · 평균 `205.3 req/s`, drop `0`, 실패 `0.00%`)**, **`p50 = 2.25 ms · p95 = 4.04 ms · p99 = 7.18 ms`**; `100% open-financial-no-cache`, 인플라이트 병합 `146`건, `pgActiveBackends = 2` | [caching-and-coalescing-capacity.js](../../loadtest/k6/caching-and-coalescing-capacity.js) |
| **캐싱 실측 — 실시간 무효화 스탬피드 파동 (`pool=4`, Valkey Lua)** | 동일 스택(`pool=4`), `200 RPS` 지속 읽기 + 3초 주기 규칙 발행·회계기간 마감/재개방 무효화 `24`회, `30s` | 읽기 **`6,000/6,000`건 HTTP 200 (drop `0`)**, **`p50 = 0.83 ms · p95 = 2.59 ms · p99 = 6.26 ms · max = 30.86 ms`**; 24회 실시간 무효화 중 L4 미스 단 `16`건, Single-Flight `29`건·열린 병합 `16`건, `pgActiveBackends = 4` | [caching-and-coalescing-capacity.js](../../loadtest/k6/caching-and-coalescing-capacity.js) |
| **캐싱 실측 — 공개 CDN 오리진 단독 (`settlebook-web` standalone)** | `settlebook-web` 프록시 경유 공개 3종(`/api/v1/public/tenants/*`, `/.well-known/jwks.json`, `/llms.txt`), `40 -> 250 RPS`, `30s` | **`3,749`건 처리 (피크 `250 req/s`, drop `0`, 실패 `0.00%`)**, **`p50 = 2.18 ms · p95 = 13.79 ms · p99 = 64.72 ms`**; `100% CDN-Cache-Control: public` (Cloud CDN 앞단 투입 전 오리진 한계 기준선) | [caching-and-coalescing-capacity.js](../../loadtest/k6/caching-and-coalescing-capacity.js) |
| **동시 주문 쓰기 경합 (`C1`)** | 로컬 `PostgreSQL 18`, 워밍업 `2`회 · 교차 `5`회, 5건 동시 | 정액제 `freshP50 = 47 ms` · `freshP95 = 57 ms` · `wall = 57 ms`; 누진제 `freshP50 = 82 ms` · `freshP95 = 202 ms` · `wall = 110 ms`; 중복 차단 `dupP50 = 13 ms`; 쓰기 스큐 `0`건 | [CONCURRENCY_AND_RECONCILIATION_REPORT.md](../reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) |
| **3자 대사 스냅샷 읽기 (`C3`)** | `REPEATABLE READ` 스냅샷, 쓰기 동시 실행 | `p50 = 17 ms`, `p95 = 214 ms`, 찢어진 읽기 `0`건 | [CONCURRENCY_AND_RECONCILIATION_REPORT.md](../reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) |
| **대용량 원장 조회 (`24만 행`)** | `PostgreSQL 18` 5단계 단일 변인 소거 (`3`워밍업+`15`반복) | 키셋 페이지네이션이 오프셋 대비 `87~142배`, 복합 인덱스 `4.8배` 단축 | [ADR-0002](../adr/0002-postgresql-partitioning-and-keyset-benchmark.md) |
| **Java 25 AOT 콜드 스타트** | `1 vCPU` 컨테이너 (`settlebook-api`, `external-simulator`) | 기동 중앙값 `api 11.01 s` (`-35.9%`), `simulator 2.30 s` (`-49.8%`); 라이브 프로브 콜드 포함 최대 응답 `17.90 s` | [README.md](../../README.md) · [summary.json](../ops-reports/summary.json) |
| **Cloud SQL PITR 복원 (`RTO`)** | 라이브 `Cloud SQL PostgreSQL 18` 임시 복제 훈련 (`2026-12-20`) | 복원 완료 `485.8초` (`8분 5.8초`), 정리 삭제 `136.6초` | [SRE_OPERATIONS_STANDARD.md](SRE_OPERATIONS_STANDARD.md) |
| **Cloud Run 비상 롤백** | `rollout-control.yml` (`prev-stable=100%`) | `10~20초` 내 직전 안정 리비전 복구 | [DEPLOYMENT_STRATEGY.md](../specs/DEPLOYMENT_STRATEGY.md) |

### 2.2 계층별 병목 분석 및 리틀의 법칙(`L = λ × W`) 용량 한계

동시성 상한 `C`와 평균 처리 시간 `W`로부터 최대 처리율 상한은 리틀의 법칙 `λ_max = C / W`로 결정됩니다.

| 병목 계층 | 현행 Tier 0 설정 (코드 정본) | Tier 0 실질 수용 한계 | 1차 포화 증상 및 방어선 | Tier 1 상용 확장 시 한계 *(이론 추정 · 미실측)* |
| :--- | :--- | :--- | :--- | :--- |
| **1. 애플리케이션 속도 제한** (`ApiRateLimitFilter.java`) | IP당 `auth 30/min` (버스트 `10`), `webhook 600/min` (버스트 `120`), `api 1,200/min` (버스트 `200`), 추적 상한 `10,000 IP` | 단일 발신자 기준 웹훅 **`10 req/s` (`600/min`)**, 조회 **`20 req/s` (`1,200/min`)** | 초과 즉시 `HTTP 429` + `Retry-After` 반환해 하위 DB 보호 | 플랫폼 다중 송신 IP 및 한도 상향 시 `100~300 req/s` |
| **2. HikariCP · DB 커넥션** (`application-serverless.yaml`) | `max_instance_count=2` × `HIKARI_MAX_POOL_SIZE=4` = **최대 `8` 커넥션** (`db-f1-micro` `max_connections=25` 예산 이내) | 평균 DB 점유 `W = 60 ms` 시 이론 상한 `8 / 0.06 ≈ 133 tx/s`; **실질 1차 병목은 `db-f1-micro` 공유 vCPU·`614 MiB RAM`으로 약 `10~25 req/s` (`600~1,500/min`)** | `connection-timeout=1,000 ms` + 읽기 `statement_timeout=1,000 ms` (`<= 2,000 ms` Warm 상한), 쓰기 `statement_timeout=15s`, `lock_timeout=5s` 초과 시 `503 Retry-After: 2` | `db-custom-2-8192` (`max_connections ~100`) × `api 5~10대` × 풀 `8` = `40~80` 커넥션 → **`150~300 req/s`** |
| **3. 매장 단위 누진 로열티 직렬화** (`DeliveryEventIngestionService`) | `TIERED_PROGRESSIVE` 규칙 시 `stores` 행 `FOR NO KEY UPDATE` 직렬화 (`FLAT_RATE`는 무잠금) | 단일 매장 기준 정액제 `> 80 req/s` (로컬 실측), 누진제 **`~10~45 req/s / 매장`** (RTT 포함) | 동일 매장에 동시 주문 집중 시 큐 대기 증가; 타 매장과는 무간섭 | 매장 수가 늘어날수록 선형 확장 (`매장 수 × 직렬 한계`) |
| **4. 외부 회계 ERP 전송** (`application.yaml`, `Resilience4j`) | `max-concurrent-calls=10`, `bulkhead-max-wait=2s`, 회로 차단기 실패율 `>= 50%` (최근 4건) 시 `30s OPEN` | 인스턴스당 동시 ERP 호출 `10건`; ERP 지연 `200 ms` 기준 `~50 req/s` | 장애 시 회로 차단기 개방 + `VoucherDispatchDeferredException`으로 아웃박스 재시도 예산 보존, 복구 후 자동 재전송 | `Pub/Sub` 전용 워커 분리 + `DAILY_STORE_BATCH` 합산 전표로 외부 ERP 호출 수 `95%+` 절감 |
| **5. 콜드 스타트 · 프록시 타임아웃** (`cloudrun.tf`, `next.config.ts`) | `min=0`, `proxyTimeout=55s`, Cloud Run `timeout=60s`, AOT 기동 중앙값 `11.01s` | 유휴 후 첫 요청 지연 `11~18초` (연쇄 콜드 시 최대 ~20초) | `startup_cpu_boost=true` 및 `AOT Cache`로 타임아웃(`55s`) 이내 흡수 | `min_instance_count >= 2` 적용 시 정상 트래픽 콜드 스타트 **`0회`** |
| **6. 디스크·파티션 장기 내구력** (`cloudsql.tf`, `V9`) | `PD_SSD 20 GB` (`disk_autoresize=true`), `outbox` 14일·`refresh_tokens` 30일 정리, `V9` 향후 3개월 파티션 자동 생성 (`~2100년`) | 주문 1건당 원장·인덱스 `~4~6 KiB` 추정 → 실효 `14 GB` 기준 **누적 `230만~350만` 건** (`10만 건/월` 기준 약 `23~35개월`) | 주간 `retention-maintenance` 자동 정리 + `V9` 자동 파티션 생성 + `80%` 디스크 경보 | `PD_SSD 100~500 GB` + 자동 확장으로 수천만 건 수용 |

### 2.3 일일·피크 수용량 요약 ("얼마나 버티는가")

- **Tier 0 (현행 월 `$10` 서버리스 구성)**:
  - **안전 상시 수용량**: 웹훅 주문 기준 **분당 최대 `600`건 (`10 req/s`) · 일간 `5만~10만` 건** (점심·저녁 피크 집중률 `25%` 기준), 조회 API **분당 최대 `1,200`건 (`20 req/s`)**.
  - **순간 버스트 수용량**: 웹훅 `120`건, 조회 API `200`건 (토큰 버킷 즉시 수용 후 초과분 `HTTP 429` 부하 차단).
  - **한계선**: 지속 쓰기가 `25 req/s`를 넘거나 `db-f1-micro` CPU/메모리가 포화되면 지연이 급증하고 `HTTP 429` 또는 `503`으로 안전하게 부하를 차단합니다(원장 정합성·차변=대변 불변식은 `0`건 손상).
- **Tier 1 (상용 Standard HA 전환 시, 이론 산출치 · 실부하 미검증)**:
  - **안전 상시 수용량**: **초당 `100~150`건 (`6,000~9,000/min`) · 일간 `100만~300만` 건** 규모(대형 프랜차이즈 가맹점 수천 개 동시 운영 수준).

### 2.4 정량적 스케일아웃 · 스케일업 의사결정 지표 매트릭스 (언제 무엇을 확장하는가)

실측 결과(`pool=4` vs `pool=10` 비교)에서 확인되었듯, `settlebook-api`의 1차 포화점은 JVM CPU(`30.7%`)나 힙 메모리(`155 MiB`)가 아니라 **HikariCP 데이터베이스 커넥션 풀(인라인 아웃박스 전표 전송과 공유)**입니다. 따라서 스케일아웃·스케일업은 감이 아니라 아래 6개 계측 지표가 연속 임계치를 넘을 때 단계별로 실행합니다.

| 확장 단계 | 감시 메트릭 (실측 · Cloud Monitoring) | 경보 / 확장 트리거 임계치 (5분 지속) | 즉시 실행 조치 (`Terraform` / 아키텍처) | 기대 효과 및 비용·복잡도 대가 (`Trade-off`) |
| :--- | :--- | :--- | :--- | :--- |
| **1단계: Cloud Run 수평 스케일아웃 (인스턴스 증설 — `>= 3`대 시 중앙 Valkey 단일 계층 선행 필수)** | `run.googleapis.com/container/cpu/utilizations` (`p95`) · `container/instance_count` · 3대 제어 지표(`cache_fallthrough_ratio`, `db_saturation`, `shed_rate`) | API CPU `p95 > 70%` **또는** 활성 인스턴스가 `cloud_run_max_instances` 상한에 5분 고정 **또는** `cache_fallthrough_ratio > 25%` / `shed_rate > 0.5%` 지속 (`cloudrun_scaleout_pressure` · `cache_hit_ratio_degraded` 경보) | `api_max_concurrency = 16` 유지 상태에서 `cloud_run_max_instances` 상향(`max_instances × HIKARI_MAX_POOL_SIZE + 2 <= DB max_connections` 필수). **단, 스탬피드 시 콜드 파드 증폭과 교차 노드 불일치를 막기 위해 상시 `>= 3`대 확장 전에 중앙 Valkey 단일 계층 (`SETTLEBOOK_CACHE_L2_PROVIDER=valkey`, `SINGLE_TIER_CENTRAL_VALKEY`) 선행 투입** ([CACHING_STRATEGY.md 제4·5장](../specs/CACHING_STRATEGY.md#4-스탬피드cache-stampede-시-스케일아웃-전략-및-적용-한계-limit--scale-out)) | 무중단 수평 확장 + `0 ms` 스테일 창 + 신규 파드의 `1~3 ms` 중앙 캐시 적중 보장(단, Valkey HA 페일오버 시 Fail-Open `503` 상승 감수). `db-f1-micro`(`max_connections=25`)에서는 최대 `max_instances=5`(풀 4)까지만 가능 |
| **2단계: Cloud SQL 수직 스케일업 (DB 티어 승격)** | `cloudsql.googleapis.com/database/cpu/utilization` · `postgresql/num_backends` · `webhook p95` | Cloud SQL CPU `> 70%` (5분) **또는** `num_backends > 18/25` (`72%`) **또는** 웜 상태 웹훅 `p95 > 800 ms` 지속 | `db-f1-micro (ZONAL, 25 conn)` → `db-custom-2-8192 (REGIONAL HA, ~100 conn)` 승격 + `HIKARI_MAX_POOL_SIZE` `4 -> 8`, `cloud_run_max_instances` `2 -> 8` | 쓰기 병목(`pool=4` `p50=406 ms` → `pool=10` `p50=40 ms`, 10배 단축 실측 근거) 해소 + 동기 HA 자동 장애 조치(RPO 0초). 월 상용 인프라 비용 발생 |
| **3단계: 비동기 워커 분리 (인라인 아웃박스 해제)** | `outbox_events` 체류 시간 · `settlebook_erp_circuit_breaker_events` · 웹훅 쓰기 RPS | 순수 쓰기 유입이 **`60~80 RPS` 이상** 지속되어 인라인 아웃박스 전표 전송이 API HikariCP 풀의 `> 40%`를 점유하거나 외부 ERP 지연(`> 300 ms`)이 웹훅 응답 지연을 끌고 올라갈 때 | `settlebook.outbox.inline-flush=false` 전환 + 전용 `Pub/Sub` + Cloud Run 워커 서비스 분리 + 정산 규칙 `DAILY_STORE_BATCH` 일괄 전표 활성화 | 웹훅 수집 경로와 외부 ERP I/O를 물리적으로 분리해 외부 ERP 호출 수 `95%+` 절감 및 수집 RPS `2배+` 상승. 운영 서비스 1종 증가 |
| **4단계: 커넥션 풀러 (`PgBouncer` 트랜잭션 풀링)** | 총 Cloud Run 인스턴스 × `HIKARI_MAX_POOL_SIZE` vs Cloud SQL `max_connections` | `max_instances × pool > 0.70 × max_connections` 도달 시 (예: API 15대+ 확장 시) | 트랜잭션 모드 `PgBouncer` 도입 (주의: `SET LOCAL app.current_tenant_id`·`pg_advisory_xact_lock`은 트랜잭션 범위이므로 트랜잭션 풀링과 완전 호환) | 수백 개 서버리스 인스턴스를 `40~80`개 실제 PostgreSQL 백엔드로 다중화. 중간 네트워크 홉 `~1 ms` 및 풀러 운영 컴포넌트 추가 |
| **5단계: 읽기 전용 풀 (`Read Pool`) 분리** | 읽기 요청 비율 · 대시보드/원장 `GET` `p95` · 주 DB CPU | 읽기 비율 `>= 70%`이면서 주 DB CPU `> 65%` 또는 대량 CSV/과거 조회가 웹훅 쓰기 지연을 유발할 때 | `capacity_tier=tier2` (`Enterprise Plus` 내장 커넥션 풀링 + `READ_POOL_INSTANCE` `2..20`노드) 활성화. **단, 열린 금융 쓰기 직후 조회(Read-Your-Writes)는 주 DB 리더에 고정하고, 명시적으로 지정된 과거·분석 조회만 읽기 풀로 라우팅** | 비동기 `WAL` 복제 지연(`ms~s`)으로 인한 쓰기 후 읽기 일관성 위반을 방지하면서 대량 분석·과거 조회 격리. `Enterprise Plus` 월 비용 및 라우팅 경계 관리 필요 |
| **6단계: 단일 매장 핫스팟 완화 및 파티션 아카이브** | `pg_stat_activity` `Lock:tuple`/`transactionid` 대기 · Cloud SQL 디스크 사용률 | 단일 매장 `TIERED_PROGRESSIVE` 주문이 **`50~75 RPS/매장`** 초과(실측 `75 RPS`에서 `p95=52 ms`, `p99=132 ms`) **또는** Cloud SQL 디스크 `> 75%` | 핫스팟 매장은 정산 규칙을 정액제/구간 사후 정산으로 전환해 행 잠금 제거; 2년 경과 과거 월별 파티션은 `Cloud Storage` 콜드 아카이브로 `DETACH` 이전 | 단일 매장 직렬 병목 해소 및 상법 10년 보존 비용 최소화. 사후 구간 정산 도입 시 월말 차액 보정 배치 추가 필요 |

- **인프라 코드 반영 (Option A 단일 루트 15장 + 등급별 `tfvars` 3장 · 비용 기반 양방향 스케일아웃/스케일다운)**:
  - `infra/terraform/valkey.tf`에 `capacity_tier` (`tier0` 기본값 `$10/월` · `tier1` 상용 표준 HA · `tier2` Enterprise Plus) 단일 프로파일 맵과 `Memorystore for Valkey 8.0`(`volatile-lru`, `MULTI_ZONE`, TLS)을 선언하고, `infra/terraform/environments/`에 3종 프리셋(`tier0-serverless.tfvars.example`, `tier1-standard-ha.tfvars.example`, `tier2-enterprise-plus.tfvars.example`)을 분리했다.
  - **2-속도 제어 루프 (Fast Loop vs Slow Loop)**:
    - **Fast Loop (초~분 자동 확장·축소)**: `Cloud CDN` · `Cloud Armor`(Tier 1/2) · `Cloud Run v2`(`min..max`, `api_max_concurrency=16`) · `Cloud SQL disk_autoresize` · `Enterprise Plus Managed Connection Pooling`이 활성 등급 예산 상한 안에서 자동 방어한다.
    - **Slow Loop (비용 기반 단계별 승격·하향)**: `scripts/infra/evaluate_capacity_tier.py`가 3대 지표(`cache_fallthrough_ratio`, `db_saturation`, `shed_rate`)와 CPU·RPS·월 예산 상한(`max_monthly_budget_usd`)을 판정한다.
      - **스케일업/아웃**: 임계치 초과 `5분` 지속 시 1단계씩 승격(`tier0 -> tier1 -> tier2`, 또는 `tier2` 내 Read Pool `+2`노드·Valkey `+1`샤드). 월 예산 상한 초과 시 `HOLD_BUDGET_CAP`으로 차단하고 `HTTP 429/503 Retry-After: 2` 부하 차단으로 원장을 보존한다.
      - **비용 스케일다운/인**: 전 지표가 하향 기준(`cache_fallthrough <= 10%`, `db_saturation <= 30%`, `shed_rate == 0%`, `API CPU p95 <= 30%`, `DB CPU <= 25%`) 아래로 **Tier 2 내부 축소 `24시간`, 등급 하향 `7일(168시간)`** 유지될 때만 1단계 하향한다. `tier1 -> tier0` 하향은 상용 SLA 계약 보호(`HOLD_SLA_CONTRACT_FLOOR`)로 기본 차단되며, `tier2 -> tier1` 등 컴퓨트 하향 시에는 `db_disk_size_gb_override`로 기존 디스크 용량을 유지해 Cloud SQL 디스크 축소 재기동 다운타임을 방지한다.
  - `infra/terraform/monitoring.tf`에 `$0` 무료 경보 정책 `cloudrun_scaleout_pressure`(상향 트리거)와 `cost_scale_down_candidate`(Tier 1/2 저사용 4시간 지속 비용 절감 신호)를 추가했다.

---

## 3. SLI · SLO · SLA 3층 계약 매트릭스 (`ISO/IEC 25010` · `Google SRE`)

| 품질 특성 (`ISO/IEC 25010`) | 서비스 수준 지표 (`SLI`, 측정식) | Tier 0 내부 SLO (현행) | Tier 1 내부 SLO | Tier 1 외부 계약 SLA | Tier 2 외부 계약 SLA |
| :--- | :--- | :---: | :---: | :---: | :---: |
| **가용성 (`Availability`)** | 성공 HTTP 요청 비율 (`HTTP 2xx/3xx/4xx(429 제외)` / 전체 유효 요청, 30일 슬라이딩 창) | `>= 99.50%` | `>= 99.80%` | **`>= 99.50%`** | **`>= 99.80%`** |
| **성능 효율성 — API 읽기 지연** | 웜 상태 `/api/v1/**` `GET` `p95` / `p99` 응답 시간 | `p95 < 1,500 ms` | `p95 < 300 ms` / `p99 < 800 ms` | `p95 < 500 ms` | `p95 < 300 ms` |
| **성능 효율성 — 웹훅 수집 지연** | 웜 상태 `POST /webhooks/**` `p95` 응답 시간 | `p95 < 2,500 ms` | `p95 < 400 ms` / `p99 < 1,000 ms` | `p95 < 800 ms` | `p95 < 500 ms` |
| **성능 효율성 — 콜드 스타트** | 유휴 후 첫 요청 응답 시간 (`min=0` vs `min>=2`) | `< 25,000 ms` | 해당 없음 (`min>=2`) | 해당 없음 | 해당 없음 |
| **신뢰성 — 웹훅 수집 내구성** | `HTTP 202` 응답 후 `raw_delivery_events`·원장 유실 건수 | `0`건 (`100%`) | `0`건 (`100%`) | **`100%`** (유실 `0`건) | **`100%`** (유실 `0`건) |
| **기능 정확성 — 금융·원장 무결성** | 복식부기 차변=대변 불균형 건수 및 1·2계층 3자 대사 차액 (`IN_FLIGHT` 유예 제외) | `0 KRW` (`100%`) | `0 KRW` (`100%`) | **`0 KRW`** (불일치 `0`건) | **`0 KRW`** (불일치 `0`건) |
| **회복성 — 목표 복구 시간 (`RTO`)** | 리비전 장애 / 데이터베이스 시점 복구 완료 소요 시간 | 리비전 `<= 5분`, DB `<= 30분` (실측 `8분 6초`) | 리비전 `<= 5분`, DB HA 장애 조치 `<= 2분`, PITR `<= 15분` | `SEV-1 <= 60분` | `SEV-1 <= 30분` |
| **회복성 — 목표 복구 시점 (`RPO`)** | 재해 시 최대 허용 데이터 손실 시간 창 | `<= 5분` (`Cloud SQL` 7일 PITR) | **`<= 1분`** (동기 HA 장애 조치 시 `0초`) | `<= 5분` | `<= 1분` |

---

## 4. 의존 인프라 복합 가용성 계산 (수학적 상한 증명)

직렬 필수 의존 구성요소 `n`개의 가용성 상한은 `A_composite = ∏ A_i`입니다.

```text
[Tier 0 — 현행 서버리스 데모]
  Cloud Run (99.95%) × Cloud SQL Zonal (SLA 비대상) × Secret Manager (99.95%)
  → 상용 가용성 계약 불가 (내부 SLO 99.50%만 측정·운영)

[Tier 1 · Tier 2 — 단일 리전 상용 HA]
  Cloud Run (99.95%) × Cloud SQL Regional HA (99.95%) × Secret Manager (99.95%)
  = 0.9995 × 0.9995 × 0.9995 = 0.99850075 ≈ 99.85% (월간 최대 다운타임 약 65.7분)
```

- **계약 원칙**: 단일 리전 구성에서 `99.95%` 또는 `99.99%` SLA를 약속하는 것은 수학적으로 불가능합니다. `99.95%+` 계약이 필요한 고객사는 다중 리전 활성-대기 페일오버 또는 글로벌 분산 데이터베이스(AlloyDB/Spanner)로의 아키텍처 전환 계약이 선행되어야 합니다.
- **외부 회계 ERP 및 배달 플랫폼 격리**: 외부 ERP 장애는 `Resilience4j` 회로 차단기와 `PostgreSQL` 트랜잭션 아웃박스(`VoucherDispatchDeferredException`)로 비동기 격리되므로, 외부 ERP 다운타임이 Settlebook의 주문 수집·원장 조회 가용성 직렬 곱에 포함되지 않습니다.

---

## 5. 오류 예산 정책 및 다중 창 소진율 경보 (`Google SRE Workbook Ch. 5`)

30일(43,200분) 기준 오류 예산 소진율(`Burn Rate`)을 단기·장기 이중 창으로 감시해 거짓 경보와 탐지 지연을 동시에 줄입니다.

| 경보 등급 | 오류 예산 소진 비율 | 소진율 (`Burn Rate`) | 장기 / 단기 감시 창 | 자동 조치 및 대응 |
| :--- | :---: | :---: | :---: | :--- |
| **Page (`SEV-1` 즉시 호출)** | `2%` (1시간 내) | `14.4x` | `1h` AND `5m` | 카나리 진행 중이면 `canary-watchdog` 즉시 `prev-stable=100%` 자동 롤백, 온콜 즉시 대응 |
| **Page (`SEV-2` 긴급 호출)** | `5%` (6시간 내) | `6.0x` | `6h` AND `30m` | `FREEZE` 배포 동결 전환, 원인 분석 및 핫픽스/롤백 결정 |
| **Ticket (`SEV-3` 업무 시간)** | `10%` (3일 내) | `1.0x` | `3d` AND `6h` | `CANARY_ONLY` 전환, 주간 스프린트 안정성 작업 우선 배정 |

- **오류 예산 잔여량 기반 배포 통제** ([SRE_OPERATIONS_STANDARD.md](SRE_OPERATIONS_STANDARD.md) 제2.3절 연동):
  - 잔여 `> 50%`: `NORMAL` (정상 배포)
  - 잔여 `20% ~ 50%`: `CANARY_ONLY` (1% 카나리 필수, 실험성 기능 보류)
  - 잔여 `< 20%`: `FREEZE` (장애 복구·보안 패치 외 모든 신규 기능 배포 동결)

---

## 6. 상용 SLA 측정 · 크레딧 보상 표 · 제외 조항 (`ISO/IEC 20000-1`)

### 6.1 월간 가동률 계산식
```text
Monthly Uptime Percentage = ((Total Minutes in Month - Downtime Minutes) / Total Minutes in Month) × 100
```
- **다운타임(Downtime) 정의**: 연속 `5분` 이상 동안 정상 인증 요청에 대한 `HTTP 5xx` 서버 오류율이 `5.0%`를 초과하거나, `/health`(컨테이너 내부 `/healthz`) 및 `/api/v1/capabilities` 프로브가 연속 실패한 기간(분 단위 합산).

### 6.2 서비스 크레딧 보상 기준 (Tier 1 · Tier 2 상용 계약 적용)

| Tier 1 (SLA `99.50%`) 월간 가동률 | Tier 2 (SLA `99.80%`) 월간 가동률 | 월 이용 요금 대비 서비스 크레딧 |
| :---: | :---: | :---: |
| `< 99.50%` ~ `>= 99.00%` | `< 99.80%` ~ `>= 99.50%` | **`10%`** |
| `< 99.00%` ~ `>= 95.00%` | `< 99.50%` ~ `>= 99.00%` | **`25%`** |
| `< 95.00%` | `< 99.00%` | **`50%`** (월 최대 상한 `50%`) |

- **청구 절차**: 장애 발생 월 종료 후 `30일` 이내에 대상 일시·영향 테넌트 ID·요청 추적 ID(`traceId`)를 첨부해 접수하며, 검증 완료 시 익월 청구서에서 차감합니다.

### 6.3 장애 심각도별 응답 및 사후 회고 SLA

| 심각도 | 정의 | 최초 응답 (`MTTA`) | 상황 공유 주기 | 목표 복구 (`RTO`) | 사후 회고 (`Postmortem`) 제출 |
| :---: | :--- | :---: | :---: | :---: | :---: |
| **`SEV-1`** | 전 고객사 로그인·웹훅 수집·원장 조회 중단 또는 금융 차액(`!= 0 KRW`)·테넌트 격리 침해 | `15분` 이내 | `30분`마다 | `60분` (Tier 2 `30분`) | 복구 후 **영업일 `2일`** 이내 |
| **`SEV-2`** | 일부 기능(전표 발송·3자 대사·CSV 내보내기) 중단 또는 지연 SLO `2배` 초과 | `1시간` 이내 | `2시간`마다 | `4시간` | 복구 후 **영업일 `5일`** 이내 |
| **`SEV-3`** | 우회 가능한 부분 결함 또는 비핵심 화면 오류 | `1영업일` 이내 | 일 1회 | `3영업일` | 필요 시 내부 공유 |
| **`SEV-4`** | 문서·경미한 UI 개선·단순 문의 | `2영업일` 이내 | 요청 시 | 다음 정기 배포 | 해당 없음 |

### 6.4 SLA 제외 조항 (Exclusions)
다음 사유로 발생한 지연·중단은 다운타임 집계에서 제외합니다.
1. 최소 `7일` 전 사전 고지된 계획 유지보수 창(단, 무중단 롤링·Flyway S05 전진 추가 원칙으로 계획 다운타임 `0분` 지향).
2. 외부 배달 플랫폼(배달의민족·쿠팡이츠·요기요 등)의 웹훅 발송 중단·지연 또는 고객사 외부 회계 ERP 서버의 자체 장애.
3. 고객사의 잘못된 웹훅 HMAC 비밀 키 설정, 비활성 계정 호출, 또는 본 계약의 속도 제한(`HTTP 429`)·본문 크기 상한(`256 KiB` `HTTP 413`) 초과로 인한 정상적 부하 차단.
4. 천재지변·전쟁·인터넷 기간망 장애·클라우드 사업자 리전 전역 장애 등 불가항력(Force Majeure) 사유.
5. **Tier 0(포트폴리오·데모 서버리스)** 환경 및 `dev` 프리뷰 환경에서의 모든 요청.

---

## 7. 검증 방법 (`Verify`) 및 계약적 한계 (`Limit & Trade-off`)

- **검증 근거**:
  - 가용성·오류 예산 실측: 매 6시간 `synthetic-traffic.yml` 하트비트 및 주간 `scripts/reports/generate_ops_report.py` (`docs/ops-reports/OPS_REPORT.md`).
  - 부하·동시성 검증: `loadtest/k6/cloudrun-mixed-traffic-profile.js`, `loadtest/k6/webhook-ingestion-load.js`, `make experiment`.
  - 재해 복구 검증: 분기 1회 `scripts/infra/run_cloudsql_restore_drill.py --execute-clone` 실측(`RTO` 기록) + `POST /api/v1/reconciliations/verify-external` 2계층 외부 정본 대조.
  - 금융 무결성 검증: `PostgreSQL 18` 지연 대차 균형 트리거 + `Flyway V5/V8` 불변 트리거 + `P0AndP1HardeningIntegrationTest`.
- **한계 및 경계**:
  - 본 문서의 Tier 1·Tier 2 최대 처리율(`100~300 req/s`)은 `db-custom-2-8192`·다중 인스턴스 설정에 리틀의 법칙과 로컬 `k6` 측정치를 외삽한 이론 추정치이며, 실제 상용 계약 체결 전에는 목표 티어 클라우드 환경에서 1시간 이상 지속 부하 시험(Soak Test)으로 실측 확정해야 합니다.
  - 현재 배포 환경(Tier 0)은 월 실부담 `$10` 예산 가드레일을 준수하기 위해 `db-f1-micro ZONAL`과 `min=0`을 유지하므로 외부 금전 배상 SLA 대상이 아닙니다.
