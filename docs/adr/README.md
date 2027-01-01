---
title: Settlebook 아키텍처 결정 기록(ADR) 전체 색인
description: 'Settlebook의 핵심 아키텍처·데이터베이스·HTTP/REST·3자 대사·모듈 경계·복잡도·캐싱·DDD/React·용량 계층·보안·반증·롤백·문서 동기화·장애 버퍼·제로트러스트·정형/카오스·런타임 수렴·SSOT 피트니스 결정 기록(ADR 0001~0018) 단일 색인'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# Architecture Decision Records (아키텍처 결정 기록, `docs/adr/`)

<!-- [왜] 18건의 아키텍처 결정 기록이 개별 파일로만 존재하면 전체 설계 진화 순서와 영역별 결정 근거를 한눈에 찾기 어렵다. -->
<!-- [동작] ADR-0001부터 ADR-0018까지의 상태, 영역, 핵심 결정, 기계적 검증 게이트를 단일 표로 색인하고 신규 ADR 작성 기준(Why·How·Verify·Limit)을 고정한다. -->
<!-- [확인] ~/githubs/bin/docsync check --strict . 및 scripts/build_site.py --check --strict --json으로 링크와 수량(adr_files=18) 정합성을 확인한다. -->
<!-- [한계] 각 ADR의 세부 구현과 수치는 연결된 테스트·명세(docs/specs/)가 단일 정본이다. -->

> 상위 색인: [`docs/README.md`](../README.md) · 코드 연동 명세: [`docs/specs/README.md`](../specs/README.md)

## 1. 결정 기록 목록 (`0001` ~ `0018`)

| 번호 | 문서 | 영역 | 상태 | 핵심 결정 요약 |
| :---: | :--- | :--- | :---: | :--- |
| `0001` | [핵심 아키텍처 및 기술 스택 결정](0001-architecture-and-tech-stack.md) | 아키텍처 | 채택 | `Java 25`, `Spring Boot 4.2`, 순수 함수형 정산 코어, `DDD + JPA + jOOQ` 3계층 경계, 9계층 테스트 피라미드 |
| `0002` | [PostgreSQL 파티셔닝·복합 인덱스·키셋 실측](0002-postgresql-partitioning-and-keyset-benchmark.md) | 데이터베이스 | 채택 | 24만 행 대칭 `LOGGED` 5단계 단일 변인 소거(`3`워밍업+`15`반복)로 복합 인덱스·키셋·월별 `RANGE` 파티션 프루닝 실측 |
| `0003` | [HTTP/1.1·HTTP/2·HTTP/3 RFC 및 REST API 설계](0003-http-rfc-and-rest-api-design.md) | HTTP · API | 채택 | `RFC 9110~9114`·`9000`·`9457`·`8288` 매핑, `POST` 비안전/비멱등 분류 및 앱 계층 `Idempotency-Key` 계약 |
| `0004` | [2계층 외부 정본 3자 대사 아키텍처](0004-two-tier-external-ground-truth-reconciliation.md) | 정산 · 대사 | 채택 | 내부 1계층 + D+1 외부 정본 2계층 차집합 대사, `Read-Before-Retry`, 회계 기간 마감 이중 승인 잠금 |
| `0005` | [모듈러 모놀리스 4컨텍스트 및 실험 경계](0005-modular-monolith-and-experimentation-boundaries.md) | 모듈 경계 | 채택 | 정산 코어·인증/테넌트·성장/A/B·보안 감사 4바운디드 컨텍스트 격리 및 순수 커널 이벤트 통신 |
| `0006` | [코드 복잡도·인지 부하 상한 기준 및 정적 게이트](0006-code-complexity-and-cognitive-load-standards.md) | 코드 품질 | 채택 | Checkstyle(`CC<=7`) 및 ESLint(`TS<=7`/`TSX<=8`) 1차 학술 근거와 빌드 시점 영구 차단 게이트 |
| `0007` | [전 계층 6계층 캐싱 전략·Key-Only 풀링·1초 Fail-Fast](0007-end-to-end-caching-strategy.md) | 캐싱 · 성능 | 채택 | 금융 `no-store` · `ArchUnit #44/#45` · L4a Caffeine + L4b Valkey Key-Only 풀링 · `1,000 ms` 읽기 Fail-Fast |
| `0008` | [백엔드 DDD-1 4계층 및 프론트엔드 Bulletproof React F1 구조](0008-ddd-and-bulletproof-react-structure.md) | 패키지 구조 | 채택 | 전 모듈 균일 `api/application/domain/infra` (`ArchUnit #46~54`, 시뮬레이터 8규칙) · 프론트엔드 15피처 19규칙 |
| `0009` | [Terraform 3단계 용량 사다리·비용 기반 양방향 스케일링·단일 권위 캐시](0009-terraform-capacity-tiers-and-single-tier-cache-authority.md) | 인프라 · 용량 | 채택 | `Tier 0/1/2` 단일 변수 전환, 단일 권위 캐시(Caffeine vs Valkey 8 단독), `6432` 풀링/`5432` Flyway 분리, `$10` 가드 |
| `0010` | [실시간 JWT 세션 회수·오프보딩 즉시 퇴출·프론트엔드 Fail-Closed 프록시](0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md) | 보안 · 인증 | 채택 | `sid`/`pwd_ver` 0ms 회수, `PathContainer` 경로 정규화, 원자 MFA 소진, `/sim/*` 자격 증명 제거 및 Fail-Closed |
| `0011` | [9계층·고급 반증 검증 체계 및 집합론적 1원 오차 불허 모델](0011-nine-layer-falsification-and-set-theoretic-zero-one-krw-model.md) | 검증 · 정합성 | 채택 | `jqwik`·`fast-check`·`PITest >= 90%`·`ActionChain`·차분/증분 및 `MATCHED ⇔ P = L`·누적 정수 안분 증명 |
| `0012` | [Terraform 서명 Git 태그(`infra-prod-*`) 격리 Worktree 롤백·`/health` 프로브](0012-terraform-signed-git-tag-rollback-and-safety-gate.md) | 인프라 · 복구 | 채택 | 읽기 전용 WIF 유지, 서명 기준점 태그 + 3단계 파괴적 변경 안전성 게이트, GFE `/healthz` 회피 `/health` 전환 |
| `0013` | [GitHub Pages 교안·코드 엄격 동기화 CI 게이트 및 `docs/` 분리 규약](0013-strict-github-pages-sync-and-living-reference-doc-separation.md) | 문서 · CI | 채택 | `build_site.py --check --strict`, `index.html` 34종 자동 동기화, `docs/specs`·`docs/reference`·`references` 3중 분리 |
| `0014` | [Google Cloud Pub/Sub 원시 웹훅 내구 버퍼(A안) 및 3대 장애 훈련](0014-pubsub-raw-webhook-durable-buffer-and-outage-drills.md) | 회복성 · 수집 | 채택 | 엣지 원문 바이트 Pub/Sub 선적재(`$0.00/월`, 7일 보존, 5회 DLT) 및 Valkey·DB·WAS 강제 종료 0건 유실 실측 |
| `0015` | [제로트러스트 SAST · OWASP 적대적 보안 스위트 및 이중 키 무중단 회전](0015-zero-trust-sast-owasp-adversarial-suite-and-dual-key-rotation.md) | 보안 · 감사 | 채택 | `CodeQL`, `OWASP Top 10` 적대적 스위트, Pub/Sub `google_oidc` 기본 차단, `LogSanitizer`(CWE-117), 이중 `HMAC` 회전 |
| `0016` | [정형 검증(`Z3`·`TLA+`) 및 4대 영역 카오스 엔지니어링 · 주간 LLM 적대적 분석](0016-formal-verification-and-four-domain-chaos-engineering.md) | 정형 · 카오스 | 채택 | `Z3` 10불변식·`TLA+` 2프로토콜 전수 탐색, `Chaos Toolkit` 4대 영역 20시나리오, 주간 다중 LLM 적대적 카오스·환각 격리 |
| `0017` | [런타임 동시성 수렴 · 무중단 온라인 인덱스 및 계약/예산 게이트](0017-runtime-concurrency-convergence-online-index-and-contract-budget-gates.md) | 동시성 · 성능 | 채택 | 전역 잠금 순서(AB-BA 교착 차단), 역순 `ORDER_CANCELLED` 수렴, `V23` `CONCURRENTLY`·`EXPLAIN` 게이트, OpenAPI 호환·번들/CWV 예산 |
| `0018` | [코드 단일 정본(SSOT) 동반 갱신 · 피트니스 역방향 커버리지 · P6Spy SQL 관측 및 주간 통합 메일](0018-code-as-ssot-cochange-fitness-reverse-coverage-and-weekly-digest.md) | 거버넌스 · 관측 | 채택 | PR 동반 갱신·중복 차단, 유즈케이스/피트니스 100% 역방향 커버리지, 바인딩 비노출 `P6Spy` SQL 리포팅·LLM SQL 감사, 주간 단일 파일 메일 |

## 2. 신규 ADR 작성 규약

- 파일명은 `NNNN-kebab-case-summary.md` (4자리 순번)를 따른다.
- 모든 ADR은 `source-header` YAML 머리말과 `[왜] [동작] [확인] [한계]` 4절 주석, 그리고 본문의 `Why · How · Verify · Limit` 4단 구조를 필수 포함한다.
- 추가 직후 본 색인과 [`docs/README.md`](../README.md), `make site`를 함께 갱신한다.
