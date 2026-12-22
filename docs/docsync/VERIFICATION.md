---
title: docsync-verification
description: 'coralstay/settlebook 표준 기계 실측 검증 및 문서일치 리포트 (docsync v2)'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2026-12-22'
---

# 표준 기계 실측 검증 리포트 (`coralstay/settlebook`)

<!-- [왜] 수작업 문서 전사 드리프트를 차단하고 프로젝트 유형별 문서 포맷과 실측 스냅샷을 통일한다. -->
<!-- [동작] docsync가 오프라인 원시 산출물(XML/JSON)만 재파싱해 facts.v1.json에서 결정론적으로 생성한다. -->
<!-- [확인] docsync check --strict 실행 시 원시 파일 SHA-256·재파싱 수치·문서 매트릭스·본문 일치를 검증한다. -->
<!-- [한계] 무거운 빌드 스냅샷은 비동기 갱신되며, 전환 이전 구 포맷 문서는 .legacy/에 읽기 전용으로 보존한다. -->

## 1. 요약 카드

| 항목 | 값 |
| :--- | :--- |
| **대상 저장소** | `coralstay/settlebook` |
| **프로젝트 유형** | `web_service` |
| **종합 판정** | **`PASS`** (`12/12` 스냅샷 통과) |
| **단일 사실 원장 (`facts.v1.json`)** | `docs/docsync/facts.v1.json` (`SHA-256` `43f660646ee40595...`) |
| **증거 매니페스트 (`evidence.v1.json`)** | `docs/docsync/evidence.v1.json` |
| **구 포맷 아카이브 (`.legacy`)** | `docs/.legacy` |

## 2. 기계 실측 스냅샷 (`snapshot_report` · 원시 파일 재파싱 봉인)

| 검증 항목 | 판정 | 출처 | 기계 추출 수치 | 원시 경로 | `SHA-256` |
| :--- | :---: | :---: | :--- | :--- | :--- |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | `collected` | errors=0 | `docs/reports/raw/actionlint.json` | `37517e5f3dc66819...` |
| **오프라인 $10 실부담 비용 가드레일** | `PASS` | `collected` | exit_code=0 | `docs/reports/raw/cost-guardrails.json` | `af079bdf1f64a33a...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | `collected` | 발견 0건 | `docs/reports/raw/gitleaks.json` | `37517e5f3dc66819...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | `collected` | failed=0, passed=3, total=3 | `docs/reports/raw/helm-lint.json` | `76ef0a55e431fff5...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | `collected` | 줄 91.86% (10456/11383) · 분기 72.84% | `docs/reports/raw/jacocoTestReport.xml` | `36f59c8ab41a84bc...` |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | `collected` | 468/468 통과 (66 스위트) · ArchUnit 37/37 | `docs/reports/raw/junit` | `d155b3a7fc1e9abc...` |
| **주간 서비스 운영 스냅샷** | `PASS` | `collected` | 운영 5/5 · 월 정가 $15.04 / 실부담 $0.0 | `docs/ops-reports/summary.json` | `64de422373244a2c...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | `collected` | 변이 82.57% (777/941 사멸) | `docs/reports/raw/pitest-mutations.xml` | `d424e3e3cf20fd30...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | `collected` | exit_code=0 | `docs/reports/raw/source-header.json` | `0765c95806b10add...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | `collected` | errors=0, valid=True, warnings=0 | `docs/reports/raw/terraform-validate.json` | `4cd9eddc4d07c5af...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy)** | `PASS` | `collected` | 통과 303건 · CRITICAL 0 / HIGH 0 | `docs/reports/raw/trivy-config.json` | `5de4488c32f6fb8e...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | `collected` | 276/276 통과 (87 스위트) | `docs/reports/raw/frontend-vitest.json` | `0a075ea07c8b4e09...` |

## 3. 재현 및 무결성 검증 명령

```bash
docsync check --strict .
```
