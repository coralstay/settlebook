---
title: docs/ops-reports/OPS_REPORT.md
description: 'coralstay/settlebook 라이브 가용성·TLS·실시간 단가·공급망·주간 운영 활동 기계 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-28'
updated_date: '2026-12-28'
---

# 주간 서비스 운영 기계 실측 리포트 (`coralstay/settlebook`)

> 이 문서는 수작업 전사 없이 [`scripts/generate_ops_report.py`](../../scripts/generate_ops_report.py)가 라이브 엔드포인트·`TLS` 인증서·실시간 서울 리전 단가·의존성 공급망·저장소 활동을 직접 수집한 **원시 JSON(`docs/ops-reports/raw/`)만 파싱해 자동 생성**했습니다.

- **리포트 생성 프로그램**: [`scripts/generate_ops_report.py`](../../scripts/generate_ops_report.py) (Python 3.12.3, 스크립트 `SHA-256` `efa7aae08ad11ed5...`)
- **자동 실행 워크플로**: [`.github/workflows/weekly-ops-report.yml`](../../.github/workflows/weekly-ops-report.yml) (`GitHub Actions (Weekly Service Operations Report, event=schedule, run_id=52239653151)`)
- **생성 실행 명령**: `python3 scripts/generate_ops_report.py --preserve-missing`
- **무결성 검증 명령**: `python3 scripts/generate_ops_report.py --check`
- **기준 커밋 (`HEAD`)**: `a31cb7d1234456ad29965d7132e140db1ebed8ce`
- **생성 시각 (협정 세계시)**: `2026-12-28T06:28:40Z`
- **대상 서비스 주소**: `https://settlebook-web-nwdgfa6bwq-du.a.run.app`
- **전체 판정**: **`PASS`** (`5/5` 정상)

## 1. 서비스 운영 실측 요약

| 운영 점검 영역 | 판정 | 수집 출처 | 수집 프로그램 | 기계 추출 실측 수치 | 원시 JSON | `SHA-256` (앞 16자리) |
| :--- | :---: | :---: | :--- | :--- | :--- | :--- |
| **라이브 가용성 · TLS 만료 · 보안 헤더** | `PASS` | `live` | `scripts/generate_ops_report.py (Python urllib.request + ssl)` | 엔드포인트 4/4 정상 · TLSv1.3 만료 56일 남음 · 최대 지연 25231.8ms · HSTS 확인 | [`live-probe.json`](./raw/live-probe.json) | `50008f4cc0230628...` |
| **서울 리전 실시간 단가 · 월 실부담 원가** | `PASS` | `live` | `scripts/live_pricing.py (Google Cloud Billing Catalog API)` | asia-northeast3 9종 SKU · 월 정가 $15.04 · 크레딧 차감 실부담 $0.00 (상한 $10.00) | [`live-pricing.json`](./raw/live-pricing.json) | `8ca284f2ec60420d...` |
| **의존성 선언·잠금 · 공급망 취약점 · Dependabot** | `PASS` | `live` | `scripts/generate_ops_report.py + npm audit --json` | Gradle 선언 52건 · 프론트엔드 잠금 614종 · Dependabot 5생태계 · npm CRITICAL 0 / HIGH 0 | [`supply-chain.json`](./raw/supply-chain.json) | `441750744d6407c7...` |
| **주간 커밋 · 리뷰 · 자동화 풀 리퀘스트 현황** | `PASS` | `live` | `scripts/generate_ops_report.py + git + GitHub REST API` | 최근 7일 커밋 35건 (30일 132건) · 누적 주간 리뷰 1건 · 원격 성공률 95.0% · 미병합 주간 풀 리퀘스트 0건 | [`ops-activity.json`](./raw/ops-activity.json) | `b19a277537d427a0...` |
| **SRE 가용성 SLI · 오류 예산 · 배포 정책 (30일)** | `PASS` | `live` | `scripts/generate_ops_report.py (GitHub Actions synthetic-traffic.yml SLI/SLO)` | 30일 가용성 SLI 100.0% (목표 99.5%, 표본 34/34건) · 오류 예산 잔량 100.0% · Burn Rate 0.0x · 배포 정책 NORMAL | [`sre-slo.json`](./raw/sre-slo.json) | `cc0adda887e5d24d...` |

## 2. 리포트 생성 프로그램 및 운영 경계

- 이 리포트는 [`scripts/generate_ops_report.py`](../../scripts/generate_ops_report.py)가 [`scripts/live_pricing.py`](../../scripts/live_pricing.py)·`npm audit`·`git`·`GitHub REST API`·`Python urllib.request/ssl` 결과를 원시 JSON(`docs/ops-reports/raw/`)으로 저장한 뒤 1:1 결정적으로 렌더링했습니다.
- 실시간 Cloud Run·Cloud SQL 배포 상태 및 고아 과금 자원(구글 쿠버네티스 엔진·외부 고정 주소·로드밸런서·커넥터·매분 스케줄러) 현장 점검은 [`scripts/check_deploy_status.py`](../../scripts/check_deploy_status.py)(`python3 scripts/check_deploy_status.py`)로 실행합니다.
- 실시간 분 단위 장애 경보와 실제 청구서 정산(부가세·변동 트래픽)은 `Google Cloud Monitoring` 및 `Google Cloud Billing` 콘솔이 정본입니다.
- 가용성 목표(`99.5%`)·오류 예산·소진율(Burn Rate)·배포 동결 정책·보존 정리·재해 복구 훈련 기준은 [`docs/SRE_OPERATIONS_STANDARD.md`](../SRE_OPERATIONS_STANDARD.md)를 따릅니다.
- 코드·테스트·보안 정적 실측은 [`docs/reports/VERIFICATION_REPORT.md`](../reports/VERIFICATION_REPORT.md), 주간 증분 코드 리뷰는 [`docs/reviews/LATEST.md`](../reviews/LATEST.md)에서 확인할 수 있습니다.
