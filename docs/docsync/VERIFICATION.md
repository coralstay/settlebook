---
title: docsync-verification
description: 'coralstay/settlebook 표준 기계 실측 검증 및 문서일치 리포트 (docsync v1)'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2026-12-19'
---

# 표준 기계 실측 검증 리포트 (`coralstay/settlebook`)

<!-- [왜] 수작업 문서 전사로 인한 수치·버전 드리프트를 차단하고 모든 저장소에 동일한 문서 포맷을 적용한다. -->
<!-- [동작] docsync가 live_code 매니페스트와 오프라인 원시 산출물만 재파싱해 facts.v1.json에서 결정론적으로 생성한다. -->
<!-- [확인] docsync check --strict 실행 시 원시 파일 SHA-256·재파싱 수치·본문 1:1 일치를 검증한다. -->
<!-- [한계] 무거운 빌드 스냅샷은 비동기 갱신되며, 전환 이전 구 포맷 문서는 .legacy/에 읽기 전용으로 보존한다. -->

## 1. 요약 카드

| 항목 | 값 |
| :--- | :--- |
| **대상 저장소** | `coralstay/settlebook` |
| **종합 판정** | **`PASS`** (`12/12` 스냅샷 통과) |
| **단일 사실 원장 (`facts.v1.json`)** | `docs/docsync/facts.v1.json` (`SHA-256` `7f2a059e10facd88...`) |
| **증거 매니페스트 (`evidence.v1.json`)** | `docs/docsync/evidence.v1.json` |
| **구 포맷 아카이브 (`.legacy`)** | `docs/.legacy` |

## 2. 실시간 코드 · 매니페스트 사실 (`live_code` · 풀 리퀘스트 즉시 검증)

| 검증 항목 | 현행 정본 값 |
| :--- | :--- |
| **아키텍처 경계 규칙 (`@ArchTest`)** | `23개` |
| **기술 스택 카탈로그 (`catalog.json`)** | `62종` (`5개 영역`) |
| **자바 런타임 (`Gradle`)** | `Java 25` |
| **Spring Boot** | `4.2.0` |
| **프론트엔드 `next`** | `16.5.1` |
| **프론트엔드 `react`** | `19.0.0` |
| **프론트엔드 `typescript`** | `6.0.3` |
| **Makefile 선언 타깃 수** | `28개` |

## 3. 기계 실측 스냅샷 (`snapshot_report` · 원시 파일 재파싱 봉인)

| 검증 항목 | 판정 | 출처 | 기계 추출 수치 | 원시 경로 | `SHA-256` |
| :--- | :---: | :---: | :--- | :--- | :--- |
| **GitHub Actions 워크플로 검사 (actionlint)** | `PASS` | `collected` | errors=0 | `docs/reports/raw/actionlint.json` | `37517e5f3dc66819...` |
| **오프라인 $10 실부담 비용 가드레일** | `PASS` | `collected` | exit_code=0 | `docs/reports/raw/cost-guardrails.json` | `06fea0cad99e4896...` |
| **비밀 키 유출 감사 (gitleaks)** | `PASS` | `collected` | 발견 0건 | `docs/reports/raw/gitleaks.json` | `37517e5f3dc66819...` |
| **Helm 프로덕션 차트 린트 (helm lint)** | `PASS` | `collected` | failed=0, passed=3, total=3 | `docs/reports/raw/helm-lint.json` | `76ef0a55e431fff5...` |
| **L9 줄·분기 커버리지 (JaCoCo XML)** | `PASS` | `collected` | 줄 86.06% (2526/2935) · 분기 68.29% | `docs/reports/raw/jacocoTestReport.xml` | `5e1460c39ea0fa88...` |
| **백엔드 9계층 JUnit·ArchUnit·Testcontainers 테스트** | `PASS` | `collected` | 89/89 통과 (20 스위트) · ArchUnit 16/16 | `docs/reports/raw/junit` | `d64643ce9a15f449...` |
| **주간 서비스 운영 스냅샷** | `PASS` | `collected` | 운영 4/4 · 월 정가 $15.04 / 실부담 $0.0 | `docs/ops-reports/summary.json` | `681eca9ff1416dd1...` |
| **L8 변이 테스트 (PIT mutations.xml)** | `PASS` | `collected` | 변이 91.14% (288/316 사멸) | `docs/reports/raw/pitest-mutations.xml` | `72a809da3b8b8959...` |
| **소스·문서 4절 헤더 정합성 (source-header)** | `PASS` | `collected` | exit_code=0 | `docs/reports/raw/source-header.json` | `0765c95806b10add...` |
| **GCP Terraform 구성 검증 (terraform validate)** | `PASS` | `collected` | errors=0, valid=True, warnings=0 | `docs/reports/raw/terraform-validate.json` | `4cd9eddc4d07c5af...` |
| **인프라·Helm·Dockerfile 보안 감사 (Trivy)** | `PASS` | `collected` | 통과 309건 · CRITICAL 0 / HIGH 0 | `docs/reports/raw/trivy-config.json` | `e8ce6726452b357e...` |
| **프론트엔드 단위·컴포넌트 테스트 (Vitest)** | `PASS` | `collected` | 72/72 통과 (36 스위트) | `docs/reports/raw/frontend-vitest.json` | `2f8346f457a9bb85...` |

## 4. 재현 및 무결성 검증 명령

```bash
docsync check --strict .
```
