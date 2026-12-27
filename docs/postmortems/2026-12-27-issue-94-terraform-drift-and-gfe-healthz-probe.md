---
title: '사후 회고 수행서 #94: Terraform 드리프트 · 구 리비전 정체 · Cloud Run Google Frontend /healthz 차단'
description: 'GitHub Issue #94 (SEV-3 -> SEV-2)의 상단 요약문, 외부 링크 내재화 원문·로그·라이브 실측·Terraform 12건 변경 전수 표·3대 근본 원인·선행 수정·복구 체크리스트·종료 댓글 초안을 담은 완전 자족형 사후 회고 서류'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-27'
updated_date: '2026-12-27'
---

# 사후 회고 수행서 #94: Terraform 미적용 드리프트 · 구 리비전 정체 · Cloud Run Google Frontend `/healthz` 예약 경로 차단

<!-- [왜] GitHub Issue #94(SEV-3 -> SEV-2 격상)의 정확한 원인 규명과 안전한 서비스·인프라 복구를 수행하기 위해, 외부 GitHub 링크·런북·워크플로·실패 로그·커밋 차분·라이브 실측을 모두 단일 문서에 내재화한 첫 공식 자족형 사후 회고 서류를 작성한다. -->
<!-- [동작] 최상단 30초 요약문, Issue #94 원문과 선행 전례(#70·#61), 제어면 워크플로 동작 원리, 타임라인과 로컬 아카이브/라이브 curl 실측, 3대 근본 원인(5-Whys)과 Terraform 12건 전수 대조, 선행 코드 수정 내역, 남은 실클라우드 복구 절차 및 종료 댓글 초안을 완결 형태로 제공한다. -->
<!-- [확인] scripts/test_check_deploy_status.py, scripts/test_report_workflow_incident.py, scripts/test_pipeline_and_reports.py, npm --prefix frontend run verify, source-header lint --strict ., docsync check . --strict로 선행 수정 및 서류 정합성을 검증한다. -->
<!-- [한계] 본 서류 작성 시점은 선행 코드 수정 완료·실클라우드(terraform apply 및 deploy-cloudrun.yml) 적용 직전 단계이며, 실제 클라우드 복구 및 종료 판정 4항목 통과 후 복구 시각과 Run ID를 본 문서 7·8절과 Issue #94 댓글에 최종 기입한다. -->

> 상위 문서: [사후 회고 색인](README.md) · [표준 사후 회고 절차서](PROCEDURE.md) · [운영 장애 대응 아키텍처 및 런북](../runbooks/incident-response.md)

---

## 상단 요약문 (Executive Summary)

**한 줄 결론**: Issue `#94`는 실서비스 중단이나 고아 과금 누수(`$0.00 USD/월`)가 아닌, ① 미적용 Terraform 코드 드리프트(`5 to add, 7 to change, 0 to destroy`), ② 구 Cloud Run 리비전(`0dc647a`, `2026-12-24`) 미배포로 인한 `/.well-known/jwks.json` Next.js `HTTP 404`, ③ **조사 중 새로 발견한 코드 결함인 Google Cloud Run Google Frontend(GFE) `/healthz` 예약 경로 차단(`HTTP 404`)** 세 원인이 결합된 사건이다. 선행 코드 수정으로 `/healthz` 외부 프로브 결함과 인시던트 라벨 격상 누락을 먼저 해소했으며, 이후 `terraform apply`와 `deploy-cloudrun.yml` 실행으로 완전 복구·종료할 수 있다.

| 항목 | 요약 내용 |
| --- | --- |
| 대상 이슈 / 상태 | `coralstay/settlebook#94` (`OPEN`, `2026-12-26T06:23:51Z` 생성 → `2026-12-27T06:12:33Z` `SEV-2` 격상) |
| 심각도 추이 | 1차(`run 51908614448`): `SEV-3` (`PLAN_RC=2, AUDIT_RC=0`) → 2차(`run 52067183740`): `SEV-2` (`PLAN_RC=2, AUDIT_RC=1`) |
| 실서비스·데이터·비용 영향 | Cloud Run 3계층 `READY`, Cloud SQL `RUNNABLE`, 공개 루트(`/`) `HTTP 200`, 내부 격리 프로브 2종 `HTTP 404 PASS`, 고아 과금 누수 `$0.00 USD/월`, 삭제 예정 리소스 `0건`, 정산 차액 `0원` |
| 3대 근본 원인 | **원인 A**: PR `#89/#91/#92/#95/#97`의 Terraform 변경 12건 미적용 / **원인 B**: 라이브 `settlebook-web-00080-sig`(`0dc647a`)에 `/.well-known/jwks.json` 프록시 부재 / **원인 C (신규 발견)**: Cloud Run GFE가 `/healthz` 외부 요청을 컨테이너 도달 전 Google `HTTP 404`로 차단 |
| 선행 조치 완료 (본 PR) | `frontend/src/app/health/route.ts` 신설, 외부 프로브 6개소(`/healthz` → `/health`) 및 `web_origin_blocked_directly` 거짓 양성 수정, GFE `*z` 예약 경로 금지 회귀 가드 추가, `report_workflow_incident.py` 심각도 라벨 자동 격상 보강, 런북 4.1절 프로브 명칭 현행화 |
| 남은 복구 단계 (클라우드 실행) | ① 선행 수정 PR 병합 → ② `terraform -chdir=infra/terraform apply` (`5 add, 7 change`) → ③ `deploy-cloudrun.yml` (`prod`) 3계층 배포·승격 → ④ `drift-check.yml` (`PLAN_RC=0, AUDIT_RC=0`) 및 종료 판정 4항목 확인 → ⑤ Issue `#94` 종료 |

---

## 1. 사건 원문 및 선행 전례 (링크 내재화)

### 1.1 Issue `#94` 본문 원문 (`2026-12-26T06:23:51Z`, 작성자 `github-actions`, 라벨 `incident`, `SEV-3`)

```markdown
<!-- incident-key:drift-check-prod -->
## 자동 인시던트 보고 (`SEV-3`)

- 탐지 시각 (UTC): `2026-12-26T06:23:49Z`
- 중복 방지 키: `drift-check-prod`
- 워크플로 실행 로그: https://github.com/coralstay/settlebook/actions/runs/51908614448
- 대응 런북 (시나리오 6): docs/runbooks/incident-response.md

### 관측 요약
job_result=failure, PLAN_RC=2, AUDIT_RC=0

### 장애 종료 필수 판정 4항목 (Exit Criteria)
- [ ] rollout-control.yml (action=status): 3계층 stable=100%, 의도치 않은 canary·green 0건
- [ ] drift-check.yml: PLAN_RC: 0, AUDIT_RC: 0, 고아 자원 누수 $0.00 USD/월
- [ ] 라이브 HTTPS 및 내부 격리 프로브 5종 전원 PASS
- [ ] 영업일 1계층·2계층 3자 대사 MATCHED (discrepancyKrw=0)
- [ ] (SEV-1·SEV-2) 종료 후 48시간 이내 비난 없는 사후 회고(Blameless Post-Mortem) 기록
```

### 1.2 Issue `#94` 댓글 1 원문 (`2026-12-27T06:12:33Z`, 작성자 `github-actions`, `issuecomment-8113588104`)

```markdown
### 반복 이상 감지 (`SEV-2` · `2026-12-27T06:12:32Z`)
- 실행 로그: https://github.com/coralstay/settlebook/actions/runs/52067183740
job_result=failure, PLAN_RC=2, AUDIT_RC=1
```

### 1.3 동일 저장소 선행 이슈 전례

1. **Issue `#70` (`CLOSED`, `2026-12-23`, `SEV-3` 드리프트)**:
   - `2026-12-23T05:37Z` (`run 51257698070`, `PLAN_RC=2, AUDIT_RC=0`) 생성 → `06:22Z` (`run 51264910295`) 반복 감지 → Terraform 정합화 후 `07:00Z` (`run 51271200212`)에서 `PLAN_RC=0, AUDIT_RC=0` 통과 → `[AUTO-RECOVERED]` 자동 댓글 후 소유자(`coralstay`)가 검증 요약을 남기고 수동 종료.
2. **Issue `#61` (`CLOSED`, `2026-12-20`, `SEV-2` 카나리 자동 롤백)**:
   - `min_instance_count=0` 유휴 콜드 스타트 비대칭으로 `canary p95 3,617.24ms` 대 `stable p95 403.97ms`(`8.95x`)가 측정되어 `canary-watchdog.yml`이 자동 롤백한 사건.
   - 종료 시 이슈 댓글에 ① 요약 및 영향 범위, ② 타임라인(UTC/KST + Run ID), ③ 5-Whys 근본 원인, ④ 잘 동작한 방어선, ⑤ 재발 방지 조치, ⑥ 장애 종료 필수 판정 4항목 실측 증빙을 기록하고 종료.

---

## 2. 관련 제어면·워크플로 동작 맥락 (링크 내재화)

### 2.1 `.github/workflows/drift-check.yml`

- **실행 주기**: 매일 `00:30 UTC` (`09:30 KST`) 및 `workflow_dispatch`, `main` 브랜치 전용, 동시성 그룹 `drift-check-settlebook`(`cancel-in-progress: false`).
- **최소 권한 2잡 분리**:
  - `drift-and-live-check`: `contents: read`, `id-token: write`. 읽기 전용 계정 `settlebook-ci-drift-ro`(`GCP_DRIFT_SERVICE_ACCOUNT`)로 인증하며 **`terraform apply`는 절대 실행하지 않는다(`notify-only`)**.
  - `notify-incident`: `contents: read`, `issues: write`, `id-token` 미부여.
- **1단계 Terraform 드리프트 탐지**:
  - 원격 백엔드: GCS `${PROJECT_ID}-tfstate`, prefix `settlebook/prod`.
  - 명령: `terraform -chdir=infra/terraform plan -detailed-exitcode -lock=false -input=false -no-color ... > tf-drift-plan.txt 2>&1` (`0` = 일치, `2` = 드리프트, 그 외 = 오류).
  - 로그 출력 특성: 표준 출력에는 `tail -n 60 tf-drift-plan.txt`만 출력하고, 리소스 주소 요약(`grep -E '^(Plan:|  # |Warning:|╷|│|╵)'`)은 GitHub Step Summary에만 기록(아티팩트 미업로드).
  - `2026-12-27` 실행 변수: `deploy_mode=serverless`, `capacity_tier=tier0`, `db_tier=db-f1-micro`, `budget_currency=KRW`, `monthly_budget_amount=15000`, `enable_demo_profile=true`, `enable_frontend_cdn=false`, `restrict_internal_run_invoker=false`, `enable_otlp_export=false`, `db_deletion_protection=false`, `cloud_run_deletion_protection=false`.
- **2단계 라이브·고아 과금 자원 감사**:
  - `python3 scripts/check_deploy_status.py --project "${PROJECT_ID}" --region asia-northeast3 --capacity-tier "${CAPACITY_TIER}"`.
- **심각도 분기**: `PLAN_RC != 0` 단독 실패는 `SEV-3`, `AUDIT_RC != 0` 포함 실패는 `SEV-2`.

### 2.2 `scripts/report_workflow_incident.py`

- `incident` 라벨이 붙은 열린 이슈 중 `<!-- incident-key:<key> -->` 마커로 중복을 방지한다.
- **사건 당시 관측된 결함**: 2차 감지(`2026-12-27T06:12Z`)에서 심각도가 `SEV-3`에서 `SEV-2`로 상승했으나, 기존 코드는 댓글 본문에만 `SEV-2`를 적고 이슈 라벨에는 `SEV-2`를 추가하지 않아 이슈 목록에서는 여전히 `SEV-3`으로만 보였다. (본 선행 수정 PR에서 `should_escalate_severity_label` 및 `add_labels` 추가로 해소.)

### 2.3 `.github/workflows/deploy-cloudrun.yml`과 `terraform apply`의 분리

- `deploy-cloudrun.yml`은 수동 실행(`workflow_dispatch`) 시 Gradle JAR 빌드 → Docker 이미지 빌드 → Trivy CVE·CycloneDX SBOM·라이선스 검증 → Artifact Registry `@sha256` 푸시 → `gcloud run deploy` 3계층 카나리/블루-그린 배포만 수행하며 **`terraform apply`는 포함하지 않는다**.
- 반대로 `infra/terraform/cloudrun.tf`는 `lifecycle.ignore_changes`에 `template[0].containers[0].image`, `template[0].revision`, `scaling`, `traffic`을 지정하므로, `terraform apply`만으로는 컨테이너 이미지가 교체되지 않는다. 따라서 인프라 정합화(`terraform apply`)와 앱 배포(`deploy-cloudrun.yml`) 두 절차가 모두 필요하다.

---

## 3. 타임라인 및 실측 증거

### 3.1 타임라인 (`UTC` / `KST`)

| 시각 (UTC) | 시각 (KST) | 사건 / 커밋 / 실행 ID | 세부 내용 |
| --- | --- | --- | --- |
| `2026-12-24T14:09:47Z` | `12-24 23:09` | `deploy-cloudrun.yml` Run `51601596896` (`0dc647a`) | 마지막 클라우드 배포 성공. 라이브 Cloud Run 3계층(`web-00080-sig`, `api-00041-mov`, `sim-00048-wiy`)이 이 시점 이미지에 고정됨. |
| `2026-12-25T06:38:25Z` | `12-25 15:38` | `drift-check.yml` Run `51741003938` (`f2e84ef`) | 마지막 정상 통과(`PLAN_RC=0, AUDIT_RC=0`). |
| `2026-12-25T06:56Z` ~ `2026-12-26T05:48Z` | `12-25 15:56` ~ `12-26 14:48` | PR `#89`(`6acff57`), `#91`(`576655f`), `#92`(`022d816`), `#93`(`8ba6d19`) 병합 | 캐싱 3대 지표 메트릭·경보, `webhook_encryption_key` 감사 권한, 용량 계층(`tier0~2`), `disk_autoresize_limit=20`, `HIKARI_MAX_POOL_SIZE`, 프론트엔드 `/.well-known/jwks.json` 프록시 추가(클라우드 미적용·미배포). |
| `2026-12-26T06:22:02Z` | `12-26 15:22` | `drift-check.yml` Run `51908614448` (`8ba6d19`) | **1차 실패**: `PLAN_RC=2` (`3 to add, 6 to change, 0 to destroy`), `AUDIT_RC=0` (구 프로브 `/`, `/v3/api-docs`, `/sim/chaos` 모두 `PASS`). `06:23:51Z` Issue `#94` (`SEV-3`) 자동 생성. |
| `2026-12-26T07:38Z` ~ `2026-12-27T04:47Z` | `12-26 16:38` ~ `12-27 13:47` | PR `#95`(`3933f40`), `#96`(`8bef273`), `#97`(`369cd80`), `#98`(`7dfe6cb`) 병합 | Cycle 1~4 견고화 병합. PR `#97`에서 PostgreSQL 타임아웃 플래그 3종, `ci_drift_readonly` IAM 2종, `SIMULATOR_INTERNAL_IAM_AUTH_ENABLED` 추가 및 외부 프로브를 `/v3/api-docs`·`/sim/chaos` → `/healthz`·`/.well-known/jwks.json`으로 전환. |
| `2026-12-27T06:11:25Z` | `12-27 15:11` | `drift-check.yml` Run `52067183740` (`7dfe6cb`) | **2차 실패**: `PLAN_RC=2` (`5 to add, 7 to change, 0 to destroy`), `AUDIT_RC=1` (`web_healthz` `HTTP 404` `40.1ms`, `web_proxy_jwks` `HTTP 404` `259.5ms`). `06:12:33Z` Issue `#94`에 `SEV-2` 반복 이상 댓글 기록. |
| `2026-12-27T12:19:00Z` | `12-27 21:19` | 실패 로그 로컬 아카이브 저장 | `ci-log-archive`로 `51908614448`, `52067183740` 원시 로그 격리 보관 완료. |
| `2026-12-27T12:29:56Z` | `12-27 21:29` | 라이브 `curl` 헤더·본문 대조 실측 | `/healthz`가 Next.js가 아닌 Google Frontend(GFE) 예약 경로 차단 `404`임을 확정, `/.well-known/jwks.json`은 구 리비전(`0dc647a`) Next.js `404`임을 확정. |
| `2026-12-27T12:45Z` | `12-27 21:45` | 선행 코드 수정 및 본 사후 회고 서류 작성 | `/health` 비예약 경로 신설, 외부 프로브 6개소 교체, GFE 예약 경로 금지 회귀 가드, 라벨 자동 격상, 사후 회고 절차서·수행서 작성. |

### 3.2 로컬 아카이브 경로 및 실패 로그 발췌 (마스킹됨)

- 1차 아카이브: `~/Library/Logs/ci-archive/coralstay_settlebook/2026-12-26_run-51908614448_a1/{SUMMARY.md,failed.log}`
- 2차 아카이브: `~/Library/Logs/ci-archive/coralstay_settlebook/2026-12-27_run-52067183740_a1/{SUMMARY.md,failed.log}`

**2차 실행(`52067183740`) `failed.log` 발췌**

```text
  # google_sql_database_instance.postgres will be updated in-place
  ~ resource "google_sql_database_instance" "postgres" {
        id                             = "settlebook-pg-9623ed"
      ~ settings {
          ~ disk_autoresize_limit        = 0 -> 20
          + database_flags { name = "idle_in_transaction_session_timeout", value = "30000" }
          + database_flags { name = "lock_timeout", value = "5000" }
          + database_flags { name = "statement_timeout", value = "15000" }
        }
    }

Plan: 5 to add, 7 to change, 0 to destroy.
```

```text
# Settlebook 라이브 배포 및 고아 과금 자원 점검 (*** · asia-northeast3)
- 점검 시각 (UTC): 2026-12-27T06:12:20Z
- 종합 판정: FAIL | 기준 서버리스 월 정가: ~$15.25 USD/월 (크레딧 적용 시 $0.00) | 고아 자원 추정 누수: $0.00 USD/월

Cloud Run 리비전:
- external-simulator: READY | internal | 0/2 | ON | external-simulator-00048-wiy
- settlebook-api:     READY | internal | 0/2 | ON | settlebook-api-00041-mov
- settlebook-web:     READY | all      | 0/2 | ON | settlebook-web-00080-sig

Cloud SQL:
- settlebook-pg-9623ed | POSTGRES_18 | db-f1-micro | ZONAL | PRIVATE_ONLY | RUNNABLE

고아 과금 자원 5종: GKE 0, 외부 고정 IP 0, 로드밸런서 포워딩 규칙 0, VPC Connector 0, 매분 Scheduler 0 -> 전원 PASS

라이브 HTTPS 및 내부 격리 프로브:
- web_root                        200 (기대 200)     4704.9ms  PASS
- web_healthz                     404 (기대 200)       40.1ms  FAIL
- web_proxy_jwks                  404 (기대 200)      259.5ms  FAIL
- internal_api_blocked_externally 404 (기대 404/403)  404.9ms  PASS
- internal_sim_blocked_externally 404 (기대 404/403)  406.1ms  PASS
```

### 3.3 `2026-12-27T12:29:56Z` 라이브 `curl` 대조 실측 (핵심 증거)

1. **`GET https://settlebook-web-nwdgfa6bwq-du.a.run.app/healthz`**:
   ```http
   HTTP/2 404
   content-type: text/html; charset=UTF-8
   referrer-policy: no-referrer
   content-length: 1568
   ```
   - 본문: Google 기본 404 오류 페이지 (`The requested URL /healthz was not found on this server.`), Next.js 보안 헤더(`x-frame-options`, `content-security-policy`, `vary: rsc`) 전무.
   - 판정: **요청이 Cloud Run 컨테이너에 도달하기 전 Google Frontend(GFE) 계층에서 플랫폼 예약 경로로 차단됨.**
2. **`GET https://settlebook-web-nwdgfa6bwq-du.a.run.app/.well-known/jwks.json`**:
   ```http
   HTTP/2 404
   x-frame-options: DENY
   x-content-type-options: nosniff
   content-security-policy: default-src 'self'; script-src 'self' 'nonce-...' 'strict-dynamic'; ...
   vary: rsc, next-router-state-tree, next-router-prefetch, next-router-segment-prefetch, Accept-Encoding
   content-type: text/html; charset=utf-8
   ```
   - 본문: Next.js App Router 404 HTML (`404: This page could not be found.`).
   - 판정: **요청이 `settlebook-web-00080-sig`(`0dc647a`) 컨테이너에는 정상 도달했으나, 구 리비전 프록시 접두사 목록에 `/.well-known/jwks.json`이 없어 Next.js 404 반환.**

---

## 4. 3대 근본 원인 분석 (`5-Whys`) 및 변경 내역 전수 대조

### 4.1 원인 A — 미적용 Terraform 코드 드리프트 (`PLAN_RC=2`, `5 to add, 7 to change, 0 to destroy`)

1. **Why 1**: `drift-check.yml`이 `PLAN_RC=2`를 반환했다. → GCS 원격 `tfstate`·실제 GCP 리소스와 `main`의 `infra/terraform/*.tf` 사이에 12개 리소스 차이가 존재했다.
2. **Why 2**: 왜 12개 리소스 차이가 누적되었는가 → `2026-12-25`~`2026-12-26` 동안 PR `#89`, `#91`, `#92`, `#95`, `#97`이 `infra/terraform/`을 연속 변경했으나 `terraform apply`가 실행되지 않았다.
3. **Why 3**: 왜 병합 시 자동 적용되지 않았는가 → 보안·비용 보호 설계상 `drift-check.yml`은 읽기 전용(`notify-only`)이고 `deploy-cloudrun.yml`은 컨테이너 리비전 배포만 담당한다.
4. **구조적 원인**: `infra/terraform/*.tf` 변경 PR이 연속 병합될 때 "미적용 Terraform 변경 누적"을 작업 종료 체크리스트로 묶어 추적하는 운영 루틴이 없었다.

**Terraform `tier0` 변경 예정 12건 전수 대조표 (`f2e84ef..7dfe6cb`)**

| 구분 | 리소스 주소 | 소스 위치 | 변경 내용 (원인 PR) |
| --- | --- | --- | --- |
| Add 1 | `google_logging_metric.cache_hit_ratio_degraded[0]` | [monitoring.tf](../../infra/terraform/monitoring.tf#L82-L95) | 캐시 폴스루·Valkey Fail-Open·Cloud CDN 퍼지 실패 로그 메트릭 추가 (PR `#89`/`#91`) |
| Add 2 | `google_monitoring_alert_policy.cache_hit_ratio_degraded[0]` | [monitoring.tf](../../infra/terraform/monitoring.tf#L97-L128) | Control Metric #1(`cache_fallthrough_ratio`) 경보 정책 추가 (PR `#89`/`#91`) |
| Add 3 | `google_secret_manager_secret_iam_member.ci_drift_secret_versions["webhook_encryption_key"]` | [iam_wif.tf](../../infra/terraform/iam_wif.tf#L247-L260) | 드리프트 감사 계정에 `settlebook-webhook-encryption-key` 읽기 권한 부여 (`failed.log` 직접 관측) |
| Add 4 | `google_project_iam_member.ci_drift_readonly_roles["roles/memorystore.viewer"]` | [iam_wif.tf](../../infra/terraform/iam_wif.tf#L237) | 드리프트 감사 계정에 Memorystore 조회 권한 추가 (PR `#97`) |
| Add 5 | `google_project_iam_member.ci_drift_readonly_roles["roles/networkconnectivity.viewer"]` | [iam_wif.tf](../../infra/terraform/iam_wif.tf#L238) | 드리프트 감사 계정에 Network Connectivity 조회 권한 추가 (PR `#97`) |
| Change 1 | `google_sql_database_instance.postgres` (`settlebook-pg-9623ed`) | [cloudsql.tf](../../infra/terraform/cloudsql.tf#L28-L80) | `disk_autoresize_limit: 0 -> 20` (PR `#92`) + PostgreSQL `database_flags` 3종(`statement_timeout=15000`, `lock_timeout=5000`, `idle_in_transaction_session_timeout=30000`, PR `#97`, `failed.log` 직접 관측) |
| Change 2 | `google_cloud_run_v2_service.api[0]` | [cloudrun.tf](../../infra/terraform/cloudrun.tf#L205-L208) | `HIKARI_MAX_POOL_SIZE` 환경 변수 등 용량 프로파일 연동 (PR `#92`) |
| Change 3 | `google_cloud_run_v2_service.simulator[0]` | [cloudrun.tf](../../infra/terraform/cloudrun.tf#L78-L81) | `SIMULATOR_INTERNAL_IAM_AUTH_ENABLED` 환경 변수 추가 (PR `#97`) |
| Change 4 | `google_logging_metric.api_severe_errors[0]` | [monitoring.tf](../../infra/terraform/monitoring.tf#L56) | 로그 필터에 `jsonPayload."log.level"="ERROR"` 조건 추가 (PR `#91`) |
| Change 5 | `google_monitoring_alert_policy.cloudsql_disk_and_connections` | [monitoring.tf](../../infra/terraform/monitoring.tf#L162-L206) | 표시 이름·조건 설명·문서화 `Control Metric #2 db_saturation` 반영 (`failed.log` 직접 관측) |
| Change 6 | `google_monitoring_alert_policy.api_severe_errors[0]` | [monitoring.tf](../../infra/terraform/monitoring.tf#L367) | 문서화 `Control Metric #3 shed_rate` 반영 (PR `#91`) |
| Change 7 | `google_monitoring_alert_policy.cloudrun_scaleout_pressure[0]` | [monitoring.tf](../../infra/terraform/monitoring.tf#L447) | 문서화에 `evaluate_capacity_tier.py` 실행 안내 추가 (PR `#92`) |

### 4.2 원인 B — 라이브 Cloud Run 구 리비전 정체 (`web_proxy_jwks` Next.js HTTP 404)

1. **Why 1**: `web_proxy_jwks` (`/.well-known/jwks.json`)가 `HTTP 404`를 반환했다. → 실행 중인 `settlebook-web-00080-sig` 컨테이너가 해당 경로를 `settlebook-api`로 프록시하지 않았다.
2. **Why 2**: 왜 프록시하지 않았는가 → `settlebook-web-00080-sig`는 `2026-12-24` 배포본(`0dc647a`)이며 당시 `frontend/src/lib/runtime-proxy.ts`의 `API_PROXY_PREFIXES`는 `["/api", "/webhooks", "/swagger-ui", "/v3/api-docs"]`뿐이었다. `/.well-known/jwks.json`은 이후 PR `#89`(`6acff57`)에서 추가되었으나 Cloud Run 재배포가 아직 실행되지 않았다.
3. **Why 3**: 왜 미배포 상태에서 점검이 실패했는가 → PR `#97`이 `scripts/check_deploy_status.py`의 프로브를 새 경로로 먼저 교체했고, 일간 `drift-check.yml`은 최신 `main` 스크립트로 구 라이브 리비전을 점검했다.
4. **구조적 원인**: 신규 엔드포인트로 라이브 감시 프로브를 전환할 때 "신규 엔드포인트 배포 선행 → 프로브 전환" 순서가 강제되지 않았다.

### 4.3 원인 C (신규 발견 운영 결함) — Cloud Run Google Frontend(GFE) `/healthz` 예약 경로 차단

1. **Why 1**: `frontend/src/app/healthz/route.ts`가 `2026-12-14`(`0dc647a` 이전)부터 이미 배포본에 포함되어 있었는데도 `web_healthz`가 `HTTP 404`(`40.1ms`)를 반환했다. → 요청이 컨테이너에 도달하기 전 Cloud Run 앞단 Google Frontend(GFE)가 차단했다.
2. **Why 2**: 왜 GFE가 차단했는가 → Google Cloud Run 공식 Known Issues 문서상 `/_ah/*` 및 `/healthz`를 포함한 일부 `z`로 끝나는 경로는 플랫폼 예약 경로이며, 외부 요청을 GFE가 Google 기본 `404`로 즉시 종료한다(로컬호스트 `127.0.0.1:3100`, GKE, Cloud Run 컨테이너 내부 `startup_probe`/`liveness_probe`에서는 정상 통과).
3. **Why 3**: 왜 테스트·CI가 놓쳤는가 → Playwright 종단간 테스트는 로컬 standalone 서버(`127.0.0.1:3100`)만 호출하고, `scripts/test_*.py`는 HTTP 응답을 모의(mock)하여 GFE 동작이 재현되지 않았다.
4. **Why 4 (연쇄 위험 및 거짓 양성 결함)**: 동일한 `/healthz` 외부 프로브가 아래 6개 지점에 모두 존재해, **이 결함을 먼저 고치지 않고 `deploy-cloudrun.yml`을 실행하면 배포 자체가 실패·자동 중단**된다.
   - `scripts/check_deploy_status.py:415` (`web_healthz` 영구 `404 FAIL`)
   - `scripts/check_deploy_status.py:418` (`web_origin_blocked_directly`가 `/healthz`에 `404`를 기대해 `ingress=all`이어도 GFE `404`로 **거짓 양성 PASS** 발생)
   - `.github/workflows/deploy-cloudrun.yml:402`, `L663` (`dev` 프리뷰 및 `prod` 블루-그린 합성 프로브 15건 중 5건 영구 실패)
   - `.github/workflows/rollout-control.yml:203` (`cutover-green` 전환 직후 프로브 영구 실패)
   - `deploy/rollout.json:60` (`canary-watchdog.yml` 30분 주기 합성 프로브 영구 실패 → 카나리 자동 롤백 유발)
   - `scripts/verify_caching_strategy_live.py:324` (라이브 Cloud Run 주소 대상 실행 시 실패)
5. **구조적 원인**: Cloud Run 플랫폼 예약 경로 제약(`/_ah/*`, `/*z`)을 차단하는 정적·단위 회귀 테스트가 없었고, 외부 프로브 변경 시 라이브 `curl` 1회 검증이 누락되었다.

---

## 5. 잘 동작한 방어선

1. **자동 적용 금지(`notify-only`) + 최소 권한 읽기 전용 감사**: `drift-check.yml`이 임의로 인프라를 변경하지 않으면서 1차(`PLAN_RC=2`)·2차(`PLAN_RC=2, AUDIT_RC=1`) 이상을 정확히 포착해 Issue `#94`에 누적 기록했다.
2. **고아 과금 자원·내부 격리 5종 동시 실측**: `scripts/check_deploy_status.py`가 고아 자원 누수 `$0.00 USD/월`과 내부 서비스 외부 차단 `PASS`를 함께 보고해 실서비스 비상 롤백 같은 과잉 대응을 피할 수 있었다.
3. **복구 전 라이브 `curl` 원문 대조**: 추측에 의존해 `deploy-cloudrun.yml`을 즉시 실행하지 않고 응답 헤더를 직접 확인함으로써, 배포 중단을 유발할 GFE `/healthz` 예약 경로 결함을 사전에 분리·수정했다.

---

## 6. 대응 런북 시나리오 6 · 종료 판정 4항목 내재화 및 선행 수정 내역

### 6.1 런북 시나리오 6 및 종료 판정 4항목 (`docs/runbooks/incident-response.md` 발췌)

- **시나리오 6 절차**: ① `scripts/check_deploy_status.py`로 고아 과금 자원 5종 실측(`$0.00/월` 확인 완료) → ② 미등록 과금 자원 삭제(0건) → ③ `terraform plan` 검토 후 수동 `terraform apply` 정합화 → ④ `gh workflow run drift-check.yml --ref main` 재실행으로 `PLAN_RC: 0, AUDIT_RC: 0` 복귀 확인.
- **장애 종료 필수 판정 4항목**:
  1. `rollout-control.yml` (`action=status`): 3계층 `stable=100%`, 의도치 않은 활성 `canary`·`green` `0건`.
  2. `drift-check.yml`: `PLAN_RC: 0`, `AUDIT_RC: 0`, 고아 자원 누수 `$0.00 USD/월`.
  3. 라이브 HTTPS 및 내부 격리 프로브 5종(`web_root 200`, `web_health 200`, `web_proxy_jwks 200`, `internal_api_blocked_externally 404/403`, `internal_sim_blocked_externally 404/403`) 전원 `PASS`.
  4. 해당 영업일 1계층·2계층 3자 대사 `status=MATCHED`, `discrepancyKrw=0`, `missingOrdersCount=0`, `orphanInErpCount=0`.

### 6.2 선행 코드 수정 완료 내역 (복구 경로 차단 결함 선제 해소)

| 영역 | 변경 파일 | 해결 내용 |
| --- | --- | --- |
| 프론트엔드 비예약 헬스 라우트 | [health/route.ts](../../frontend/src/app/health/route.ts), [robots.ts](../../frontend/src/app/robots.ts), [cdn-assets.ts](../../frontend/src/lib/cdn-assets.ts), [dp-state-graph.ts](../../frontend/src/test/dp-state-graph.ts), [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts), [platform.spec.ts](../../frontend/e2e/platform.spec.ts) | Cloud Run GFE 비예약 경로 `GET /health` (`HTTP 200`, `Cache-Control: no-store`, `"ok\n"`) 신설(기존 `/healthz`는 컨테이너 내부 프로브·GKE 하위 호환 유지) 및 크롤러/오픈 리다이렉트/아키텍처/E2E 계약 반영 |
| Cloud Run 외부 프로브 6개소 전환 | [check_deploy_status.py](../../scripts/check_deploy_status.py), [deploy/rollout.json](../../deploy/rollout.json), [deploy-cloudrun.yml](../../.github/workflows/deploy-cloudrun.yml), [rollout-control.yml](../../.github/workflows/rollout-control.yml), [verify_caching_strategy_live.py](../../scripts/verify_caching_strategy_live.py) | 외부 프로브를 `/healthz` → `/health`로 전면 교체, `web_origin_blocked_directly` 거짓 양성 해소, `is_cloud_run_reserved_external_path` 판별 함수 도입 |
| 심각도 라벨 자동 격상 | [report_workflow_incident.py](../../scripts/report_workflow_incident.py), [test_report_workflow_incident.py](../../scripts/test_report_workflow_incident.py) | 반복 이상 감지 시 심각도가 상승(`SEV-3 -> SEV-2`)하면 기존 열린 이슈에 격상 라벨을 자동 추가(하향 변경은 미실행) |
| 영구 회귀 테스트 | [test_check_deploy_status.py](../../scripts/test_check_deploy_status.py), [test_pipeline_and_reports.py](../../scripts/test_pipeline_and_reports.py), [test_verify_caching_strategy_live.py](../../scripts/test_verify_caching_strategy_live.py) | `deploy/rollout.json`, `deploy-cloudrun.yml`, `rollout-control.yml`, `check_deploy_status.py`에서 GFE 예약 경로(`/healthz`, `/_ah/*`, `/*z`) 재유입 영구 차단 및 사후 회고 절차서·런북 계약 검증 |
| 런북·문서 정합화 | [incident-response.md](../runbooks/incident-response.md), [SLA_SLO_CONTRACT.md](../SLA_SLO_CONTRACT.md), [SYSTEM_STRATEGIES_ROADMAP.md](../SYSTEM_STRATEGIES_ROADMAP.md), [08_adversarial_falsification_experiments.md](../anatomy/08_adversarial_falsification_experiments.md), [README.md](../README.md) | 런북 4.1절 구 프로브 명칭 현행화, 표준 사후 회고 절차서(`docs/postmortems/PROCEDURE.md`) 연계, 색인 등록 |

### 6.3 5항목 문서 품질 루브릭 자가 채점 (`PROCEDURE.md` 제4.1절 기준)

| 평가 차원 | 판정 | 근거 |
| :--- | :---: | :--- |
| 1. 영향의 정량성 (`Impact Assessment`) | `PASS` | `web_root 200`, `web_healthz 404 (40.1ms)`, `web_proxy_jwks 404 (259.5ms)`, 고아 누수 `$0.00/월`, `5 add / 7 change / 0 destroy`, 정산 차액 `0원` 명시 |
| 2. 타임라인의 1차 증거 기반성 (`Timeline Accuracy`) | `부분 PASS` | `51601596896`~`52067183740` Run ID·커밋 해시·로컬 아카이브 경로·라이브 `curl` 헤더 기록 완료; 최종 복구 Run ID·시각은 클라우드 적용 직후 기입 예정 |
| 3. 시스템 원인 깊이 (`Contributing Factor Depth`) | `PASS` | 단일 원인으로 축소하지 않고 원인 A(미적용 드리프트)·B(구 리비전 정체)·C(GFE `/healthz` 예약 경로 차단 + 거짓 양성) 3축 및 테스트 공백 분리 |
| 4. 비난 없는 서술 (`Blameless Tone`) | `PASS` | 개인·에이전트 비난 표현 0건, 시스템·파이프라인·플랫폼 제약 사실 중심 건조 서술 |
| 5. 검증 가능한 재발 방지 조치 (`Actionable AIs`) | `PASS` | `/health` 라우트, 외부 프로브 6개소 전환, GFE `*z` 예약 경로 금지 회귀 테스트, 심각도 라벨 자동 격상, 사후 회고 절차서·계약 테스트 PR `#101` 착근 |

---

## 7. 남은 실클라우드 복구 실행 체크리스트

선행 수정 PR이 Continuous Integration (지속적 통합) 9종 통과 후 `main`에 병합되면, 아래 순서로 실클라우드 정합화와 종료 판정을 수행한다.

1. **1단계 — Terraform 원격 상태 정합화 (`PLAN_RC: 2 -> 0`)**:
   ```bash
   terraform -chdir=infra/terraform init -input=false \
     -backend-config="bucket=${GCP_PROJECT_ID}-tfstate" \
     -backend-config="prefix=settlebook/prod"

   terraform -chdir=infra/terraform plan -lock=false -input=false \
     -var="project_id=${GCP_PROJECT_ID}" \
     -var="region=asia-northeast3" \
     -var="deploy_mode=serverless" \
     -var="capacity_tier=tier0" \
     -var="db_tier=db-f1-micro" \
     -var="enable_demo_profile=true" \
     -var="enable_frontend_cdn=false" \
     -var="restrict_internal_run_invoker=false" \
     -var="enable_otlp_export=false" \
     -var="db_deletion_protection=false" \
     -var="cloud_run_deletion_protection=false" \
     -var="tfstate_bucket=${GCP_PROJECT_ID}-tfstate" \
     -var="billing_account_id=${GCP_BILLING_ACCOUNT_ID}" \
     -var="budget_currency=KRW" \
     -var="monthly_budget_amount=15000" \
     -var="alert_email=${GCP_ALERT_EMAIL:-}" \
     -var="alert_webhook_url=${GCP_ALERT_WEBHOOK_URL:-}"
   ```
   - `Plan: 5 to add, 7 to change, 0 to destroy`를 확인한 뒤 동일 변수로 `terraform -chdir=infra/terraform apply` 실행.
2. **2단계 — Cloud Run 3계층 정식 배포 (`AUDIT_RC: 1 -> 0`)**:
   ```bash
   gh workflow run deploy-cloudrun.yml --ref main \
     -f deploy_env=prod \
     -f deploy_strategy=canary \
     -f target_tier=all-sequential
   ```
   - GitHub Environment `production` 승인 후 카나리 관찰·단계 승격(`rollout-control.yml`)을 거쳐 3계층 모두 최신 리비전 `stable=100%` 전환.
3. **3단계 — 종료 판정 4항목 실측 검증**:
   ```bash
   gh workflow run rollout-control.yml --ref main -f action=status
   gh workflow run drift-check.yml --ref main
   curl -sS -i https://settlebook-web-nwdgfa6bwq-du.a.run.app/health
   curl -sS -i https://settlebook-web-nwdgfa6bwq-du.a.run.app/.well-known/jwks.json
   ```
   - `drift-check.yml` `PLAN_RC=0`, `AUDIT_RC=0`, `[AUTO-RECOVERED]` 자동 댓글, 1·2계층 3자 대사 `MATCHED`(`discrepancyKrw=0`) 확인.
4. **4단계 — 본 문서 최종 시각·Run ID 보완 및 Issue `#94` 종료 댓글 게시 후 닫기**.

---

## 8. Issue `#94` 종료 댓글 초안 (클라우드 복구 완료 직후 수치 기입)

```markdown
## 비난 없는 사후 회고 (Blameless Post-Mortem) 및 장애 종료 판정

> 전체 자족형 사후 회고 서류: `docs/postmortems/2026-12-27-issue-94-terraform-drift-and-gfe-healthz-probe.md`
> 표준 사후 회고 절차서: `docs/postmortems/PROCEDURE.md`

### 1. 요약 및 영향 범위
- **심각도**: `SEV-3` (`2026-12-26T06:23:49Z`, Run `#51908614448`) → `SEV-2` (`2026-12-27T06:12:32Z`, Run `#52067183740`)
- **완전 해소 시각**: `<UTC / KST 기입>`
- **실서비스·정산·비용 영향**: 공개 루트(`/`) `HTTP 200` 정상 유지, 내부 격리 프로브 2종 `PASS`, 고아 과금 자원 누수 `$0.00 USD/월`, 삭제 예정 인프라 `0건`, 정산 차액 `0원`.

### 2. 3대 근본 원인 요약
1. **Terraform 미적용 드리프트 (`PLAN_RC=2`)**: PR `#89`·`#91`·`#92`·`#95`·`#97`의 12개 리소스 변경(`5 to add, 7 to change, 0 to destroy`)이 수동 `terraform apply` 없이 누적.
2. **구 리비전 정체 (`web_proxy_jwks` Next.js 404)**: 라이브 `settlebook-web-00080-sig`(`0dc647a`, `2026-12-24`)에 PR `#89`에서 추가된 `/.well-known/jwks.json` 프록시 경로가 미배포.
3. **Cloud Run Google Frontend 예약 경로 결함 (`web_healthz` GFE 404)**: Cloud Run GFE가 `/healthz` 외부 요청을 컨테이너 도달 전 `HTTP 404`로 차단하며, 동일 결함이 `check_deploy_status.py`·`deploy-cloudrun.yml`·`rollout-control.yml`·`deploy/rollout.json`에 존재.

### 3. 재발 방지 조치 (완료)
- 선행 수정 PR `#<번호>`: `GET /health` 비예약 경로 신설, 외부 프로브 6개소 전환, `web_origin_blocked_directly` 거짓 양성 해소, GFE `*z` 예약 경로 금지 회귀 테스트, `report_workflow_incident.py` 심각도 라벨 자동 격상, 표준 사후 회고 절차서(`docs/postmortems/PROCEDURE.md`) 및 수행서 작성.

### 4. 장애 종료 필수 판정 4항목 확인 결과
- [x] `rollout-control.yml` (`action=status`, Run `#<ID>`): 3계층 `stable=100%`, 의도치 않은 활성 `canary`·`green` `0건`.
- [x] `drift-check.yml` (Run `#<ID>`): `PLAN_RC: 0`, `AUDIT_RC: 0`, 고아 자원 추정 누수 `$0.00 USD/월`.
- [x] 라이브 HTTPS 및 내부 격리 프로브 5종 전원 `PASS` (`web_root 200`, `web_health 200`, `web_proxy_jwks 200`, `internal_api_blocked_externally 404`, `internal_sim_blocked_externally 404`).
- [x] 영업일 1계층·2계층 3자 대사 `MATCHED` (`discrepancyKrw=0`).
- [x] (`SEV-2`) 종료 후 48시간 이내 비난 없는 사후 회고 기록 완료.
```
