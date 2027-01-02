---
title: 'ADR-0017: 런타임 동시성·역순 수렴·V23 무중단 인덱스·OpenAPI/번들/Web Vitals 회귀 게이트'
description: '전략 02/03/04/13/14/15 구현 결정: 전역 단방향 잠금 순서, V23 온라인 CONCURRENTLY 인덱스 분리 및 EXPLAIN ANALYZE 회귀 게이트, 역순 취소 수렴, OpenAPI 파괴 변경 및 프론트엔드 번들·Web Vitals 예산 차단'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# ADR-0017: 런타임 동시성·역순 수렴·V23 무중단 인덱스·OpenAPI/번들/Web Vitals 회귀 게이트

<!-- [왜] ADR-0011에서 한계로 남긴 SQL EXPLAIN ANALYZE 회귀 게이트 부재와 Flyway 트랜잭션 내 CONCURRENTLY 자기 교착, 역순 웹훅·지문 변조·로그 주입·프록시 리다이렉트·API 하위 호환성·프론트엔드 번들 비대화 문제를 시스템 전략 02/03/04/13/14/15의 기계적 불변식으로 고정해야 한다. -->
<!-- [동작] 전역 자문 락 순서, V23 무중단 온라인 인덱스 사전 생성기 + lock_timeout 3s Flyway 가드 + EXPLAIN ANALYZE 무순차 스캔 테스트, 역순 ORDER_CANCELLED 수렴, LogSanitizer/OIDC Fail-Closed/256 KiB 스트리밍 상한, OpenAPI 18규칙 호환성 게이트, Recharts 동적 분할 및 번들·Web Vitals 예산을 CI에 고정한다. -->
<!-- [확인] Strategy020304SecurityConcurrencyRegressionIntegrationTest, ExplainAnalyzeQueryPlanRegressionIntegrationTest, check_openapi_compat.py, check_frontend_bundle_budget.py, web-vitals-budget.spec.ts로 매 PR마다 검증한다. -->
<!-- [한계] V23 온라인 인덱스는 배포 전 apply_v23_indexes_online.py 실행을 전제로 하며, 실행 계획 테스트는 Testcontainers PostgreSQL 18(1,500+행) 기준으로 수천만 행 콜드 디스크 특성은 별도 실측이 필요하다. -->

- **상태**: 채택 (Accepted)
- **결정 일자**: `2027-01-01`
- **관련 문서**: [`docs/specs/CONCURRENCY_AND_LOCKING_STRATEGY.md`](../specs/CONCURRENCY_AND_LOCKING_STRATEGY.md) · [`docs/specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md`](../specs/IDEMPOTENCY_AND_EVENT_CONVERGENCE_STRATEGY.md) · [`docs/specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md`](../specs/OVERLOAD_AND_RESILIENCE_STRATEGY.md) · [`docs/reference/SYSTEM_STRATEGIES_ROADMAP.md`](../reference/SYSTEM_STRATEGIES_ROADMAP.md)

## 1. 왜 필요한가 (Why · 문제와 배경)

- 재암호화와 테넌트 오프보딩이 동시 실행될 때 잠금 순서 불일치로 PostgreSQL 교착(`SQLSTATE 40P01`)이 발생할 수 있었고, `CREATE INDEX CONCURRENTLY`를 Flyway 마이그레이션 안에서 직접 실행하면 Flyway의 자문 락 트랜잭션 스냅샷과 자기 교착(self-deadlock)이 발생했다.
- 또한 웹훅 역순 도착(`ORDER_CANCELLED` 선도착), `256 KiB` 초과 청크 스트리밍 DoS, Next.js 16 standalone 프록시의 상대 `Location` 500 오류 및 `X-Forwarded-Host` 오픈 리다이렉트(CWE-601), OpenAPI 3.1 하위 호환성 파괴, Recharts 초기 번들 비대화를 사람이 매 PR마다 눈으로 검증하기는 불가능했다.

## 2. 어떻게 동작하는가 (How · 원리와 입출력)

1. **전역 단방향 잠금 계층(전략 02) 및 V23 무중단 인덱스 분리(전략 15)**: `tenant-offboard -> admin-users -> users -> tenant_webhook_secrets` 단방향 잠금 순서를 강제하고, [`scripts/infra/apply_v23_indexes_online.py`](../../scripts/infra/apply_v23_indexes_online.py)가 비파티션 `CONCURRENTLY` 및 파티션 `ON ONLY`/자식 `CONCURRENTLY`/`ATTACH PARTITION`으로 무잠금 사전 생성을 수행한다. [`V23__query_plan_and_fk_indexes.sql`](../../backend/settlebook-api/src/main/resources/db/migration/V23__query_plan_and_fk_indexes.sql)은 `SET LOCAL lock_timeout = '3s'`와 `to_regclass(...) IS NULL` 무잠금 멱등 보호를 유지하며, [`ExplainAnalyzeQueryPlanRegressionIntegrationTest.java`](../../backend/settlebook-api/src/test/java/com/settlebook/api/verification/ExplainAnalyzeQueryPlanRegressionIntegrationTest.java)가 핵심 4쿼리 `Seq Scan 0건`을 CI에서 강제한다.
2. **역순 이벤트 수렴·지문 검증(전략 03) 및 과부하·보안 격리(전략 04)**: 선도착 `ORDER_CANCELLED`를 `RETRYABLE_TRANSIENT`로 처리해 Pub/Sub 재시도 수렴을 보장하고, `OrderCoreFingerprint` 불일치는 `409`로 차단하되 소급 쿠폰 규칙은 허용하며, 부분 환불은 `±1일` 교차 자정 멱등(`>1일` `409`)을 강제한다. `LogSanitizer`(CWE-117), gRPC 실시간 세션 회수, `google_oidc` 빈 audience Fail-Closed `401`, 상용 벤치마크 `403`, 엣지 스트리밍 `256 KiB` 상한, `request.url` 오리진 기반 `NextResponse.redirect`를 고정한다.
3. **OpenAPI 3.1 파괴 변경 차단(전략 13)**: [`scripts/ci/check_openapi_compat.py`](../../scripts/ci/check_openapi_compat.py)가 18개 공변·반공변 규칙으로 PR `base` 대비 미승인 파괴 변경을 차단한다(명시 예외는 [`contracts/openapi/breaking-allowlist.json`](../../contracts/openapi/breaking-allowlist.json)).
4. **프론트엔드 번들·Core Web Vitals 예산(전략 14)**: Recharts를 `next/dynamic`(`ssr: false`)으로 지연 분할하고, [`scripts/ci/check_frontend_bundle_budget.py`](../../scripts/ci/check_frontend_bundle_budget.py)(공용 `<= 160 KiB`, 라우트 `<= 210 KiB`, CSS `<= 50 KiB`, 단일 청크 `<= 150 KiB`, `/`·`/login` 초기 `recharts` 금지)와 [`web-vitals-budget.spec.ts`](../../frontend/e2e/web-vitals-budget.spec.ts)(`CLS <= 0.1`, `LCP <= 4,000 ms`)를 CI에서 강제한다.

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- `Strategy020304SecurityConcurrencyRegressionIntegrationTest`, `ExplainAnalyzeQueryPlanRegressionIntegrationTest` 통과.
- `python3 scripts/ci/check_openapi_compat.py --base-ref origin/main` 파괴 변경 `0건`.
- `python3 scripts/ci/check_frontend_bundle_budget.py --next-dir frontend/.next` 및 Playwright `e2e/web-vitals-budget.spec.ts` 통과.

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- 대규모 상용 배포 시 `apply_v23_indexes_online.py` 사전 실행 단계를 배포 체크리스트에서 생략하면 `V23` SQL이 `lock_timeout = '3s'` 한도 내에서 안전 실패하거나 짧은 잠금이 발생할 수 있다.
- Playwright Core Web Vitals 측정은 CI 모의 백엔드 기반 standalone 환경이므로 실제 사용자 지역 네트워크(RUM) 지연 분포는 별도 텔레메트리로 관측한다.
