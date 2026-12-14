---
title: docs/ops-reports/OPS_REPORT.md
description: 'coralstay/settlebook 라이브 가용성·TLS·실시간 단가·공급망·주간 운영 활동 기계 실측 리포트'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-14'
updated_date: '2026-12-14'
---

# 주간 서비스 운영 기계 실측 리포트 (`coralstay/settlebook`)

> 이 문서는 수작업 전사 없이 [`scripts/generate_ops_report.py`](../../scripts/generate_ops_report.py)가 라이브 엔드포인트·`TLS` 인증서·실시간 서울 리전 단가·의존성 공급망·저장소 활동을 직접 수집한 **원시 JSON(`docs/ops-reports/raw/`)만 파싱해 자동 생성**했습니다.

- **기준 커밋 (`HEAD`)**: `ae45de29c9dd4f4e70b9fbf40210e356e0902441`
- **생성 시각 (협정 세계시)**: `2026-12-14T16:24:32Z`
- **대상 서비스 주소**: `https://settlebook.8-232-76-212.sslip.io`
- **전체 판정**: **`PASS`** (`4/4` 정상)
- **무결성 검증 명령**: `python3 scripts/generate_ops_report.py --check`

## 1. 서비스 운영 4대 실측 요약

| 운영 점검 영역 | 판정 | 수집 출처 | 기계 추출 실측 수치 | 원시 JSON | `SHA-256` (앞 16자리) |
| :--- | :---: | :---: | :--- | :--- | :--- |
| **라이브 가용성 · TLS 만료 · 보안 헤더** | `PASS` | `live` | 엔드포인트 4/4 정상 · TLSv1.3 만료 44일 남음 · 최대 지연 146.5ms · HSTS 확인 | [`live-probe.json`](./raw/live-probe.json) | `f7d5947c0cf2834c...` |
| **서울 리전 실시간 단가 · 월 실부담 원가** | `PASS` | `preserved` | asia-northeast3 11종 SKU · 월 정가 $148.90 · 크레딧 차감 실부담 $0.00 (상한 $10.00) | [`live-pricing.json`](./raw/live-pricing.json) | `5d092587cee76b97...` |
| **의존성 선언·잠금 · 공급망 취약점 · Dependabot** | `PASS` | `live` | Gradle 선언 43건 · 프론트엔드 잠금 578종 · Dependabot 5생태계 · npm CRITICAL 0 / HIGH 0 | [`supply-chain.json`](./raw/supply-chain.json) | `6aea091b9a8b26ff...` |
| **주간 커밋 · 리뷰 · 자동화 풀 리퀘스트 현황** | `PASS` | `live` | 최근 7일 커밋 35건 (30일 35건) · 누적 주간 리뷰 1건 · 원격 성공률 로컬 미조회 · 미병합 주간 풀 리퀘스트 0건 | [`ops-activity.json`](./raw/ops-activity.json) | `dc3caa3451119da4...` |

## 2. 운영 경계 및 참고

- 실시간 분 단위 장애 경보와 실제 청구서 정산(부가세·변동 트래픽)은 `Google Cloud Monitoring` 및 `Google Cloud Billing` 콘솔이 정본입니다.
- 코드·테스트·보안 정적 실측은 [`docs/reports/VERIFICATION_REPORT.md`](../reports/VERIFICATION_REPORT.md), 주간 증분 코드 리뷰는 [`docs/reviews/LATEST.md`](../reviews/LATEST.md)에서 확인할 수 있습니다.
