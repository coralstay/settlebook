---
title: Settlebook 프로젝트 표준·계약·규제·로드맵 참고 문서 허브
description: '코드 커밋마다 동반 변경되지 않고 정책·계약·법령·장기 백로그 기준으로 참조하는 프로젝트 표준 문서 색인 및 루트 references/ 외부 원문과의 경계'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 프로젝트 표준 · 계약 · 규제 · 로드맵 참고 문서 (`docs/reference/`)

<!-- [왜] 프로젝트가 직접 집필한 SLA/SLO 계약, SRE 운영 표준, SaaS 규제 준수 추적표, 15대 전략 로드맵은 일반 기능 커밋마다 매번 수정되는 코드 연동 명세(docs/specs/)가 아니며, 외부에서 수집·미러링한 1차 원문(references/)과도 성격이 다르므로 별도 디렉터리로 경계를 고정한다. -->
<!-- [동작] 프로젝트 표준·참고 문서 5종과 루트 references/(도서·외부 공식 문서 209건 스냅샷·오픈소스 미러)의 역할 분담 표를 제공한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict ., scripts/docs/build_site.py --check --strict --json, scripts/reports/test_pipeline_and_reports.py로 검증한다. -->
<!-- [한계] 본 디렉터리의 로드맵 항목이 실제 코드·테스트로 승격되면 상세 명세는 docs/specs/에, 아키텍처 결정은 docs/adr/에 기록한다. -->

> 상위 색인: [`docs/README.md`](../README.md) · 코드 연동 명세: [`docs/specs/README.md`](../specs/README.md) · 외부 1차 원문 허브: [`references/README.md`](../../references/README.md)

## 1. 문서 3중 경계 (`docs/specs/` vs `docs/reference/` vs 루트 `references/`)

| 경로 | 작성 주체 | 갱신 시점 | 대표 문서 |
| :--- | :---: | :--- | :--- |
| **`docs/specs/`** *(+ `adr/`, `anatomy/`, `runbooks/`, `tech-stack/`)* | 프로젝트 직접 집필 | 코드·인프라·테스트 변경 시 같은 Pull Request에서 동반 갱신 | 배포 전략, 캐싱 전략, 1원 오차 증명, ADR, 해부 9장, 런북 |
| **`docs/reference/`** *(이 디렉터리)* | 프로젝트 직접 집필 | 계약·SLO·법령 기준·단계 로드맵 변경 시 갱신 | SLA/SLO 계약, SRE 운영 표준, SaaS 규제 추적표, 15대 전략 로드맵 |
| **루트 `references/`** | 외부 1차 출처 수집·미러링 | `python3 references/sync_references.py` 실행 시 갱신 | 도서·논문 목록, 공식 문서·법령·KISA 스냅샷 209건, 오픈소스 미러 35종 |

## 2. 프로젝트 표준 · 참고 문서 목록

| 문서 | 다루는 범위 | 주요 연계 문서 |
| :--- | :--- | :--- |
| [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](SLA_SLO_CONTRACT.md) | `ISO/IEC 20000-1`·`ISO/IEC 25010`·Google SRE·리틀의 법칙 기반 Tier 0/1/2 용량 한계, SLI/SLO/SLA 매트릭스, 크레딧 보상 표 | [ADR-0009](../adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md) · [배포 전략](../specs/DEPLOYMENT_STRATEGY.md) |
| [사이트 신뢰성 공학(SRE) 운영 기준 명세서](SRE_OPERATIONS_STANDARD.md) | Google SRE·Cloud Architecture Framework·DORA 기반 4대 황금 신호·`99.5%` SLO·오류 예산·배포 동결·보존 주기·PITR 훈련·상용 전환 기준 | [주간 운영 리포트](../ops-reports/OPS_REPORT.md) · [장애 대응 런북](../runbooks/incident-response.md) |
| [SaaS B2B 납품 계약·보안·개인정보보호·KISA 규제 준수 명세서](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | 개인정보 보호법·안전성 확보조치 기준(제2026-9호)·클라우드컴퓨팅법·KISA 가이드라인·ISMS-P·CSAP·상법/세법 1:1 추적표 | [OWASP 보안 감사 리포트](../security/owasp-audit-report.md) · [ADR-0010](../adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md) |
| [전 계층 시스템 아키텍처 전략 로드맵](SYSTEM_STRATEGIES_ROADMAP.md) | `L1~L6` 횡단 15대 시스템 전략의 적용 현황(Cycle 1~6, PR `#106`~`#108`, 7단계 반영)과 잔여 백로그 | [캐싱 전략](../specs/CACHING_STRATEGY.md) · [ADR 전체 목록](../adr/README.md) |
| [카오스 엔지니어링 개념 · 산업 사례 · 도구 생태계 참고 가이드](CHAOS_ENGINEERING_CONCEPTS_CASES_AND_TOOLS.md) | `Principles of Chaos Engineering` 본래 개념, 결함 주입 회귀 테스트와의 구분, 6대 기업 사례(Amazon GameDay·Netflix FIT/ChAP·Google DiRT·Shopify Toxiproxy·Jepsen·EU DORA), 6계층 10종 도구 비교 및 Settlebook 적용 경계 | [재해 복구·카오스 전략 명세](../specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) · [카오스 1차 원문](../../references/docs/chaos-engineering/) |
