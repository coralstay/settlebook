---
title: Settlebook 비난 없는 사후 회고(Blameless Post-Mortem) 색인
description: 'Settlebook 운영 인시던트(SEV-1·SEV-2) 표준 사후 회고 절차서 및 사건별 완전 자족형 사후 회고 수행서 단일 색인'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-27'
updated_date: '2027-01-02'
---

# Settlebook 비난 없는 사후 회고 (`docs/postmortems/`)

<!-- [왜] SEV-1·SEV-2 운영 인시던트의 사후 회고가 GitHub 이슈 댓글에만 흩어지거나 보존 기간 만료 로그·후속 커밋으로 변하는 링크에 의존하면, 재발 방지 교훈과 실측 근거가 유실된다. 저장소 내 단일 디렉터리에서 절차서와 사건별 자족형 수행서를 영구 관리한다. -->
<!-- [동작] 표준 사후 회고 절차서(PROCEDURE.md)와 사건별 수행서(YYYY-MM-DD-issue-NN-*.md) 목록, 심각도, 상태, 선행 코드 수정 및 복구 진행 현황을 색인 표로 제공한다. -->
<!-- [확인] scripts/reports/test_pipeline_and_reports.py, source-header lint --strict ., docsync check . --strict, make site-check로 정합성과 링크 실존을 검증한다. -->
<!-- [한계] 원시 Continuous Integration (지속적 통합) 실패 로그 전문과 logs.zip은 저장소에 커밋하지 않고 로컬 아카이브(~/Library/Logs/ci-archive/)에만 격리하며, 본 디렉터리 문서에는 비밀·경로가 마스킹된 근거 발췌만 기록한다. -->

> 상위 문서: [전체 문서 색인](../README.md) · [운영 장애 대응 아키텍처 및 런북](../runbooks/incident-response.md) · [표준 사후 회고 절차서](PROCEDURE.md)

## 1. 표준 절차서

- **[Settlebook 표준 비난 없는 사후 회고 절차서 (`PROCEDURE.md`)](PROCEDURE.md)**: 서비스 복구 최우선(Stabilize First)과 증거 기반 근본 원인 규명 최우선(Evidence-First Root Cause) 2대 원칙, 6단계 실행 절차(Phase 0~5), 외부 링크를 열지 않아도 완결되는 자족형 서류 작성 규약, 표준 템플릿.

## 2. 사후 회고 수행서 목록

| 날짜 | 이슈 | 심각도 | 사건 제목 | 상태 | 문서 |
| :---: | :---: | :---: | :--- | :---: | :--- |
| `2026-12-27` | `#94` | `SEV-3 -> SEV-2` | Terraform 미적용 드리프트(5 add / 7 change), 구 Cloud Run 리비전 정체(`/.well-known/jwks.json` 404), Cloud Run Google Frontend `/healthz` 예약 경로 차단 및 PG 18 `statement_timeout` 플래그 오류 | 종료 (`CLOSED` · `5/5 PASS`) | [2026-12-27-issue-94-terraform-drift-and-gfe-healthz-probe.md](2026-12-27-issue-94-terraform-drift-and-gfe-healthz-probe.md) |
| `2026-12-23` | `#70` | `SEV-3` | 일간 Terraform 드리프트 감지(`PLAN_RC=2, AUDIT_RC=0`) | 종료 (`CLOSED`) | GitHub Issue `#70` 댓글 기록 (단순 `SEV-3` 드리프트, `run 51271200212` `PLAN_RC=0` 복구) |
| `2026-12-20` | `#61` | `SEV-2` | `canary-watchdog.yml` 콜드 스타트 비대칭(`p95 8.95x`) 카나리 자동 롤백 | 종료 (`CLOSED`) | GitHub Issue `#61` 댓글 기록 (런북 시나리오 1 교훈 반영 완료) |
