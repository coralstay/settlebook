---
title: Settlebook 전체 문서 색인
description: 'Settlebook 아키텍처 결정 기록·배포 전략·운영 런북·보안 감사·기술 스택 추적·기계 실측 리포트 및 참고 자료 단일 색인'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2026-12-27'
---

# Settlebook 전체 문서 색인 (`docs/`)

<!-- [왜] web_service 유형의 필수 설계·운영·보안·실측·참고 문서를 한곳에서 탐색하고 docsync v2 문서 매트릭스(docs_index)의 단일 진입점을 제공한다. -->
<!-- [동작] 아키텍처 결정 기록(ADR 0001~0008), 상세 운영 가이드, 배포·런북·보안·기술 스택 추적·기계 실측·주간 리뷰·구 아카이브·참고 자료로의 상대 링크 표를 유지한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict . 실행으로 모든 상대 링크 실존과 표 정합성을 검증한다. -->
<!-- [한계] 개별 문서의 기계 실측 수치 생성과 원시 SHA-256 봉인은 각 생성기(docsync·scripts/)에 위임한다. -->

> 저장소 대문: [`README.md`](../README.md) · 상세 운영·비용·감사 가이드: [`GUIDE.md`](GUIDE.md) · 정적 웹 쇼케이스: [GitHub Pages](https://coralstay.github.io/settlebook/) · [반증 기반 코드베이스 해부도](anatomy/00_full_dependency_blueprint.md)

## 1. 아키텍처 · 데이터베이스 · API 결정 기록 (`adr/`)

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [ADR-0001: 핵심 아키텍처 및 기술 스택 결정](adr/0001-architecture-and-tech-stack.md) | `architecture` | `Java 25`·`DDD + JPA + jOOQ` 3계층 경계, 제3정규형(3NF) 상한 14개 테이블, `OpenFeature`, 9계층 테스트 피라미드 |
| [ADR-0002: PostgreSQL 파티셔닝·복합 인덱스·키셋 실측](adr/0002-postgresql-partitioning-and-keyset-benchmark.md) | `database` | 24만 행 대칭 `LOGGED` 5단계 단일 변인 소거(`3`워밍업+`15`반복)로 복합 인덱스·키셋·파티션 프루닝 기여도 분리 실측 |
| [ADR-0003: HTTP/1.1·HTTP/2·HTTP/3 RFC 및 REST API 설계](adr/0003-http-rfc-and-rest-api-design.md) | `api` | `RFC 9110~9114`·`RFC 9000`·`RFC 9457`·`RFC 8288` 매핑, `POST` 프로토콜 비안전/비멱등 분류 및 앱 계층 멱등 키 계약 |
| [ADR-0004: 2계층 외부 정본 3자 대사 아키텍처](adr/0004-two-tier-external-ground-truth-reconciliation.md) | - | 내부 1계층 대사와 D+1 외부 정본 2계층 차집합 대사, `Read-Before-Retry`, 회계 기간 마감 잠금 설계 |
| [ADR-0005: 모듈러 모놀리스 4컨텍스트 및 실험 경계](adr/0005-modular-monolith-and-experimentation-boundaries.md) | - | 정산 코어·인증/테넌트·성장/A/B·보안 감사 4경계 격리 및 순수 커널 도메인 이벤트 통신 규칙 |
| [ADR-0006: 코드 복잡도·인지 부하 상한 기준 및 정적 게이트](adr/0006-code-complexity-and-cognitive-load-standards.md) | - | 백엔드 Checkstyle(`CC<=7`) 및 프론트엔드 ESLint(`TS<=7`/`TSX<=8`) 1차 학술·표준 근거와 영구 게이트 |
| [ADR-0007: 전 계층 6계층 캐싱 전략·Key-Only 풀링·1초 Fail-Fast](adr/0007-end-to-end-caching-strategy.md) | - | 금융 `no-store`·ArchUnit 규칙 44/45·L4a Caffeine·L4b Valkey Key-Only 풀링·`1,000 ms` 읽기 차단 결정 |
| [ADR-0008: 백엔드 DDD-1 4계층 및 프론트엔드 Bulletproof React F1 구조](adr/0008-ddd-and-bulletproof-react-structure.md) | - | 백엔드 전 모듈 균일 `api/application/domain/infra`·ArchUnit 규칙 46~53(시뮬레이터 8규칙)·프론트엔드 전 피처 `features/{components,hooks,model,index.ts}`·아키텍처 19규칙 및 Eric Evans 계열 DDD 참조 링크 |

## 2. 배포 · 지속적 통합/전달 · 운영 · 보안 · 기술 스택

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [상세 운영·비용·마일스톤·Priority 0 감사 가이드](GUIDE.md) | - | 확정 기술 스택 11영역, `Infracost`·실시간 단가 시뮬레이션, 마일스톤 M1~M7, 전수 감사 보수 및 로컬/클라우드 실행 절차 |
| [배포 전략 — 서버리스 카나리·A/B·블루-그린 결합 명세](DEPLOYMENT_STRATEGY.md) | `deployment` | Cloud Run v2 3계층 카나리(`1% → 5% → 25% → 50%`), `50:50` A/B 판정 창, 블루-그린 2단계(`green` 0% → `cutover-green`), 10~20초 비상 롤백 |
| [사이트 신뢰성 공학(SRE) 운영 기준 명세서](SRE_OPERATIONS_STANDARD.md) | - | Google SRE·Cloud Architecture Framework·DORA·`doctree` 도서 기반 4대 황금 신호·`99.5%` SLO·오류 예산·보존 주기·PITR 훈련·토큰 버킷 속도 제한·상용 전환 기준 |
| [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](SLA_SLO_CONTRACT.md) | - | `ISO/IEC 20000-1`·`ISO/IEC 25010`·Google SRE·리틀의 법칙·직렬 가용성 상한 기반 Tier 0/1/2 용량 한계, SLI/SLO/SLA 매트릭스, 크레딧 보상 표, 장애 대응 시간 |
| [SaaS B2B 납품 계약·보안·개인정보보호·KISA 규제 준수 명세서](SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | - | 개인정보 보호법·안전성 확보조치 기준(제2026-9호)·클라우드컴퓨팅법·KISA 개발보안/암호/제로트러스트/ISMS-P/CSAP·상법/세법 1:1 추적표 및 적용 경계 |
| [전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서](CACHING_STRATEGY.md) | - | L1 브라우저~L6 PostgreSQL 18 6계층 계층도, Stripe·PayPal·Coinbase·Wise 실측 근거, Key-Only 풀링, 10항목 검증 매트릭스 및 Tier 0→Tier 1 스케일아웃 기준 |
| [전 계층 시스템 아키텍처 전략 로드맵](SYSTEM_STRATEGIES_ROADMAP.md) | - | 캐싱 전략과 동등한 L1~L6 횡단 층위의 15대 시스템 전략(동시성·멱등성·과부하·일관성·저장소·멀티테넌트·제로트러스트·관측성·카오스·FinOps·API·프론트엔드·반증) 현황 및 추후 백로그 |
| [지속적 통합·전달 파이프라인 및 주간 코드 리뷰 가이드](runbooks/cicd-and-code-review.md) | `cicd` | 확장형 트렁크 전략, `GitHub Actions` 워크플로 14종(합성 트래픽·장애 훈련 포함), `Dependabot`, 주간 기계 리포트 및 `GitHub Copilot` 리뷰 절차 |
| [운영 장애 대응 아키텍처 및 런북](runbooks/incident-response.md) | `runbook` | 심각도 `SEV-1~SEV-3`·목표 복구 시간(`RTO`)/시점(`RPO`), 결정 트리, Cloud Run·외부 회계·3자 대사·Cloud SQL·WIF·비용 6대 장애 복구 절차 및 사후 회고 양식 |
| [표준 비난 없는 사후 회고 절차서 (`postmortems/`)](postmortems/PROCEDURE.md) | - | 서비스 복구 최우선·증거 기반 근본 원인 규명 6단계 사후 회고 절차, 자족형 서류 작성 규약 및 [사건별 수행서 색인](postmortems/README.md)(첫 수행서: [Issue #94](postmortems/2026-12-27-issue-94-terraform-drift-and-gfe-healthz-probe.md)) |
| [적용 도구 및 명령줄 인터페이스 인벤토리](runbooks/applied-tools-and-cli-inventory.md) | - | `terraform`, `tflint`, `checkov`, `trivy`, `infracost`, `gitleaks`, `actionlint`, `source-header` 적용 목록 및 로컬 검증 명령 |
| [OWASP Top 10 · API Security 감사 및 조치 리포트](security/owasp-audit-report.md) | `security` | `OWASP Top 10:2021`·`API Security Top 10:2023`·`STRIDE` 감사 취약점 6건(F1~F6) 조치 및 검증 결과 |
| [기술 스택 · 공식 문서 · 오픈소스 원리 추적 허브](tech-stack/README.md) | `tech_stack` | 65종 기술 5개 영역([백엔드·데이터](tech-stack/01-backend-and-data.md), [프론트엔드](tech-stack/02-frontend.md), [인프라·CD](tech-stack/03-infra-and-cd.md), [CI·보안·품질](tech-stack/04-ci-security-and-quality.md), [관측성](tech-stack/05-observability.md)) 및 정본 [`catalog.json`](tech-stack/catalog.json) |

## 3. 기계 실측 검증 · 동시성 실험 · 운영 리포트 · 참고 자료

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [표준 기계 실측 검증 리포트 (`docsync v2`)](docsync/VERIFICATION.md) | `verification` | 원시 산출물 재파싱 기반 단일 사실 원장([`facts.v1.json`](docsync/facts.v1.json))·증거 매니페스트([`evidence.v1.json`](docsync/evidence.v1.json)) |
| [동시성 및 3자 대사 실측 리포트](reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) | - | `baseline.json` 대비 `after.json` 트레이드오프 4축 비교 및 워밍업 `2`회·교차 `5`회 `C1` 정액(`57ms`) 대 누진(`110ms`) 대조 |
| [기계 생성 실측 검증 리포트 (상세)](reports/VERIFICATION_REPORT.md) | - | 백엔드 9계층·프론트엔드·인프라·보안 원시 산출물 56건 파싱 및 `SHA-256` 무결성 대조 |
| [주간 서비스 운영 기계 실측 리포트](ops-reports/OPS_REPORT.md) | `ops_report` | 라이브 가용성, `TLS` 인증서 만료, 보안 헤더, 서울 리전 단가, 공급망, 주간 활동 및 30일 `SLI/SLO` 오류 예산 원시 JSON 검증 |
| [최신 주간 GitHub Copilot 코드 리뷰](reviews/LATEST.md) | `weekly_review` | 주간 증분 코드 리뷰 누적 인덱스 및 안내([`reviews/README.md`](reviews/README.md)) |
| [반증 기반 코드베이스 해부 9장 · 의존성 역추적 해부도 (`anatomy/`)](anatomy/00_full_dependency_blueprint.md) | - | 백엔드 순수 코어·Flyway V1~V22·보안/A/B·Bulletproof React·6계층 캐싱·k6/Terraform·적대적 파괴 검증 30선·3단계 복원 해부 허브 |
| [구 포맷 리포트 보존 아카이브 (`.legacy`)](.legacy/README.md) | - | `docsync` 도입 이전 구 포맷 문서 읽기 전용 보존 아카이브 |
| [통합 레퍼런스 허브 (`references/`)](../references/README.md) | `references` | 도서·논문·법령 선별 목록, 공식 문서·표준·법령·KISA 가이드라인 201건 스냅샷(캐싱 전략·금융 API 근거 45건·HTTP/REST/SEO 패턴 27건 포함), 오픈소스 미러 및 동기화 도구 |
