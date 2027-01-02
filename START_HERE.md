---
title: Settlebook START HERE — 업무 유형별 착수·구현·검증·완료 안내서
description: '기능 추가, 데이터베이스 마이그레이션, 정산 규칙 변경, 보안·프록시 수정, 인프라·워크플로 변경, 장애·카오스 대응을 시작부터 Pull Request 병합·배포까지 빠짐없이 완결하는 업무별 플레이북'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# START HERE — 업무 유형별 착수 · 구현 · 검증 · 완료 안내서

<!-- [왜] 처음 저장소를 접한 개발자나 에이전트가 기능을 추가하거나 스키마·보안·인프라를 수정할 때 어떤 파일을 먼저 읽고, 어떤 문서·계약을 동반 갱신하며, 어떤 게이트를 통과해야 완료되는지 한 페이지에서 즉시 따라할 수 있어야 한다. -->
<!-- [동작] 공통 착수 절차 4단계, 6대 업무 유형별 단계별 체크리스트(필독 문서·수정 대상·동반 갱신 SSOT·필수 검증 명령), 그리고 PR 제출·배포 완료 기준을 단일 안내서로 제공한다. -->
<!-- [확인] python3 scripts/docs/code_doc_impact_guard.py --check-refs 및 ~/githubs/bin/source-header lint --strict .로 모든 링크와 헤더 정합성을 검증한다. -->
<!-- [한계] 각 기술의 상세 원리는 docs/tech-stack/README.md, 개별 피트니스 함수 임계치는 docs/specs/fitness-functions/README.md, 장애 복구 상세 절차는 docs/runbooks/incident-response.md를 단일 정본으로 참조한다. -->

> 저장소 대문: [`README.md`](README.md) · 전체 문서 색인: [`docs/README.md`](docs/README.md) · 12개 수직 슬라이스 온보딩: [`docs/specs/slices/README.md`](docs/specs/slices/README.md) · 피트니스 함수 전체 근거: [`docs/specs/fitness-functions/README.md`](docs/specs/fitness-functions/README.md) · 공개 웹 허브: [GitHub Pages](https://coralstay.github.io/settlebook/)

---

## 0. 모든 작업의 공통 착수 절차 (최초 1회 + 매 작업 시작)

1. **로컬 보호 훅 연결 (클론 직후 1회)**:
   ```bash
   make hooks
   ```
   - `.githooks/pre-commit` (`source-header --strict`)과 `.githooks/pre-push` (SSH 전용·`main` 직접 푸시 차단·금지 파일 차단·`gitleaks`)를 연결한다.
2. **최신 `origin/main`에서 작업 브랜치 생성**:
   ```bash
   git fetch origin main
   git checkout -b feat/<작업-요약> origin/main
   ```
   - `main` 직접 푸시는 규칙셋과 훅이 전면 차단한다. 모든 변경은 서명 커밋(`-S`) + Pull Request (풀 리퀘스트) + 필수 Continuous Integration (지속적 통합) 검사 전원 통과 후 병합한다.
3. **변경 전 영향 문서 사전 조회**:
   - 작업할 영역에 해당하는 [수직 슬라이스 문서 (`docs/specs/slices/README.md`)](docs/specs/slices/README.md)를 먼저 확인하고, 수정 후 `python3 scripts/docs/code_doc_impact_guard.py --suggest --base-ref origin/main`으로 동반 갱신 문서를 조회한다.
4. **코드·주석 공통 규약**:
   - 모든 신규·수정 소스 및 문서 파일은 `source-header` YAML 머리말과 `[왜] [동작] [확인] [한계]` 4절을 포함한다.
   - 백엔드: `Checkstyle` 순환 복잡도 `<= 7`, `ArchUnit` 62규칙(API 54 + 시뮬레이터 8) 준수.
   - 프론트엔드: `ESLint --max-warnings 0` (`TS <= 7`, `TSX <= 8`), 컴포넌트/모듈 `<= 300줄`, `app/**/page.tsx <= 100줄`, Bulletproof React F1 배럴(`index.ts`) 경계 준수.
   - `*.bak` 확장자 파일은 과거 격리 백업이므로 읽거나 커밋하지 않는다.

---

## 1. 업무 유형별 착수 → 구현 → 검증 → 완료 체크리스트

### 1-1. 신규 기능 · API 엔드포인트 · 프론트엔드 화면 추가

| 단계 | 수행 항목 | 참조 파일 / 명령 |
| :---: | :--- | :--- |
| **1. 설계·선행 확인** | 도메인 경계(4바운디드 컨텍스트)·DDD-1 4계층(`api/application/domain/infra`) 확인 | [`docs/adr/0005`](docs/adr/0005-modular-monolith-and-experimentation-boundaries.md), [`docs/adr/0008`](docs/adr/0008-ddd-and-bulletproof-react-structure.md) |
| **2. 백엔드 구현** | 쓰기는 JPA `@Version`, 집계·조회는 jOOQ 어댑터, 모든 보호 컨트롤러에 `@PreAuthorize` 명시, 순수 금융 코어에는 `float/double`·프레임워크 의존 0개 | [`ArchitectureBoundaryTest.java`](backend/settlebook-api/src/test/java/com/settlebook/api/ArchitectureBoundaryTest.java) |
| **3. OpenAPI 3.1 계약 동기화** | 라이브 스냅샷 생성 → 계약 갱신 → 하위 호환성 18규칙 확인 → 1:1 DTO 매핑 등록 | `./backend/gradlew -p backend :settlebook-api:test --tests '*OpenApiContractSnapshotTest'` → `python3 scripts/ci/update_openapi_contract.py` → `python3 scripts/ci/check_openapi_compat.py --base-ref origin/main` |
| **4. 프론트엔드 구현** | `frontend/src/features/<domain>/{components,hooks,model,index.ts}` 배치, `@/api/client` 경유, `builders.contract.test.ts` 픽스처 추가, 신규 라우트 시 DP 상태 그래프(`dp-state-graph.ts`) 반영 | `npm --prefix frontend run verify` → `python3 scripts/ci/check_frontend_bundle_budget.py --next-dir frontend/.next` → `npm --prefix frontend run test:e2e` |
| **5. 동반 문서·역방향 SSOT 갱신** | 신규 API 경로·화면 라우트를 `docs/specs/use-cases/catalog.json`에 등록 후 생성, 신규 기술 의존성 추가 시 `docs/tech-stack/catalog.json` 갱신 | `python3 scripts/docs/sync_use_cases.py --write` · `python3 scripts/docs/generate_tech_stack_docs.py --write` · `make site` |

### 1-2. 데이터베이스 스키마 · 인덱스 마이그레이션 추가 (`Flyway`)

| 단계 | 수행 항목 | 참조 파일 / 명령 |
| :---: | :--- | :--- |
| **1. 무파괴 원칙 확인** | `DROP TABLE`/`DROP COLUMN`/`TRUNCATE` 금지(`S05` Expand-and-Contract), 모든 운영 테이블 `LOGGED` 유지(WAL 활성화), 테넌트 테이블 `ENABLE/FORCE ROW LEVEL SECURITY` 적용 | [`docs/specs/CONCURRENCY_AND_LOCKING_STRATEGY.md`](docs/specs/CONCURRENCY_AND_LOCKING_STRATEGY.md), [`docs/specs/DEPLOYMENT_STRATEGY.md`](docs/specs/DEPLOYMENT_STRATEGY.md) |
| **2. 마이그레이션 작성** | `backend/settlebook-api/src/main/resources/db/migration/V<N>__<desc>.sql` 작성. 대형 운영 테이블 인덱스는 Flyway 트랜잭션 내 `CONCURRENTLY` 자기 교착을 피하기 위해 사전 온라인 스크립트(`apply_*_online.py`)와 `SET LOCAL lock_timeout = '3s'` + `to_regclass(...) IS NULL` 가드로 분리 | [`V23__query_plan_and_fk_indexes.sql`](backend/settlebook-api/src/main/resources/db/migration/V23__query_plan_and_fk_indexes.sql), [`scripts/infra/apply_v23_indexes_online.py`](scripts/infra/apply_v23_indexes_online.py) |
| **3. 쿼리 플랜·파티션 검증** | jOOQ 코드 생성 반영 및 `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` 핵심 쿼리 `Seq Scan 0건` 확인 | `./backend/gradlew -p backend :settlebook-api:test --tests '*ExplainAnalyzeQueryPlanRegressionIntegrationTest*'` |
| **4. 역방향 매핑·SQL 가드** | 신규 테이블을 `docs/specs/use-cases/catalog.json`에 등록하고 `make sql-guard` 통과 확인 | `make sql-guard && python3 scripts/docs/sync_use_cases.py --write && make site` |

### 1-3. 정산 · 복식부기 · 부분 환불 · 3자 대사 규칙 변경

| 단계 | 수행 항목 | 참조 파일 / 명령 |
| :---: | :--- | :--- |
| **1. 1원 오차 불허 증명 확인** | 정수 원화(`MoneyKrw`)·`sum(DEBIT) == sum(CREDIT)`·누적 정수 안분·키 차집합 대사(`MATCHED ⇔ P = L`) 불변식 확인 | [`docs/specs/ZERO_ONE_KRW_PROOF.md`](docs/specs/ZERO_ONE_KRW_PROOF.md), [`docs/adr/0004`](docs/adr/0004-two-tier-external-ground-truth-reconciliation.md) |
| **2. 반증·정형 테스트 실행** | 속성(`jqwik`·`QuickTheories`), 상태 머신(`ActionChain`), 메타모픽, 독립 차분 오라클, 15단계 증분 패리티, 변이 사멸률 `>= 90%`, `Z3` 전량 통과 | `./backend/gradlew -p backend :settlebook-api:test --tests '*.verification.*' :settlebook-api:pitest` |
| **3. 정형 명세 동기화** | 규칙 범위·경계 조건이 바뀌었으면 `scripts/verification/verify_formal_invariants_z3.py`를 동반 갱신 | `python3 scripts/verification/verify_formal_invariants_z3.py --check` |

### 1-4. 보안 · 인증 · 권한 · 웹훅 · 프록시 변경

| 단계 | 수행 항목 | 참조 파일 / 명령 |
| :---: | :--- | :--- |
| **1. 권한·잠금 경계 확인** | `SecurityConfig`·`@PreAuthorize`·전역 자문 락 순서(`tenant-offboard -> admin-users -> users -> tenant_webhook_secrets`)·Nonce CSP·`runtime-proxy.ts` Fail-Closed 경계 확인 | [`docs/adr/0010`](docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md), [`docs/adr/0015`](docs/adr/0015-zero-trust-sast-owasp-adversarial-suite-and-dual-key-rotation.md) |
| **2. 적대적 보안·Z3 RBAC 검증** | OWASP Top 10 스위트, 실시간 JWT 회수, Z3 RBAC 6정리, Playwright 보안 헤더·`/login` 격리 테스트 실행 | `./backend/gradlew -p backend :settlebook-api:test --tests '*OwaspTop10*' --tests '*Strategy020304*'` · `python3 scripts/verification/verify_formal_invariants_z3.py --check` |
| **3. 문서·감사 기록 동기화** | [`docs/security/owasp-audit-report.md`](docs/security/owasp-audit-report.md)와 해당 전략 명세 동반 갱신 | `python3 scripts/docs/code_doc_impact_guard.py --check-refs --check-pr-impact --base-ref origin/main` |

### 1-5. 인프라(`Terraform` · `Helm`) · GitHub Actions 워크플로 · 비용 정책 변경

| 단계 | 수행 항목 | 참조 파일 / 명령 |
| :---: | :--- | :--- |
| **1. 비용·보안 제약 확인** | Tier 0 월 실부담 `$10` 상한(`min_instance_count=0`, `db-f1-micro`, 유료 부가 자원 조건부 비활성), 액션 40자 커밋 SHA 단일 고정, `ubuntu-24.04` 고정, 권한 분리(`issues: write`와 `id-token: write` 분리) | [`docs/adr/0009`](docs/adr/0009-terraform-capacity-tiers-and-single-tier-cache-authority.md), [`docs/adr/0012`](docs/adr/0012-terraform-signed-git-tag-rollback-and-safety-gate.md) |
| **2. 정적·모의 검증** | Terraform 포맷·검증·16모의 테스트·TFLint·비용 가드·Helm 린트·`actionlint`·파이프라인 계약 테스트 통과 | `make gcp-validate && make verify-cost && actionlint .github/workflows/*.yml && python3 -m unittest scripts/reports/test_pipeline_and_reports.py -v` |
| **3. 역방향 카탈로그 등록** | 신규 워크플로·검증 스크립트·Terraform 프로바이더를 `use-cases/catalog.json`, `fitness-functions/catalog.json`, `tech-stack/catalog.json`에 등록 후 재생성 | `python3 scripts/docs/sync_use_cases.py --write && python3 scripts/docs/sync_fitness_functions.py --write && python3 scripts/docs/generate_tech_stack_docs.py --write && make site` |

### 1-6. 장애 대응 · 카오스 엔지니어링 · 적대적 LLM 가설 조치

| 단계 | 수행 항목 | 참조 파일 / 명령 |
| :---: | :--- | :--- |
| **1. 실패 로그 선아카이브·복구 우선** | CI 실패 시 즉시 `~/.local/bin/ci-log-archive --repo coralstay/settlebook --run <id>` 실행, 운영 장애 시 [`docs/runbooks/incident-response.md`](docs/runbooks/incident-response.md) 절차로 10초 롤백(`make rollout-rollback`) 선행 | [`docs/runbooks/incident-response.md`](docs/runbooks/incident-response.md), [`docs/postmortems/PROCEDURE.md`](docs/postmortems/PROCEDURE.md) |
| **2. 실패 재현 테스트 선작성** | `chaos-adversarial` 이슈 또는 카오스 실패 시나리오를 재현하는 회귀 테스트를 먼저 추가해 실패 확인 후 수정 | [`docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md`](docs/specs/DR_AND_CHAOS_ENGINEERING_STRATEGY.md) |
| **3. 카오스·피트니스 재봉인** | 20시나리오 카오스 스위트 재실행 및 신규 회귀 테스트를 피트니스 카탈로그에 등록 | `python3 scripts/verification/run_chaos_suite.py --check && python3 scripts/verification/run_chaos_suite.py --mode fast --environment ci-ephemeral && python3 scripts/docs/sync_fitness_functions.py --check --strict` |

---

## 2. PR 제출 전 최종 완료 게이트 (Definition of Done)

Pull Request를 열기 전에 아래 명령이 모두 종료 코드 `0`으로 통과해야 한다.

```bash
# 1) 문서 · SSOT · 피트니스 · 중복 · 사이트 정합성 전수 검사
python3 scripts/docs/sync_use_cases.py --check --strict
python3 scripts/docs/sync_fitness_functions.py --check --strict --json
python3 scripts/docs/code_doc_impact_guard.py --check-refs --check-pr-impact --base-ref origin/main
python3 scripts/docs/doc_dedup_guard.py --check
python3 scripts/docs/generate_tech_stack_docs.py --check
PYTHONDONTWRITEBYTECODE=1 python3 -B scripts/docs/build_site.py --check --strict --json
~/githubs/bin/docsync check --strict .
~/githubs/bin/source-header lint --strict .

# 2) 파이프라인 · 스크립트 · 워크플로 검증
ruff check scripts/
actionlint .github/workflows/*.yml
python3 -m unittest discover -s scripts -p "test_*.py" -v

# 3) 변경 영역별 런타임 검증 (해당 영역 수정 시 필수)
./backend/gradlew -p backend check pitest         # 백엔드 수정 시
npm --prefix frontend run verify && npm --prefix frontend run test:e2e  # 프론트엔드 수정 시
make gcp-validate && make verify-cost             # 인프라 수정 시
```

### 커밋 · 병합 · 배포 마감 규칙

1. **커밋 분할 및 서명**: 커밋당 수정 파일 `3~5개` 이하로 논리 분할하고 서명(`-S`)한다.
2. **Continuous Integration (지속적 통합) 무우회**: `main` 보호 규칙셋(`bypass_actors: []`)의 모든 필수 검사가 `SUCCESS`가 되고 Copilot/사람 리뷰 스레드가 모두 해소된 뒤에만 병합한다.
3. **프로덕션 배포**: `main` 병합 후 [`deploy-cloudrun.yml`](.github/workflows/deploy-cloudrun.yml)(`deploy_env=prod`, `deploy_strategy=canary`)을 실행하고 사람 승인(`production` 환경)으로 1% 카나리를 개방한 뒤 `make deploy-status`로 정상 상태를 확인한다.
