---
title: Settlebook 기계 실측 검증·동시성·장애 훈련 리포트 허브
description: '네이티브 원시 출력 SHA-256 검증 리포트, 동시성·3자 대사 실험 대조 리포트 및 3대 장애(Valkey·DB·WAS) 실측 훈련 산출물 안내'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 기계 실측 검증 · 실험 · 장애 훈련 리포트 (`docs/reports/`)

<!-- [왜] docs/reports/ 아래에는 주간 빌드·테스트 원시 출력(raw/), 동시성·3자 대사 실험 JSON(experiments/), 3대 장애 실측 훈련 JSON(outage-drills/)과 2종의 마크다운 리포트가 함께 보관되므로, 각 산출물의 생성기·검증 명령·권위 경계를 한 페이지로 안내한다. -->
<!-- [동작] VERIFICATION_REPORT.md, CONCURRENCY_AND_RECONCILIATION_REPORT.md, outage-drills/latest.json의 생성·검증 명령과 docsync 단일 사실 원장 연계를 정리한다. -->
<!-- [확인] make report-check, make experiment-report-check, ~/githubs/bin/docsync check --strict .로 검증한다. -->
<!-- [한계] 원시 출력(raw/)과 summary.json은 기계 생성물이며 수동 편집하지 않는다. -->

> 상위 색인: [`docs/README.md`](../README.md) · 표준 사실 원장(`docsync v2`): [`docs/docsync/VERIFICATION.md`](../docsync/VERIFICATION.md) · 주간 운영 리포트: [`docs/ops-reports/README.md`](../ops-reports/README.md)

## 리포트 및 원시 산출물 목록

| 산출물 | 생성기 · 워크플로 | 검증 명령 | 내용 |
| :--- | :--- | :--- | :--- |
| [기계 생성 실측 검증 리포트 (상세)](VERIFICATION_REPORT.md) + `summary.json` + `raw/*` | [`scripts/reports/generate_verification_reports.py`](../../scripts/reports/generate_verification_reports.py) · `weekly-report.yml` | `make report-check` | JUnit·ArchUnit·JaCoCo·PITest·Vitest·Trivy·Gitleaks·Terraform·Helm·Actionlint·Source-Header 원시 출력 `SHA-256` 무결성 대조 |
| [동시성 및 3자 대사 실측 리포트](CONCURRENCY_AND_RECONCILIATION_REPORT.md) + `experiments/{baseline,after}.json` | [`scripts/verification/run_concurrency_reconciliation_experiment.py`](../../scripts/verification/run_concurrency_reconciliation_experiment.py) | `make experiment-report-check` | C1 정액(`57 ms`) 대 누진(`110 ms`) 대조, C2 단일 전표 8→1회, C3 스냅샷 격리, R1~R4 외부 정본 장애 탐지 |
| [3대 장애 실스택 훈련 결과 (`outage-drills/latest.json`)](outage-drills/latest.json) | [`scripts/verification/run_outage_resilience_drills.py`](../../scripts/verification/run_outage_resilience_drills.py) | `make outage-drills` | Valkey·PostgreSQL 18·`settlebook-api` 실컨테이너/프로세스 강제 종료 후 `verdict=PASS` (`5xx 0건`, `5/5` 복구, `MATCHED`, `0원`) |
| [4대 영역 카오스 엔지니어링 실측 리포트 (`chaos-engineering/CHAOS_REPORT.md`)](chaos-engineering/CHAOS_REPORT.md) + `latest.json` | [`scripts/verification/run_chaos_suite.py`](../../scripts/verification/run_chaos_suite.py) | `make chaos-check` | `Chaos Toolkit` 오픈 API 기준 4대 영역 20종(인프라·실패 패킷 / 룰셋 / 사용자·보안 / SRE) 장애 주입·정상 상태 검증·롤백·`SHA-256` 봉인 리포트 |
