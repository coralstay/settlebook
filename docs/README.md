---
title: Settlebook 전체 문서 색인
description: 'Settlebook 코드 연동 명세·피트니스 함수 정본·ADR 0001~0018·해부 9장·운영 런북·보안·기술 스택 66종·기계 실측/SQL/적대적 카오스 리포트·프로젝트 표준 참고 문서 및 외부 1차 원문 단일 색인'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-01'
---

# Settlebook 전체 문서 색인 (`docs/`)

<!-- [왜] web_service 유형의 문서를 ① 코드 변경 시 함께 갱신되는 문서(docs/specs·adr·anatomy·runbooks·security·tech-stack), ② 기계 실측·운영·사건 기록, ③ 코드 커밋마다 변하지 않는 프로젝트 표준·참고 문서(docs/reference/), ④ 외부 1차 원문(references/)으로 물리 분리하고 docsync v2 문서 매트릭스(docs_index)의 단일 진입점을 제공한다. -->
<!-- [동작] 4개 영역별 상대 링크 표와 역할 매핑(docsync)을 유지하며, docs/ 루트에는 GitHub Pages 웹 자산 7종과 README.md·GUIDE.md만 둔다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict . 및 scripts/build_site.py --check --strict --json(UNCLASSIFIED_ROOT_DOC 게이트 포함)으로 모든 상대 링크와 분류 정합성을 검증한다. -->
<!-- [한계] 개별 문서의 기계 실측 수치 생성과 원시 SHA-256 봉인은 각 생성기(docsync·scripts/)에 위임한다. -->

> 저장소 대문: [`README.md`](../README.md) · 업무별 착수·검증·완료 안내서: [`START_HERE.md`](../START_HERE.md) · 상세 운영·비용·감사 가이드: [`GUIDE.md`](GUIDE.md) · 정적 웹 쇼케이스: [GitHub Pages](https://coralstay.github.io/settlebook/) · [반증 기반 코드베이스 해부도](anatomy/00_full_dependency_blueprint.md)

---

## 1. 코드 변경 시 동반 갱신 문서 (Living · Code-Coupled Docs)

코드·인프라·테스트·워크플로가 변경되면 같은 Pull Request (풀 리퀘스트)에서 함께 갱신하는 정본 문서다.

### 1-1. 구현 명세 · 증명 정본 (`specs/`)

> 폴더 색인: [`specs/README.md`](specs/README.md)

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [배포 전략 — 서버리스 카나리·A/B·블루-그린 결합 명세](specs/DEPLOYMENT_STRATEGY.md) | `deployment` | Cloud Run v2 3계층 카나리(`1% → 5% → 25% → 50%`), `50:50` A/B 판정 창, 블루-그린 2단계(`green` 0% → `cutover-green`), 10~20초 비상 롤백 |
| [전 계층(L1~L6) 캐싱 전략 및 실측 검증 명세서](specs/CACHING_STRATEGY.md) | - | L1 브라우저~L6 PostgreSQL 18 6계층 계층도, Stripe·PayPal·Coinbase·Wise 실측 근거, 단일 권위 캐시(A안), 10항목 검증 매트릭스 및 5단계 스탬피드 스케일아웃 |
| [1원 오차 불허의 집합론적·정수 보존 증명 명세서](specs/ZERO_ONE_KRW_PROOF.md) | - | 합계 비교 상쇄 착시(`R3`) 반례, 키 단위 집합 차집합 대사 필요충분조건(`MATCHED ⇔ P = L`), 누적 정수 안분 1원 잔차 소거 및 3대 장애 무유실 보존 |
| [재해 복구 및 4대 영역 카오스 엔지니어링 전략 명세서](specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) | - | `Principles of Chaos Engineering`·`Chaos Toolkit` 오픈 API 기준 4대 영역(인프라·실패 패킷 / 비즈니스 룰셋 / 사용자 행동·보안 / 서비스 운영·SRE) 20종 실험 정본([`experiments.json`](specs/chaos/experiments.json)) 및 위험 범위 최소화 가드 |
| [동시성 제어 · 전역 잠금 순서 · 트랜잭션 격리 전략](specs/CONCURRENCY_AND_LOCKING_STRATEGY.md) | - | 전역 자문 락·행 락 순서(`tenant-offboard` → `admin-users` → `users` → `tenant_webhook_secrets`), 결정적 아웃박스 잠금, `V23` 인덱스 `EXPLAIN ANALYZE` 회귀 게이트 |
| [멱등성 · 중복 제거 · 역순 이벤트 수렴 전략](specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md) | - | 역순 `ORDER_CANCELLED` Pub/Sub 재시도 수렴, 중복 주문 원문 지문 일치 검증, 부분 환불 영업일 일치 검증(`409`) |
| [과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 전략](specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md) | - | `LogSanitizer`(CWE-117), gRPC 세션 회수, `google_oidc` 기본 차단, 상용 벤치마크 기본 차단(`403`), HMAC 유예 키 계측 및 풀 포화 `503 Retry-After` 역압 경계 |
| [액터·관점·수직 슬라이스 온보딩 허브 (`specs/slices/`)](specs/slices/README.md) | - | 단일 정본 [`catalog.json`](specs/use-cases/catalog.json)에서 생성한 7대 액터·5대 독자 진입 경로·4대 관점 12개 수직 슬라이스(API 76·테이블 27·워크플로 19·화면 14 100% 역방향 검증) 및 `Z3`·`TLA+` 정형 명세 2종([`PubSubOutboxVoucherProtocol.tla`](../formal/tla/PubSubOutboxVoucherProtocol.tla), [`OrderRefundReconciliationPeriodProtocol.tla`](../formal/tla/OrderRefundReconciliationPeriodProtocol.tla)) |
| [아키텍처 피트니스 함수 단일 정본 (`specs/fitness-functions/`)](specs/fitness-functions/README.md) | - | 단일 정본 [`catalog.json`](specs/fitness-functions/catalog.json) 기반 9개 영역 91종 피트니스 함수 5중 근거 계보 및 7대 코드베이스 영역 100% 역방향 커버리지 매트릭스 |
| [상세 운영·비용·마일스톤·Priority 0 감사 가이드](GUIDE.md) | - | 확정 기술 스택 11영역, `Infracost`·실시간 단가 시뮬레이션, 마일스톤 M1~M7, 전수 감사 보수 및 로컬/클라우드 실행 절차 (`docsync` 슬롯 바인딩) |

### 1-2. 아키텍처 결정 기록 (`adr/`, `0001` ~ `0018`)

> 폴더 색인 및 작성 규약: [`adr/README.md`](adr/README.md)

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [ADR-0001: 핵심 아키텍처 및 기술 스택 결정](adr/0001-architecture-and-tech-stack.md) | `architecture` | `Java 25`·`DDD + JPA + jOOQ` 3계층 경계, 제3정규형(3NF) 상한 14개 테이블, `OpenFeature`, 9계층 테스트 피라미드 |
| [ADR-0002: PostgreSQL 파티셔닝·복합 인덱스·키셋 실측](adr/0002-postgresql-partitioning-and-keyset-benchmark.md) | `database` | 24만 행 대칭 `LOGGED` 5단계 단일 변인 소거(`3`워밍업+`15`반복)로 복합 인덱스·키셋·파티션 프루닝 기여도 분리 실측 |
| [ADR-0003: HTTP/1.1·HTTP/2·HTTP/3 RFC 및 REST API 설계](adr/0003-http-rfc-and-rest-api-design.md) | `api` | `RFC 9110~9114`·`RFC 9000`·`RFC 9457`·`RFC 8288` 매핑, `POST` 프로토콜 비안전/비멱등 분류 및 앱 계층 멱등 키 계약 |
| [ADR-0004: 2계층 외부 정본 3자 대사 아키텍처](adr/0004-two-tier-external-ground-truth-reconciliation.md) | - | 내부 1계층 대사와 D+1 외부 정본 2계층 차집합 대사, `Read-Before-Retry`, 회계 기간 마감 잠금 설계 |
| [ADR-0005: 모듈러 모놀리스 4컨텍스트 및 실험 경계](adr/0005-modular-monolith-and-experimentation-boundaries.md) | - | 정산 코어·인증/테넌트·성장/A/B·보안 감사 4경계 격리 및 순수 커널 도메인 이벤트 통신 규칙 |
| [ADR-0006: 코드 복잡도·인지 부하 상한 기준 및 정적 게이트](adr/0006-code-complexity-and-cognitive-load-standards.md) | - | 백엔드 Checkstyle(`CC<=7`) 및 프론트엔드 ESLint(`TS<=7`/`TSX<=8`) 1차 학술·표준 근거와 영구 게이트 |
| [ADR-0007: 전 계층 6계층 캐싱 전략·Key-Only 풀링·1초 Fail-Fast](adr/0007-end-to-end-caching-strategy.md) | - | 금융 `no-store`·ArchUnit 규칙 44/45·L4a Caffeine·L4b Valkey Key-Only 풀링·`1,000 ms` 읽기 차단 결정 |
| [ADR-0008: 백엔드 DDD-1 4계층 및 프론트엔드 Bulletproof React F1 구조](adr/0008-ddd-and-bulletproof-react-structure.md) | - | 백엔드 전 모듈 균일 `api/application/domain/infra`·ArchUnit 규칙 46~54(시뮬레이터 8규칙)·프론트엔드 15피처 19규칙 |
| [ADR-0009: Terraform 3단계 용량 사다리·비용 기반 양방향 스케일링·단일 권위 캐시](adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md) | - | `Tier 0/1/2` 단일 변수 전환, 로컬 Caffeine 대 중앙 Valkey 8 단독 권위, `6432` 풀링/`5432` Flyway 분리, `$10` 가드 |
| [ADR-0010: 실시간 JWT 세션 회수·오프보딩 즉시 퇴출·프론트엔드 Fail-Closed 프록시](adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md) | - | `sid`/`pwd_ver` 0ms 회수, `PathContainer` 정규화, 원자 MFA 소진, 오프보딩 캐시 즉시 퇴출, `/sim/*` 자격 증명 제거 |
| [ADR-0011: 9계층·고급 반증 검증 체계 및 집합론적 1원 오차 불허 모델](adr/0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md) | - | `jqwik`·`fast-check`·`PITest >= 90%`·`ActionChain`·차분/증분 및 `MATCHED ⇔ P = L`·누적 정수 안분 증명 |
| [ADR-0012: Terraform 서명 Git 태그(`infra-prod-*`) 격리 Worktree 롤백·`/health` 프로브](adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md) | - | 읽기 전용 WIF 유지, 서명 기준 태그 + 3단계 파괴적 변경 안전성 게이트, Cloud Run `/healthz` 회피 `/health` 전환 |
| [ADR-0013: GitHub Pages 교안·코드 엄격 동기화 CI 게이트 및 `docs/` 분리 규약](adr/0013-strict-github-pages-sync-and-living-reference-doc-separation.md) | - | `build_site.py --check --strict`, `index.html` 34종 폴백 자동 동기화, `docs/specs`·`docs/reference`·`references` 3중 분리 |
| [ADR-0014: Google Cloud Pub/Sub 원시 웹훅 내구 버퍼(A안) 및 3대 장애 훈련](adr/0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | - | 엣지 원문 바이트 Pub/Sub 선적재(`$0.00/월`, 7일 보존, 5회 DLT) 및 Valkey·DB·WAS 강제 종료 0건 유실·0원 대사 실측 |
| [ADR-0015: 제로트러스트 SAST · OWASP 적대적 보안 스위트 및 이중 키 무중단 회전](adr/0015-zero-trust-sast-owasp-adversarial-suite-and-dual-key-rotation.md) | - | `CodeQL`, `OWASP Top 10` 적대적 스위트, Pub/Sub `google_oidc` 기본 차단, `LogSanitizer`, 이중 `HMAC` 회전 |
| [ADR-0016: 정형 검증(`Z3`·`TLA+`) 및 4대 영역 카오스 엔지니어링 · 주간 LLM 적대적 분석](adr/0016-formal-verification-and-four-domain-chaos-engineering.md) | - | `Z3` 10불변식·`TLA+` 2프로토콜, 4대 영역 20시나리오 카오스, 주간 다중 LLM 적대적 카오스·환각 격리 |
| [ADR-0017: 런타임 동시성 수렴 · 무중단 온라인 인덱스 및 계약/예산 게이트](adr/0017-runtime-concurrency-convergence-online-index-and-contract-budget-gates.md) | - | 전역 잠금 순서, 역순 취소 수렴, `V23` `CONCURRENTLY`·`EXPLAIN` 게이트, OpenAPI 호환·번들/CWV 예산 |
| [ADR-0018: 코드 단일 정본(SSOT) 동반 갱신 · 피트니스 역방향 커버리지 · P6Spy SQL 관측 및 주간 통합 메일](adr/0018-code-as-ssot-cochange-fitness-reverse-coverage-and-weekly-digest.md) | - | PR 동반 갱신·중복 차단, 7대 영역 피트니스 100% 역방향, 바인딩 비노출 `P6Spy` SQL 리포팅·LLM 감사, 주간 단일 파일 메일 |

### 1-3. 해부 교안 · 운영 런북 · 보안 감사 · 기술 스택

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [반증 기반 코드베이스 해부 9장 · 의존성 역추적 해부도 (`anatomy/`)](anatomy/00_full_dependency_blueprint.md) | - | 백엔드 순수 코어·Flyway V1~V22·보안/A/B·Bulletproof React·6계층 캐싱·k6/Terraform·적대적 파괴 검증 47선·3단계 복원 해부 허브 |
| [운영 런북 허브 (`runbooks/README.md`)](runbooks/README.md) | - | 운영 런북 3종 진입점 |
| [지속적 통합·전달 파이프라인 및 주간 코드 리뷰 가이드](runbooks/cicd-and-code-review.md) | `cicd` | 확장형 트렁크 전략, `GitHub Actions` 워크플로 19종(`codeql.yml`, `ab-guardrail-watchdog.yml`, `weekly-adversarial-llm-chaos.yml`, `weekly-email-digest.yml` 포함), `Dependabot`, 주간 통합 메일 리포트 및 `GitHub Copilot` 리뷰 절차 |
| [운영 장애 대응 아키텍처 및 런북](runbooks/incident-response.md) | `runbook` | 심각도 `SEV-1~SEV-3`·RTO/RPO, 2.5절 Valkey·DB·WAS 3대 장애 유즈케이스·시퀀스 다이어그램·실측표, 6대 장애 복구 절차 및 종료 판정 4항목 |
| [적용 도구 및 명령줄 인터페이스 인벤토리](runbooks/applied-tools-and-cli-inventory.md) | - | `terraform`, `tflint`, `checkov`, `trivy`, `infracost`, `gitleaks`, `actionlint`, `ruff`, `source-header`, `docsync`, `build_site.py`, `terraform_tag_rollback.py`, `run_outage_resilience_drills.py` 적용 목록 |
| [보안 감사 허브 (`security/README.md`)](security/README.md) · [OWASP·API Security 감사 리포트](security/owasp-audit-report.md) | `security` | `OWASP Top 10:2021`·`API Security Top 10:2023`·`STRIDE` 감사 취약점 6건(F1~F6) 조치 및 검증 결과 |
| [기술 스택 · 공식 문서 · 오픈소스 원리 추적 허브](tech-stack/README.md) | `tech_stack` | 66종 기술 5개 영역([백엔드·데이터](tech-stack/01-backend-and-data.md), [프론트엔드](tech-stack/02-frontend.md), [인프라·CD](tech-stack/03-infra-and-cd.md), [CI·보안·품질](tech-stack/04-ci-security-and-quality.md), [관측성](tech-stack/05-observability.md)) `Why · Where · How · Limit` 4축 및 정본 [`catalog.json`](tech-stack/catalog.json) |

---

## 2. 기계 실측 · 운영 · 사건 기록

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [표준 기계 실측 검증 리포트 (`docsync v2`)](docsync/VERIFICATION.md) | `verification` | 원시 산출물 재파싱 기반 단일 사실 원장([`facts.v1.json`](docsync/facts.v1.json))·증거 매니페스트([`evidence.v1.json`](docsync/evidence.v1.json)) |
| [기계 실측 리포트 허브 (`reports/README.md`)](reports/README.md) · [상세 검증 리포트](reports/VERIFICATION_REPORT.md) | - | 백엔드 9계층·프론트엔드·인프라·보안 원시 산출물 `SHA-256` 무결성 대조 및 [3대 장애 실측 결과 (`latest.json`)](reports/outage-drills/latest.json) |
| [동시성 및 3자 대사 실측 리포트](reports/CONCURRENCY_AND_RECONCILIATION_REPORT.md) | - | `baseline.json` 대비 `after.json` 트레이드오프 4축 비교 및 워밍업 `2`회·교차 `5`회 `C1` 정액(`57ms`) 대 누진(`110ms`) 대조 |
| [4대 영역 카오스 엔지니어링 실측 리포트 (`chaos-engineering/`)](reports/chaos-engineering/CHAOS_REPORT.md) | - | `Chaos Toolkit` 실험 명세 기반 4대 영역 20종 장애 주입·정상 상태 가설 검증·롤백·결함 조치 리포트([`latest.json`](reports/chaos-engineering/latest.json) `SHA-256` 봉인, 주간 통합 메일 리포트 포함) |
| [주간 LLM 적대적 카오스 분석 리포트 (`adversarial-llm/`)](reports/chaos-engineering/adversarial-llm/ADVERSARIAL_REPORT.md) | - | 6대 공격자·SQL 감사 페르소나 기반 '이 시스템이 고장나는 순간' 실코드 근거 검증(`GROUNDED`/`UNGROUNDED_CLAIM`)·SHA-256 봉인 리포트([`latest.json`](reports/chaos-engineering/adversarial-llm/latest.json)) |
| [P6Spy SQL 쿼리 · 4대 이상 징후 실측 리포트 (`sql-telemetry/`)](reports/sql-telemetry/SQL_QUERY_REPORT.md) | - | 단일 `P6DataSource`(JPA CUD + jOOQ 조회 + RLS 배관) 바인딩 파라미터 비노출 SQL 실행 분포·테이블 접근·4대 이상 징후 SHA-256 봉인 리포트([`latest.json`](reports/sql-telemetry/latest.json)) |
| [주간 운영 리포트 허브 (`ops-reports/README.md`)](ops-reports/README.md) · [주간 서비스 운영 리포트](ops-reports/OPS_REPORT.md) | `ops_report` | 라이브 가용성, `TLS` 인증서 만료, 보안 헤더, 서울 리전 단가, 공급망, 주간 활동 및 30일 `SLI/SLO` 오류 예산 원시 JSON 검증 |
| [표준 비난 없는 사후 회고 절차서 (`postmortems/`)](postmortems/PROCEDURE.md) | - | 서비스 복구 최우선·증거 기반 6단계 사후 회고 절차 및 [사건별 수행서 색인](postmortems/README.md)(첫 수행서: [Issue #94](postmortems/2026-12-27-issue-94-terraform-drift-and-gfe-healthz-probe.md)) |
| [최신 주간 GitHub Copilot 코드 리뷰](reviews/LATEST.md) | `weekly_review` | 주간 증분 코드 리뷰 누적 인덱스 및 안내([`reviews/README.md`](reviews/README.md)) |
| [구 포맷 리포트 보존 아카이브 (`.legacy`)](.legacy/README.md) | - | `docsync` 도입 이전 구 포맷 문서 읽기 전용 보존 아카이브 |

---

## 3. 프로젝트 표준 · 계약 · 규제 · 로드맵 참고 문서 (`reference/`)

일반 기능 커밋마다 매번 수정하지 않고, 계약·SLO·법령 기준·장기 전략 단계가 바뀔 때 갱신하는 프로젝트 직접 집필 참고 문서다.

> 폴더 색인 및 경계 규약: [`reference/README.md`](reference/README.md)

| 문서 | 다루는 범위 |
| :--- | :--- |
| [서비스 수준 계약(SLA)·목표(SLO) 및 용량 한계 명세서](reference/SLA_SLO_CONTRACT.md) | `ISO/IEC 20000-1`·`ISO/IEC 25010`·Google SRE·리틀의 법칙·직렬 가용성 상한 기반 Tier 0/1/2 용량 한계, SLI/SLO/SLA 매트릭스, 크레딧 보상 표 |
| [사이트 신뢰성 공학(SRE) 운영 기준 명세서](reference/SRE_OPERATIONS_STANDARD.md) | Google SRE·Cloud Architecture Framework·DORA 기반 4대 황금 신호·`99.5%` SLO·오류 예산·보존 주기·PITR 훈련·토큰 버킷 속도 제한·상용 전환 기준 |
| [SaaS B2B 납품 계약·보안·개인정보보호·KISA 규제 준수 명세서](reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | 개인정보 보호법·안전성 확보조치 기준(제2026-9호)·클라우드컴퓨팅법·KISA 개발보안/암호/제로트러스트/ISMS-P/CSAP·상법/세법 1:1 추적표 |
| [전 계층 시스템 아키텍처 전략 로드맵](reference/SYSTEM_STRATEGIES_ROADMAP.md) | `L1~L6` 횡단 15대 시스템 전략 현황(Cycle 1~6, PR `#106`~`#108`, 7단계 반영) 및 추후 백로그 |
| [카오스 엔지니어링 개념 · 산업 사례 · 도구 생태계 참고 가이드](reference/CHAOS_ENGINEERING_CONCEPTS_CASES_AND_TOOLS.md) | `Principles of Chaos Engineering` 본래 개념, 결함 주입 회귀 테스트와의 구분, 6대 산업 사례(Amazon GameDay·Netflix FIT/ChAP·Google DiRT·Shopify Toxiproxy·Jepsen·EU DORA), 6계층 10종 도구 비교 및 Settlebook 서버리스 경계 |

---

## 4. 외부 1차 원문 허브 (`references/`)

| 문서 | 역할 (`docsync`) | 다루는 범위 |
| :--- | :---: | :--- |
| [통합 레퍼런스 허브 (`references/README.md`)](../references/README.md) | `references` | 도서·논문·법령 선별 목록(`books/`), 외부 공식 문서·표준·법령·KISA 가이드라인 209건 스냅샷(`references/docs/`), 오픈소스 미러 35종(`references/oss/`) 및 동기화 도구 |
