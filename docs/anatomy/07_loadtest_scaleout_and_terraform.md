---
title: 07. k6 실부하 테스트 · 스케일아웃 지표 · Tier 0/1/2 Terraform 인프라
description: 'HikariCP 커넥션 풀 병목 실측(120~1,000 RPS), Cycle 1 비정상 경로 전후 k6 대조, 6단계 스케일아웃 임계치, Tier 0/1/2 GCP Terraform(16종 테스트·$10 가드) 및 프로덕션 전환 게이트 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2027-01-02'
---

# 07. k6 실부하 테스트 · 스케일아웃 지표 · Tier 0/1/2 Terraform 인프라

> 정산 API가 초당 몇 요청(Requests Per Second)까지 견디며 어떤 지점에서 스케일아웃·스케일업을 실행해야 하는지 실측한 `k6` 부하 스크립트, Cycle 1 비정상 경로 견고화 전후 대조, 6단계 임계치 매트릭스, 비용 기반 양방향 `Tier 0/1/2` Terraform 인프라 및 프로덕션 전환 게이트를 역추적한다.

---

## 실측으로 확인된 1차 병목 및 Cycle 1 비정상 경로 개선 전후 대조

로컬 Docker PostgreSQL 18 + Valkey 8 + `external-simulator` + `settlebook-api` 실부하 측정에서 쓰기 경로의 1차 병목은 HikariCP 데이터베이스 커넥션 풀 동시성 및 `stores` 행 잠금으로 확인되었다. Cycle 1에서 실풀 고갈 `HTTP 503 Retry-After: 2` 일관 변환, `ServerlessInlineOutboxListener` 단일 플러셔 유계 예산, 중앙 Valkey 단일 왕복(`MGET`)·`150 ms` 타임아웃을 적용한 전후 대조는 아래와 같다.

| 실측 모드 | 설정 (`PostgreSQL 18 + Valkey 8`) | 개선 전 (`8ba6d19`) | 개선 후 (Cycle 1) | 핵심 변화 · 정합성 |
| :--- | :--- | :--- | :--- | :--- |
| `flat_ramp` (쓰기 폭주 `200 RPS`) | `pool=4`, `connection-timeout=1,000 ms`, `inline-flush=true` | `HTTP 500` **209건** (`503` 0건), `p95 4,417 ms`, `max 13,691 ms` | `HTTP 500` **0건** (`503` 770건), `2xx` 2,704건, `p95 1,945 ms`, `max 5,809 ms` | 미처리 `500` `-100%`, `p95 -56.0%`, `platformVsLedger = 0 KRW` |
| `l4_valkey_only_read_ramp` (`1,000 req/s`) | `SINGLE_TIER_CENTRAL_VALKEY` (`pool=4`, 로컬 힙 `0B`) | `p50 2.05 ms`, `p95 10.26 ms`, **CB-OPEN 폴백 `22,657`건** | `p50 0.88 ms`, `p95 4.38 ms`, **CB-OPEN 폴백 `0`건** | `p50 -57.1%`, `p95 -57.3%`, 회로 차단기 오발 `0건` |
| `open_financial_coalescing_storm` (`400 req/s`) | 열린 미마감 정산(`no-store`, `InFlightReadCoalescer`) | `p50 2.96 ms`, `p95 11.36 ms`, `p99 74.38 ms` | `p50 1.98 ms`, `p95 3.78 ms`, `p99 11.44 ms` | `p95 -66.7%`, `p99 -84.6%`, 실패 `0.00%` |
| `stampede_invalidation_wave_valkey` (`200 req/s`) | 24회 실시간 무효화 파동 동시 읽기 | `p50 1.99 ms`, `p95 4.61 ms`, `p99 14.57 ms` | `p50 1.32 ms`, `p95 2.66 ms`, `p99 10.72 ms` | 읽기 `6,001/6,001` `200`, `p95 -42.3%` |
| `mixed` / `ux_analytics_mixed` (기준선) | `pool=10`, 피크 `120 RPS` | `5,250`건 / `1,899`건 실패 `0.00%`, 웹훅 `p95 54 ms` | 유지 (3자 대사 오차 `0 KRW`, A/A `p = 0.9774`) | `pool=4` 대비 `pool=10`에서 커넥션 대기열 10배 감소 확인 |

---

## 6단계 스케일아웃·스케일업 트리거 요약

상세 수식과 근거는 [SLA_SLO_CONTRACT.md](../reference/SLA_SLO_CONTRACT.md)에 기록되어 있다.

| 단계 | 관측 지표 (트리거) | 조치 | 비고 |
| :--- | :--- | :--- | :--- |
| 1단계 | Cloud Run 동시 요청 수 `> 16` (상한 `20`의 80%) 또는 API p95 `> 250 ms` 5분 지속 | Cloud Run 인스턴스 `1 -> 2~3`대 확장 | `max_instance_request_concurrency = 20` |
| 2단계 | HikariCP 활성 커넥션 `> 80%` 또는 획득 대기 `> 100 ms` | 인스턴스당 `maximum-pool-size` 조정 및 Cloud SQL `max_connections` 점검 | `인스턴스 수 x 풀 크기 <= max_connections x 0.8` |
| 3단계 | `db-f1-micro` CPU `> 75%` 10분 지속 또는 디스크 IOPS 포화 | Cloud SQL 스케일업 (`db-f1-micro` -> `db-custom-2-7680`) | 유료 전환 별도 승인 필요 |
| 4단계 | 아웃박스 미전송 지연 `> 30초` 또는 적체 `> 500건` | Cloud Pub/Sub 비동기 릴레이 워커 병렬화(`SKIP LOCKED`) | 정산 쓰기 경로와 발송 지연 분리 |
| 5단계 | 월별 원장 파티션 조회 p95 `> 200 ms` | 키셋 페이지네이션 및 월별 파티션 자동 생성(`V9`) 점검 | `OFFSET` 쿼리 전면 금지 |
| 6단계 | UX 텔레메트리 테이블 주간 증가 `> 500만 행` | `ux_telemetry_events` 월별 파티셔닝 및 90일 보존 배치 적용 | 정산 원장 커넥션 풀과 격리 |

---

## 의존성 역추적 순서 (1단계 -> 3단계)

### 1단계: 로컬 재현 환경과 `k6` 계단형 실부하 스크립트

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 1-1 | [docker-compose.yml](../../docker-compose.yml) | PostgreSQL 18 + Valkey 8 + Pub/Sub 에뮬레이터 + 3계층 로컬 구성 |
| 1-2 | [settlement-capacity-ramp.js](../../loadtest/k6/settlement-capacity-ramp.js) | 4종 모드(`webhook_only`, `read_only`, `mixed`, `ux_analytics_mixed`), HMAC-SHA256 서명, 부하 직후 3자 대사 0원 및 A/A 균형 자동 판정 |
| 1-3 | [SLA_SLO_CONTRACT.md](../reference/SLA_SLO_CONTRACT.md) | 가용성 SLO, 오류 예산(Error Budget), 실측 커브, 스케일아웃 매트릭스 |

### 2단계: 비용 기반 양방향 `Tier 0/1/2` GCP Terraform 인프라와 알람

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [variables.tf](../../infra/terraform/variables.tf) · [checks.tf](../../infra/terraform/checks.tf) · [cloudrun.tf](../../infra/terraform/cloudrun.tf) · [cloudsql.tf](../../infra/terraform/cloudsql.tf) · [secrets.tf](../../infra/terraform/secrets.tf) · [network.tf](../../infra/terraform/network.tf) · [valkey.tf](../../infra/terraform/valkey.tf) | `Tier 0($0~$10)/Tier 1(HA)/Tier 2(Enterprise Plus)` 선언적 프리셋, `Tier 2` 포트 `6432` 관리형 커넥션 풀링(`prepareThreshold=0`) + 포트 `5432` Flyway 분리 + 서버 `database_flags` 타임아웃, WAF 활성 시 `INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER` 봉쇄, `api<->simulator` OIDC 신원 토큰 상호 권한, 외부 ERP/OTLP 전용 조건부 Cloud NAT |
| 2-2 | [monitoring.tf](../../infra/terraform/monitoring.tf) · [iam_wif.tf](../../infra/terraform/iam_wif.tf) · [evaluate_capacity_tier.py](../../scripts/infra/evaluate_capacity_tier.py) · [check_deploy_status.py](../../scripts/ops/check_deploy_status.py) | 3대 핵심 지표 알람(계층별 연결 상한 동적 반영), `ci_drift_readonly` Memorystore/PSC 읽기 권한, 비용 예산·히스테리시스 양방향 판정 및 `--capacity-tier`/`--public-url` 라이브 검증 |
| 2-3 | [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) · [check_cost_guardrails.py](../../infra/terraform/check_cost_guardrails.py) · [deploy-cloudrun.yml](../../.github/workflows/deploy-cloudrun.yml) · [ingress.yaml](../../deploy/helm/settlebook-web/templates/ingress.yaml) | 오프라인 Terraform **16종** 단위 테스트(`6432`/`5432` 분리·WAF 인그레스·NAT·OIDC 포함), 상용 전환 후 `demo` 프로필 덮어쓰기·공유 DB 프리뷰 차단, GKE GCE LB `RemoteIpValve` 신뢰 대역·`/sim` 우회 제거·`/api/labs/grpc` 라우팅·Argo CD HPA `ignoreDifferences` |

### 3단계: 프로덕션 전환 사전 점검(Cutover Readiness) 및 A/B 워치독 게이트

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [check_prod_cutover_readiness.py](../../scripts/infra/check_prod_cutover_readiness.py) | 깊이 인식 HCL 토크나이저(블록 주석·히어독·중첩 블록·중복 키 탐지), 이메일·HTTPS 웹훅 URL 검증, 전환 체크리스트 6항목 자동 게이트 |
| 3-2 | [test_check_prod_cutover_readiness.py](../../scripts/infra/test_check_prod_cutover_readiness.py) | HCL 우회·로컬호스트 웹훅·비정상 이메일 거부 회귀 테스트 |
| 3-3 | [evaluate_ab_guardrail.py](../../scripts/ops/evaluate_ab_guardrail.py) · [test_evaluate_ab_guardrail.py](../../scripts/ops/test_evaluate_ab_guardrail.py) · [ab-guardrail-watchdog.yml](../../.github/workflows/ab-guardrail-watchdog.yml) | OpenFeature A/B 가드레일 워치독(전환율·분노 클릭·LCP·SRM 회귀 탐지 및 자동 롤백) |
| 3-4 | [generate_tenant_ux_ab_reports.py](../../scripts/ops/generate_tenant_ux_ab_reports.py) · [test_generate_tenant_ux_ab_reports.py](../../scripts/ops/test_generate_tenant_ux_ab_reports.py) · [reports/tenants/README.md](../../reports/tenants/README.md) | 테넌트 ID별 UX·A/B 통합 리포트(JSON·Markdown·CSV·가드레일 판정) 생성 CLI |

---

## 통과 확인 명령

```bash
make gcp-validate
make test-pricing
python3 scripts/infra/check_prod_cutover_readiness.py
make sql-guard
```

- **확인 기준**: Terraform `fmt`/`validate`/`test`(`16/16`)/`tflint`/비용 가드레일 PASS, `scripts/` 전체 단위 테스트 PASS, 프로덕션 전환 게이트 `6/6` PASS, `sql-guard` 파괴적 SQL 0건.
- **다음 장**: [08. 적대적 파괴 검증 30선 (비정상 경로 반증 및 Cycle 1~3 견고화 실험)](08_adversarial_falsification_experiments.md)
