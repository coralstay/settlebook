---
title: Settlebook 배포 전략 — 서버리스 카나리 배포 및 A/B 테스트 결합 명세
description: '카나리 배포를 A/B 테스트에 활용하는 업계 1차 근거·직접 검증 링크와 Settlebook Cloud Run 3계층 서버리스 카나리·승인 게이트·롤백 전략 단일 명세'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2026-12-19'
---

# Settlebook 배포 전략 — 서버리스 카나리 배포 및 A/B 테스트 결합 명세

이 문서는 **① "카나리 배포를 A/B 테스트에 함께 태우는 방식이 실제로 쓰이는가?"에 대한 1차 공식 출처 검증 링크**와 **② `settlebook` Google Cloud Run 3계층 서버리스 배포·카나리·승인 게이트·롤백 전략의 단일 정본(Single Source of Truth)**을 한 파일로 정리합니다.

---

## 1. 사실 확인 (Fact-Check): 카나리 배포를 A/B 테스트에 활용하는 방식은 사실인가?

**결론: 사실입니다.** 다만 아무 조건 없이 `1%` 무작위 카나리를 곧바로 A/B 테스트로 쓰는 것이 아니라, **점진적 배포(Progressive Delivery) 인프라의 트래픽 분할·대조군(`baseline`)·세션 고정(Session Affinity) 메커니즘을 결합**해 단계별로 역할(`1%~5%` 안전성 가드레일 → `50:50` 또는 헤더/쿠키 고정 A/B 실험 창)을 나누는 방식이 오픈소스 표준과 빅테크 실무에서 정립되어 있습니다.

아래 모든 링크는 **2026-12-19 기준 실시간 `HTTP 200` 응답을 직접 확인한 1차 정본 출처**이며, 클릭해 원문을 바로 검증할 수 있습니다.

| 출처 · 조직 | 1차 정본 검증 링크 | 원문에서 직접 확인할 사실 · 근거 |
| :--- | :--- | :--- |
| **Google Cloud Run 공식 문서** | [Rollbacks, gradual rollouts, and traffic migration](https://docs.cloud.google.com/run/docs/rollouts-rollbacks-traffic-migration) | Cloud Run 리비전 트래픽 분할(`gcloud run services update-traffic --to-revisions=...`)과 리비전 태그(`--tag`)를 점진적 롤아웃(카나리)·롤백·트래픽 분할 실험의 기본 메커니즘으로 명시 |
| **Google Cloud Run 세션 고정 문서** | [Configure session affinity](https://docs.cloud.google.com/run/docs/configuring/session-affinity) | Cloud Run `session_affinity`가 **최선형(Best-effort)** 쿠키 기반 고정임을 명시(인스턴스 스케일-투-제로·재시작 시 재할당 가능 → 엄밀한 다중 페이지 A/B 시 엣지/앱 해시 고정 필요 근거) |
| **Flux Flagger 공식 문서** *(CNCF 생태계)* | [Flagger Deployment Strategies — A/B Testing](https://docs.flagger.app/usage/deployment-strategies#a-b-testing) | `Canary` 커스텀 리소스 자체에 **`A/B Testing`** 모드가 1급 전략으로 내장됨. `spec.analysis.match`에 HTTP 헤더(`x-canary`)나 쿠키(`canary=always`) 조건을 지정하면 카나리 컨트롤러가 세션 고정 기반 A/B 실험으로 전환 |
| **Argo Rollouts 공식 문서** *(CNCF)* | [Argo Rollouts Canary](https://argo-rollouts.readthedocs.io/en/stable/features/canary/) · [Argo Rollouts Experiment](https://argo-rollouts.readthedocs.io/en/stable/features/experiment/) | 카나리 단계 도중 `Experiment` 리소스로 기존 버전(`baseline`)과 신규 버전(`canary`)을 나란히 실행하고 `AnalysisRun`으로 동시 메트릭·A/B 비교 후 승격·롤백 |
| **Google Site Reliability Engineering (사이트 신뢰성 공학) 워크북** | [Google SRE Workbook — Canarying Releases](https://sre.google/workbook/canarying-releases/) | 카나리 릴리스를 **"일부 사용자 집단에 대한 제어된 실험(A/B 비교)"** 관점으로 설명하며, 시간대별 트래픽 교란을 막기 위한 동일 시점 대조군 비교와 자동화 검증 원칙을 명세 |
| **Netflix & Google — Kayenta (자동 카나리 분석)** | [Google Cloud & Netflix Kayenta 공식 발표](https://cloud.google.com/blog/products/gcp/introducing-kayenta-an-open-automated-canary-analysis-tool-from-google-and-netflix) · [Spinnaker Kayenta 가이드](https://spinnaker.io/docs/guides/user/canary/) · [spinnaker/kayenta GitHub](https://github.com/spinnaker/kayenta) | 동일 규모 전용 `baseline`(A) 대 `canary`(B) 클러스터의 시계열 지표에 비모수 **Mann-Whitney U 검정(맨-휘트니 U 검정)**을 적용해 자동 승격/롤백을 판정하며, 판정기 오탐 검증용 **A/A 테스트**를 권장 |
| **Martin Fowler** | [CanaryRelease](https://martinfowler.com/bliki/CanaryRelease.html) · [Feature Toggles](https://martinfowler.com/articles/feature-toggles.html) | 카나리 릴리스와 A/B 테스트가 **트래픽 라우팅 메커니즘을 공유**함을 명시하면서도, 목적(운영 리스크 완화 vs 제품 가설 검정)과 기능 토글(Feature Toggle) 분리 원칙을 구분 |
| **Ron Kohavi · Diane Tang · Ya Xu** *(Microsoft · Google · LinkedIn)* | [Trustworthy Online Controlled Experiments 공식 안내](https://experimentguide.com/) · [Cambridge University Press 정본](https://www.cambridge.org/core/books/trustworthy-online-controlled-experiments/D97B26382EB0EB2DC2019A7A7B518F59) | 점진적 노출 램프업(`1% → 5% → 10% → 50%`)과 온라인 A/B 실험을 단일 파이프라인으로 통합하는 표준 방법론 정립(초기 `1~5%` 안전성 검증, `50:50` 최대 검정력 판정, 표본 비율 불일치·심슨의 역설 차단) |

---

## 2. 왜 이 전략이 필요한가 (Why · 문제와 설계 배경)

1. **전면 배포(Big Bang) 장애 위험 차단**: 3자 대사 회계·정산 시스템(`settlebook`)은 배포 직후 오류·응답 지연·인스턴스 크래시가 전체 사용자에게 전파되기 전에 소규모 비율(`1%`)에서 조기 차단하고 10~20초 내에 직전 안정 리비전(`prev-stable`)으로 복구할 수 있어야 합니다.
2. **내부 계층(`ingress: internal`)과 외부 게이트웨이(`ingress: all`)의 비대칭 해소**:
   - 실제 운영 배포 실측([Run #50300128795](https://github.com/coralstay/settlebook/actions/runs/50300128795))에서 확인된 바와 같이, 외부 러너에서 직접 합성 프로브를 보낼 수 없는 내부 전용 계층(`external-simulator`, `settlebook-api`)에 외부 트래픽 기반 `min_canary_requests: 15`를 그대로 걸면 유휴 시간대(요청 0건)에 `BLOCKED_INCONCLUSIVE (최소 표본 부족 0 < 15)`로 교착됩니다.
   - 반면 외부 공개 게이트웨이(`settlebook-web`)는 읽기 전용 합성 프로브 3종 × 5라운드 = **15건**을 직접 실행해 `min_canary_requests: 15` (S01 맹목 승격 차단)를 항상 충족할 수 있습니다.
3. **월 $10 이하 서버리스 비용 가드 유지**: 별도 상시 VPC Connector · Private Build Pool · 상시 로드밸런서(월 $18+)를 추가하지 않고 Google Cloud Run 네이티브 기능만으로 안전한 점진 배포와 A/B 확장을 모두 달성해야 합니다.

---

## 3. 어떻게 동작하는가 (How · Settlebook 3계층 배포 및 카나리-A/B 흐름)

```mermaid
flowchart TD
    PUSH["단기 브랜치 PR -> main Squash 병합 (서명 필수)"] --> CI["ci.yml (Java 25 · Next.js · Playwright · Terraform · Trivy · License)"]
    CI --> DISPATCH["사람 수동 실행: deploy-cloudrun.yml (dev / prod)"]
    DISPATCH --> GATE{"GitHub Environment: production (coralstay 승인 필수)"}
    GATE -->|승인| BUILD["이미지 3종 빌드 -> Trivy CVE -> CycloneDX SBOM -> SPDX 라이선스 -> @sha256 푸시 -> SLSA v1.0 증명"]
    BUILD --> SIM["Tier 1: external-simulator (internal) — Ready 확인 · prev-stable 보존 · 100% 선행 전환"]
    SIM --> API["Tier 2: settlebook-api (internal) — Ready 확인 · prev-stable 보존 · 100% 선행 전환"]
    API --> WEB["Tier 3: settlebook-web (all) — 워밍업 3회 + 합성 프로브 15건 -> 99% stable : 1% canary + 120s 관찰"]
    WEB -->|장애 · 실패| RB["Safety Cleanup Rollback (S11): web -> api -> simulator 전부 prev-stable=100% 자동 복구"]
    WEB -->|정상| STEP5["rollout-control.yml (production 승인): 1% -> 5% -> 25%"]
    STEP5 --> AB50["50% : 50% 정지 구간 — K_REVISION 기준 A(stable) vs B(canary) 실험 판정 창"]
    AB50 -->|B 우세 · 비열등| PROMOTE["rollout-control.yml (promote): 신규 100% 승격 (prev-stable 보존)"]
    AB50 -->|B 열화 · 이상| MANUAL_RB["rollout-control.yml (rollback): 10~20초 내 prev-stable 100% 복구"]
```

### 3.1 계층별 배포 계약 ([deploy-cloudrun.yml](../.github/workflows/deploy-cloudrun.yml) · [rollout.json](../deploy/rollout.json))

| 순서 | 서비스 | 노출(`ingress`) | 배포 및 승격 방식 | 롤백 보존 태그 |
| :--- | :--- | :--- | :--- | :--- |
| **1** | `external-simulator` | `internal` (내부 전용) | 불변 `@sha256` 검증(S14) → 활성 카나리 차단(S10) → `--no-traffic --tag=canary` 기동 및 `Ready`/다이제스트 확인(실패 시 임시 태그 정리) → `--update-tags="stable=NEW,prev-stable=OLD"` + `100%` 선행 전환 (`dev` 프리뷰 태그 유지) | `prev-stable` 보존 (이번 실행 승격 계층만 S11 자동 복구) |
| **2** | `settlebook-api` | `internal` (내부 전용) | 불변 `@sha256` 검증(S14) → 활성 카나리 차단(S10) → `--no-traffic --tag=canary` 기동 및 `Ready`/다이제스트 확인(실패 시 임시 태그 정리) → `--update-tags="stable=NEW,prev-stable=OLD"` + `100%` 선행 전환 (`SPRING_PROFILES_ACTIVE=serverless,demo`, `SETTLEBOOK_ENVIRONMENT=prod`) | `prev-stable` 보존 (이번 실행 승격 계층만 S11 자동 복구) |
| **3** | `settlebook-web` | `all` (외부 공개 · `session_affinity: true`) | `coralstay/canary-rollout-lab` 고정 엔진 실행: 워밍업 3회 + 읽기 전용 합성 프로브 15건(`/` · `/v3/api-docs` · `/sim/chaos` × 5라운드) + S01 맹목 승격 차단 → **`99% stable : 1% canary`** 개방 + 120초 집중 관찰 | `stable` + `prev-stable` 보존 (실패 시 3계층 연쇄 자동 롤백) |

### 3.2 카나리 중 A/B 테스트 운용 규칙 (`50% : 50%` 정지 구간 활용)

1. **`1% → 5% → 25%` 구간 (안전성 가드레일 전용)**:
   - 이 구간은 통계적 A/B 승부 구간이 아니라 장애 조기 차단 구간입니다(`1:99`는 `50:50` 대비 동일 통계 검정력을 얻는 데 약 25배 많은 표본 필요).
   - 자동 중단 임계치([rollout.json](../deploy/rollout.json)): 오류율 `> 2.0%` (또는 대조군 대비 `+1.5%p`, `25%` 이상 즉시 중단, 소표본 구간에서도 실트래픽 치명적 5xx 발생 시 즉시 차단), 95번째 백분위수 지연 `> 4,000ms` (또는 대조군 `2배` 초과 & `300ms` 이상 회귀), 합성 점검 실패 `> 0`, 인스턴스 크래시 `> 0` *(참고: 현재 `CloudMonitoringBackend`는 `request_count`·`request_latencies`를 실측하며 `instance_crashes`는 향후 Cloud Logging 연동 확장용 임계치로 예약되어 있고, 실제 컨테이너 크래시는 Cloud Run `Ready` 검증·5xx 오류율·합성 점검으로 즉시 탐지합니다)*.
2. **`50% : 50%` 정지 구간 (A/B 실험 창)**:
   - [rollout-control.yml](../.github/workflows/rollout-control.yml)에서 `advance`로 `50%`에 도달한 뒤 즉시 `promote`하지 않고 실험 관찰 창을 유지합니다.
   - Cloud Run이 컨테이너에 자동 주입하는 **`K_REVISION`**을 기준으로 A(`stable` 리비전)와 B(`canary` 리비전)의 지표를 **동일 시간 창**에서만 비교합니다(이전 `1%`·`5%` 구간의 데이터와 합산하지 않아 심슨의 역설을 방지).
   - 표본 비율 불일치(Sample Ratio Mismatch) 여부와 목표 지표(예: 응답 지연 분포, `/lock-lab` 실험 완료율, 화면 상호작용 지표)를 확인한 뒤 `promote (100%)` 또는 `rollback (prev-stable 100%)`을 결정합니다.
3. **고정 배정(Sticky Assignment) 단계별 선택 기준**:
   - **추가 비용 `$0` 기본 모드**: Cloud Run `session_affinity: true` + `K_REVISION` 로그 비교 — 단일 요청 성능·응답 지연·API 효율·단일 페이지 상호작용 검증에 적합.
   - **애플리케이션 `OpenFeature` 고정 배정 모드 (구현 완료)**: 백엔드 `FeatureFlagDefinition.DASHBOARD_INSIGHT_LAYOUT_FLAG_KEY` (`SHA-256(flagKey + ":" + targetingKey) % 100`, `AuditTelemetryHook` `Micrometer` 카운터 집계) + `GET /api/v1/capabilities`(`X-Settlebook-Cohort` 요청 헤더 · `X-Settlebook-Revision` 응답 헤더 · `CapabilitiesView.revision` [`settlebook-api`의 Cloud Run `K_REVISION`] / `experiments`) + 프론트엔드 `sessionStorage` 익명 코호트(`settlebook_exp_cohort`) 및 읽기 전용 대시보드 배너 A/B 분기로 종단 구현 완료. 외부 다중 일자 리비전 고정 시 엣지 라우터의 `stable---` / `canary---` 태그 라우팅으로 추가 확장 가능.
4. **지속 감시**: 카나리 활성 중 [canary-watchdog.yml](../.github/workflows/canary-watchdog.yml)이 `rollout-settlebook` 직렬화 그룹 안에서 30분마다 `observe`를 자동 실행하며, 퇴행 시 즉시 자동 롤백하고 24시간(`max_canary_age_hours: 24.0`)을 넘기면 방치 카나리로 경고합니다(자동 중단까지 원하면 `observe --rollback-on-stale` 옵션을 전달).

### 3.3 승인 게이트 및 권한 경계
- **사람 승인 필수 경계**: [deploy-cloudrun.yml](../.github/workflows/deploy-cloudrun.yml)의 `prod` 실행, [rollout-control.yml](../.github/workflows/rollout-control.yml)의 `advance`/`promote`, [cd-image-release.yml](../.github/workflows/cd-image-release.yml)은 모두 GitHub Environment `production` (`required_reviewers: [coralstay]`)을 통과해야만 Google Cloud 단기 OpenID Connect (오픈아이디 커넥트) 인증으로 진행합니다.
- **최소 권한 워크로드 아이덴티티 페더레이션(Workload Identity Federation) 3계정 분리** ([iam_wif.tf](../infra/terraform/iam_wif.tf)):
  1. `settlebook-ci-deployer` (`GCP_DEPLOYER_SERVICE_ACCOUNT`): `environment:production`·`environment:development` 주체만 수임 가능(이미지 푸시·리비전 배포·트래픽 승격 전용, Secret Manager·Terraform 상태 버킷 읽기 권한 없음).
  2. `settlebook-ci-rollback` (`GCP_ROLLBACK_SERVICE_ACCOUNT`): `environment:production-rollback`·`canary-watchdog.yml@refs/heads/main`만 수임 가능(사용자 지정 `settlebookCloudRunTrafficOperator` 트래픽 전환 + 모니터링 읽기 전용, 서비스 생성·삭제·IAM 변경·이미지 푸시·비밀값 접근 권한 없음).
  3. `settlebook-ci-drift-ro` (`GCP_DRIFT_SERVICE_ACCOUNT`): `drift-check.yml`·`rollout-control.yml` 상태 조회·`weekly-ops-report.yml`만 수임 가능(읽기 전용 드리프트 감사·상태 조회·단가 조회 전용, 쓰기·배포 권한 0건).
- **에이전트 자가 승인 차단**: [guard_source_header_edit.py](../scripts/guard_source_header_edit.py) 훅이 `pending_deployments` 승인/거부 API와 `environments/production`·`branches/main/protection` 변조를 차단하며, [check_branch_protection.py](../scripts/check_branch_protection.py)가 서버 설정 드리프트를 상시 감시합니다.

---

## 4. 무엇으로 확인하는가 (Verify · 직접 실행 검증 절차)

아래 명령으로 문서 링크·워크플로 계약·운영 배포 상태를 직접 검증할 수 있습니다.

```bash
# 1) 워크플로 계약·비용 가드·라이선스 정책·승인 게이트 단위 테스트 전수 실행
python3 -m unittest discover -s scripts -p "test_*.py" -v

# 2) GitHub main 브랜치 보호 8종 및 production 환경 필수 리뷰어 드리프트 점검
python3 scripts/check_branch_protection.py

# 3) source-header 엄격 검사 (본 문서 포함 전 파일)
~/githubs/bin/source-header lint --strict .

# 4) 운영 Cloud Run 3계층 현재 트래픽 분배·태그(stable/canary/prev-stable) 즉시 조회
gh workflow run rollout-control.yml --ref main -f action=status

# 5) 운영 카나리 1단계(1%) 시작 요청 (GitHub production 환경에서 coralstay 클릭 승인 필요)
gh workflow run deploy-cloudrun.yml --ref main -f deploy_env=prod -f target_tier=all-sequential
```

---

## 5. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **회계 원장 불변식 불침범 (도메인 경계)**: `settlebook`은 3자 대사 회계 정산 시스템이므로, A/B 실험은 화면 사용자 경험(User Experience)·안내 문구·`/lock-lab` 실험 구성·읽기 전용 조회 전략 등에 한정합니다. 복식부기 원장 스키마나 정산 차액 계산 규칙 자체를 A와 B로 다르게 쓰면 데이터 오염이 발생하므로 금지하며, 데이터베이스 마이그레이션은 반드시 확장-전환-축소(Expand-and-Contract, `S05`)와 `Flyway *:future` (`S06`)를 지킵니다.
- **Cloud Run 기본 `session_affinity` 한계**: Cloud Run의 최선형 세션 고정은 컨테이너가 스케일-투-제로로 내려가거나 재시작되면 동일 사용자가 재방문 시 다른 리비전으로 배정될 수 있습니다. 다중 일자·재방문 전환율 A/B가 필요할 때는 애플리케이션 내부 쿠키 해시 버킷팅 또는 엣지 태그 라우팅을 추가해야 합니다.
- **내부 계층(`simulator`·`api`) 검증 경계**: 내부 전용 계층은 `ingress: internal` 제약상 외부 러너에서 개별 15건 프로브를 직접 호출하지 않으므로, Cloud Run `Ready` 스타트업 검증 + `prev-stable` 보존 선행 승격 후 `settlebook-web` 카나리 1%와 15건 합성 점검을 통해 종단간으로 검증합니다.
- **동시 1개 리비전 A/B 제약**: 리비전 트래픽 분할 기반 A/B는 한 서비스당 동시에 1개 실험만 수행할 수 있으며, 소규모 트래픽에서는 통계적 유의성 확보에 충분한 관찰 기간이 필요합니다.
