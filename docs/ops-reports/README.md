---
title: Settlebook 주간 서비스 운영 기계 실측 리포트 허브
description: '라이브 가용성·TLS·서울 리전 단가·의존성 공급망·주간 활동·30일 SLI/SLO 오류 예산 원시 JSON 및 OPS_REPORT.md 무결성 안내'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 주간 서비스 운영 기계 실측 리포트 (`docs/ops-reports/`)

<!-- [왜] 코드·테스트 정적 실측(docs/reports/)과 분리해 라이브 Cloud Run·Cloud SQL 운영 지표(가용성·TLS·실시간 단가·공급망·30일 SLO 오류 예산)를 추적하는 디렉터리의 진입 색인을 제공한다. -->
<!-- [동작] OPS_REPORT.md, summary.json, raw/ 5종 JSON의 수집기·워크플로·무결성 검증 명령을 요약한다. -->
<!-- [확인] make ops-report-check 및 ~/githubs/bin/docsync check --strict .로 검증한다. -->
<!-- [한계] OPS_REPORT.md와 raw/*.json은 scripts/reports/generate_ops_report.py의 결정론적 생성물이므로 수동 편집하지 않는다. -->

> 상위 색인: [`docs/README.md`](../README.md) · SRE 운영 기준: [`docs/reference/SRE_OPERATIONS_STANDARD.md`](../reference/SRE_OPERATIONS_STANDARD.md) · 검증 리포트: [`docs/reports/README.md`](../reports/README.md)

## 구성 파일

| 파일 | 역할 | 검증 방법 |
| :--- | :--- | :--- |
| [주간 서비스 운영 기계 실측 리포트 (`OPS_REPORT.md`)](OPS_REPORT.md) | `docsync` `ops_report` 역할 정본, 5종 원시 JSON에서 1:1 렌더링 | `make ops-report-check` |
| [`summary.json`](summary.json) | 5종 운영 점검 결과·메트릭·원시 JSON `SHA-256` 봉인 요약 | `python3 scripts/reports/generate_ops_report.py --check` |
| `raw/{live-probe,live-pricing,supply-chain,ops-activity,sre-slo}.json` | 라이브 HTTPS/TLS 프로브, 서울 리전 단가, `npm audit`, 주간 Git/PR 활동, 30일 합성 트래픽 SLI/SLO 원시 JSON | `weekly-ops-report.yml` 매주 월요일 09:15 KST 갱신 |
