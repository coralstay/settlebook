---
title: Settlebook 전체 문서 색인
description: 'Settlebook 코드 연동 명세·피트니스 함수 정본·ADR 0001~0018·해부 9장·운영 런북·보안·기술 스택 66종·기계 실측 리포트·프로젝트 표준 참고 문서 및 외부 1차 원문 단일 진입 색인'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-02'
---

# Settlebook 전체 문서 색인 (`docs/`)

<!-- [왜] web_service 유형의 문서를 ① 코드 연동 문서, ② 기계 실측·운영·사건 기록, ③ 프로젝트 표준 참고 문서(docs/reference/), ④ 외부 1차 원문(references/)으로 물리 분리하고, 각 하위 폴더 색인과의 중복 표를 없앤 단일 진입점을 제공한다. -->
<!-- [동작] docsync v2 역할 매핑 문서 12종과 각 하위 허브(specs/·adr/·anatomy/·runbooks/·security/·tech-stack/·reference/·reports/) 링크를 중복 없이 연결하며, docs/ 루트에는 웹 자산과 README.md·GUIDE.md만 둔다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict ., scripts/docs/doc_dedup_guard.py --check 및 scripts/docs/build_site.py --check --strict --json(UNCLASSIFIED_ROOT_DOC 포함)으로 검증한다. -->
<!-- [한계] 개별 ADR 18건, 명세 9종, 참고 문서 5종의 상세 목록은 각 폴더 README를 단일 정본으로 위임한다. -->

> 저장소 대문: [`README.md`](../README.md) · 업무별 시작 안내서: [`START_HERE.md`](../START_HERE.md) · 비용·실측·운영 명령 가이드: [`GUIDE.md`](GUIDE.md) · 정적 웹 쇼케이스: [GitHub Pages](https://coralstay.github.io/settlebook/)

---

## 1. 코드 변경 시 동반 갱신 문서 (Living · Code-Coupled Docs)

각 하위 디렉터리의 전체 목록은 폴더별 단일 정본 `README.md`에 위임하고, 여기서는 `docsync v2` 역할 매핑 문서와 진입 허브만 유지한다.

| 문서 / 폴더 허브 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [코드 연동 명세 허브 (`specs/README.md`)](specs/README.md) | - | 배포·캐싱·1원 오차 증명·동시성·멱등성·과부하·카오스 명세, [12개 수직 슬라이스(`specs/slices/`)](specs/slices/README.md), [88종 피트니스 함수·6대 영역 100% 역방향 정본(`specs/fitness-functions/`)](specs/fitness-functions/README.md) |
| [배포 전략 — 서버리스 카나리·A/B·블루-그린 결합 명세](specs/DEPLOYMENT_STRATEGY.md) | `deployment` | Cloud Run v2 3계층 카나리(`1% → 5% → 25% → 50%`), `50:50` A/B 창, 블루-그린(`0% green` → 일괄 전환), 10~20초 비상 롤백 |
| [아키텍처 결정 기록 전체 색인 (`adr/README.md`, `0001~0018`)](adr/README.md) | - | 핵심 설계·보안·캐싱·롤백·장애 버퍼·Z3·카오스·SSOT 결정 18건 단일 색인 |
| [ADR-0001: 핵심 아키텍처 및 기술 스택 결정](adr/0001-architecture-and-tech-stack.md) | `architecture` | `Java 25`·`DDD + JPA + jOOQ` 3계층 경계, 순수 정산 코어, `OpenFeature`, 9계층 테스트 피라미드 |
| [ADR-0002: PostgreSQL 파티셔닝·복합 인덱스·키셋 실측](adr/0002-postgresql-partitioning-and-keyset-benchmark.md) | `database` | 24만 행 대칭 `LOGGED` 5단계 단일 변인 소거(`3`워밍업+`15`반복) 분리 실측 |
| [ADR-0003: HTTP/1.1·HTTP/2·HTTP/3 RFC 및 REST API 설계](adr/0003-http-rfc-and-rest-api-design.md) | `api` | `RFC 9110~9114`·`RFC 9000`·`RFC 9457`·`RFC 8288` 매핑 및 `Idempotency-Key` 계약 |
| [반증 기반 코드베이스 해부 9장 (`anatomy/`)](anatomy/00_full_dependency_blueprint.md) | - | 순수 코어·Flyway `V1~V24`·보안/A·B·Bulletproof React·6계층 캐싱·k6/Terraform·적대적 파괴 검증 47선·3단계 복원 해부 |
| [운영 런북 허브 (`runbooks/README.md`)](runbooks/README.md) | - | [CI/CD·주간 리뷰](runbooks/cicd-and-code-review.md)(`cicd`) · [장애 대응 런북](runbooks/incident-response.md)(`runbook`) · [도구 인벤토리](runbooks/applied-tools-and-cli-inventory.md) |
| [보안 감사 허브 (`security/README.md`)](security/README.md) · [OWASP·API Security 감사 리포트](security/owasp-audit-report.md) | `security` | `OWASP Top 10:2021`·`API Security Top 10:2023`·`STRIDE` 감사 취약점 6건 조치 및 검증 결과 |
| [기술 스택 66종 추적 허브 (`tech-stack/README.md`)](tech-stack/README.md) | `tech_stack` | 5개 영역 66종 기술 `Why · Where · How · Limit` 4축 및 정본 [`catalog.json`](tech-stack/catalog.json) |
| [비용 · 콜드 스타트 실측 · 운영 명령 가이드 (`GUIDE.md`)](GUIDE.md) | - | `Infracost`·실시간 단가·`Java 25 AOT Cache` 실측표, `M1~M7` 요약, OpenAPI 갱신 및 운영 명령 (`docsync` 슬롯 바인딩) |

---

## 2. 기계 실측 · 운영 · 사건 기록

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [표준 기계 실측 검증 리포트 (`docsync v2`)](docsync/VERIFICATION.md) | `verification` | 원시 산출물 재파싱 기반 단일 사실 원장([`facts.v1.json`](docsync/facts.v1.json))·증거 매니페스트([`evidence.v1.json`](docsync/evidence.v1.json)) |
| [기계 실측 리포트 허브 (`reports/README.md`)](reports/README.md) | - | [상세 검증](reports/VERIFICATION_REPORT.md) · [동시성·3자 대사](reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) · [3대 장애 훈련](reports/outage-drills/latest.json) · [카오스 20종](reports/chaos-engineering/CHAOS_REPORT.md) · [LLM 적대적 카오스](reports/chaos-engineering/adversarial-llm/ADVERSARIAL_REPORT.md) · [P6Spy SQL 리포트](reports/sql-telemetry/SQL_QUERY_REPORT.md) |
| [주간 운영 리포트 허브 (`ops-reports/README.md`)](ops-reports/README.md) · [주간 서비스 운영 리포트](ops-reports/OPS_REPORT.md) | `ops_report` | 라이브 가용성, `TLS`, 보안 헤더, 서울 리전 단가, 공급망 및 30일 `SLI/SLO` 오류 예산 |
| [표준 비난 없는 사후 회고 절차서 (`postmortems/`)](postmortems/PROCEDURE.md) | - | 6단계 사후 회고 절차 및 [사건별 수행서 색인](postmortems/README.md) |
| [최신 주간 GitHub Copilot 코드 리뷰](reviews/LATEST.md) | `weekly_review` | 주간 증분 코드 리뷰 누적 인덱스([`reviews/README.md`](reviews/README.md)) |
| [구 포맷 리포트 보존 아카이브 (`.legacy`)](.legacy/README.md) | - | `docsync` 도입 이전 구 포맷 문서 읽기 전용 보존 아카이브 |

---

## 3. 프로젝트 표준 참고 문서 (`reference/`) 및 외부 1차 원문 (`references/`)

| 허브 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [프로젝트 표준·계약·규제·로드맵 허브 (`reference/README.md`)](reference/README.md) | - | [SLA/SLO 계약](reference/SLA_SLO_CONTRACT.md) · [SRE 운영 기준](reference/SRE_OPERATIONS_STANDARD.md) · [SaaS·KISA 규제](reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) · [15대 전략 로드맵](reference/SYSTEM_STRATEGIES_ROADMAP.md) · [카오스 개념·사례·도구 가이드](reference/CHAOS_ENGINEERING_CONCEPTS_CASES_AND_TOOLS.md) |
| [외부 1차 원문 통합 허브 (`references/README.md`)](../references/README.md) | `references` | 도서·법령 선별 목록(`books/`), 공식 문서·표준·법령·KISA 스냅샷 209건(`references/docs/`), 오픈소스 미러 35종(`references/oss/`) |
