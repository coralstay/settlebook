---
title: 09. 전체 코드베이스 의존성 역추적·복원 3단계 목표와 자가 점검
description: 'Settlebook 전체 저장소 파일을 1차 목표(백엔드 코어·영속성) -> 2차 목표(보안·프론트엔드·6계층 캐싱) -> 3차 목표(인프라·부하·비정상 경로 반증·5대 고급 검증) 순서로 역추적·복원하는 가이드와 자가 점검 42문항'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2027-01-02'
---

# 09. 전체 코드베이스 의존성 역추적·복원 3단계 목표와 자가 점검

> 전체 파일 목록을 평면 나열하는 대신, 의존성 방향에 따라 `1차 목표(백엔드 코어·영속성) -> 2차 목표(보안·프론트엔드·6계층 캐싱) -> 3차 목표(인프라·부하·자동 검증)` 3단계로 좁혀가며 원리 검증과 복원을 완료한다.

---

## 3단계 역추적·복원 로드맵

전체 파일별 경로와 계층 분류는 [00. 전체 파일 의존성 역추적 해부도](00_full_dependency_blueprint.md)에서 확인할 수 있다.

| 목표 단계 | 포함 영역 | 도달 판정 게이트 | 선행 해부 장 |
| :--- | :--- | :--- | :--- |
| **1차 목표 · 백엔드 코어·영속성** | `kernel/`, `settlement/`, `domain/`, `tenancy/`, `ingestion/`, `order/`, `outbox/`, `voucher/`, `accounting/`, `reconciliation/`, `db/migration/V1~V21`, `external-simulator` | `SettlementCalculationEngineTest`, `PartialRefundCalculatorTest`, `ArchitectureBoundaryTest`, `SettlementIntegrityRegressionTest`, `PITest >= 80%` | [01장](01_core_pure_domain_and_ddd.md) · [02장](02_persistence_jpa_jooq_and_schema.md) |
| **2차 목표 · 보안·프론트엔드·6계층 캐싱** | `security/`, `admin/`, `audit/`, `feature/`, `analytics/`, `caching/`, `experiment/`, `frontend/src/`, `frontend/e2e/` | `ComplianceHardeningIntegrationTest`, `CachingStrategyIntegrationTest`, `OpenApiContractSnapshotTest`, `npm --prefix frontend run verify`, `Playwright E2E` | [03장](03_security_compliance_ab_and_tenancy.md) · [04장](04_frontend_bulletproof_and_guardrails.md) · [05장](05_frontend_labs_ux_ab_and_seo_geo.md) · [06장](06_end_to_end_caching_and_fail_fast.md) |
| **3차 목표 · 인프라·부하·자동 검증** | `infra/terraform/`, `deploy/`, `loadtest/k6/`, `scripts/`, `.github/workflows/`, `docs/index.html` 정적 쇼케이스 | `make gcp-validate`, `make test-pricing`, `make sql-guard`, `make site-check`, `make docsync-check`, `make security` | [07장](07_loadtest_scaleout_and_terraform.md) · [08장](08_adversarial_falsification_experiments.md) |

---

## 해부 작업 4원칙

1. **가설 선행 · 반증 검증**: 동작을 추측하지 않고 `왜(Why) · 동작(How) · 확인(Verify) · 한계(Limit)` 4절 헤더와 테스트 코드를 대조해 가설을 반증한다.
2. **안쪽에서 바깥쪽으로(Inside-Out)**: 외부 의존성이 0인 `kernel/`과 `settlement/domain/`에서 시작해 영속성·보안·프론트엔드·인프라 순서로 확장해 전방 참조를 막는다.
3. **1분 피드백 루프**: 모듈 1개를 해부하거나 복원할 때마다 해당 계층의 단위·아키텍처·계약 테스트를 즉시 실행해 불변식 훼손 여부를 확인한다.
4. **적대적 파괴로 마무리**: [08장](08_adversarial_falsification_experiments.md)의 10대 파괴 시나리오를 직접 깨뜨려 방어 코드와 테스트가 실제 결함을 잡는지 확인한다.

---

## 영역별 자가 점검 42문항

### A. 도메인 · 영속성 · 동시성 (1~6)

1. `PartialRefundCalculator`가 건별 독립 반올림 대신 누적 비례 차감(Cumulative Proration)을 써야 하는 이유는 무엇이며, `10,000원`을 3회 분할 환불할 때 마지막 환불액이 왜 `3,334원`이 되는가?
2. `AssignedIdEntity`가 `Persistable<ID>`를 구현하지 않으면 애플리케이션 할당 UUID `save()` 시 JPA가 어떤 불필요한 쿼리를 실행하는가?
3. `V12`와 `V20` 마이그레이션 백필 루프가 `set_config('app.current_tenant_id', ...)`를 테넌트별로 호출하지 않으면 Cloud SQL(`rolbypassrls = false`)에서 어떤 오류가 발생하는가?
4. `C1` 정액제(`57 ms`)가 누진제(`110 ms`)보다 빠른 이유를 락 범위와 월 누적 매출 조회 유무 관점에서 설명할 수 있는가?
5. `C2` 단일 전표 8스레드 폭주에서 `erpPostCallsOn503`이 `8 -> 1`회로 줄고 회로 차단기가 `OPEN -> CLOSED`로 유지되는 구조적 원인은 무엇인가?
6. `R1~R3` 장애(웹훅 무음 유실, ERP 수동 삭제/고아, 합계 상쇄 키 불일치)를 내부 1계층 대사가 잡지 못하고 외부 정본 2계층 대사만 `3/3` 탐지하는 이유는 무엇인가?

### B. 보안 · 프론트엔드 · 6계층 캐싱 (7~12)

7. 전역 자문 락 계층(`tenant-offboard -> admin-users -> user-sessions -> refresh-family -> users -> refresh_tokens`)의 순서를 어기면 어떤 두 요청 조합에서 `SQLSTATE 40P01` 교착이 발생하는가?
8. `ErpClientConfig`가 `Redirect.NEVER`와 JWT `exp - 60s` 선제 갱신을 함께 적용하는 이유는 무엇인가?
9. `runtime-proxy.ts`가 문자열 정규화 전 `%2e`, `%2f`, `%5c`를 거부하고 URL 결합 후 동일 오리진·접두사를 재검증하는 2중 방어 구조는 어떤 우회를 막는가?
10. `ArchUnit` 규칙 #44가 열린 금융 서비스의 `TwoTierCacheService` 의존을 빌드 타임에 차단하는 이유와, `ClosedMonthSummaryService`만 예외적으로 L4 캐시를 사용할 수 있는 조건(`to <= closedThroughDate`)은 무엇인가?
11. 다중 인스턴스 환경에서 전체 JSON 페이로드를 Push 복제하는 대신 Key-Only 무효화(`0B`, `NOLOOP`) + Lazy Pull을 택한 이유는 무엇인가?
12. `TenantTransactionExecutor`가 읽기 전용 트랜잭션에 `SET LOCAL statement_timeout = '1000ms'`를 걸고 `GlobalExceptionHandler`가 이를 `HTTP 503 Retry-After: 2`로 변환하는 이유는 무엇인가?

### C. 부하 · 인프라 · 정적 검증 (13~18)

13. `k6` `mixed` 실부하(`pool=4` vs `pool=10`)에서 1차 병목이 CPU가 아니라 HikariCP 커넥션 풀로 판명된 근거 수치는 무엇인가?
14. `check_prod_cutover_readiness.py`가 정규식 치환 대신 깊이 인식 HCL 토크나이저를 써야 하는 이유는 무엇인가?
15. `ADR-0002` 24만 행 5단계 소거 실측(`S0 -> S4`)에서 지연·버퍼 절감의 지배적 요인(`S1 -> S2`, `S3 -> S4`)과 월별 파티셔닝(`S2 -> S4`)의 실제 역할을 구분해 설명할 수 있는가?
16. Java 25 Ahead-of-Time Cache + unpacked 컨테이너 레이아웃이 `1 vCPU` 콜드 스타트 중앙값을 `settlebook-api` `-35.9%`, `external-simulator` `-49.8%` 단축한 원리는 무엇인가?
17. `docs/index.html`과 `scripts/docs/build_site.py --check --strict --json`이 `data.js` 스크립트 탈출(`</`, `<!--`, `U+2028/2029`)과 `innerHTML`·외부 자원 0건을 검증하는 이유는 무엇인가?
18. `Tier 0($0~$10/월)` 데모 경계에서 의도적으로 미프로비저닝한 항목(Memorystore for Valkey, Cloud CDN, Read Replica, `min_instances >= 2`)과 `Tier 1`/`Tier 2` 전환 임계치를 열거할 수 있는가?

### D. 비정상 경로(Unhappy Path) 파괴·견고화 반증 루프 — Cycle 1 (19~22)

19. `HikariCP maximum-pool-size=4` 환경에서 4개 스레드가 동시에 `POST /api/v1/auth/refresh`를 호출할 때 `TenantDirectoryService.findById`가 `REQUIRES_NEW`를 쓰면 왜 4스레드 자기 교착(Pool Self-Deadlock)이 발생하며, `findByIdParticipating`(`REQUIRED`)이 이를 어떻게 원천 제거하는가?
20. `JpaTransactionManager`가 커넥션 풀 고갈로 던지는 `CannotCreateTransactionException`과 `WebhookSignatureVerificationFilter`의 서블릿 필터 단계 예외가 왜 기존 `GlobalExceptionHandler`를 통과해 `HTTP 500`이 되었으며, `DatabaseSaturationDetector`가 API·웹훅 양쪽을 어떻게 일관되게 `HTTP 503 Retry-After: 2`로 변환하는가?
21. `server.forward-headers-strategy: framework`에서 공격자가 `X-Forwarded-For: 198.51.100.X, <실IP>`의 좌측 IP를 매 요청 바꾸면 왜 속도 제한기(`429`)와 보안 감사 로그 IP가 우회·위조되며, `native` + Tomcat `RemoteIpValve`의 우측 신뢰 프록시 박피 방식이 이를 어떻게 차단하는가?
22. 중앙 Valkey(A안)에서 ① 회로 차단기 OPEN 중 발생한 무효화 유실, ② Valkey `FLUSHALL`/재기동 직후 세대 `0 -> 1` 회귀 충돌, ③ 손상된 JSON 역직렬화 무한 미스, ④ `MGET` 단일 왕복 조회가 각각 `CentralValkeyGenerationCoordinator`와 `ValkeySharedKeyValueCacheAdapter`에서 어떤 순서로 봉쇄되는가?

### E. 비정상 경로(Unhappy Path) 파괴·견고화 반증 루프 — Cycle 2 (23~27)

23. Tomcat `HttpServletRequest.getRequestURI()`가 원시 비디코딩 문자열(`/%61pi/v1/auth/login`, `/api/v1/%61dmin/users`)을 반환하는 반면 Spring MVC 7 `PathContainer`가 비예약 ASCII 퍼센트 인코딩을 디코딩할 때 왜 속도 제한과 0ms 실시간 회수 검사가 우회되며, `SecurityRequestPathNormalizer`가 이를 어떻게 동일 규칙으로 봉쇄하는가?
24. Spring `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` 실행 시점에 PostgreSQL 트랜잭션은 이미 커밋되어 `app.current_tenant_id`가 초기화되었지만 `TransactionSynchronizationManager.isSynchronizationActive()`가 여전히 `true`인 이유는 무엇이며, `TenantOffboardingCacheInvalidator`가 이를 `BEFORE_COMMIT` 에포크 증가 + `AFTER_COMMIT` `evictNamespaceImmediately`로 분리한 까닭은 무엇인가?
25. 오프락 BCrypt 검증(`100~250 ms`) 중 동시 `changePassword`·`logout-all`·4스레드 MFA 복구코드 재전송이 발생할 때 `AuthService`, `AccountSecurityService`, `AccessTokenPrincipalVerifier`가 각각 `passwordHash/passwordChangedAt` 스냅샷 재검증, `FOR UPDATE` 원자 복구코드 소진, `invalidationGeneration` 이중 검사로 어떻게 TOCTOU와 캐시 부활을 차단하는가?
26. 내부 1계층 대사에서 무관한 1건의 `PENDING` 전표가 `50,000 KRW` 실제 금액 괴리를 은폐하던 원인과, 유형별 `unexplainedLedgerVsErpDrift` 및 비전송(`status != SENT`) `deadLetterOutboxCount`가 거짓 음성(은폐)과 복구 후 영구 거짓 양성(오탐)을 동시에 없애는 원리는 무엇인가?
27. 외부 회계 ERP 장기 장애 시 `PubSubVoucherSubscriber`가 백프레셔 보류를 ACK하고 `ErpVoucherGateway.ensureCircuitHealthyForBackgroundReplay`가 `HALF_OPEN` 상태에서 읽기 전용 `GET` 프로브를 먼저 수행하지 않으면 왜 정상 보류 전표가 `DEAD_LETTER`로 희생되는가?

### F. 비정상 경로(Unhappy Path) 파괴·견고화 반증 루프 — Cycle 3 (28~32)

28. Tier 2 Cloud SQL Managed Connection Pooling(포트 `6432`)에서 PgJDBC `StartupMessage options`(`-c statement_timeout=...`)가 왜 `FATAL: unsupported startup parameter: options`로 기동 장애를 일으키며, `database_flags` + `V22` 역할 기본값 + `JdbcTenantTransactionExecutor` `set_config(..., true)` + `SPRING_FLYWAY_URL` 포트 `5432` 분리가 이를 어떻게 해소하는가?
29. 로컬 Docker PostgreSQL 18(슈퍼유저)에서는 통과하지만 Cloud SQL PostgreSQL 18(`cloudsqlsuperuser`, `rolsuper=false`, `rolbypassrls=false`)에서 `V5` `FORCE ROW LEVEL SECURITY`가 왜 `DEFAULT` 파티션 감시(`count_default_partition_rows`)와 `EXISTS` 사전 검사를 눈멀게 하며, `V22`의 `EXCEPTION WHEN check_violation` 서브트랜잭션과 `app.internal_partition_audit` 정책이 이를 어떻게 극복하는가?
30. `enable_demo_profile=false`로 상용 전환한 직후 기존 `deploy-cloudrun.yml`의 `/v3/api-docs` 프로브와 `deploy_env=dev` 공유 DB 프리뷰가 어떤 이중 장애(롤아웃 401 실패 + 운영 DB에 `admin@settlebook.dev` 재시딩)를 일으켰으며, `stable` 리비전 환경 보존·`/.well-known/jwks.json` 프로브·상용 `dev` 차단이 이를 어떻게 막는가?
31. GKE GCE External Application Load Balancer(NEG)가 `35.191.0.0/16`·`130.211.0.0/22` 대역으로 `settlebook-api`에 평문 HTTP를 전달할 때 `RemoteIpValve`가 RFC 1918만 신뢰하면 왜 모든 브라우저 변이 요청이 `HTTP 403 Invalid CORS`로 차단되는가?
32. `UxAnalyticsRepository`가 오염 세션 목록을 JVM `List<String>`으로 적재해 `NOT IN (?, ...)`로 넘길 때 32,767개 파라미터 한도에서 발생하는 크래시와 `READ COMMITTED` 스냅샷 왜곡을 `V22` 커버링 인덱스(`INCLUDE (experiment_variant, event_type)`), 단일 패스 `HAVING COUNT(DISTINCT variant)=1`, `REPEATABLE READ` 읽기 전용 트랜잭션이 어떻게 제거하는가?

### G. 비정상 경로(Unhappy Path) 파괴·견고화 반증 루프 — Cycle 4 (33~37)

33. React 19 `<StrictMode>` 이중 마운트에서 `useRef` 기반 `hasAttemptedHydrationRef` 플래그와 `if (active) setHydrating(false)` 조합이 왜 콘솔을 영구 `hydrating: true` 교착에 빠뜨리며, `hydrationSettled` 상태 전환과 `refreshSingleFlight()` 조합이 이를 어떻게 해결하는가?
34. 진행 중인 `POST /api/v1/auth/refresh`가 응답을 받기 전에 사용자가 `logout()` 또는 다른 계정으로 `login()`을 실행할 때, 단조 `authGeneration` 카운터와 `AbortController`가 없으면 왜 이미 로그아웃된 세션이 전 탭에서 부활하는가?
35. `proxy.ts`가 `/sim/*` 전 요청에서 `Authorization`과 `Cookie`를 무조건 제거하고 `runtime-proxy.ts`가 `..;`·`;`·`%3b`·`%00`·제어 문자를 차단하며 `SIM_MUTATION_REQUIRE_AUTH`/`chaos_simulator`를 Fail-Closed로 기본 강제하는 이유는 무엇인가?
36. `AuthToastContext` 분리, `UxTelemetryProvider`의 `useUxTelemetryActions` + `useSyncExternalStore` 분리, 그리고 `layout.tsx` 가변 폰트 정적 `weight` 배열 제거가 각각 전역 리렌더 폭주와 초기 렌더 차단 CSS 용량(`105 KB -> 36.6 KB` gzip, `-65%`)을 어떻게 개선하는가?
37. `useTelemetryDomListeners`에서 `subscribeWebVitals`를 `visibilitychange` 플러시 리스너보다 먼저 등록하고 `keepalive` 플러시가 일반 플러시 잠금(`flushingRef`)을 우회하지 않으면 탭을 닫을 때 최종 `LCP`/`INP`/`CLS` 지표가 왜 영구 유실되는가?

### H. 5대 고급 검증 기법과 반례 적출 — Cycle 5 (38~42)

38. `jqwik ActionChain` 상태 머신 참조 모델 감사에서 `OutboxMessage`의 `deferWithoutBudgetBurn`과 `releaseLeaseForImmediateRetry`가 왜 `DEAD_LETTER` 행을 `PENDING`으로 부활시킬 수 있었으며, `OutboxRelayWorker.recordDeferral`의 `status != PENDING` 가드가 이를 어떻게 차단하는가?
39. `AbStatisticalHypothesisTester`가 `Math.round(x * 100.0) / 100.0`을 사용할 때 `32/1` 대 `20/3`의 대조군·실험군 교환에서 왜 `+11.88%`와 `-11.87%` 비대칭이 발생하며, `BigDecimal.setScale(..., RoundingMode.HALF_UP)` 대칭 반올림이 메타모픽 반대칭성(`MR-6`)을 어떻게 복원하는가?
40. 메타모픽 `MR-3`(총매출 증가 단조성)에서 누진 `CEIL_KRW` 규칙에 `grossIncrementKrw = 2 KRW`를 더할 때 순정산액이 왜 최대 `-1 KRW` 감소할 수 있으며, `MR-2`에서 정률제(`FLAT_RATE`) 대신 순차 누진제(`TIERED_PROGRESSIVE`) 순열 불변성을 써야 동어반복을 피할 수 있는 이유는 무엇인가?
41. 실 PostgreSQL 18 결정론적 장애 시뮬레이션에서 외부 회계 ERP가 `POST` 시도 2에서 전표를 커밋한 직후 `HTTP 504`를 반환할 때, `ErpVoucherGateway`의 `Read-Before-Retry`(`GET`)가 왜 3번째 `POST` 없이 `ERP-SIM-DET-1`을 복구해 1·2계층 대사를 `0 KRW`로 수렴시키는가?
42. `PITest` 변이 사멸률이 `80.42%(838/1,042)`에서 `94.21%(993/1,054)`로 상승할 때, `TelemetrySampleAccumulators.percentile95`의 `Collections.sort` 제거 변이체와 `TotpAuthenticator.findMatchingHashIndex`의 `matchedIndex < 0 -> <= 0` 변이체를 사멸시키려면 어떤 입력 배열 구조가 필수인가?

### I. 차분 테스팅 · 증분 델타 테스팅과 운영 결함 적출 — Cycle 6 (43~46)

43. `ManualAdjustmentProjectionDelta.computeGrossSalesDelta`가 `DEBIT`에서만 매출에누리 `4090`을 차감하고 `CREDIT`에서 제외하면 왜 `DEBIT 4090` 후 대칭 역보정 `CREDIT 4090`을 기입했을 때 원장 잔액은 `0 KRW`인데 `daily_store_settlements.gross_sales_krw`에 영구 드리프트가 남는가?
44. `ExternalReconciliationEvaluator.comparePlatformStatementAxis`가 `verifyPlatformStatement == false` 시 선행 단락하지 않으면 왜 내부 중복 주문이 `EXTERNAL_PLATFORM_DRIFT`를 유발하며, `Map.put` 대신 `putIfAbsent`를 써야 중복 키의 선행 금액 불일치를 은폐하지 않는 이유는 무엇인가?
45. `IncrementalProjectionAndDeltaParityIntegrationTest`에서 `Order #1`을 100% 부분 환불한 뒤 다음 날 `Order #5`를 적재할 때, `recomputeProjectionsFromScratch`만 실행하면 왜 `findMonthToDateRoyaltySalesKrw`의 부분 환불 차감 SQL 오류를 놓칠 수 있으며, `1,865 KRW` 누진 로열티 명시 단언이 이를 어떻게 봉쇄하는가?
46. 백엔드 허용 366일 조회 구간에서 `buildDailyChartData`가 `2026-12-01`과 `2027-12-01`을 `date: "12-01"`로 자르면 Recharts `<XAxis>`와 증분 병합 동형성(`f(S ++ Δ) == merge(f(S), f(Δ))`)이 왜 동시에 붕괴하는가?

---

- **전체 파일 해부도**: [00. 전체 파일 의존성 역추적 해부도](00_full_dependency_blueprint.md)
- **횡단 전략 로드맵**: [15대 전 계층 시스템 아키텍처 전략 로드맵](../reference/SYSTEM_STRATEGIES_ROADMAP.md)
- **첫 장으로 이동**: [01. 백엔드 순수 코어와 도메인 주도 설계](01_core_pure_domain_and_ddd.md)
