---
title: Settlebook 운영 장애 대응 아키텍처 및 런북
description: 'Google Cloud Run v2 서버리스 3계층·비공개 Cloud SQL PostgreSQL 18·외부 회계·3자 대사·WIF·비용 누수 6대 장애 대응 설계 및 표준 복구 런북'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-13'
updated_date: '2027-01-02'
---

# Settlebook 운영 장애 대응 아키텍처 및 런북 (Incident Response Design & Runbook)

<!-- [왜] 과거 GKE·Argo CD 기준 런북은 현행 Google Cloud Run v2 서버리스 3계층과 비공개 Cloud SQL·WIF 3계정·블루-그린/카나리 롤백 구조와 어긋나므로, 실제 운영 제어면과 일치하는 심각도·목표 복구 시간·6대 시나리오별 복구 절차를 단일 정본으로 확립한다. -->
<!-- [동작] 심각도(SEV-1~SEV-3)와 목표 복구 시간(RTO)·목표 복구 시점(RPO) 기준, 탐지-격리-복구-검증 결정 트리, 6대 장애 시나리오별 실행 명령, 종료 조건 및 사후 회고 양식, 선택 GKE 부록을 명세한다. -->
<!-- [확인] scripts/reports/test_pipeline_and_reports.py에서 본 런북과 실제 워크플로(rollout-control.yml·drift-check.yml·canary-watchdog.yml)·점검 스크립트 계약을 검증하고, source-header lint --strict 및 docsync check --strict로 정합성을 확인한다. -->
<!-- [한계] 이메일(GCP_ALERT_EMAIL)·웹훅(GCP_ALERT_WEBHOOK_URL) 알림 채널은 시크릿·변수 주입 후 terraform apply로 활성화하며, Cloud Run min_instance_count=0 보호를 위해 매분 Uptime Check는 제외한다. -->

> 관련 정본: [SRE 운영 기준 명세서](../reference/SRE_OPERATIONS_STANDARD.md) · [표준 사후 회고 절차서](../postmortems/PROCEDURE.md) · [사후 회고 색인](../postmortems/README.md) · [배포 전략 (카나리·A/B·블루-그린)](../specs/DEPLOYMENT_STRATEGY.md) · [CI/CD 가이드](cicd-and-code-review.md) · [2계층 3자 대사 ADR-0004](../adr/0004-two-tier-external-ground-truth-reconciliation.md) · [OWASP 보안 감사](../security/owasp-audit-report.md)

---

## 1. 장애 대응 설계 원칙 · 심각도 등급 · 복구 목표

### 1.1 심각도(`Severity`) 및 목표 복구 시간(`RTO`) · 목표 복구 시점(`RPO`)

| 심각도 | 판정 기준 (실제 징후) | 1차 완화 목표 (`Mitigate`) | 목표 복구 시간 (`Recovery Time Objective`) | 목표 복구 시점 (`Recovery Point Objective`) | 우선 제어 경로 |
| :--- | :--- | :---: | :---: | :---: | :--- |
| **`SEV-1`** | 공개 콘솔(`settlebook-web`) 전면 중단(`HTTP 5xx` 지속), 복식부기 원장/정산 계산 오염, 교차 테넌트 행 수준 보안(`RLS`) 누출 의심, 자격 증명 유출 | `<= 5분` | `<= 15분` *(리비전 롤백 `10~20초`)* | `0` *(불변 원장·트랜잭션 아웃박스)* | `rollout-control.yml` (`production-rollback` 즉시 실행) |
| **`SEV-2`** | 카나리 퇴행(`오류율 > 2%` 또는 `p95 > 4,000ms`), 외부 회계 시스템 `HTTP 503`·회로 차단기 `OPEN`, 3자 대사 불일치(`MISMATCHED`), `Cloud SQL` 연결 포화 | `<= 15분` | `<= 1시간` | `0` *(아웃박스·멱등 키 재전송)* | `canary-watchdog.yml` 자동 롤백 / `replay-failed` / `verify-external` |
| **`SEV-3`** | `drift-check.yml` `PLAN_RC: 2`(구성 드리프트), 고아 과금 자원 경고, 주간 리포트·`docsync` 실패, 비치명적 지연 증가 | 영업일 내 | 영업일 `1일` 이내 | 해당 없음 | `drift-check.yml` · `scripts/ops/check_deploy_status.py` |

### 1.2 장애 대응 권한 경계 (최소 권한 3계정 분리 연계)
- **비상 복구 무대기 원칙**: `rollout-control.yml`(`action=rollback`, `action=abort-green`)과 `canary-watchdog.yml`은 `production-rollback` 환경의 `settlebook-ci-rollback`(`settlebookCloudRunTrafficOperator` 최소 권한)을 사용해 **빌드·사람 승인 대기 없이 10~20초 내 트래픽만 안전하게 복구**합니다.
- **정방향 변경 사람 승인 원칙**: 신규 이미지 배포·승격(`deploy-cloudrun.yml` `prod`, `rollout-control.yml` `advance`/`promote`/`cutover-green`)은 반드시 GitHub Environment `production`(`coralstay` 승인 필수)을 거칩니다.
- **데이터 무결성 불변 원칙**: 장애 복구 중에도 `ledger_entries`·`ledger_lines`에 직접 `UPDATE`/`DELETE`를 실행하지 않으며(`Flyway V5` 불변 트리거 강제), 정산 오차 보정은 항상 역분개·보정 전표와 2계층 외부 원천 대사로 수행합니다.

### 1.3 `Google Cloud Monitoring` 경보 6종 · 로그 메트릭 · 운영 대시보드 ([monitoring.tf](../../infra/terraform/monitoring.tf))
모든 서버리스 경보 정책은 월 `$0` 무료 한도 내에서 Terraform으로 관리되며, 각 경보의 `documentation` 본문에 본 런북 직행 링크와 즉시 조치 명령이 내장되어 있습니다.

| 경보 정책 (`infra/terraform/monitoring.tf`) | 심각도 | 탐지 조건 (지속 시간) | 연결 시나리오 |
| :--- | :---: | :--- | :---: |
| `Settlebook Cloud Run 5xx Spike Alert` | `SEV-1` (`CRITICAL`) | `run.googleapis.com/request_count` (`5xx`) `> 5` (`5분`) | 시나리오 1 |
| `Settlebook Cloud Run High Latency (p95 > 5s)` | `SEV-2` (`WARNING`) | `run.googleapis.com/request_latencies` `p95 > 5,000ms` (`5분`, 단발 콜드 스타트 제외) | 시나리오 1·2 |
| `Settlebook Cloud SQL High CPU (>80%)` | `SEV-2` (`WARNING`) | `cloudsql.googleapis.com/database/cpu/utilization > 80%` (`5분`) | 시나리오 4 |
| `Settlebook Cloud SQL Disk (>80%) or Connections (>20/25)` | `SEV-1` (`CRITICAL`) | 디스크 `> 80%` (`5분`) 또는 활성 연결 `num_backends > 20` (`3분`, `db-f1-micro` 상한 `25`) | 시나리오 4 |
| `Settlebook ERP Circuit Breaker OPEN / Bulkhead Saturated` | `SEV-2` (`WARNING`) | 로그 기반 메트릭 `settlebook_erp_circuit_breaker_events > 0` (`1분`) | 시나리오 2 |
| `Settlebook API Severe Errors / DB Pool Saturation (>=3 in 5m)` | `SEV-1` (`CRITICAL`) | 로그 기반 메트릭 `settlebook_api_severe_errors >= 3` (`5분`) | 시나리오 1·4 |

- **운영 대시보드**: `google_monitoring_dashboard.settlebook_ops` (Cloud Run 3계층 요청·`p95` 지연·인스턴스 수·메모리 + Cloud SQL CPU·디스크·연결 수 + 도메인 로그 이벤트 6패널).
- **이메일·웹훅 알림 채널 연결**: `GCP_ALERT_EMAIL` 또는 `GCP_ALERT_WEBHOOK_URL`(Slack/Discord/PagerDuty 호환 `https://`)을 GitHub 시크릿 및 `terraform apply -var="alert_email=..." -var="alert_webhook_url=..."`로 주입하면 위 경보 6종과 `google_billing_budget`에 자동 바인딩됩니다(`drift-check.yml`도 동일 시크릿을 참조해 `PLAN_RC: 0` 유지).

### 1.4 GitHub Actions 자동 인시던트 이슈 발행 · 복구 추적 · 웹훅 알림 ([report_workflow_incident.py](../../scripts/ops/report_workflow_incident.py))
- **권한 분리 원칙**: `drift-check.yml`(`drift-and-live-check`), `canary-watchdog.yml`(`watchdog`), `synthetic-traffic.yml`(`run-traffic`)의 실행 잡은 `issues: write`를 갖지 않으며, 하류 전용 잡 `notify-incident`(`contents: read`, `issues: write`, `id-token` 미부여)에서만 인시던트 이슈를 기록합니다.
- **중복 방지·자동 복구**:
  - `drift-check.yml` 실패(`PLAN_RC != 0` → `SEV-3`, `AUDIT_RC != 0` → `SEV-2`), `canary-watchdog.yml` 실패·카나리 자동 롤백(`SEV-2`), 또는 `synthetic-traffic.yml` 합성 업무 트랜잭션 실패(`dedup-key: synthetic-traffic-prod`, `SEV-2`) 시 `<!-- incident-key:<key> -->` 마커로 열린 `incident` 이슈를 조회해 신규 이슈 생성 또는 중복 방지 코멘트를 기록합니다.
  - 정상으로 복귀하면 열려 있던 자동 인시던트 이슈에 `[AUTO-RECOVERED]` 코멘트를 자동 기록합니다(종료 판정 4항목 확인 후 수동 종료).
  - 저장소 시크릿 `ALERT_WEBHOOK_URL`(`https://` Slack 또는 Discord 웹훅)을 등록하면 동일 이벤트가 외부 메신저로도 즉시 푸시됩니다(미등록 시 GitHub Issue만 기록).

### 1.5 정기 합성 트랜잭션 및 회계 503 장애 훈련 ([synthetic-traffic.yml](../../.github/workflows/synthetic-traffic.yml) · [run_synthetic_traffic.py](../../scripts/ops/run_synthetic_traffic.py))
- **6시간 주기 저빈도 하트비트 (`heartbeat`) 및 주간 보존 정비 (`retention-maintenance`)**: `Cloud Scheduler` 대신 `GitHub Actions` 스케줄로 하루 4회(`15 1,7,13,19 * * *` UTC) 실제 업무 시퀀스(배민 완료·중복 멱등성·관리자 인증 시뮬레이터 경유 쿠팡이츠·취소 역분개·원장 키셋 조회·3자 대사 `MATCHED`)를, 매주 일요일 03:30 KST(`30 18 * * 6` UTC)에는 `POST /api/v1/admin/maintenance/retention` 보존·파티션 점검을 실행합니다.
- **엣지 과부하 차단 (`ApiRateLimitFilter`) 및 `/sim/*` 쓰기 인증 가드**: `settlebook-api` 3등급 토큰 버킷(`auth 30/min`, `webhook 600/min`, `api 1,200/min`, `HTTP 429` + `Retry-After`)과 `settlebook-web` `SIM_MUTATION_REQUIRE_AUTH=true`(`TENANT_ADMIN`/`SUPER_ADMIN` JWT 필수)로 오남용과 연결 고갈을 사전 차단합니다.
- **회계 전사적 자원 관리(ERP) HTTP 503 장애 훈련 (`chaos-drill`)**: 수동 실행(`confirm_chaos_drill=true` 필수)으로 시나리오 2·3의 전체 복구 경로(503 주입 → 회로 차단기 `OPEN` 및 `settlebook_erp_circuit_breaker_events` 로그 지표 발화 → 대사 `MISMATCHED` 탐지 → `finally` `DELETE /sim/chaos` 강제 원복 → `HALF_OPEN` 대기 → `replay-failed` 일괄 복구 → 최종 `MATCHED`)를 실운영에서 비파괴적으로 검증합니다.
- **Cloud Run 부하·스파이크 프로파일 (`loadtest/k6/`)**: `k6-cloudrun-mixed`, `k6-zero-downtime`, `k6-ledger-query`, `k6-webhook-bounded` 모드를 `SHA-256` 검증된 `k6 v2.4.0`으로 실행하되 쓰기 건수(`<= 30~40`)와 가상 사용자(`<= 10`)를 코드로 제한해 `db-f1-micro` 연결(25개)·디스크(20 GB) 한계를 보호합니다.

---

## 2. 장애 탐지 · 격리 · 복구 결정 트리

```mermaid
flowchart TD
    DETECT["탐지: canary-watchdog(30분) · drift-check(일간) · check_deploy_status · Grafana · 제보"] --> DEPLOY{"최근 배포·전환 직후 이상인가?"}
    DEPLOY -->|예 · green 0% 대기 중| ABORT_G["rollout-control.yml: action=abort-green (stable=100% 무영향)"]
    DEPLOY -->|예 · 카나리 또는 승격 후| ROLLBACK["rollout-control.yml: action=rollback (10~20초 내 prev-stable=100% 복구)"]
    DEPLOY -->|아니오| CLASSIFY{"장애 도메인 분류"}
    CLASSIFY -->|외부 회계 503 · 차단기 OPEN| S2["시나리오 2: 격리 확인 -> 복구 후 replay-failed -> 재대사"]
    CLASSIFY -->|3자 대사 MISMATCHED| S3["시나리오 3: 1계층 상태·2계층 verify-external 차집합 대조"]
    CLASSIFY -->|Cloud SQL 연결·잠금·파티션| S4["시나리오 4: PRIVATE_ONLY 인스턴스·잠금 진단 및 파티션/스냅샷 복구"]
    CLASSIFY -->|Secret · WIF 인증 실패| S5["시나리오 5: 3계정 WIF 주체·Secret Manager 버전 회전"]
    CLASSIFY -->|드리프트 PLAN_RC=2 · 비용 누수| S6["시나리오 6: check_deploy_status 감사 및 Terraform 수동 정합화"]
    ABORT_G --> EXIT["종료 판정: status 정상 · drift-check PLAN_RC=0 · 프로브 5종 PASS · 대사 MATCHED"]
    ROLLBACK --> EXIT
    S2 --> EXIT
    S3 --> EXIT
    S4 --> EXIT
    S5 --> EXIT
    S6 --> EXIT
    EXIT --> POST["비난 없는 사후 회고(Post-Mortem) 및 회귀 테스트·가드레일 추가"]
```

---

## 2.5 3대 핵심 장애(Valkey · Database · Web Application Server) 유즈케이스 다이어그램 및 무손실 복구 흐름

> **새벽 3시에 자다가 깨어 봐도 10초 안에 판단할 수 있도록**, 배달 플랫폼 3사 웹훅 입구부터 `settlebook-web` 무상태 엣지·`Google Cloud Pub/Sub` 7일 내구 버퍼(`$0.00/월`, 월 10 GiB 무료 구간)·`settlebook-api`·`Valkey 8`·`PostgreSQL 18`까지 3대 핵심 계층이 각각 사망했을 때의 동작과 자동 복구 경로를 유즈케이스·시퀀스 다이어그램으로 고정합니다.

### 전체 유즈케이스 맵: 어느 계층이 죽어도 배달 주문 원문 유실 0건

```mermaid
flowchart LR
    PLAT["배달 플랫폼 3사 (배민 · 쿠팡이츠 · 요기요)"]
    OPS["운영자 콘솔 브라우저"]
    EDGE["settlebook-web 무상태 엣지 (DB·비밀키 무의존 · 256KiB · +-5분 검사)"]
    PUBSUB["Google Cloud Pub/Sub (settlebook.webhooks.raw · 7일 보존 · $0/월)"]
    DLT["Dead-Letter Topic (settlebook.webhooks.raw.dlt · 5회 실패 시 격리)"]

    PLAT -->|"1. 서명 웹훅 POST /webhooks/*/events"| EDGE
    EDGE -->|"2. 원문 바이트 Base64 봉투 적재 후 HTTP 202 즉시 응답"| PUBSUB
    PUBSUB -.->|"서명된 기형 전문 5회 실패 시 법의학 격리"| DLT

    subgraph UC1["유즈케이스 1: Valkey 캐시 사망"]
        direction TB
        V1["Valkey 연결 끊김 감지"] --> V2["Fail-Open 즉시 전환 (HTTP 5xx 0건)"]
        V2 --> V3["InFlightReadCoalescer 단일 비행 병합"]
        V3 --> V4["PostgreSQL 18 읽기 직행 (1초 타임아웃 보호)"]
        V4 --> V5["Valkey 복구 시 세대 번호 재동기화 · 오차 0원"]
    end

    subgraph UC2["유즈케이스 2: Database (PostgreSQL 18) 사망"]
        direction TB
        D1["DB 중단 중에도 settlebook-web HTTP 202 정상 수신"] --> D2["settlebook-api 소비 시도 시 NACK / HTTP 503 반환"]
        D2 --> D3["Pub/Sub 지수 백오프(10초~600초) 7일간 안전 보관"]
        D3 --> D4["PostgreSQL 18 재기동 및 연결 풀 자동 회복"]
        D4 --> D5["자동 드레인 · 원문 HMAC 재검증 · 복합 유니크 멱등 적재 (유실 0건 · 중복 0건)"]
    end

    subgraph UC3["유즈케이스 3: Web Application Server (settlebook-api) 사망"]
        direction TB
        W1["settlebook-api 프로세스 사망 (Connection Refused)"] --> W2["settlebook-web 무상태 엣지 정상 가동 · HTTP 202 보존"]
        W2 --> W3["Pub/Sub 토픽에 원문 무손실 누적 (최대 7일)"]
        W3 --> W4["settlebook-api 재기동 또는 Cloud Run OIDC Push 자동 기동"]
        W4 --> W5["자동 드레인 · 복식부기 기장 · 3자 대사 MATCHED (오차 0원)"]
    end

    OPS -->|"허용 4종 설정/마감월 조회"| UC1
    PUBSUB -->|"Pull 구독 또는 OIDC Push /internal/pubsub/webhooks/raw"| UC2
    PUBSUB -->|"Pull 구독 또는 OIDC Push /internal/pubsub/webhooks/raw"| UC3
```

### 유즈케이스 1 상세 시퀀스: Valkey 캐시 사망 시 (Fail-Open + Single-Flight 보호)

```mermaid
sequenceDiagram
    autonumber
    actor Operator as 운영자 콘솔
    participant Api as settlebook-api
    participant Valkey as Valkey 8 캐시
    participant Coalescer as InFlightReadCoalescer
    participant DB as PostgreSQL 18

    Note over Valkey: 장애 발생 — Valkey 컨테이너/노드 강제 종료
    Operator->>Api: GET 설정·규칙·마감월 조회 (또는 금융 원장 조회)
    Api->>Valkey: MGET 세대번호 + 캐시값 조회 (타임아웃 150ms)
    Valkey--xApi: Connection Refused / Timeout
    Note over Api: Fail-Open 동작 — 예외를 500으로 전파하지 않음
    Api->>Coalescer: 동일 키 동시 요청 1건으로 병합 (스탬피드 차단)
    Coalescer->>DB: 읽기 전용 조회 (statement_timeout 1,000ms)
    DB-->>Coalescer: 정본 데이터 반환
    Coalescer-->>Api: 결과 공유 반환
    Api-->>Operator: HTTP 200 OK (Cache-Status: bypass/miss, HTTP 5xx 0건)
    Note over Valkey: Valkey 재기동 완료
    Api->>DB: 다음 조회 시 V21 8B 세대 번호 기준 재동기화
    Note over Api,DB: 구데이터 오염 0건 · 3자 대사 오차 0원
```

### 유즈케이스 2 상세 시퀀스: Database (PostgreSQL 18) 사망 시 (Pub/Sub 7일 내구 버퍼)

```mermaid
sequenceDiagram
    autonumber
    actor Platform as 배달 플랫폼 3사
    participant Edge as settlebook-web 무상태 엣지
    participant PubSub as Google Cloud Pub/Sub (7일 보존)
    participant Api as settlebook-api 소비자
    participant DB as PostgreSQL 18

    Note over DB: 장애 발생 — PostgreSQL 18 중지 또는 네트워크 단절
    Platform->>Edge: POST /webhooks/{platform}/events (서명 + 원문 JSON)
    Note over Edge: DB/비밀키 무의존 검사 (플랫폼 · 256KiB · +-5분 시각 오차)
    Edge->>PubSub: 원문 바이트 Base64 + receivedAtEpochSeconds 발행
    PubSub-->>Edge: messageId 영속 확인
    Edge-->>Platform: HTTP 202 Accepted (status=BUFFERED, 주문 유실 0건)

    PubSub->>Api: 원시 봉투 전달 (Pull 또는 OIDC Push)
    Api->>DB: 테넌트 비밀키 조회 시도
    DB--xApi: Connection Refused (DataAccessException)
    Api-->>PubSub: NACK / HTTP 503 Retry-After: 2 (지수 백오프 10s~600s 대기)

    Note over DB: PostgreSQL 18 복구 완료 (수 분 ~ 수 시간 경과)
    PubSub->>Api: 보관 중이던 원시 봉투 자동 재전달
    Note over Api: 엣지 수신 오차(+-5분) + 보존 기간(<=7일) + 원문 바이트 HMAC 재검증
    Api->>DB: 멱등 키(tenant+platform+eventId+date) 원장·아웃박스 원자 기록
    DB-->>Api: COMMIT (중복 재전달 시 DUPLICATE_IGNORED)
    Api-->>PubSub: ACK / HTTP 204 No Content
    Note over Api,DB: 주문 유실 0건 · 중복 0건 · 3자 대사 discrepancyKrw = 0
```

### 유즈케이스 3 상세 시퀀스: Web Application Server (`settlebook-api`) 사망 시 (무상태 엣지 격리)

```mermaid
sequenceDiagram
    autonumber
    actor Platform as 배달 플랫폼 3사
    participant Edge as settlebook-web 무상태 엣지
    participant PubSub as Google Cloud Pub/Sub (7일 보존)
    participant Api as settlebook-api (WAS)
    participant DB as PostgreSQL 18

    Note over Api: 장애 발생 — settlebook-api 프로세스 크래시 또는 배포 실패로 중단
    Platform->>Edge: POST /webhooks/{platform}/events (배민·쿠팡이츠·요기요)
    Edge->>PubSub: 원시 웹훅 봉투 즉시 영속화
    PubSub-->>Edge: messageId 영속 확인
    Edge-->>Platform: HTTP 202 Accepted (status=BUFFERED)
    Note over PubSub: settlebook-api 사망 중에도 원문 100% 보존

    Note over Api: settlebook-api 재기동 (또는 Cloud Run OIDC Push 자동 기동)
    PubSub->>Api: 누적 원시 웹훅 일괄 드레인 (Pull / OIDC Push)
    Api->>DB: HMAC 재검증 -> 불변 복식부기 원장 · 아웃박스 원자 기장
    DB-->>Api: COMMIT 완료
    Api-->>PubSub: ACK / HTTP 204 No Content
    Note over Api,DB: 재기동 후 자동 복구 완료 · 주문 유실 0건 · 오차 0원
```

### 새벽 3시 10초 즉답표 (3대 핵심 장애 대응 기준)

| 장애 계층 | 배달사·사용자 체감 | 자동 방어선 (사람 개입 전) | 운영자 1차 확인 명령 | 복구 완료 판정 |
| :--- | :--- | :--- | :--- | :--- |
| **1. Valkey 사망** | 정상 응답 유지(지연 소폭 상승), `HTTP 5xx 0건` | Fail-Open + `InFlightReadCoalescer` + `1,000ms` DB 읽기 타임아웃 | `GET /api/v1/reconciliations/run` 및 Valkey 인스턴스 상태 확인 | Valkey 복구 후 캐시 적중률 회복 · `discrepancyKrw = 0` |
| **2. Database 사망** | 웹훅 `HTTP 202 BUFFERED` 정상 수신, 콘솔 읽기 `503 Retry-After: 2` | `settlebook-web` 무상태 엣지 → `Google Cloud Pub/Sub` 7일 적재 + NACK 지수 백오프 | `gcloud sql instances describe settlebook-pg-9623ed` · Pub/Sub 미확인 메시지 수(`num_undelivered_messages`) 확인 | DB 복구 후 미확인 메시지 `0`건 · `discrepancyKrw = 0` |
| **3. WAS (`settlebook-api`) 사망** | 웹훅 `HTTP 202 BUFFERED` 정상 수신, 콘솔 API `503` | `settlebook-web` 무상태 엣지 → `Google Cloud Pub/Sub` 7일 적재 + `rollout-control.yml` 10초 롤백 | `gh workflow run rollout-control.yml --ref main -f action=rollback -f tier=api` | `settlebook-api` 기동 후 자동 드레인 완료 · 유실 `0`건 · `discrepancyKrw = 0` |

### 실측 훈련 결과 (2026-12-28 06:03 UTC, [latest.json](../reports/outage-drills/latest.json), `verdict=PASS`)

| 훈련 | 장애 주입 방법 | 장애 중 응답 | 복구 후 결과 | 3자 대사 |
| :--- | :--- | :--- | :--- | :--- |
| Valkey 사망 | `docker stop` Valkey 컨테이너 | 설정 조회 5/5 `HTTP 200`, `HTTP 5xx 0건` | Valkey 재기동 후 `HTTP 200` | `discrepancyKrw = 0` |
| Database 사망 | `docker stop` PostgreSQL 18 컨테이너 | 콘솔 조회 `HTTP 503`, 웹훅 5/5 `HTTP 202 BUFFERED` | 5/5 주문 복구, 드레인 `3.05초`, 중복 재전송 1건 무시 | `MATCHED`, `discrepancyKrw = 0` |
| WAS 사망 | `settlebook-api` 프로세스 `SIGTERM` 종료 | API 연결 불가 확인, 웹훅 5/5 `HTTP 202 BUFFERED` | 재기동 후 5/5 주문 복구, 드레인 `1.60초` | `MATCHED`, `discrepancyKrw = 0` |

- 훈련 스택: `postgres:18-alpine`, `valkey/valkey:8-alpine`, Google Cloud Pub/Sub 에뮬레이터, `external-simulator`(외부 회계 시스템 모의), `settlebook-api` 실행 파일, `settlebook-web` 단독 실행 서버.
- 한계: 로컬 Docker 기준 실측이며 Cloud Run OIDC Push 경로는 Terraform 테스트와 통합 테스트로 별도 검증한다. 장애 지속 시간은 수 초 단위로, 7일 보존 한계 근처의 장시간 장애는 통합 테스트(+2시간 지연 복구 시나리오)로 대체 검증한다.

- **자동 재현·검증 명령**:
  - Testcontainers 통합 검증: `./backend/gradlew -p backend :settlebook-api:test --tests '*OutageResilienceAndPubSubRawBufferIntegrationTest*'`
  - 실제 Docker 컨테이너 강제 종료(`Valkey` 중지 · `PostgreSQL 18` 중지 · `settlebook-api` 프로세스 종료) 3대 장애 훈련: `python3 scripts/verification/run_outage_resilience_drills.py --output docs/reports/outage-drills/latest.json`

---

## 3. 6대 핵심 장애 시나리오별 표준 대응 절차

### 시나리오 1. `Google Cloud Run v2` 배포 이상 (카나리 퇴행 · 블루-그린 전환 이상 · `HTTP 5xx` 급증)
- **징후**: `canary-watchdog.yml` 경보/자동 롤백, `settlebook-web` `HTTP 5xx > 2.0%` 또는 `p95 > 4,000ms`, 합성 프로브(`/`, `/v3/api-docs`, `/sim/chaos`) 실패.
- **대응 절차**:
  1. 현재 3계층 트래픽 분배 및 `stable` / `canary` / `green` / `prev-stable` 태그 즉시 조회:
     ```bash
     gh workflow run rollout-control.yml --ref main -f action=status
     ```
  2. **블루-그린 `green(0%)` 스테이징 단계에서만 이상이 발견된 경우** (`stable=100%` 운영 트래픽 무영향):
     ```bash
     gh workflow run rollout-control.yml --ref main -f action=abort-green -f tier=all-sequential
     ```
  3. **카나리 진행 중 또는 승격·블루-그린 전환(`cutover-green`) 직후 운영 트래픽 이상이 발생한 경우** (공개 계층부터 역순 `web → api → simulator`로 즉시 복구):
     ```bash
     gh workflow run rollout-control.yml --ref main -f action=rollback -f tier=web
     # 내부 계층도 직전 릴리스에서 함께 승격되었다면 역순 추가 복구
     gh workflow run rollout-control.yml --ref main -f action=rollback -f tier=api
     gh workflow run rollout-control.yml --ref main -f action=rollback -f tier=simulator
     ```
  4. **유휴 콜드 스타트 비대칭 오탐 재발 방지 (Issue #61 교훈)**: `min_instance_count=0` 환경에서 `canary-watchdog.yml`이 `HTTP 5xx 0건`·합성 프로브 `15/15 PASS`임에도 `canary p95`만 급등해 자동 롤백된 경우, `canary---` 재개방 후 `synthetic-traffic.yml` (`mode=canary-fill`, `target_url=https://canary---...`, `read_requests=200`, `prewarm_baseline=true`)을 실행해 `stable---` 대조군 선예열 후 동등 조건에서 카나리 표본을 충전합니다.
  5. **데이터베이스 호환성 원칙**: `Flyway` 마이그레이션은 전진 전용(확장-전환-축소 `S05` + `ignore-migration-patterns: "*:future"` `S06`)이므로 애플리케이션 리비전 롤백 시 스키마 파괴적 롤백을 실행하지 않습니다.
  6. 복구 검증: `python3 scripts/ops/check_deploy_status.py --project settlebook-coralstay --region asia-northeast3`로 5종 라이브 프로브 `PASS` 확인.

### 시나리오 2. 외부 회계 시스템 장애 (`HTTP 503` / `Resilience4j` 회로 차단기 `OPEN`)
- **징후**: `Grafana`의 `resilience4j_circuitbreaker_state{name="accounting-erp",state="open"} == 1` 경보 발생, `accounting_vouchers.status`에 `FAILED` 또는 `DEAD_LETTER` 증가.
- **영향 범위(격리 구조)**: 배달 플랫폼 웹훅 수집·복식부기 원장 기장·일별 집계는 트랜잭션 아웃박스와 회로 차단기로 격리되어 정상 지속됩니다. 외부 회계 전표 발행만 일시 지연되며, `recordTransientDeferral()`이 회로 차단기 `OPEN` 중 재시도 횟수(`attemptCount`) 소모를 차단합니다.
- **대응 절차**:
  1. `GET /api/v1/vouchers/circuit-breaker`로 실패율·차단 건수·현재 상태(`OPEN`/`HALF_OPEN`/`CLOSED`) 확인.
  2. 외부 회계 시스템(또는 데모 환경 `GET /sim/chaos`) 정상 복구 여부 확인.
  3. 회로 차단기가 `CLOSED`로 복구되면 운영 콘솔 또는 `POST /api/v1/vouchers/replay-failed` 실행(`Single-Flight` + `Read-Before-Retry` + 동일 `idempotency_key`로 이중 전표 `0건` 보장).
  4. `POST /api/v1/reconciliations/run` 실행으로 해당 영업일 `status=MATCHED`, `discrepancyKrw=0` 최종 확인.

### 시나리오 3. 3자 차액 대사 불일치 (`MISMATCHED`) 및 2계층 외부 원천 누락·고아 전표
- **징후**: `settlebook_reconciliations_total{status="MISMATCHED"}` 증가 또는 D+1 2계층 외부 원천 대사 불일치.
- **대응 절차**:
  1. **1계층 내부 대사 점검**: `GET /api/v1/reconciliations` 응답의 `details`에서 `pendingVoucherCount`, `failedVoucherCount`, `deadLetterVoucherCount` 확인. 5분 유예 구간 내 정상 전송 중 전표(`PIPELINE_IN_FLIGHT`, `alertable=false`)는 거짓 경보 대상이 아니므로 5분 경과 후 재확인합니다.
  2. 아웃박스 미발행(`outbox_events.status IN ('PENDING', 'DEAD_LETTER')`) 확인 시 `OutboxRelayWorker` 로그(`traceId`, `tenantId`)와 `Google Cloud Pub/Sub` 실패 메시지 보관 토픽(`settlebook.vouchers.created.dlt`) 대조 후 `POST /api/v1/vouchers/replay-failed` 실행.
  3. **2계층 외부 원천 대사 점검** (웹훅 침묵 유실 `R1` · 외부 수동 삭제/고아 `R2` · 상쇄 착시 `R3`): `POST /api/v1/reconciliations/verify-external`로 `missingOrdersCount`, `missingInErpCount`, `orphanInErpCount` 키 차집합을 식별합니다([ADR-0004](../adr/0004-two-tier-external-ground-truth-reconciliation.md)).
  4. 누락 주문은 원본 웹훅 재수집(멱등 키로 중복 차단), 외부 누락 전표는 재전송, 잘못 기장된 전표는 불변 원장 역분개(취소 이벤트 또는 보정 전표)로 정합화하고 재대사 `0원` 확인.

### 시나리오 4. 비공개 `Cloud SQL PostgreSQL 18` 장애 (연결 포화 · 잠금 경합 · 파티션 누락 · 복구)
- **징후**: `CannotGetJdbcConnectionException`(`HTTP 503 Retry-After: 2`), `DeadlockLoserDataAccessException`, `statement_timeout(15s)` 초과, 신규 월 진입 시 파티션 미존재 삽입 오류.
- **대응 절차**:
  1. 인스턴스 가용성 및 네트워크 상태 확인:
     ```bash
     gcloud sql instances describe settlebook-pg-9623ed --project=settlebook-coralstay --format='yaml(state,settings.tier,settings.ipConfiguration,diskSizeGb)'
     ```
  2. **연결 포화·장시간 잠금**: `settlebook-api`가 `max_instance_count=2`·`socketTimeout=20s`·`statement_timeout=15s` 상한을 유지하는지 확인하고, 누진 로열티(`TIERED_PROGRESSIVE`) 특정 매장 집중 유입으로 인한 `FOR NO KEY UPDATE` 대기인지 로그(`traceId`, `storeId`)로 분리합니다.
  3. **월별 파티션 누락**: 신규 월 진입 전 파티션이 없으면 `SELECT ensure_monthly_partitions(CURRENT_DATE + INTERVAL '1 month');`로 파티션을 즉시 생성합니다(행 수준 보안·불변 트리거 포함).
  4. **데이터 손상·시점 복구(`PITR`) 훈련 및 실복구**: 분기별 복구 검증과 백업 감사는 `python3 scripts/infra/run_cloudsql_restore_drill.py --execute-clone`(임시 복제본 `RUNNABLE`·`PRIVATE_ONLY`·`ENCRYPTED_ONLY` 검증 후 `finally` 강제 삭제)으로 수행합니다. 실제 장애로 복원한 직후에는 `POST /api/v1/reconciliations/verify-external`로 복원 시점 이후 외부 회계에 이미 발행된 고아 전표(`R2`)를 반드시 대조하며, 상용 전환 시 `var.db_deletion_protection=true` 절차는 [SRE 운영 기준 명세서 제5절](../reference/SRE_OPERATIONS_STANDARD.md#5-재해-복구-훈련dirt--cloud-sql-시점-복구pitr--deletion_protection-전환-기준)을 따릅니다.

### 시나리오 5. `Secret Manager` · Workload Identity Federation (워크로드 아이덴티티 페더레이션) 3계정 인증 실패
- **징후**: `GitHub Actions` 워크플로에서 `google-github-actions/auth` `403 Permission Denied` 또는 `iam.serviceAccounts.getAccessToken` 거부, 운영 컨테이너 기동 시 `JWT`/`DB` 시크릿 로드 실패.
- **대응 절차**:
  1. 실패한 워크플로와 3계정 권한 매핑([iam_wif.tf](../../infra/terraform/iam_wif.tf)) 대조:
     - `deploy-cloudrun.yml` (`dev`/`prod`), `rollout-control.yml` (`advance`/`promote`/`cutover-green`) → `settlebook-ci-deployer` (`attribute.repo_env`: `development` 또는 `production`)
     - `rollout-control.yml` (`rollback`/`abort-green`), `canary-watchdog.yml` → `settlebook-ci-rollback` (`attribute.repo_env`: `production-rollback` 또는 `attribute.job_workflow_ref`: `canary-watchdog.yml@refs/heads/main`)
     - `drift-check.yml`, `rollout-control.yml` (`status`), `terraform-ref-rollback.yml`, `weekly-ops-report.yml` → `settlebook-ci-drift-ro` (`attribute.job_workflow_ref`)
  2. **자격 증명(`JWT` 개인키 · DB 비밀번호 · 웹훅 `HMAC` 키) 유출 의심 시 (`SEV-1`)**:
     - `Secret Manager`에 신규 시크릿 버전 추가 → `deploy-cloudrun.yml` 재배포(또는 Cloud Run 신규 리비전 반영)로 신규 버전 적재 확인 → 구 버전 `DISABLE` 후 영향 없음 확인 뒤 `DESTROY`.
     - `drift-check.yml` 실행으로 `PLAN_RC: 0` 정합성 확인.

### 시나리오 6. 고아 과금 자원 누수 · 월 `$10` 예산 초과 · Terraform 드리프트(`PLAN_RC: 2`) · 이전 Git 태그 인프라 롤백
- **징후**: 일간 `drift-check.yml` 실패(`PLAN_RC: 2` 또는 `AUDIT_RC != 0`), Google Cloud Billing 예산 알림(`50%`·`80%`·`100%`), 최근 Terraform 변경 적용 직후 인프라 설정 이상.
- **애플리케이션 롤백과의 역할 경계**:
  - **애플리케이션(컨테이너 이미지·트래픽) 롤백**: `cloudrun.tf`의 `ignore_changes` 정책으로 Terraform과 완전 분리되어 있으므로 항상 시나리오 1의 `rollout-control.yml` (`action=rollback`, 10~20초 무빌드 `prev-stable` 복구)만 사용한다.
  - **인프라(Cloud SQL·IAM·VPC·Cloud Monitoring 경보·용량 티어) 롤백**: 정상 적용(`PLAN_RC=0`) 시점마다 서명 기준점 태그(`infra-prod-YYYYMMDD-N`, `make infra-tag ARGS=--execute`)를 기록하고, 장애 시 아래 Git 태그 기반 선언적 롤백 절차를 사용한다.
- **대응 절차**:
  1. 고아 과금 자원 5종(`GKE` 클러스터 · 외부 고정 IP · 로드밸런서 포워딩 규칙 · `Serverless VPC Access Connector` · 매분 `* * * * *` `Cloud Scheduler`) 즉시 실측:
     ```bash
     python3 scripts/ops/check_deploy_status.py --project settlebook-coralstay --region asia-northeast3
     ```
  2. 미등록 과금 자원이 발견되면 서비스 영향 확인 후 즉시 삭제해 추정 누수를 `$0.00 USD/월`로 복원합니다.
  3. `PLAN_RC: 2` 발생 시 `drift-check.yml`은 자동 적용 금지(`notify-only`) 원칙이므로, 워크플로 로그의 `terraform plan` 변경 내역을 확인해 코드(`infra/terraform/`) 또는 클라우드 설정을 수동 정합화합니다.
  4. **이전 인프라 기준점 태그(`infra-prod-*`)로 롤백해야 하는 경우**:
     - 먼저 GitHub Actions 읽기 전용 안전성 게이트(`terraform-ref-rollback.yml`, `settlebook-ci-drift-ro`) 또는 로컬 격리 워크트리 플랜으로 파괴적 변경·보호 자원(`Cloud SQL`·`VPC`·`WIF`·시크릿) 교체·디스크 축소 여부를 검증한다:
       ```bash
       gh workflow run terraform-ref-rollback.yml --ref main -f target_ref=infra-prod-YYYYMMDD-1
       # 또는 운영자 로컬 격리 워크트리 읽기 전용 플랜
       make infra-rollback-plan REF=infra-prod-YYYYMMDD-1
       ```
     - 안전성 판정(`SAFE_TO_APPLY`) 확인 후 운영자 로컬에서 이중 확인(`--confirm-ref`)으로 적용하고 사후 `PLAN_RC=0`을 검증한다(비보호 경보·IAM 정리가 필요하면 `ARGS=--allow-destructive` 추가; Cloud SQL 디스크 축소는 항상 차단되므로 `DB_DISK_SIZE_GB_OVERRIDE` 유지):
       ```bash
       make infra-rollback-apply REF=infra-prod-YYYYMMDD-1
       ```
     - 원격 상태 파일(`gs://settlebook-coralstay-tfstate/settlebook/prod/default.tfstate`) 자체가 손상된 비상 시에만 버킷 객체 버전 관리(`versioning_enabled: true`, 소프트 삭제 7일)에서 과거 세대(`default.tfstate#<generation>`)를 내려받아 복원한다(인프라 구성 되돌리기 용도 금지).
  5. `gh workflow run drift-check.yml --ref main` 재실행으로 `PLAN_RC: 0`, `AUDIT_RC: 0`, 고아 자원 누수 `$0.00 USD/월` 복귀를 확인합니다.

---

## 4. 장애 종료 판정 기준 (`Exit Criteria`) 및 사후 회고 양식

### 4.1 장애 종료 필수 판정 4항목
1. `gh workflow run rollout-control.yml --ref main -f action=status`: 3계층 모두 `stable=100%`, 의도치 않은 활성 `canary`·`green` 잔존 `0건`.
2. `gh workflow run drift-check.yml --ref main`: `PLAN_RC: 0`, `AUDIT_RC: 0`, 고아 자원 추정 누수 `$0.00 USD/월`.
3. 라이브 HTTPS 및 내부 격리 프로브 5종(`web_root` `200`, `web_health` `200`, `web_proxy_jwks` `200`, `internal_api_blocked_externally` `404/403`, `internal_sim_blocked_externally` `404/403`): 전원 `PASS`. *(Cloud Run Google Frontend 예약 경로 `/_ah/*`·`/healthz`는 외부 프로브에 사용하지 않는다.)*
4. 해당 영업일 1계층·2계층 3자 대사: `status=MATCHED`, `discrepancyKrw=0`, `missingOrdersCount=0`, `orphanInErpCount=0`.

### 4.2 비난 없는 사후 회고 (`Blameless Post-Mortem`) 절차 및 기록 항목
상세 6단계 절차(서비스 복구 최우선 · 증거 기반 근본 원인 규명 · 자족형 서류 작성 규약)는 [표준 사후 회고 절차서 (`docs/postmortems/PROCEDURE.md`)](../postmortems/PROCEDURE.md)를 따른다. `SEV-1`·`SEV-2` 종료 후 48시간 이내에 아래 5항목을 `docs/postmortems/` 자족형 서류와 해당 GitHub 이슈 댓글로 기록한다.
1. **요약 및 영향 범위**: 발생·인지·완화·종료 시각(`UTC`/`KST`), 영향 계층, 실패 요청 수/지연 시간, 정산 차액 발생 여부.
2. **타임라인**: 탐지 신호, 실행한 명령·워크플로 Run ID, 복구 완료 시점.
3. **근본 원인 (`5-Whys`)**: 직접 원인과 기존 가드레일이 사전에 차단하지 못한 구조적 이유.
4. **잘 동작한 방어선**: 회로 차단기·`prev-stable` 롤백·불변 원장 등 피해를 제한한 메커니즘.
5. **재발 방지 조치**: 회귀 테스트(`JUnit`/`scripts/**/test_*.py`), 정적 가드(`checkov`/`cost_guardrails`), 또는 런북 갱신 Pull Request (풀 리퀘스트) 링크.

---

## 5. 부록: 선택 `GKE` 모드 (`Argo CD` + `Helm`) 무중단 롤백

`deploy_mode = "gke"` 선택 클러스터를 운용할 때만 아래 절차를 사용합니다(기본 `serverless` 운영에서는 시나리오 1 사용).
1. `Argo CD` 히스토리 확인: `argocd app history settlebook-api`
2. 직전 안정 리비전으로 즉시 롤백: `argocd app rollback settlebook-api <REVISION>` (또는 `deploy/helm/settlebook-api/values-prod.yaml` 이미지 태그 커밋 되돌리기 후 자동 동기화).
3. `Flyway` 스키마 마이그레이션 전진 전용 원칙(`S05`·`S06`)은 `GKE` 모드에서도 동일하게 적용합니다.
