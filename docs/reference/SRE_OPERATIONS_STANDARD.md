---
title: Settlebook 사이트 신뢰성 공학(SRE) 운영 기준 및 명세서
description: 'Google SRE 정본·Google Cloud Architecture Framework·DORA 지표·doctree 소장 도서를 근거로 Settlebook 서버리스 환경의 4대 황금 신호·SLI/SLO/오류 예산·경보·보존 주기·PITR 재해 복구 훈련·요청 속도 제한·합성 트래픽·운영 전환 기준을 단일 정본으로 명세'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-20'
updated_date: '2027-01-02'
---

# Settlebook 사이트 신뢰성 공학(Site Reliability Engineering) 운영 기준 명세서

<!-- [왜] 서비스 수준 지표(SLI)·목표(SLO)·오류 예산(Error Budget)·다중 소진율(Burn Rate)·보존 주기·재해 복구 훈련(DiRT)·요청 속도 제한(Rate Limiting)·상용 전환(Cutover) 기준이 개별 코드와 런북에 흩어지면 운영 판정이 자의적으로 흔들리므로, 검증된 Google SRE 1차 문헌과 실측 코드를 1:1로 묶은 단일 운영 정본을 확립한다. -->
<!-- [동작] 4대 황금 신호 매핑, SLI/SLO·오류 예산·배포 동결 정책, 6종 경보 및 알림 채널 활성화, 서버리스 데이터 보존·파티션 주기, Cloud SQL 시점 복구(PITR) 훈련·삭제 보호 전환, 토큰 버킷 요청 속도 제한·/sim 관리자 가드, 합성 트래픽·카오스·비용 가드 주기, DORA 4대 지표 및 1차 참고 문헌 표를 명세한다. -->
<!-- [확인] scripts/reports/test_pipeline_and_reports.py 계약 테스트, scripts/reports/generate_ops_report.py --check(sre_slo 집계), scripts/infra/run_cloudsql_restore_drill.py, ~/githubs/bin/source-header lint --strict, ~/githubs/bin/docsync check --strict로 정합성을 검증한다. -->
<!-- [한계] 본 명세는 Cloud Run v2(min_instance_count=0)·단일 존 Cloud SQL db-f1-micro·월 실부담 $10 USD 예산 가드레일 전제 위에서 수립되었으며, 외부 고객사 상용 트래픽 유입 시 제6절의 상용 전환(Cutover) 체크리스트를 선행 완료해야 한다. -->

> 관련 정본: [배포 전략 (카나리·A/B·블루-그린)](../specs/DEPLOYMENT_STRATEGY.md) · [SLA/SLO·용량 한계 계약](SLA_SLO_CONTRACT.md) · [SaaS 납품·KISA·개인정보 규제 준수](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) · [장애 대응 아키텍처 및 런북](../runbooks/incident-response.md) · [CI/CD·주간 리뷰 가이드](../runbooks/cicd-and-code-review.md) · [주간 서비스 운영 기계 리포트](../ops-reports/OPS_REPORT.md) · [2계층 3자 대사 ADR-0004](../adr/0004-two-tier-external-ground-truth-reconciliation.md)

---

## 1. 4대 황금 신호(Four Golden Signals)와 분산 추적 상관관계

Google Site Reliability Engineering (사이트 신뢰성 공학) 도서 제6장([Monitoring Distributed Systems](https://sre.google/sre-book/monitoring-distributed-systems/))은 모든 사용자 대면 분산 시스템이 **지연 시간(Latency)·트래픽(Traffic)·오류(Errors)·포화도(Saturation)** 4대 황금 신호를 우선 계측하도록 규정합니다. Settlebook은 추가 유료 에이전트나 상시 인스턴스 기동 없이 `Google Cloud Monitoring` 무료 한도와 구조화 로그(`ECS` JSON)만으로 4대 신호를 모두 수집합니다([infra/terraform/monitoring.tf](../../infra/terraform/monitoring.tf)).

| 황금 신호 | Settlebook 계측 지표 (원본 소스) | 운영 대시보드·경보 매핑 | 정상·경고·위험 판정선 |
| :--- | :--- | :--- | :--- |
| **지연 시간 (Latency)** | `run.googleapis.com/request_latencies` (`p95`), `k6` `phase:measured` `p95`/`p99` | 대시보드 패널 2 · 경보 `Settlebook Cloud Run High Latency (p95 > 5s)` · 카나리 게이트 `deploy/rollout.json` | 웜 응답 `p95 <= 1,500ms` (목표), 카나리 중단 `> 4,000ms`, 5분 지속 경보 `> 5,000ms`, 단발 콜드 스타트 `<= 25,000ms` |
| **트래픽 (Traffic)** | `run.googleapis.com/request_count` (`service_name`, `response_code_class`), `settlebook.rate_limit.rejected.total` | 대시보드 패널 1 · `ApiRateLimitFilter` `Micrometer` 카운터 | 정상 합성 하트비트 6시간 주기 + `k6` 상한(`VUS <= 10`, `MAX_WRITES <= 40`), 토큰 버킷 거부 급증 시 공격·오설정 조사 |
| **오류 (Errors)** | `run.googleapis.com/request_count{response_code_class="5xx"}`, 로그 메트릭 `settlebook_api_severe_errors` · `settlebook_erp_circuit_breaker_events`, 3자 대사 `status=MISMATCHED` | 대시보드 패널 1·6 · 경보 `5xx Spike`, `API Severe Errors`, `ERP Circuit Breaker OPEN` | 카나리 5xx `> 2.0%` 즉시 중단, 5분 내 5xx `> 5건` `SEV-1`, `ERROR`/DB 포화 `>= 3건` `SEV-1`, 회로 차단기 `OPEN` `>= 1건` `SEV-2`, 정산 대사 차액 `!= 0 KRW` 즉시 조사 |
| **포화도 (Saturation)** | `run.googleapis.com/container/instance_count` · `memory/utilizations`, `cloudsql.googleapis.com/database/cpu/utilization` · `disk/utilization` · `postgresql/num_backends` | 대시보드 패널 3·4·5·6 · 경보 `Cloud SQL High CPU (>80%)`, `Disk (>80%) or Connections (>20/25)` | Cloud Run `max_instance_count <= 2` (`db-f1-micro` 연결 식 `2 * 4 + 2 = 10 <= 25`), DB CPU `<= 80%`, 디스크 `<= 80%`, 활성 연결 `<= 20/25` |

### 1.1 저비율 `OpenTelemetry` W3C 분산 추적 상관관계 (`$0` 로그 연계)
- **설정 정본**: [infra/terraform/variables.tf](../../infra/terraform/variables.tf)의 `otel_tracing_probability` 기본값을 `"0.1"`(10% 샘플링)로 설정하고 [infra/terraform/cloudrun.tf](../../infra/terraform/cloudrun.tf)가 `settlebook-api`와 `external-simulator`에 `OTEL_TRACING_PROBABILITY=0.1`을 주입합니다.
- **비용·성능 보호 경계**: `MANAGEMENT_TRACING_EXPORT_ENABLED="false"`와 `MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED="false"`를 유지해 별도 OTLP 수집기 네트워크 지연(`0ms`)과 추가 과금(`$0/월`)을 원천 차단하면서, `ECS` 구조화 `Cloud Logging` 항목의 `traceId`·`spanId`·`tenantId` 필드로 웹 요청→비동기 아웃박스→외부 회계 시뮬레이터 호출 경로를 10% 표본에서 종단 상관 추적합니다(`cloudtrace.googleapis.com` 및 `roles/cloudtrace.agent` 권한은 사전 프로비저닝 완료).

---

## 2. 서비스 수준 지표(SLI) · 목표(SLO) · 오류 예산(Error Budget) · 배포 동결 정책

Google SRE 도서 제3장([Embracing Risk](https://sre.google/sre-book/embracing-risk/))·제4장([Service Level Objectives](https://sre.google/sre-book/service-level-objectives/))과 워크북 제2장([Implementing SLOs](https://sre.google/workbook/implementing-slos/))·부록 B([Example Error Budget Policy](https://sre.google/workbook/error-budget-policy/))에 따라 **"100% 가용성은 잘못된 목표"** 원칙을 채택합니다. 대신 사용자 체감과 회계 무결성을 반영하는 4개 핵심 서비스 수준 목표와 정량 오류 예산을 운영합니다.

### 2.1 Settlebook 서비스 수준 지표(SLI) 및 목표(SLO) 정본 표

| 영역 | 서비스 수준 지표 (SLI · 측정식) | 목표 (SLO) | 30일 오류 예산 (Error Budget) | 측정 원천 (자동화 경로) |
| :--- | :--- | :---: | :---: | :--- |
| **1. 업무 가용성 (Availability)** | 30일 이동 창 내 `synthetic-traffic.yml` 완료 실행 중 성공(`success`) 비율 (`cancelled`/`skipped` 제외) + 라이브 프로브 4종 정상 비율 | **`99.5%`** | **`0.5%`** *(월 약 `216분` 허용 다운타임, 월 120회 정기 하트비트 중 최대 0.6회 → 실질 1회 실패 시 잔여 예산 경고)* | [`scripts/reports/generate_ops_report.py`](../../scripts/reports/generate_ops_report.py) (`docs/ops-reports/raw/sre-slo.json`) · [`weekly-ops-report.yml`](../../.github/workflows/weekly-ops-report.yml) |
| **2. 웜 응답 지연 (Warm Latency)** | 콜드 스타트 워밍업 이후(`phase:measured`) API·프록시 읽기/쓰기 요청의 `p95`·`p99` 응답 시간 | **`p95 <= 1,500ms`** · **`p99 <= 4,000ms`** | 30일 측정 창 중 `p95 > 4,000ms` 초과 구간 `< 0.5%` | `Cloud Monitoring` `request_latencies` · `k6` `cloudrun-mixed-traffic-profile.js` · `deploy/rollout.json` |
| **3. 서버리스 콜드 스타트 (Cold Start)** | `min_instance_count=0` 유휴 복귀 후 `settlebook-web → settlebook-api → Cloud SQL` 첫 `/v3/api-docs` 응답 완료 시간 | **`<= 25,000ms`** *(단일 컨테이너 기동 중앙값 `11.01s`, Java 25 AOT Cache)* | 1회 콜드 스타트 `> 30,000ms` 시 스타트업 프로브·AOT 캐시 회귀 조사 | `scripts/ops/run_synthetic_traffic.py` (`warmup`) · `GUIDE.md` AOT 실측표 |
| **4. 회계·정산 무결성 (Financial Integrity)** | 1계층·2계층 3자 대사 결과 `status == MATCHED` 및 `discrepancyKrw == 0` 비율 (5분 인플라이트 유예 제외) | **`100.0%`** *(데이터 손실 허용치 `0`)* | **오류 예산 `0 KRW`** (불일치 `1원` 이상 또는 고아 전표 1건 이상 즉시 `SEV-2`/`SEV-1` 조사) | `POST /api/v1/reconciliations/run` · `POST /api/v1/reconciliations/verify-external` · `Flyway V5` 불변 트리거 |

### 2.2 Google SRE 다중 창 다중 소진율(Multi-Window, Multi-Burn-Rate) 경보 기준
Google SRE 워크북 제5장([Alerting on SLOs](https://sre.google/workbook/alerting-on-slos/))이 도출한 30일 오류 예산 소진율(Burn Rate) 공식을 Settlebook의 `99.5%` SLO(오류 예산 `0.5%`)에 대입한 기준표입니다. 단기 창(Short Window)을 장기 창(Long Window)의 `1/12`로 함께 확인해 장애 해소 후 경보 꼬리(Reset Time)와 거짓 경보를 줄입니다.

| 경보 등급 | 30일 예산 소진 비율 | 소진율 (Burn Rate) | 장기 창 (Long) / 단기 창 (Short) | `99.5%` SLO 환산 실효 오류율 | Settlebook 대응 경로 |
| :--- | :---: | :---: | :---: | :---: | :--- |
| **긴급 호출 (`SEV-1` Page)** | `2%` | **`14.4x`** *(2일 내 예산 전량 소진 속도)* | `1시간` / `5분` | `>= 7.2%` | 즉시 `rollout-control.yml` `action=rollback` (10~20초 복구) + Cloud Monitoring `5xx Spike` / `API Severe Errors` |
| **긴급 호출 (`SEV-2` Page)** | `5%` | **`6.0x`** *(5일 내 예산 전량 소진 속도)* | `6시간` / `30분` | `>= 3.0%` | `canary-watchdog.yml`(30분 주기) 자동 롤백 + `synthetic-traffic.yml` 6시간 하트비트 `SEV-2` 자동 이슈 |
| **티켓 기록 (`SEV-3` Ticket)** | `10%` | **`1.0x`** *(30일 내 예산 전량 소진 속도)* | `3일` / `6시간` | `>= 0.5%` | `weekly-ops-report.yml` `sre_slo` 집계(`WARN`/`FAIL`) + 영업일 내 원인 분석 및 회귀 보수 |

### 2.3 오류 예산 기반 배포 동결 정책 (Deployment Freeze Policy)
[`scripts/reports/generate_ops_report.py`](../../scripts/reports/generate_ops_report.py)의 `evaluate_sre_slo()`가 매주 자동 판정해 `docs/ops-reports/raw/sre-slo.json`과 `OPS_REPORT.md`에 `SHA-256` 해시와 함께 기록합니다.

| 30일 오류 예산 소진율 (`100% - remaining`) | 판정 상태 (`deployment_policy`) | 허용되는 배포·변경 범위 | 필수 후속 조치 |
| :---: | :---: | :--- | :--- |
| **`< 50%`** *(잔량 `> 50%`)* | **`NORMAL`** (`PASS`) | 정상 기능 배포 (`dev` 프리뷰 · `canary` `1%→5%→25%→50%` · `blue-green` 모두 허용) | 일상 6시간 하트비트 및 주간 운영 리포트 추적 유지 |
| **`50% ~ < 80%`** *(잔량 `20% ~ 50%`)* | **`CANARY_ONLY`** (`WARN`) | `blue-green` 일괄 전환 금지, **`canary` 단계 배포(`1%` 시작)만 허용** | 최근 실패 Run의 근본 원인 분석 및 회귀 테스트 추가 |
| **`>= 80%`** *(잔량 `<= 20%`)* | **`FREEZE`** (`FAIL`) | **신규 기능 배포 전면 동결** — `SEV-1`/`SEV-2` 장애 핫픽스·보안 패치·신뢰성 개선 변경만 예외 허용 | Google SRE 부록 B 기준 비난 없는 사후 회고(Post-Mortem) 완료 및 30일 예산 잔량 `> 20%` 회복 후 동결 해제 |
| **표본 `0건`** | **`INSUFFICIENT_SAMPLES`** (`WARN`) | 초기 기동 구간 (6시간 하트비트 누적 대기) | `synthetic-traffic.yml` 수동 `heartbeat` 실행으로 초기 표본 적재 |

### 2.4 Google SRE 실제 사례 적용 매핑 (검증된 1차 사례)
- **Evernote 사례 ([SLO Engineering Case Studies](https://sre.google/workbook/slo-engineering-case-studies/))**: Google Cloud 전환 과정에서 단순 인프라 CPU 지표 대신 사용자 여정(동기화·검색·로그인) 기반 SLI/SLO와 오류 예산을 합의한 원칙을 반영해, Settlebook 역시 인프라 지표 외에 **배달 웹훅→불변 원장→외부 전표→3자 대사 `MATCHED` 종단 업무 트랜잭션(`synthetic-traffic.yml`)**을 가용성 SLI의 정본으로 삼습니다.
- **The Home Depot 사례 ([SLO Engineering Case Studies](https://sre.google/workbook/slo-engineering-case-studies/))**: 제품·개발·운영 조직이 공유하는 단일 오류 예산 정책으로 배포 속도와 신뢰성 갈등을 해소한 구조를 반영해, `docs/ops-reports/OPS_REPORT.md`에 기계 산출 `NORMAL / CANARY_ONLY / FREEZE` 정책을 주간 정본으로 봉인합니다.
- **Pokémon GO 사례 ([Bringing Pokémon GO to life on Google Cloud](https://cloud.google.com/blog/products/gcp/bringing-pokemon-go-to-life-on-google-cloud))**: 예측 트래픽의 최대 50배 스파이크 상황에서 데이터베이스·네트워크 병목이 선행 포화되는 교훈을 반영해, Settlebook은 `db-f1-micro` 연결 상한(25개)을 넘지 않도록 Cloud Run `max_instance_count <= 2`(Precondition 강제)와 애플리케이션 3등급 토큰 버킷 `HTTP 429` 부하 차단(Load Shedding)을 이중 결합합니다.
- **Google DiRT (Disaster Recovery Testing) 사례 ([Postmortem Culture](https://sre.google/workbook/postmortem-culture/) · [Testing for Reliability](https://sre.google/sre-book/testing-reliability/))**: 백업·장애 절차를 문서로만 두지 않고 정기적으로 실제 복구 훈련을 수행하는 DiRT 원칙에 따라 `chaos-drill`(회계 503 장애·회로 차단기·재전송)과 `scripts/infra/run_cloudsql_restore_drill.py --execute-clone`(Cloud SQL PITR 임시 복제·검증·즉시 삭제)을 코드화했습니다.

---

## 3. 경보 정책 · 심각도 매트릭스 · 알림 채널 즉시 활성화 절차

### 3.1 탐지 계층 2중 구조 (`Google Cloud Monitoring` + `GitHub Actions` 권한 분리 이슈/웹훅)
1. **실시간 클라우드 계층 ([infra/terraform/monitoring.tf](../../infra/terraform/monitoring.tf))**: Cloud Run `5xx Spike` (`SEV-1`), Cloud Run `p95 > 5s` (`SEV-2`), Cloud SQL `CPU > 80%` (`SEV-2`), Cloud SQL `Disk > 80% or Connections > 20/25` (`SEV-1`), 로그 메트릭 `ERP Circuit Breaker OPEN` (`SEV-2`), `API Severe Errors >= 3 in 5m` (`SEV-1`) — 총 6종 경보 + 6패널 운영 대시보드(`$0/월`).
2. **제어면·합성 검증 계층 ([scripts/ops/report_workflow_incident.py](../../scripts/ops/report_workflow_incident.py))**: `drift-check.yml`, `canary-watchdog.yml`, `synthetic-traffic.yml` 3종 워크플로가 하류 전용 `notify-incident` 잡(`id-token` 미부여, `issues: write` 전용)에서 중복 방지 마커(`<!-- incident-key:<key> -->`)로 GitHub Issue 자동 생성·코멘트·`[AUTO-RECOVERED]` 복구 기록을 수행합니다.

### 3.2 개인 이메일 · Slack/Discord 웹훅 즉시 활성화 절차 (운영자 시크릿 입력 시)
코드·Terraform·워크플로의 바인딩 경로는 모두 사전 구현되어 있으며, 운영자가 본인 수신처를 등록하면 즉시 경보가 전달됩니다.

| 채널 대상 | GitHub 저장소 시크릿 이름 | 추가 실행 절차 | 수신되는 경보 범위 |
| :--- | :--- | :--- | :--- |
| **GitHub Actions 외부 웹훅 (Slack/Discord)** | `ALERT_WEBHOOK_URL` (`https://...`) | 시크릿 등록 즉시 적용 (Terraform 재적용 불필요) | `drift-check.yml`, `canary-watchdog.yml`, `synthetic-traffic.yml` 실패 및 `[AUTO-RECOVERED]` |
| **Google Cloud Monitoring · Billing 이메일** | `GCP_ALERT_EMAIL` (`user@domain`) | 시크릿 등록 후 `terraform apply -var="alert_email=..."` 1회 실행 | Cloud Monitoring 경보 6종 + `google_billing_budget` (`50%`·`80%`·`100%`) |
| **Google Cloud Monitoring 웹훅** | `GCP_ALERT_WEBHOOK_URL` (`https://...`) | 시크릿 등록 후 `terraform apply -var="alert_webhook_url=..."` 1회 실행 | Cloud Monitoring 경보 6종 (`webhook_tokenauth` 채널) |

> 참고: `drift-check.yml`은 `secrets.GCP_ALERT_EMAIL`과 `secrets.GCP_ALERT_WEBHOOK_URL`을 `TF_VAR_*`로 자동 전달하므로, 시크릿 등록과 `terraform apply`를 함께 맞추면 일간 드리프트 검사도 `PLAN_RC: 0`을 유지합니다.

---

## 4. 서버리스 데이터 보존(Retention) 및 월별 파티션 수명주기 기준

### 4.1 왜 필요한가 (Why)
Cloud Run 서버리스 프로필(`application-serverless.yaml`)은 스케일-투-제로(`min_instance_count=0`)를 위해 인프로세스 스프링 스케줄러(`SETTLEBOOK_SCHEDULING_ENABLED=false`)를 비활성화합니다. 따라서 `MaintenanceRetentionWorker`의 `@Scheduled(cron = "0 15 3 * * *")`가 자동 실행되지 않으며, 이를 방치하면 6시간 주기 합성 트래픽과 로그인 세션이 쌓여 `Cloud SQL db-f1-micro`의 `20 GB` 디스크와 인덱스가 장기 팽창합니다.

### 4.2 보존 기준 및 자동 실행 명세 (How)
- **관리자 API 엔드포인트**: `POST /api/v1/admin/maintenance/retention` ([MaintenanceController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java))
  - 권한 및 테넌트 격리: `@PreAuthorize("hasAnyRole('SUPER_ADMIN', 'TENANT_ADMIN')")`, 응답 헤더 `Cache-Control: no-store, private`. `TENANT_ADMIN` 호출 시 본인 테넌트의 만료 토큰·발행 완료 아웃박스만 정리하며, 전역 정리는 `SUPER_ADMIN`으로 제한합니다.
  - 반환 계약 (`RetentionPurgeSummary`): `purgedExpiredRefreshTokens`, `purgedPublishedOutboxEvents`, `missingUpcomingPartitions`, `stepErrors`, `executedAt`.
- **보존·점검 규칙 ([MaintenanceRetentionWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/application/MaintenanceRetentionWorker.java))**:

| 대상 테이블 / 항목 | 보존·점검 기준 | 배치 상한 (1회 실행) | 불변성·안전 경계 |
| :--- | :---: | :---: | :--- |
| `refresh_tokens` (만료·폐기 토큰) | **`30일`** 경과 시 삭제 | `1,000행 x 최대 10배치` | 활성 유효 토큰 보존 (`idx_refresh_tokens_tenant_expiry`로 테넌트 단위 격리 정리) |
| `outbox_events` (`status = 'PUBLISHED'`) | **`14일`** 경과 시 테넌트별 삭제 | `1,000행 x 최대 10배치 / 테넌트` | `PENDING`/`DEAD_LETTER` 미전송 행 보존, `FOR UPDATE SKIP LOCKED` 멱등 |
| 월별 `RANGE` 파티션 (`raw_delivery_events`, `ledger_entries`, `ledger_lines`) | 현재 월 기준 **향후 `3개월`** 존재 확인 및 자동 보장 | 누락 감지 시 `V9` `ensure_upcoming_monthly_partitions()` 자동 생성 | `SECURITY DEFINER` + 날짜(`2020~2100`)·개월 수(`1~24`) 상한 검증, 실패 시 `SEV-2` 경보 |
| 복식부기 원장 및 감사 스냅샷 (`ledger_entries`, `ledger_lines`, `tenant_settlement_rules`, `reconciliation_runs`, `voucher_ledger_links`) | **영구 보존 (삭제 금지)** | 삭제 대상 제외 | `Flyway V5`·`V8` `BEFORE UPDATE OR DELETE` 트리거 및 `settlebook_app` `UPDATE`/`DELETE` 회수로 물리 변경 원천 차단 |

- **서버리스 자동화 스케줄**: [`.github/workflows/synthetic-traffic.yml`](../../.github/workflows/synthetic-traffic.yml)이 **매주 일요일 03:30 KST (`cron: "30 18 * * 6"` UTC)**에 `retention-maintenance` 모드를 실행해 `POST /api/v1/admin/maintenance/retention`을 호출하고, `stepErrors`나 `missingUpcomingPartitions`가 1건이라도 존재하면 실패 종료(`exit 1`)와 `SEV-2` 인시던트 이슈를 자동 발행합니다(`Cloud Scheduler` 미사용, `$0`).

---

## 5. 재해 복구 훈련(DiRT) · `Cloud SQL` 시점 복구(PITR) · `deletion_protection` 전환 기준

### 5.1 백업·시점 복구 설정 정본 ([infra/terraform/cloudsql.tf](../../infra/terraform/cloudsql.tf))
- **엔진·격리**: `Cloud SQL PostgreSQL 18` (`settlebook-pg-9623ed`), `PRIVATE_ONLY`(`ipv4_enabled = false`), `ENCRYPTED_ONLY` TLS 강제.
- **시점 복구 (Point-in-Time Recovery)**: Google Cloud 공식 문서([Point-in-time recovery for PostgreSQL](https://cloud.google.com/sql/docs/postgres/backup-recovery/pitr)) 기준 자동 일일 백업(`03:00 UTC` = `12:00 KST`, `retained_backups = 7`) + `point_in_time_recovery_enabled = true` + `transaction_log_retention_days = 7`.

### 5.2 분기별 실제 PITR 임시 복제·검증·강제 삭제 훈련 (Google DiRT)
- **실행 도구**: [`scripts/infra/run_cloudsql_restore_drill.py`](../../scripts/infra/run_cloudsql_restore_drill.py)
  - 감사 모드 (기본, 비용 `$0`): `python3 scripts/infra/run_cloudsql_restore_drill.py` — `RUNNABLE`, `POSTGRES_18`, `PRIVATE_ONLY`, `ENCRYPTED_ONLY`, 7일 PITR, 최근 48시간 이내 `SUCCESSFUL` 백업 존재 확인.
  - 실제 복구 훈련 모드 (분기 1회 또는 스키마 대규모 변경 전): `python3 scripts/infra/run_cloudsql_restore_drill.py --execute-clone`
    1. 임시 인스턴스 `settlebook-pitr-drill-<YYYYMMDDHHMMSS>`를 `gcloud sql instances clone`으로 생성하고 실측 소요 시간(`clone_elapsed_seconds` = 실제 DB 복구 목표 시간 `RTO`)을 기록합니다.
    2. 복제본이 `RUNNABLE`, `POSTGRES_18`, `ipv4Enabled=false`, `sslMode=ENCRYPTED_ONLY`, 비공개 VPC IP 보유를 모두 만족하는지 검증합니다.
    3. **`finally` 블록에서 성공·실패 여부와 무관하게 `gcloud sql instances delete --quiet`을 무조건 실행**해 임시 인스턴스를 즉시 제거하고, 훈련 직후 `python3 scripts/ops/check_deploy_status.py`로 고아 과금 자원 누수 `$0.00 USD/월`을 재확인합니다.
- **복원 후 도메인 정합 필수 단계**: 실제 장애로 데이터베이스를 과거 시점으로 복원한 경우에는 반드시 `POST /api/v1/reconciliations/verify-external`을 실행해 복원 시점 이후 외부 회계 시스템에 이미 발행된 고아 전표(`R2`)와 누락 주문(`R1`)을 대조합니다([ADR-0004](../adr/0004-two-tier-external-ground-truth-reconciliation.md)).

### 5.3 `db_deletion_protection` 상용 전환 및 철거 표준 절차
현재 Terraform 변수 `db_deletion_protection`([infra/terraform/variables.tf](../../infra/terraform/variables.tf))은 포트폴리오·훈련 환경에서 월 `$10` 예산 초과 시 즉각 철거(Teardown)가 가능하도록 기본값 `false`로 매개변수화되어 있습니다.

| 단계 | 적용 명령 / 절차 | 검증 기준 |
| :--- | :--- | :--- |
| **상용 고객사 오픈 시 활성화 (`true`)** | `terraform apply -var="db_deletion_protection=true" ...` (및 `drift-check.yml` / `.tfvars` 동기화) | `gcloud sql instances describe` `settings.deletionProtectionEnabled: true` + `drift-check.yml` `PLAN_RC: 0` |
| **계획된 영구 철거(Teardown) 시 해제** | 1단계: 최종 백업 확인 → 2단계: `terraform apply -var="db_deletion_protection=false"`로 보호 해제 → 3단계: `terraform destroy` | 우발적 단일 `terraform destroy` 명령으로 실데이터가 삭제되는 사고 원천 차단 |

---

## 6. 과부하 보호 · 요청 속도 제한(`HTTP 429`) · `/sim/*` 관리자 가드 · 상용 전환 기준

Google SRE 도서 제21장([Handling Overload](https://sre.google/sre-book/handling-overload/))과 `System Design Interview`·`HTTP 완벽 가이드`의 부하 차단(Load Shedding) 원칙에 따라, 외부 유료 Redis나 월 `$18+` 상시 로드밸런서 없이 애플리케이션과 게이트웨이 경계에서 다층 방어를 적용합니다.

### 6.1 3등급 토큰 버킷 요청 속도 제한 ([ApiRateLimitFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java))
- **구현 원리**: 순수 `JDK` 정수 나노초 토큰 버킷(`ConcurrentHashMap`, 외부 의존성 0건), `server.forward-headers-strategy: framework`로 프록시 전달 클라이언트 IP 기준 격리, `maxTrackedClients = 10,000` 상한 및 10분 경과 미사용 버킷 정리로 메모리 고갈(OOM) 차단.
- **표준 응답 계약**: 모든 평가 응답에 `X-RateLimit-Limit`, `X-RateLimit-Remaining` 헤더를 포함하고, 초과 시 `RFC 9457` `application/problem+json` `HTTP 429 Too Many Requests` + `Retry-After` 헤더를 반환하며 `settlebook.rate_limit.rejected.total{tier=...}` `Micrometer` 카운터를 증가시킵니다.

| 등급 (`tier`) | 적용 경로 | 분당 재충전 한도 (`RPM`) | 순간 버스트 (`Burst`) | 설계 근거 (실측 정렬) |
| :--- | :--- | :---: | :---: | :--- |
| **`auth`** | `/api/v1/auth/login`, `/api/v1/auth/refresh` | `30 / min` | `10` | 비밀번호 무차별 대입(Brute-Force) 및 토큰 갱신 남용 즉시 차단 (`11번째` 연속 시도부터 `HTTP 429`) |
| **`webhook`** | `/webhooks/**` | `600 / min` | `120` | `HMAC-SHA256` 서명 검증과 결합해 배달 플랫폼 버스트(`k6-webhook-bounded`)는 수용하고 플러딩은 차단 |
| **`api`** | `/api/**`, `/v3/api-docs/**`, `/swagger-ui/**` | `1,200 / min` | `200` | `k6-cloudrun-mixed` 실측(`~790 req/min`)과 정상 대시보드 다중 조회를 여유 수용하면서 스크래핑·과부하 차단 |
| **우회 (`bypass`)** | `/actuator/**` | 무제한 | 무제한 | Cloud Run 스타트업·라이브니스 프로브가 속도 제한으로 오판·재시작되는 자기 장애 방지 |

### 6.2 게이트웨이 `/sim/*` 쓰기 관리자 인증 가드 ([frontend/src/proxy.ts](../../frontend/src/proxy.ts))
- **적용 변수**: `SIM_MUTATION_REQUIRE_AUTH=true` ([infra/terraform/cloudrun.tf](../../infra/terraform/cloudrun.tf) 및 [deploy/helm/settlebook-web/values.yaml](../../deploy/helm/settlebook-web/values.yaml) 기본 활성화).
- **동작 규칙**: `settlebook-web` 게이트웨이가 `/sim/*` 경로의 변경 요청(`POST`, `PUT`, `PATCH`, `DELETE` — 예: `PUT /sim/chaos`, `DELETE /sim/chaos`, `POST /sim/delivery/dispatch`)을 수신하면 내부 `INTERNAL_API_URL/api/v1/capabilities`로 `Authorization: Bearer <token>`을 검증합니다.
  - 토큰 누락·만료·위조: `HTTP 401 Unauthorized` (`application/problem+json`)
  - 일반 조회 역할(`FINANCE_VIEWER` 등): `HTTP 403 Forbidden` (`application/problem+json`)
  - 허용 역할(`TENANT_ADMIN`, `SUPER_ADMIN`): 내부 `external-simulator`로 전달
  - 읽기 전용 프로브(`GET /sim/chaos`): 기존 카나리·블루-그린·운영 프로브 호환을 위해 공개 읽기 유지

### 6.3 데모(`serverless,demo`) → 상용 고객사(`prod`) 전환(Cutover) 체크리스트
실제 외부 가맹점 고객과 과금 트래픽을 수용할 때는 아래 7항목을 모두 전환한 뒤 오픈합니다.

1. **프로필 및 인증 키 강제 전환**: Terraform 변수 `enable_demo_profile = false` 적용(`SPRING_PROFILES_ACTIVE=serverless`, 데모 시드 `CHICKEN_KING` 및 데모 로그인 비활성화, `/sim/*`·`/swagger-ui` 외부 라우트 비활성화). 비데모 `serverless` 프로파일은 영구 `RS256` 개인키 누락 시 `JwtKeyConfig`에서 즉시 기동 실패합니다.
2. **고가용성·삭제 보호·내부 호출 격리**: `Cloud SQL` `availability_type = "REGIONAL"`(멀티 존) + 상위 머신 티어 + `db_deletion_protection = true` + `cloud_run_deletion_protection = true` + `restrict_internal_run_invoker = true` + `enable_otlp_export = true`.
3. **콜드 스타트 제거**: Google Cloud Run 문서([Configure minimum instances](https://cloud.google.com/run/docs/configuring/min-instances)) 기준 `settlebook-api`·`settlebook-web` `min_instance_count >= 1` 전환 및 예산 상한 상향 조정.
4. **자체 도메인·엣지 WAF**: 전용 도메인 연결 + `Cloud Armor` 또는 글로벌 엣지 WAF의 분산 IP 속도 제한과 `ApiRateLimitFilter` 다층 결합.
5. **무중단 키 회전 · 암호화 · SLA 계약 체결**: `JwtKeyConfig` 다중 `JWKS kid`(`previousPublicKeyPem` + `/.well-known/jwks.json`) 및 `WebhookSecretCipher` `AES-256-GCM` 마스터 키 회전 설정, [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](SLA_SLO_CONTRACT.md) 기준 Tier 1/2 목표 티어 실부하 검증 완료.
6. **알림 채널 필수 바인딩**: `GCP_ALERT_EMAIL`, `GCP_ALERT_WEBHOOK_URL`, `ALERT_WEBHOOK_URL` 3종 모두 실제 온콜 채널로 연결 및 테스트 경보 수신 확인.
7. **실제 외부 회계·배달 플랫폼 연동**: `external-simulator` 대신 상용 배달 플랫폼·회계 시스템 엔드포인트 및 `Cloud Pub/Sub` 전용 비동기 워커 분리 활성화.

---

## 7. 합성 트래픽 · `k6` 부하 · 카오스 훈련 · 비용 가드 운영 주기

| 활동 | 주기 · 트리거 | 실행 경로 | 통과 판정 기준 (Verify) | 비용·자원 경계 |
| :--- | :--- | :--- | :--- | :--- |
| **합성 업무 하트비트 (`heartbeat`)** | 매 6시간 (`15 1,7,13,19 * * *` UTC, 일 4회) | `synthetic-traffic.yml` | 워밍업 + 배민·중복·쿠팡(시뮬레이터)·역분개 + 키셋 조회 + 대사 `MATCHED` (`0 KRW`) | 회당 주문 3건, `$0` (`Cloud Scheduler` 미사용) |
| **서버리스 보존·파티션 정비 (`retention-maintenance`)** | 매주 일요일 03:30 KST (`30 18 * * 6` UTC) | `synthetic-traffic.yml` | `POST /api/v1/admin/maintenance/retention` `200 OK`, `stepErrors=[]`, `missingUpcomingPartitions=[]` | 배치 상한 `10,000행/실행` |
| **카나리·그린 표본 충전 (`canary-fill`)** | 매 `prod` 카나리·블루-그린 배포 시 | `synthetic-traffic.yml` (수동) | `canary---` 실행 시 `stable---` 대조군 자동 선예열(`prewarm_baseline: true`) 후 `>= 15` 표본 충족(기본 읽기 `200건`으로 콜드 스타트 표본 비중 `<2%` 희석), 오류율 `<= 2%`, `p95 <= 4,000ms`, 대사 `MATCHED` | `read <= 200`, `write <= 10`, SSRF 화이트리스트 |
| **Cloud Run 혼합 부하 (`k6-cloudrun-mixed`)** | 월 1회 또는 성능·쿼리 변경 PR 머지 후 | `synthetic-traffic.yml` (수동, `k6 v2.4.0`) | 실패율 `0%`, `read_spike p95 < 1,500ms`, `bounded_writes p95 < 2,500ms`, `teardown MATCHED` | `VUS <= 8`, `MAX_WRITES <= 12`, 이그레스 `< 10 MB` |
| **회계 503 장애 훈련 (`chaos-drill`)** | 월 1회 Game Day | `synthetic-traffic.yml` (`confirm_chaos_drill=true`) | 503 주입 → 차단기 `OPEN` 로그 발화 → `finally` 강제 원복 → `replay-failed` → 최종 `MATCHED` | 예외 시에도 `DELETE /sim/chaos` 강제 원복 |
| **Cloud SQL PITR 복구 훈련 (DiRT)** | 분기 1회 또는 대규모 마이그레이션 전 | `scripts/infra/run_cloudsql_restore_drill.py --execute-clone` | 임시 복제본 `RUNNABLE`/`PRIVATE_ONLY`/`ENCRYPTED_ONLY` + `finally` 삭제 완료 + 고아 자원 `$0.00` *(2026-12-20 실측: 복원 `485.8초`, 삭제 `136.6초`)* | 임시 복제 수 분 실행(약 `$0.01` 미만) 후 즉시 소멸 |
| **인프라 드리프트 · 고아 과금 감사** | 매일 09:30 KST (`30 0 * * *` UTC) | `drift-check.yml` + `scripts/ops/check_deploy_status.py` | `PLAN_RC: 0`, `AUDIT_RC: 0`, 고아 과금 자원 누수 `$0.00 USD/월` | 읽기 전용 (`notify-only`, 자동 적용 금지) |
| **주간 운영·SLI/SLO 리포트** | 매주 월요일 09:15 KST (`15 0 * * 1` UTC) | `weekly-ops-report.yml` (`generate_ops_report.py`) | 프로브·단가(`<= $10` 실부담)·공급망·활동·`sre_slo` 5종 `SHA-256` 봉인 및 `--check` 통과 | 미병합 주간 PR 누적 경고 |

---

## 8. `DORA` 4대 지표 매핑 및 검증된 1차 참고 문헌

### 8.1 Google Cloud `DORA` 4대 핵심 지표 ([DORA Four Keys](https://dora.dev/guides/dora-metrics-four-keys/))

| DORA 지표 | Settlebook 측정 방법 (실제 원천) | 운영 목표 (Elite / High 기준 정렬) |
| :--- | :--- | :--- |
| **배포 빈도 (Deployment Frequency)** | `deploy-cloudrun.yml` (`prod` 성공 실행) + `main` Squash 병합 주간 빈도 (`ops-activity.json`) | 온디맨드 수시 배포 가능 (`main` 항시 배포 가능 상태 유지) |
| **변경 리드 타임 (Lead Time for Changes)** | 단기 브랜치 최초 커밋 → `main` Squash 병합 → `deploy-cloudrun.yml` `prod` 승격 소요 시간 | 소규모 배치 기준 `< 1일` (단기 브랜치 수명 1~2일 이하) |
| **변경 실패율 (Change Failure Rate)** | `prod` 배포 중 `rollout-control.yml` `rollback`·`abort-green` 또는 `canary-watchdog.yml` 자동 롤백 비율 | **`< 5%`** (9계층 테스트·Trivy·SLSA·15건 합성 프로브 사전 차단) |
| **실패 배포 복구 시간 (Failed Deployment Recovery Time)** | 장애 탐지 → `rollout-control.yml` `action=rollback`(`prev-stable=100%`) 또는 `PITR` 복원 완료 시간 | 리비전 장애 **`10~20초`** (`SEV-1 RTO <= 15분`), DB 시점 복구 **`< 15분`** *(2026-12-20 라이브 실측 **`485.8초` = `8분 5.8초`**)* |

### 8.2 1차 참고 문헌 — `doctree` 로컬 도서 서고 및 실시간 검증 공식 문헌

#### A. 로컬 `doctree` 서고 참고 도서 (`~/githubs/freeride/`)
본 명세의 관측성·과부하 차단·데이터베이스 복구·성능 검증 기준은 로컬 `doctree` 서고에 보유한 아래 기술 도서의 핵심 원리를 대조해 수립했습니다.

| 도서 · 영역 (`doctree` 소장 경로) | Settlebook SRE 명세 적용 영역 |
| :--- | :--- |
| **Building Secure and Reliable Systems** *(Google / O'Reilly, `cloud-devops/contents/Building-Secuire-And-Reliable-System`)* | 최소 권한 3계정 WIF 분리, 권한 분리 알림 잡, 안전한 롤백·장애 격리·DiRT 복구 검증 설계 |
| **데브옵스 엔지니어를 위한 실전 관찰 가능성 엔지니어링 (Observability Engineering)** *(`cloud-devops/contents/데브옵스-엔지니어를-위한-실전-관찰-가능성-엔지니어링`)* | 구조화 `ECS` 로그 + `OpenTelemetry` W3C `traceId`/`tenantId` 상관관계 및 저비율 샘플링 |
| **프로메테우스 오픈소스 모니터링 시스템 (Prometheus: Up & Running)** *(`cloud-devops/contents/프로메테우스-오픈소스-모니터링-시스템`)* | 4대 황금 신호 계측, 히스토그램 `p95` 지연 집계, `Micrometer` 거부·대사·회로 차단기 카운터 설계 |
| **이펙티브 데브옵스 2nd · Cloud-Native · AWS 비용 최적화** *(`cloud-devops/contents/`)* | 비난 없는 사후 회고(Blameless Post-Mortem), `FinOps` 단위 원가·스케일-투-제로 예산 가드레일 |
| **데이터 중심 애플리케이션 설계 (Designing Data-Intensive Applications)** *(`software-architecture/contents/데이터-중심-어플리케이션-설계`)* | 트랜잭션 아웃박스, 멱등성 키, 불변 원장·파티션 보존, 외부 정본 2계층 대사 일관성 |
| **System Design Interview · Design Patterns for Cloud Native Applications** *(`software-architecture/contents/`)* | 3등급 토큰 버킷 요청 속도 제한(Rate Limiting), 회로 차단기(`Resilience4j`), 격벽(Bulkhead) 패턴 |
| **HTTP 완벽 가이드 · Apache JMeter 성능 테스트** *(`software-architecture/contents/`)* | `HTTP 429 Too Many Requests` + `Retry-After` + `HTTP 503` 재시도 계약, 워밍업 분리 부하 실측 방법론 |

#### B. 실시간 `HTTP 200` 검증 공식 Google SRE · Google Cloud · DORA 1차 출처 (`2026-12-20` 확인)

| 분류 | 1차 공식 문서 (검증 링크) | 본 명세 반영 절 |
| :--- | :--- | :---: |
| **Google SRE 도서 허브** | [Google SRE Books (SRE Book · Workbook · Building Secure & Reliable Systems)](https://sre.google/books/) | 전 절 |
| **오류 예산 원리** | [SRE Book Ch. 3 — Embracing Risk](https://sre.google/sre-book/embracing-risk/) | 제2절 |
| **SLI · SLO · SLA** | [SRE Book Ch. 4 — Service Level Objectives](https://sre.google/sre-book/service-level-objectives/) | 제2절 |
| **4대 황금 신호** | [SRE Book Ch. 6 — Monitoring Distributed Systems](https://sre.google/sre-book/monitoring-distributed-systems/) | 제1절 |
| **신뢰성 테스트·훈련** | [SRE Book Ch. 17 — Testing for Reliability](https://sre.google/sre-book/testing-reliability/) | 제5절·제7절 |
| **과부하·부하 차단** | [SRE Book Ch. 21 — Handling Overload](https://sre.google/sre-book/handling-overload/) | 제6절 |
| **SLO 구현 실무** | [SRE Workbook Ch. 2 — Implementing SLOs](https://sre.google/workbook/implementing-slos/) | 제2절 |
| **다중 창 소진율 경보** | [SRE Workbook Ch. 5 — Alerting on SLOs](https://sre.google/workbook/alerting-on-slos/) | 제2.2절 |
| **오류 예산 동결 정책** | [SRE Workbook Appendix B — Example Error Budget Policy](https://sre.google/workbook/error-budget-policy/) | 제2.3절 |
| **Google CRE 고객 사례** | [SRE Workbook — SLO Engineering Case Studies (Evernote · The Home Depot)](https://sre.google/workbook/slo-engineering-case-studies/) | 제2.4절 |
| **사후 회고·DiRT 문화** | [SRE Workbook — Postmortem Culture](https://sre.google/workbook/postmortem-culture/) | 제2.4절·제5절 |
| **Google Cloud 신뢰성 프레임워크** | [Google Cloud Architecture Framework — Reliability](https://cloud.google.com/architecture/framework/reliability) | 제1절·제5절 |
| **대규모 스파이크 사례** | [Bringing Pokémon GO to life on Google Cloud](https://cloud.google.com/blog/products/gcp/bringing-pokemon-go-to-life-on-google-cloud) | 제2.4절·제6절 |
| **Cloud SQL 시점 복구** | [Cloud SQL for PostgreSQL — Point-in-time Recovery (PITR)](https://cloud.google.com/sql/docs/postgres/backup-recovery/pitr) | 제5절 |
| **Cloud Run 콜드 스타트** | [Cloud Run — Configure Minimum Instances](https://cloud.google.com/run/docs/configuring/min-instances) | 제2.1절·제6.3절 |
| **DORA 4대 지표** | [DORA — Four Key Metrics](https://dora.dev/guides/dora-metrics-four-keys/) | 제8.1절 |
