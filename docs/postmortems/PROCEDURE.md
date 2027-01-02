---
title: Settlebook 표준 비난 없는 사후 회고 절차서 (Standard Blameless Post-Mortem Procedure)
description: '서비스 복구 최우선(Stabilize First)과 증거 기반 근본 원인 규명(Evidence-First Root Cause)을 중심으로 한 6단계 표준 사후 회고 절차 및 완전 자족형 서류 작성 규약'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-27'
updated_date: '2027-01-02'
---

# Settlebook 표준 비난 없는 사후 회고 절차서 (Standard Blameless Post-Mortem Procedure)

<!-- [왜] 첫 공식 사후 회고 서류(Issue #94) 작성 시점부터 서비스 복구와 정확한 원인 규명의 우선순위, 증거 보전 방식, 외부 링크가 깨지거나 변경되어도 문맥이 유지되는 자족형 서류 규격, 영구 회귀 가드 착근 절차를 단일 표준으로 고정해야 재발 방지 효과가 누적된다. -->
<!-- [동작] 사후 회고 절차의 공식 기준선(Option A: Google SRE + Netflix Learning Review 복수 기여 요인 + 기계적 회귀 가드), 4단 설계 근거(Why·How·Verify·Limit), 2대 최우선 원칙, Phase 0~5 6단계 실행 절차, 5항목 문서 품질 루브릭, 4개 장기 프로세스 지표 및 표준 템플릿을 명세한다. -->
<!-- [확인] scripts/reports/test_pipeline_and_reports.py에서 본 절차서 실존 및 런북(docs/runbooks/incident-response.md) 연계를 검증하고, source-header lint --strict . 및 docsync check . --strict로 정합성을 확인한다. -->
<!-- [한계] 본 절차서는 운영 인시던트 대응·분석·문서화 규약을 정의하며, 실제 클라우드 비상 롤백 및 Terraform 적용 승인 권한은 GitHub Environment 보호 정책과 운영자 수동 실행에 위임한다. -->

> 상위 문서: [사후 회고 색인](README.md) · [운영 장애 대응 아키텍처 및 런북](../runbooks/incident-response.md) · [SRE 운영 기준 명세서](../reference/SRE_OPERATIONS_STANDARD.md)

---

## 상단 요약문 (Executive Summary)

- **공식 채택 기준선 (Option A)**: **Google Site Reliability Engineering (사이트 신뢰성 공학)** (*SRE Book* Ch. 15 · *SRE Workbook* Ch. 10)을 공식 골격으로 삼고, 원인 분석 단계에 **Netflix Learning Reviews**의 복수 기여 요인(Contributing Factors) 분리 원칙을 결합하며, 모든 예방 조치를 **기계적 회귀 테스트·정적 가드 코드**로 착근한다.
- **적용 대상**: `SEV-1`·`SEV-2` 인시던트 필수(종료 후 48시간 이내 작성), 반복 발생하거나 구조적 결함이 드러난 `SEV-3` 선택 적용.
- **2대 최우선 원칙**:
  1. **서비스 복구 최우선 (Stabilize First)**: 원인 분석에 시간을 소모하기 전에 사용자·정산 데이터 피해를 즉시 차단(롤백·격리·비용 누수 차단)한다. 단, 복구 절차 자체가 추가 장애나 실패를 유발할 위험이 감지되면 복구 경로의 차단 결함부터 먼저 해소한다.
  2. **정확한 근본 원인 규명 최우선 (Evidence-First Root Cause)**: 추측·단일 원인 단정을 금지하고, 실패 로그 로컬 아카이브·라이브 응답 헤더·코드/인프라 차분 교차 실측으로 복수 기여 요인을 끝까지 분리 규명한다.
- **성공 판정 기준**: 개별 서류는 **5항목 품질 루브릭**(정량 영향 · 1차 증거 타임라인 · 복수 시스템 원인 깊이 · 비난 없는 서술 · 검증 가능한 Action Item) 전원 통과로, 장기 프로세스는 **4개 운영 지표**(조치 완료율 · 동일 실패 패턴 재발률 · 발행 지연 `<= 48h` · 발동 준수율 `100%`)로 판정한다.
- **서류 작성 원칙**: 외부 링크(GitHub Actions 90일 만료 로그, 후속 커밋으로 바뀔 수 있는 런북·코드)를 클릭하지 않고도 서류 단일 파일만으로 전체 맥락·근거·재현·복구·종료 판정을 이해할 수 있도록 핵심 원문을 인라인 내재화하고, 서류 최상단에 30초 요약문을 배치한다.
- **저장 위치**: `docs/postmortems/YYYY-MM-DD-issue-<번호>-<슬러그>.md` 영구 저장 + 해당 GitHub Issue 종료 댓글에 요약 및 문서 링크 기록.

---

## 1. 절차 설계 근거 (`Why · How · Verify · Limit`)

1. **왜 필요한가 (`Why`)**
   - 사후 회고 절차 없이 장애를 닫으면 ① 증상만 덮고 숨은 결함(예: Issue `#94`의 Cloud Run Google Frontend `/healthz` 예약 경로 차단)을 놓치거나, ② 로그 보존 기간(90일) 만료·후속 커밋 변경으로 당시 판단 근거를 추적할 수 없게 된다.
   - 1차 업계 표준(*Google SRE Book* Ch. 15 Postmortem Culture, *Google SRE Workbook* Ch. 10, *PagerDuty Incident Response*, *Atlassian Blameless Postmortems*)은 "복구와 원인 규명의 분리, 비난 없는 시스템 관점 분석, 측정 가능한 영구 재발 방지 조치(Action Item)"를 핵심 요구사항으로 둔다.
2. **어떻게 동작하는가 (`How`)**
   - `Phase 0(안정화·증거 보전)` → `Phase 1(증거 기반 근본 원인 규명)` → `Phase 2(선행 차단 결함 수정 및 정식 복구)` → `Phase 3(종료 판정 4항목 실측)` → `Phase 4(자족형 서류 작성·상단 요약문 배치)` → `Phase 5(영구 회귀 테스트·가드레일 착근 및 이슈 종료)` 6단계로 진행한다.
3. **무엇으로 확인하는가 (`Verify`)**
   - 모든 `SEV-1`·`SEV-2` 사후 회고가 ① 장애 종료 필수 판정 4항목 실측 수치(`PLAN_RC=0`, `AUDIT_RC=0`, 3계층 `stable=100%`, 3자 대사 `discrepancyKrw=0`), ② 재발 방지 회귀 테스트 또는 정적 가드 Pull Request (풀 리퀘스트) 병합, ③ `source-header lint --strict .` · `docsync check . --strict` 통과로 완결되었는지 확인한다.
4. **어디까지이고 대가·한계는 무엇인가 (`Limit & Trade-off`)**
   - **적용 경계**: 단발성 `SEV-3` 구성 드리프트(예: Issue `#70`)는 과도한 문서화 부담을 피하기 위해 GitHub Issue 종료 댓글로 간략히 처리하고, `SEV-1`·`SEV-2` 및 코드 결함이 수반된 인시던트에만 `docs/postmortems/` 정식 서류를 작성한다.
   - **보안 경계**: 원시 Continuous Integration (지속적 통합) 실패 로그 전문·`logs.zip`·비밀키·로컬 홈 절대 경로(`/Users/...`, `/home/...`)는 절대 저장소에 커밋하지 않고 `~/Library/Logs/ci-archive/`에만 격리하며, 서류에는 마스킹된 요약 발췌만 수록한다.

---

## 2. 2대 최우선 원칙

### 원칙 1. 서비스 복구 최우선 (`Stabilize First`)

- 장애 인지 즉시 **사용자 노출 영향, 정산 데이터 정합성(원장 불변성·차액 0원), 과금 폭주(고아 자원 누수)** 세 가지를 먼저 판정한다.
- 실트래픽 오류(`HTTP 5xx`), 카나리 퇴행, 데이터 오염 위험이 있으면 원인 분석을 완료하기 전에 즉시 `rollout-control.yml`(`action=rollback` 또는 `action=abort-green`, 10~20초 복구)으로 서비스부터 정상화한다.
- 단, Issue `#94`처럼 현재 라이브 서비스는 정상(`web_root 200`, 내부 격리 `PASS`, 누수 `$0.00/월`)이고 **복구 실행 경로 자체(`deploy-cloudrun.yml` `/healthz` 프로브)에 결함이 있는 경우**에는 무작정 재배포를 시도해 2차 실패를 유발하지 말고, 복구 경로 결함을 먼저 수정한 뒤 정식 복구를 진행한다.

### 원칙 2. 정확한 근본 원인 규명 최우선 (`Evidence-First Root Cause`)

- "아마 미배포 때문일 것이다" 같은 단일 가설 추정으로 결론내리지 않는다.
- 실패한 모든 신호(`PLAN_RC`, `AUDIT_RC`, 개별 HTTP 프로브, 로그 주석)마다 **독립된 1차 증거**를 대조해 원인을 분리한다.
  - 예: 두 프로브가 모두 `HTTP 404`를 반환하더라도 응답 헤더(`server`, `x-frame-options`, `vary`, HTML 본문)를 직접 확인하면 "플랫폼 앞단(Google Frontend) 차단 404"와 "컨테이너 내부(Next.js) 구 리비전 404"가 전혀 다른 원인임이 드러난다.
- 사람의 실수("배포를 깜빡했다")에서 `5-Whys`를 멈추지 않고, **어떤 자동화·테스트·절차의 공백이 그 실수나 결함을 통과시켰는가**라는 시스템 구조적 원인까지 추적한다.

---

## 3. 6단계 표준 사후 회고 절차 (`Phase 0 ~ Phase 5`)

```mermaid
flowchart LR
    P0["Phase 0\n서비스 안정화 ·\n증거 스냅샷 보전"] --> P1["Phase 1\n교차 실측 기반\n근본 원인 규명"]
    P1 --> P2["Phase 2\n차단 결함 선행 수정 ·\n서비스/인프라 복구"]
    P2 --> P3["Phase 3\n장애 종료 필수 판정\n4항목 실측 검증"]
    P3 --> P4["Phase 4\n상단 요약문 + 자족형\n사후 회고 서류 작성"]
    P4 --> P5["Phase 5\n회귀 테스트 착근 ·\n이슈 종료 및 색인 갱신"]
```

### Phase 0. 서비스 안정화 및 증거 스냅샷 보전

1. **영향 판정**: 라이브 가용성(`web_root`), 내부 격리(`internal_*_blocked_externally`), 고아 과금 자원 누수(`$0.00 USD/월`), 3자 대사(`discrepancyKrw=0`)를 확인해 즉시 롤백 필요 여부를 결정한다.
2. **비상 완화(필요 시)**: 서비스 중단·퇴행이 있으면 `rollout-control.yml`(`action=rollback`)을 즉시 실행해 안정화한다.
3. **실패 로그 로컬 아카이브(수정·재실행 전 필수)**:
   ```bash
   ~/.local/bin/ci-log-archive --repo coralstay/settlebook --run <run_id>
   ```
4. **휘발성 라이브 증거 캡처**: 문제가 된 엔드포인트의 HTTP 상태 코드·응답 헤더·본문 요약(`curl -sS -i`), 현재 활성 Cloud Run 리비전명, Cloud SQL 상태를 기록한다.

### Phase 1. 증거 기반 근본 원인 규명 (`Evidence-First Analysis`)

1. **관측 사실 목록화**: 모든 오류 코드·실패 지표·응답 헤더 차이를 추측 없이 나열한다.
2. **기준선 대조**: 마지막 정상 실행 커밋(예: `drift-check.yml` 마지막 `PASS` 커밋 및 마지막 `deploy-cloudrun.yml` 배포 커밋)과 현재 커밋 간의 `git diff`를 리소스·파일 단위로 1:1 매칭한다.
3. **복수 원인 분리 및 `5-Whys`**: 각 실패 신호별로 독립된 `5-Whys`를 전개해 "직접 원인 → 플랫폼/코드 동작 메커니즘 → 테스트/CI가 못 잡은 이유 → 구조적 공백"을 분리한다.
4. **외부 플랫폼 공식 근거 확인**: 클라우드 관리형 서비스 제약(예: Cloud Run Google Frontend 예약 경로)이 의심되면 공식 문서로 교차 검증한다.

### Phase 2. 선행 차단 결함 수정 및 서비스·인프라 정식 복구

1. **복구 경로 사전 점검**: 복구에 사용할 워크플로(`deploy-cloudrun.yml`, `rollout-control.yml`, `drift-check.yml`)와 점검 스크립트(`check_deploy_status.py`) 자체에 동일 결함이 있는지 먼저 확인한다.
2. **선행 수정 Pull Request (풀 리퀘스트)**: 복구 경로 결함이나 재발 방지 가드가 코드 수정이 필요하면 별도 단기 브랜치로 수정·테스트·Continuous Integration (지속적 통합) 전원 통과·병합한다(규칙셋 우회 금지).
3. **정식 복구 실행**:
   - 인프라 드리프트 해소: `terraform -chdir=infra/terraform plan` 검토 후 운영자 승인 하에 `terraform apply`.
   - 애플리케이션 배포: `deploy-cloudrun.yml` 실행 → 카나리/블루-그린 검증 및 `stable=100%` 승격.

### Phase 3. 장애 종료 필수 판정 4항목 실측 검증 (`Exit Criteria`)

[운영 장애 대응 아키텍처 및 런북](../runbooks/incident-response.md) 4.1절의 4개 항목을 모두 실측해 증빙(Run ID·수치)을 확보한다.

1. `rollout-control.yml` (`action=status`): 3계층(`external-simulator`, `settlebook-api`, `settlebook-web`) 모두 `stable=100%`, 의도치 않은 활성 `canary`·`green` `0건`.
2. `drift-check.yml`: `PLAN_RC: 0`, `AUDIT_RC: 0`, 고아 과금 자원 추정 누수 `$0.00 USD/월`, `[AUTO-RECOVERED]` 자동 댓글 확인.
3. 라이브 HTTPS 및 내부 격리 프로브 5종 전원 `PASS`.
4. 해당 영업일 1계층·2계층 3자 대사: `status=MATCHED`, `discrepancyKrw=0`, `missingOrdersCount=0`, `orphanInErpCount=0`.

### Phase 4. 자족형 비난 없는 사후 회고 서류 작성 (종료 후 48시간 이내)

1. 파일명 규칙: `docs/postmortems/YYYY-MM-DD-issue-<이슈번호>-<영문-슬러그>.md`.
2. **완전 자족형 서류 원칙 (Self-Contained Dossier)**:
   - 독자가 외부 링크를 클릭하지 않아도 본 파일 하나만으로 전체 사건을 이해할 수 있도록 아래 원문·맥락을 본문에 직접 수록한다.
     - GitHub Issue 본문·댓글 원문(비밀·토큰 마스킹)
     - 관련 워크플로·스크립트·런북의 사건 시점 동작 규칙과 판정 임계치
     - 로컬 아카이브 실패 로그 핵심 발췌 및 아카이브 상대 경로(`~/Library/Logs/ci-archive/...`)
     - 라이브 실측(예: `curl` 헤더·응답 본문 요약) 및 커밋/리소스 변경 전수 표
     - 종료 판정 4항목 실측 결과
   - 동시에 추적 가능성을 위해 각 항목의 저장소 상대 링크, 커밋 해시, Run ID를 병기한다.
3. **상단 요약문 필수 배치**: 문서 첫 절에 30초 안에 파악 가능한 요약표(사건·심각도·영향·근본 원인·해결 상태·남은 조치)를 둔다.
4. **비난 없는 서술 규칙 (Blameless Tone)**:
   - 개인·에이전트 탓("주의력 부족", "실수로 누락")을 쓰지 않고, 시스템·파이프라인·테스트·플랫폼 제약의 관점에서 사실과 수치만 건조하게 적는다.

### Phase 5. 영구 회귀 가드 착근 및 이슈 종료

1. 사후 회고에서 도출된 재발 방지 조치를 회귀 단위 테스트, 정적 가드(`scripts/**/test_*.py`, `ArchUnit`, `frontend-architecture.test.ts`), 런북 현행화로 코드베이스에 영구 반영한다.
2. `docs/postmortems/README.md` 색인과 `docs/README.md`를 갱신하고 `source-header lint --strict .`, `docsync check . --strict`, `make site && make site-check`를 통과시킨다.
3. 대상 GitHub Issue에 사후 회고 요약·종료 판정 4항목 실측·서류 경로를 댓글로 남기고 이슈를 `CLOSED` 처리한다.

---

## 4. 사후 회고 수행 품질 판정 기준 (Google SRE Rubric + 4개 프로세스 지표)

포스트모템이 형식적 문서 작성에 그치지 않고 실제로 시스템을 개선했는지 아래 **문서 품질 루브릭 5항목**과 **장기 프로세스 지표 4항목**으로 판정한다.

### 4.1 개별 서류 품질 루브릭 (5항목 전원 `PASS` 기준)

| 번호 | 평가 차원 | `PASS` 기준 | `FAIL` 신호 (반려 사유) |
| :---: | :--- | :--- | :--- |
| **1** | **영향의 정량성 (`Impact Assessment`)** | 실패 건수·응답 지연·고아 비용 누수·정산 차액 등 실측 수치로 기록(미측정 항목은 `미확인` 명시) | "일부 지연", "약간 영향" 등 계량 불가 서술 |
| **2** | **타임라인의 1차 증거 기반성 (`Timeline Accuracy`)** | UTC/KST 시각, Run ID, 커밋 해시, 로컬 아카이브 로그·라이브 응답 헤더로 교차 입증 | 기억 기반 추정 서술, 시각·Run ID 누락 |
| **3** | **시스템 원인 깊이 (`Contributing Factor Depth`)** | 단일 `root cause`로 뭉개지 않고 **Netflix Learning Review** 관점으로 복수 기여 요인을 분리하며 "테스트·CI·절차가 못 막은 구조적 이유"까지 도달 | "배포 누락", "경로 오기입" 등 사람 실수에서 분석 종료 |
| **4** | **비난 없는 서술 (`Blameless Tone`)** | 개인·에이전트 비난·감정어·느낌표 없이 시스템·프로세스 사실과 수치만 서술 | "부주의", "실수", 책임 추궁 표현 |
| **5** | **검증 가능한 재발 방지 조치 (`Actionable AIs`)** | 모든 예방 조치가 구체적 산출물(회귀 테스트·정적 가드·워크플로 수정·단일 담당·추적 PR)로 연결됨 | "주의하기", "추후 검토" 등 측정 불가 항목 |

### 4.2 장기 프로세스 건강 지표 (4항목)

| 지표 | 측정 식 / 기준 | 목표 | 의미 |
| :--- | :--- | :---: | :--- |
| **조치 완료율 (`Action Item Completion Rate`)** | 도출된 예방 조치 중 실제 코드·테스트·설정 PR로 닫힌 비율 | `100%` (우선순위 P0/P1) | 최우선 지표. 미완료 조치는 동일 장애 재발을 허용한 것과 동일함 |
| **동일 실패 패턴 재발률 (`Repeat Incident Rate`)** | 동일 실패 시그니처의 6~12개월 내 재발 횟수 | `0건` | 회귀 가드가 실제로 재발을 막고 있는지 측정 |
| **발행 지연 시간 (`Time-to-Publish`)** | 장애 종료 시각부터 최종 사후 회고 확정까지 경과 시간 | `<= 48시간` (`SEV-1`·`SEV-2`) | 학습 루프의 신속성 보장 |
| **발동 준수율 (`Trigger Compliance`)** | `SEV-1`·`SEV-2` 인시던트 수 대비 정식 사후 회고 작성 비율 | `100%` | 불편한 장애를 누락하지 않는 절차 일관성 |

> **금지 지표**: "전체 장애 건수 감소"는 사후 회고 성공 지표로 사용하지 않는다. 장애 건수 자체를 목표로 삼으면 인시던트 보고를 회피·축소하는 역효과가 발생하기 때문이다(*Google SRE Workbook* Ch. 10).

---

## 5. 사후 회고 서류 표준 템플릿 (필수 8절)

1. **상단 요약문 (`Executive Summary`)**: 1줄 결론 + 핵심 지표 표(이슈·심각도·영향·복수 기여 요인·현재 상태·복구/종료 기준).
2. **사건 원문 및 선행 전례**: GitHub Issue 본문·댓글 원문, 동일 유형 선행 이슈 처리 기준.
3. **관련 제어면·워크플로 동작 맥락**: 탐지·알림·배포 워크플로의 사고 시점 동작 규칙(링크 내재화).
4. **타임라인 및 실측 증거**: UTC/KST 타임라인, 로컬 아카이브 경로 및 로그 발췌, 라이브 응답 원문.
5. **근본 원인 및 복수 기여 요인 분석 (`5-Whys` 및 변경 전수 대조)**: 각 기여 요인별 독립 `5-Whys`, 커밋/리소스/코드 대조표.
6. **잘 동작한 방어선**: 피해를 차단하거나 오판을 막은 기존 메커니즘.
7. **대응 런북·복구 실행 절차 · 5항목 품질 루브릭 자가 채점 · 종료 판정 4항목**: 런북 해당 시나리오 내재화, 선행 수정 내역, 루브릭 자가 채점표, 남은 복구 명령, 종료 판정 체크리스트.
8. **재발 방지 조치 및 GitHub Issue 종료 댓글 초안**: 영구 회귀 테스트·가드레일·문서 PR 추적표.

---

## 6. 1차 참고 문헌 (업계 계보)

- Allspaw, J., *Blameless PostMortems and a Just Culture*, Etsy Code as Craft (2012-05-22) — 소프트웨어 운영 비난 없는 사후 회고 원형.
- Dekker, S., *The Field Guide to Understanding 'Human Error'* / *Just Culture* — 인간 공학 안전 연구 원전.
- Beyer, B., Jones, C., Petoff, J., & Murphy, N. R., *Site Reliability Engineering: How Google Runs Production Systems*, Chapter 15: Postmortem Culture (O'Reilly, 2016) — 본 저장소 공식 골격 기준선.
- Beyer, B. et al., *The Site Reliability Workbook*, Chapter 10: Postmortem Culture: Learning from Failure (O'Reilly, 2018) — 품질 루브릭 및 프로세스 지표 기준선.
- Netflix Engineering / Learning from Incidents (LFI), *Learning Reviews & Contributing Factors* — 단일 근본 원인 축소를 피하고 복수 기여 요인을 분리하는 분석 관점.
- Amazon Web Services (AWS), *Correction of Error (COE)* — 정량 고객 영향과 `5-Whys` 예방 조치 추적.
- PagerDuty, *Incident Response Documentation — Postmortems & Stabilize-First Principle*.
- Google Cloud Run Documentation, *Known Issues — Reserved URL Paths (`/_ah/*`, `*z`)*.
