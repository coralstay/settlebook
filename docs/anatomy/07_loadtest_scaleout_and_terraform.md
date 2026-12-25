---
title: 07. k6 실부하 테스트 · 스케일아웃 지표 · 0원 Terraform 인프라
description: 'HikariCP 커넥션 풀 병목 실측(120 RPS), 6단계 스케일아웃 임계치, $0~$10/월 GCP Terraform 인프라 및 프로덕션 전환(Cutover) 게이트 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-25'
---

# 07. k6 실부하 테스트 · 스케일아웃 지표 · 0원 Terraform 인프라

> 정산 API가 초당 몇 요청(Requests Per Second)까지 견디며 어떤 지점에서 스케일아웃·스케일업을 실행해야 하는지 실측한 `k6` 부하 스크립트, 6단계 임계치 매트릭스, 월 실부담 `$10` 상한 Terraform 인프라 및 프로덕션 전환 게이트를 역추적한다.

---

## 실측으로 확인된 1차 병목 (HikariCP 커넥션 풀)

로컬 Docker PostgreSQL 18 + `external-simulator` + `settlebook-api` 실부하 측정에서 1차 병목은 CPU나 JVM 힙 메모리가 아니라 HikariCP 데이터베이스 커넥션 풀 동시성으로 확인되었다.

| 실측 모드 | 설정 | 총 요청 / 실패율 | 피크 RPS | 핵심 지연 시간 | 정합성 / 통계 결과 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `mixed` | HikariCP `pool=10` | `5,250` / `0.00%` | `120 RPS` | 웹훅 p95 `54 ms` | 3자 대사 오차 `0 KRW` |
| `pool=4` 비교 | HikariCP `pool=4` | 동일 부하 | 포화 구간 확인 | 웹훅 p50 `406 ms` (`pool=10`은 `40 ms`) | 커넥션 대기열 10배 증가 확인 |
| `ux_analytics_mixed` | `pool=10`, 60/25/15 혼합 | `1,899` / `0.00%` | `120 RPS` | UX 수집 p95 `9.56 ms`, A/B 리포트 p95 `9.76 ms`, 웹훅 p95 `50.75 ms` | 3자 대사 오차 `0 KRW`, A/A 검정 `p = 0.9774` (`control 57.45%` vs `treatment 57.34%`) |

---

## 6단계 스케일아웃·스케일업 트리거 요약

상세 수식과 근거는 [SLA_SLO_CONTRACT.md](../SLA_SLO_CONTRACT.md)에 기록되어 있다.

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
| 1-3 | [SLA_SLO_CONTRACT.md](../SLA_SLO_CONTRACT.md) | 가용성 SLO, 오류 예산(Error Budget), 실측 커브, 스케일아웃 매트릭스 |

### 2단계: 월 실부담 `$0~$10` 한도 GCP Terraform 인프라와 알람

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [variables.tf](../../infra/terraform/variables.tf) · [cloudrun.tf](../../infra/terraform/cloudrun.tf) | `api_max_instance_request_concurrency = 20`, `erp_base_url` 및 `SETTLEBOOK_ERP_INTERNAL_IAM_AUTH_ENABLED` 주입 |
| 2-2 | [monitoring.tf](../../infra/terraform/monitoring.tf) | Cloud Run 5xx, 지연 p95, 인스턴스 동시성 포화 알람 정책 |
| 2-3 | [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) · [check_cost_guardrails.py](../../infra/terraform/check_cost_guardrails.py) | 오프라인 Terraform 9종 단위 테스트 및 월 실부담 `$10` 상한 비용 가드레일 |

### 3단계: 프로덕션 전환 사전 점검(Cutover Readiness) 및 A/B 워치독 게이트

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [check_prod_cutover_readiness.py](../../scripts/check_prod_cutover_readiness.py) | 깊이 인식 HCL 토크나이저(블록 주석·히어독·중첩 블록·중복 키 탐지), 이메일·HTTPS 웹훅 URL 검증, 전환 체크리스트 6항목 자동 게이트 |
| 3-2 | [test_check_prod_cutover_readiness.py](../../scripts/test_check_prod_cutover_readiness.py) | HCL 우회·로컬호스트 웹훅·비정상 이메일 거부 회귀 테스트 |
| 3-3 | [evaluate_ab_guardrail.py](../../scripts/evaluate_ab_guardrail.py) · [test_evaluate_ab_guardrail.py](../../scripts/test_evaluate_ab_guardrail.py) · [ab-guardrail-watchdog.yml](../../.github/workflows/ab-guardrail-watchdog.yml) | OpenFeature A/B 가드레일 워치독(전환율·분노 클릭·LCP·SRM 회귀 탐지 및 자동 롤백) |
| 3-4 | [generate_tenant_ux_ab_reports.py](../../scripts/generate_tenant_ux_ab_reports.py) · [test_generate_tenant_ux_ab_reports.py](../../scripts/test_generate_tenant_ux_ab_reports.py) · [reports/tenants/README.md](../../reports/tenants/README.md) | 테넌트 ID별 UX·A/B 통합 리포트(JSON·Markdown·CSV·가드레일 판정) 생성 CLI |

---

## 통과 확인 명령

```bash
make gcp-validate
make test-pricing
python3 scripts/check_prod_cutover_readiness.py
make sql-guard
```

- **확인 기준**: Terraform `fmt`/`validate`/`test`/`tflint`/비용 가드레일 PASS, `scripts/` 전체 단위 테스트 PASS, 프로덕션 전환 게이트 `6/6` PASS, `sql-guard` 파괴적 SQL 0건.
- **다음 장**: [08. 적대적 파괴 검증 10선 (의도적 1줄 파괴 반증 실험)](08_adversarial_falsification_experiments.md)
