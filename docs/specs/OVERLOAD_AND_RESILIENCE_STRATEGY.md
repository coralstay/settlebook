---
title: Settlebook 과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 전략 명세서 (Strategy 04)
description: '전 계층 타임아웃 예산(Client > Proxy > API > Pool + Query), 우선순위 기반 부하 차단, 503 Retry-After 역압 및 Tier 1 분산 속도 제한 승격 계약 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 과부하 제어 · 역압 · 부하 차단 · 회복 탄력성 전략 명세서 (Strategy 04)

<!-- [왜] 트래픽 급증이나 데이터베이스·외부 회계 ERP 지연 시 모든 요청을 무한 대기시키면 스레드·커넥션·메모리가 연쇄 고갈(Cascading Failure)하므로 계층별 타임아웃 예산과 결정적 503/429 역압 경계가 필요하다. -->
<!-- [동작] 브라우저->Next.js 엣지->Spring Security/ApiRateLimitFilter->HikariCP pool=4->PostgreSQL 18->Resilience4j ERP 게이트웨이까지의 타임아웃 예산표, 3등급 우선순위 경계, 256 KiB 스트리밍 본문 상한, Tier 1/2 분산 속도 제한 전환 조건을 고정한다. -->
<!-- [확인] PoolSaturationAndForwardedIpIntegrationTest, RateLimitFilterTest, OutboxAndSubscriberSafeguardTest, RuntimeResilienceAndValkeyHardeningIntegrationTest 및 scripts/verification/run_chaos_suite.py로 검증한다. -->
<!-- [한계] Tier 0 단일 인스턴스에서는 ApiRateLimitFilter 인메모리 정수 토큰 버킷을 사용하며, 다중 인스턴스 상용 확장(Tier 1/2) 시 Cloud Armor 정책 및 중앙 Valkey 분산 카운터로 승격한다. -->

> 상위 색인: [`docs/specs/README.md`](README.md) · 1차 표준 근거: [`Google SRE Book Ch. 21`](../../references/docs/sla-sre-standards/google-sre-book-ch21-handling-overload.md) · [`Ch. 22`](../../references/docs/chaos-engineering/google-sre-book-ch22-addressing-cascading-failures.md)

---

## 1. 왜 필요한가 (Why · 문제와 배경)

1. **연쇄 장애(Cascading Failure) 방지**: 하위 DB가 느려질 때 상단 프록시와 클라이언트가 더 긴 타임아웃으로 동시 재시도하면 요청 큐가 기하급수적으로 불어나 정상 트래픽까지 동반 실패한다.
2. **수익 핵심 경로 보호**: 매출 원장을 기록하는 `/webhooks/**`와 회계 마감 `/api/v1/accounting/**`이 실험실 벤치마크(`/api/v1/labs/**`)나 대량 텔레메트리(`/api/v1/analytics/events`) 때문에 커넥션 풀을 빼앗겨서는 안 된다.
3. **비인증 엣지 메모리 고갈 차단**: 무상태 엣지(`settlebook-web`)와 백엔드(`CachedBodyHttpServletRequest`) 모두 `256 KiB` 이상 본문을 RAM에 적재하기 전에 스트리밍 단계에서 `413`으로 즉시 차단해야 한다.

---

## 2. 어떻게 동작하는가 (How · 계층별 타임아웃 예산 및 부하 차단)

### 2-1. 전 계층 타임아웃 예산표 (`Client > Proxy > API > Pool + Query`)

| 계층 | 구성 요소 | 예산 설정 | 초과 시 동작 |
| :--- | :--- | :--- | :--- |
| **L1 브라우저** | `frontend` API 클라이언트 | `AbortController` 취소 + 지터 백오프 | 중복 요청 즉시 취소, 탭 전환 시 미완료 요청 정리 |
| **L3 Next.js 엣지** | `runtime-proxy.ts` · `webhooks/[platform]/events/route.ts` | 스트리밍 `256 KiB` 상한 · Fail-Closed 프록시 | `413 Content Too Large` / `502` / `HTTP 202` Pub/Sub 버퍼링 |
| **L4 속도 제한** | `ApiRateLimitFilter` + `PathContainer` 정규화 | `auth 30/min` · `webhook 600/min` · `api 1,200/min` (`10,000 IP` 상한) | `429 Too Many Requests` + `Retry-After` + `X-RateLimit-*` |
| **L4 커넥션 풀** | `HikariCP` (`Tier 0 pool=4`) | `connection-timeout = 1,000 ms` | `DatabaseSaturationDetector` -> `503 Service Unavailable` + `Retry-After: 2` |
| **L5 외부 ERP** | `Resilience4j` 회로 차단기 · 벌크헤드 | `Read-Before-Retry` + 지수 백오프 + `HALF_OPEN` 헬스 프로브 | `VoucherDispatchDeferredException` (아웃박스 재시도 예산 보존) |
| **L6 PostgreSQL 18** | `JdbcTenantTransactionExecutor` | 읽기 `statement_timeout = 1,000 ms` · 쓰기·잠금 유계 타임아웃 | 느린 읽기 즉시 중단, 쓰기 원장 커넥션 보호 |

### 2-2. 우선순위 등급별 부하 차단 경계

- **Critical (최우선 보존)**: `/webhooks/**`, `/internal/pubsub/webhooks/raw`, `/api/v1/accounting/**`, `/api/v1/vouchers/**` — 엣지 Pub/Sub 버퍼(`HTTP 202`)와 쓰기 트랜잭션 격리로 유실 `0건`을 최우선 보장한다.
- **Standard (일반 업무)**: `/api/v1/orders/**`, `/api/v1/reports/**`, `/api/v1/reconciliation/**` — `InFlightReadCoalescer` 단일 비행 병합과 `1,000 ms` 읽기 Fail-Fast(`503 Retry-After: 2`)를 적용한다.
- **Sheddable (우선 차단 대상)**: `/api/v1/labs/**` (`POST /api/v1/labs/caching/benchmark`는 `prod`/`production` 환경에서 기본값 `settlebook.caching.benchmark-enabled-in-prod=false`로 `403` 즉시 차단하고, 비운영 또는 명시적 허용 시에도 요청 대상 테넌트 기준 `FeatureKey.CHAOS_SIMULATOR` 권한을 `SUPER_ADMIN` 포함 전 역할에 강제), `/api/v1/analytics/events`, `/v3/api-docs/**` — 상용 환경에서 실험실 벤치마크를 기본 차단하고 포화 시 최우선으로 차단한다.

---

## 3. 무엇으로 확인하는가 (Verify · 판정 기준)

- `PoolSaturationAndForwardedIpIntegrationTest`: 실 `HikariCP` 고갈 시 `503 Retry-After: 2` 반환 및 풀 복구 확인.
- `RateLimitFilterTest`: 퍼센트 인코딩 우회 차단, `429 Retry-After`, 버킷 메모리 상한(`10,000`) 퇴출 확인.
- `Strategy020304SecurityConcurrencyRegressionIntegrationTest`: `CachingLabController`가 기본 운영 설정(`prod`, `benchmark-enabled-in-prod=false`)에서 관리자 요청을 `403`으로 거부하고, 대상 테넌트에서 `chaos_simulator=false`일 때 `SUPER_ADMIN` 요청도 `403`으로 차단함을 검증.
- `k6` 4종 부하 시나리오(`loadtest/k6/*.js`) 및 `scripts/verification/run_chaos_suite.py` (`CHAOS-INF-05`, `CHAOS-USR-02`, `CHAOS-SRE-01`).

---

## 4. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

- **적용 경계**: `Tier 0` 서버리스(`$0~$10/월`)에서는 외부 유료 속도 제한기 없이 순수 JDK 토큰 버킷과 `HikariCP` `1,000 ms` Fail-Fast를 사용한다.
- **확장 전환 조건 (`Tier 1/2`)**: Cloud Run 인스턴스가 2대 이상 상시 확장될 때는 인메모리 버킷이 인스턴스 수만큼 팽창하므로 `infra/terraform/cdn.tf`의 Cloud Armor WAF 속도 제한 규칙과 `Memorystore for Valkey` 슬라이딩 윈도 카운터를 활성화해야 한다.
