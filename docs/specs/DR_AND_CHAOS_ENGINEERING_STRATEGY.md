---
title: Settlebook 재해 복구 및 4대 영역 카오스 엔지니어링 전략 명세서
description: 'Principles of Chaos Engineering·Chaos Toolkit 오픈 API·Google SRE·AWS Reliability Pillar·CNCF Chaos Mesh 1차 표준 기반 4대 영역 20종 카오스 실험, 위험 범위 가드 및 주간 장애 주입·수정 사이클 단일 정본'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 재해 복구 및 4대 영역 카오스 엔지니어링 전략 명세서

<!-- [왜] 정상 흐름 단위·통합 테스트만으로는 실패 패킷, 룰셋 경합, 악의적 사용자 행동, SRE·배포·비용 가드레일 이탈 같은 실제 분산 시스템 부분 장애(Partial Failure)를 발견할 수 없으므로 1차 공식 표준에 맞춘 반복 가능한 카오스 엔지니어링 체계가 필요하다. -->
<!-- [동작] Principles of Chaos Engineering 4단계 방법론과 Chaos Toolkit 오픈 API 실험 명세(steady-state-hypothesis -> blast_radius_guard -> method -> rollbacks -> post-steady-state)를 docs/specs/chaos/experiments.json 20종 실험과 scripts/verification/run_chaos_suite.py 실행기로 구현하고, SHA-256 봉인 결과를 docs/reports/chaos-engineering/latest.json·CHAOS_REPORT.md와 주간 통합 메일 리포트에 반영한다. -->
<!-- [확인] python3 scripts/verification/run_chaos_suite.py --check, python3 scripts/verification/run_chaos_suite.py --mode fast, python3 -m unittest scripts/verification/test_chaos_suite.py -v 및 ./backend/gradlew -p backend :settlebook-api:test --tests '*ChaosFailurePacketAndRulesetIntegrationTest*'로 검증한다. -->
<!-- [한계] 실제 상용 트래픽(prod) 대상 쓰기 장애 주입은 위험 범위 가드(prod_write_forbidden=true)로 원천 차단하며, 격리된 로컬 Docker·Testcontainers·에뮬레이터·CI 환경에서 실행하고 상용 환경은 읽기 전용 프로브와 카나리 1% 자동 롤백으로 검증한다. -->

> 상위 색인: [`docs/specs/README.md`](README.md) · 개념·산업 사례·도구 생태계 참고 가이드: [`docs/reference/CHAOS_ENGINEERING_CONCEPTS_CASES_AND_TOOLS.md`](../reference/CHAOS_ENGINEERING_CONCEPTS_CASES_AND_TOOLS.md) · 1차 공식 표준 로컬 스냅샷: [`references/docs/chaos-engineering/`](../../references/docs/chaos-engineering/) · 실험 정본: [`docs/specs/chaos/experiments.json`](chaos/experiments.json) · 최신 실측 리포트: [`docs/reports/chaos-engineering/CHAOS_REPORT.md`](../reports/chaos-engineering/CHAOS_REPORT.md)

> **역할 구분**: 아래 [`experiments.json`](chaos/experiments.json) 20종 목록은 이미 발견·설계된 핵심 실패 경로의 재발을 차단하는 **Fault Injection Regression Baseline (결함 주입 회귀 안전망)** 이다. 아직 모르는 시스템 약점을 찾는 본래 의미의 카오스 실험(Chaos Experimentation)은 격리 실프로세스 강제 중단 훈련([`scripts/verification/run_outage_resilience_drills.py`](../../scripts/verification/run_outage_resilience_drills.py)), 상용 카나리 `1%` 대조군/실험군 비교([`canary-watchdog.yml`](../../.github/workflows/canary-watchdog.yml)), 주간 적대적 가설 탐색([`scripts/verification/run_llm_adversarial_chaos.py`](../../scripts/verification/run_llm_adversarial_chaos.py))으로 수행하며, 새로 반증된 약점을 수정한 뒤 이 회귀 안전망에 편입한다.

---

## 1. 왜 필요한가 (Why · 문제와 배경)

분산 정산 플랫폼은 개별 모듈이 모두 정상 동작하더라도 컴포넌트 간 상호작용에서 예기치 않은 부분 장애가 발생한다.

1. **정상 경로 검증의 사각지대**: 외부 배달 플랫폼의 절단·초대형·변조 실패 패킷, 외부 회계 전사적 자원 관리 시스템(Enterprise Resource Planning)의 커밋 후 `504` 타임아웃, 동시 누진 로열티 구간 경합, 리프레시 토큰 재사용 폭주, 서비스 수준 목표(Service Level Objective) 오류 예산 급소진 같은 조건은 정상 경로 테스트에서 드러나지 않는다.
2. **비표준 일회성 장애 시험의 한계**: 가설(Steady-State Hypothesis)과 자동 롤백(Rollbacks), 위험 범위 제한(Blast Radius Minimization) 없이 임의로 장애를 일으키면 재현성이 없고, 주간 운영 리포트에 일관된 추세로 축적되지 않는다.
3. **사전 예방(`Zero MTTR`) 필요**: `Google SRE Book Chapter 17`이 정의한 바와 같이, 운영 모니터링이 탐지할 결함을 배포 전 자동화된 장애 주입 테스트가 미리 차단하면 평균 복구 시간(Mean Time to Repair)을 `0`으로 만들 수 있다.

---

## 2. 채택한 1차 공식 표준 근거 (`references/docs/chaos-engineering/`)

본 전략과 실행기는 `references/manifest.json`으로 수집·해시 봉인한 아래 8건의 1차 공식 표준을 직접 준수한다.

| 번호 | 1차 공식 표준 | 로컬 스냅샷 | 본 시스템 적용 항목 |
| :---: | :--- | :--- | :--- |
| 1 | Principles of Chaos Engineering (EN/KO) | [principles-of-chaos-engineering.md](../../references/docs/chaos-engineering/principles-of-chaos-engineering.md) · [KO](../../references/docs/chaos-engineering/principles-of-chaos-engineering-ko.md) | 4단계 실험 절차(정상 상태 정의 -> 가설 수립 -> 실제 이벤트 변수 주입 -> 반증) 및 5대 심화 원칙(위험 범위 최소화·지속 자동화) |
| 2 | Chaos Toolkit Open API Experiment Specification | [chaos-toolkit-experiment-spec.md](../../references/docs/chaos-engineering/chaos-toolkit-experiment-spec.md) | 실험 JSON 스키마(`title`, `description`, `tags`, `contributions`, `controls`, `steady-state-hypothesis`, `tolerance`, `method`, `rollbacks` — 실패 롤백 미중단 규약 포함) |
| 3 | Google SRE Book Ch. 17: Testing for Reliability | [google-sre-book-ch17-testing-reliability.md](../../references/docs/chaos-engineering/google-sre-book-ch17-testing-reliability.md) | `Zero MTTR` 사전 결함 차단, 스트레스·카나리·구성·회귀 테스트 계층 및 결함의 회귀 테스트 자산화 |
| 4 | Google SRE Book Ch. 22: Addressing Cascading Failures | [google-sre-book-ch22-addressing-cascading-failures.md](../../references/docs/chaos-engineering/google-sre-book-ch22-addressing-cascading-failures.md) | 커넥션 풀 고갈·과부하 역압(`503 Retry-After`)·지수 백오프 지터·연쇄 장애 전파 차단 |
| 5 | AWS Well-Architected Reliability Pillar (`REL12` · Failure Management) | [aws-well-architected-reliability-testing.md](../../references/docs/chaos-engineering/aws-well-architected-reliability-testing.md) · [failure-management.md](../../references/docs/chaos-engineering/aws-well-architected-failure-management.md) | `REL12-BP04` 카오스 엔지니어링 탄력성 테스트, `REL12-BP05` 정기 게임 데이, 장애 격리 및 백업 복원 검증 |
| 6 | CNCF Chaos Mesh Overview | [cncf-chaos-mesh-overview.md](../../references/docs/chaos-engineering/cncf-chaos-mesh-overview.md) | 네트워크·지연·프로세스·HTTP 실패 패킷·제어 평면(Control Plane) 기반 장애 유형 분류 |

---

## 3. 어떻게 동작하는가 (How · 실행 원리 및 4대 영역 20종 실험)

### 3-1. Chaos Toolkit 표준 실행 수명주기

```mermaid
flowchart LR
    A["1. 스키마 검증\nexperiments.json"] --> B["2. 위험 범위 가드\nblast_radius_guard\n(prod 쓰기 차단)"]
    B --> C["3. 사전 정상 상태 가설\nsteady-state-hypothesis\n(tolerance 미달 시 즉시 중단)"]
    C --> D["4. 장애 변수 주입\nmethod (action / probe)"]
    D --> E["5. 무조건 롤백 실행\nrollbacks (개별 실패에도 계속)"]
    E --> F["6. 사후 정상 상태 검증\nsteady-state-hypothesis\n(편차 발생 시 반증·결함 기록)"]
    F --> G["7. SHA-256 봉인 리포트\nlatest.json + CHAOS_REPORT.md\n-> 주간 통합 메일 리포트"]
```

- **입력(`In`)**: [`docs/specs/chaos/experiments.json`](chaos/experiments.json) 실험 정본, 실행 모드(`--mode fast | full | live-docker`), 대상 환경 식별자(`local-ephemeral` 또는 `ci-ephemeral`).
- **처리**:
  1. 모든 실험이 Chaos Toolkit 필수 속성(`title`, `description`, `method`, `steady-state-hypothesis.probes[].tolerance`, `rollbacks`, `contributions`, `controls`)을 충족하는지 먼저 검사한다.
  2. `blast_radius_guard` 제어기가 상용 호스트 쓰기(`prod_write_forbidden=true`), 허용 환경 외 실행, 시간 예산 초과(`max_duration_seconds`)를 즉시 차단한다.
  3. 사전 정상 상태 프로브(`pre_steady_state`)가 허용 범위(`tolerance`)를 벗어나면 장애를 주입하지 않고 즉시 중단한다.
  4. `method` 단계에서 실제 실패 패킷·동시 경합·규칙 변경·보안 공격·Site Reliability Engineering (사이트 신뢰성 공학) 지표 이상을 주입한다.
  5. `method`의 성공·실패 여부와 무관하게 `rollbacks`의 모든 복구 액션을 순서대로 실행한다(Chaos Toolkit 명세: 선행 롤백이 실패해도 나머지 롤백을 중단하지 않는다).
  6. 사후 정상 상태 프로브(`post_steady_state`)로 복식부기 차대변 `0 KRW` 균형, 3자 대사 `MATCHED`, 테넌트 격리, `HTTP 5xx 0건` 복원을 확인한다.
- **출력(`Out`)**: [`docs/reports/chaos-engineering/latest.json`](../reports/chaos-engineering/latest.json) (`SHA-256` 봉인 저널) 및 [`docs/reports/chaos-engineering/CHAOS_REPORT.md`](../reports/chaos-engineering/CHAOS_REPORT.md).

### 3-2. 4대 영역 20종 카오스 실험 매트릭스

| 영역 | 실험 ID | 주입 장애 · 시나리오 | 연관 슬라이스 | 검증 실행기 · 테스트 근거 |
| :--- | :--- | :--- | :---: | :--- |
| **1. 인프라 · 실패 패킷** (`infra-failure-packets`) | `CHAOS-INF-01` | 외부 회계 ERP `HTTP 503` + 커밋 후 `504` 타임아웃 + `Read-Before-Retry` 중복 전표 `0건` | `B3`, `O2`, `P2` | `DeterministicFaultAndConcurrencySimulationTest`, `ChaosControlStateTest` |
| **1. 인프라 · 실패 패킷** | `CHAOS-INF-02` | 절단 JSON(`400`) · `>256 KiB` 초대형 본문(`413`) · 위조 `HMAC`(`401`) · 6분 만료 재전송(`401`) · 경로 주입(`401`) 실패 패킷 폭주 | `B1`, `R1`, `P2` | `ChaosFailurePacketAndRulesetIntegrationTest` |
| **1. 인프라 · 실패 패킷** | `CHAOS-INF-03` | 역순 취소 선도착(`ORDER_CANCELLED` 선행) · 8스레드 중복 웹훅 폭주 · 7테이블 트랜잭션 중간 예외 원자 롤백 | `B1`, `B2`, `R2` | `ChaosFailurePacketAndRulesetIntegrationTest`, `DeterministicFaultAndConcurrencySimulationTest` |
| **1. 인프라 · 실패 패킷** | `CHAOS-INF-04` | 실 Docker `Valkey 8` 강제 중지(Fail-Open `5xx 0건`) · `PostgreSQL 18` 중지(`HTTP 202` Pub/Sub 5건 복구) · `settlebook-api` `SIGKILL`(5건 복구·`0원` 대사) | `B1`, `B3`, `O2`, `P1` | `scripts/verification/run_outage_resilience_drills.py`, `docs/reports/outage-drills/latest.json` |
| **1. 인프라 · 실패 패킷** | `CHAOS-INF-05` | `HikariCP pool=4` 고갈 · `1,000 ms` 읽기 Fail-Fast(`503 Retry-After: 2`) · 풀 자기 교착 `0건` | `R1`, `P1`, `P2` | `PoolSaturationAndForwardedIpIntegrationTest`, `RuntimeResilienceAndValkeyHardeningIntegrationTest` |
| **2. 비즈니스 룰셋** (`business-rulesets`) | `CHAOS-BIZ-01` | 누진 로열티(`TIERED_PROGRESSIVE`) 구간 경계 동시 경합 및 `1원` 오차 불허 누적 정수 안분 보존 | `B1`, `B4`, `R2` | `ConcurrencyAndReconciliationExperimentTest`, `ZeroOneKrwSetTheoreticProofTest` |
| **2. 비즈니스 룰셋** | `CHAOS-BIZ-02` | 실시간 웹훅 유입 도중 정산 규칙 버전(`v1 -> v2`) 동시 전환 시 원자 적용 및 차대변 `0원` 균형 | `B1`, `B5`, `P2` | `ChaosFailurePacketAndRulesetIntegrationTest` |
| **2. 비즈니스 룰셋** | `CHAOS-BIZ-03` | 6스레드 동시 부분 환불 과다 청구(`409/400` 보존 차단) · 자정 교차 영업일 멱등성 및 환불·취소 경합 | `B2`, `B4` | `ChaosFailurePacketAndRulesetIntegrationTest`, `DeterministicFaultAndConcurrencySimulationTest`, `OrderSearchPartialRefundAndCsvIntegrationTest` |
| **2. 비즈니스 룰셋** | `CHAOS-BIZ-04` | 회계 기간 마감 TOCTOU(Time-Of-Check to Time-Of-Use) · 이중 승인(Maker-Checker) 위반 차단 및 `Z3` 마감 단조성 검증 | `B4`, `B5` | `AccountingPeriodDualApprovalTest`, `AccountingPeriodAndExternalReconIntegrationTest`, `scripts/verification/verify_formal_invariants_z3.py` |
| **2. 비즈니스 룰셋** | `CHAOS-BIZ-05` | 독성 메시지(`DEAD_LETTER`) 격리 · 외부 정본 삭제/고아/상쇄 착시(`R1~R4`) `DISCREPANCY_DETECTED` 탐지 | `B3`, `B4` | `OutboxAndSubscriberSafeguardTest`, `ZeroOneKrwSetTheoreticProofTest` |
| **3. 사용자 행동 · 보안** (`user-behavior-security`) | `CHAOS-USR-01` | 6스레드 리프레시 토큰 재사용 폭주 · `pwd_ver`/`sid` `0 ms` 즉시 세션 회수 · MFA 백업 코드 원자 소진 | `B5`, `R1`, `P2` | `SecurityAndFinancialHardeningCycle2IntegrationTest`, `OwaspTop10AdversarialSecurityIntegrationTest` |
| **3. 사용자 행동 · 보안** | `CHAOS-USR-02` | 5회 연속 로그인 실패 잠금 · 잘못된 시간 기반 일회용 비밀번호(`TOTP`) 거부 · 퍼센트 인코딩 속도 제한 우회 봉쇄 | `R1`, `P2` | `OwaspTop10AdversarialSecurityIntegrationTest`, `RateLimitFilterTest` |
| **3. 사용자 행동 · 보안** | `CHAOS-USR-03` | 타 테넌트 객체 수준 권한 우회(`BOLA`) · `FINANCE_VIEWER` 쓰기 시도 · 마지막 `TENANT_ADMIN` 동시 비활성화 경합 · `CSV` 수식 주입 | `B5`, `R1`, `P2` | `ChaosFailurePacketAndRulesetIntegrationTest`, `OwaspTop10AdversarialSecurityIntegrationTest`, `verify_formal_invariants_z3.py` |
| **3. 사용자 행동 · 보안** | `CHAOS-USR-04` | 활성 웹훅 트래픽 중 `AES-256-GCM`·`HMAC-SHA256` 이중 키 회전 무중단 검증 및 로그 주입(`CWE-117`) 방어 | `B1`, `B5`, `P2` | `OwaspTop10AdversarialSecurityIntegrationTest`, `AdminConsoleAndSecretRotationIntegrationTest` |
| **3. 사용자 행동 · 보안** | `CHAOS-USR-05` | 프론트엔드 사용자 연속 취소(`AbortController` 경합) · `<StrictMode>` 이중 마운트 · 고속 테넌트 전환 격리 · Fail-Closed 프록시 | `B5`, `R3`, `P1` | `frontend` Vitest 스위트 (`src/features/**`, `src/lib/**`) |
| **4. 서비스 운영 · SRE** (`service-ops-sre`) | `CHAOS-SRE-01` | 다중 창 서비스 수준 목표(SLO) 오류 예산 급소진(`1h/5m` Fast Burn `14.4x` 호출 · `6h/30m` Slow Burn `6x` 티켓) 장애 주입 판정 | `O2`, `P2` | `scripts/verification/run_chaos_suite.py` (`inject_slo_burn_rate_fault`) |
| **4. 서비스 운영 · SRE** | `CHAOS-SRE-02` | 카나리 `1%` 배포 오류율 급증(`5xx 3.5% > 1.0%`) 및 `p95 1,800 ms > 1,000 ms` 자동 롤백 판정 게이트 | `O2` | `scripts/verification/run_chaos_suite.py` (`inject_canary_regression_fault`) |
| **4. 서비스 운영 · SRE** | `CHAOS-SRE-03` | `OpenFeature` A/B 실험 표본 비율 불일치(Sample Ratio Mismatch `62:38`) 및 전환율 급락(`-18%`) 자동 롤백 가드레일 | `R3`, `O2` | `scripts/verification/run_chaos_suite.py` (`inject_ab_srm_and_regression_fault`) -> `scripts/ops/evaluate_ab_guardrail.py` |
| **4. 서비스 운영 · SRE** | `CHAOS-SRE-04` | PostgreSQL `DEFAULT` 파티션 오염 격리 · `settlebook_app` 과권한 감사 · 파괴적 SQL 마이그레이션 정적 차단 | `R2`, `O1` | `scripts/verification/run_chaos_suite.py` (`inject_destructive_sql_migration_fault`), `InfrastructureAndScaleCycle3IntegrationTest` |
| **4. 서비스 운영 · SRE** | `CHAOS-SRE-05` | Terraform `$10` 비용 가드레일 이탈(`GKE`·`min_instances=1`·대형 DB) 차단 · 고아 과금 자원 탐지 · 서명 태그 롤백 안전성 게이트 | `O1`, `O2` | `scripts/verification/run_chaos_suite.py` (`inject_terraform_cost_breach_fault`) -> `infra/terraform/check_cost_guardrails.py` |

---

## 4. 무엇으로 확인하는가 (Verify · 판정 기준 및 주간 수정 사이클)

1. **스펙·스냅샷 무결성 게이트 (Continuous Integration 매 커밋)**:
   - `python3 scripts/verification/run_chaos_suite.py --check` (종료 코드 `0`): 20종 실험 JSON이 `Chaos Toolkit` 필수 필드를 충족하는지, `latest.json`의 `SHA-256` 봉인과 `CHAOS_REPORT.md`가 1:1 일치하는지 검증한다.
   - `python3 scripts/verification/run_chaos_suite.py --mode fast --dry-run` 및 `python3 -m unittest scripts/verification/test_chaos_suite.py -v`.
2. **전체 장애 주입 및 수정 사이클 (로컬 Docker · 주간 자동 실행)**:
   - **주입**: `python3 scripts/verification/run_chaos_suite.py --mode full` (백엔드 Testcontainers 카오스 통합 테스트 + 프론트엔드 Vitest + Python SRE 5종 실시간 장애 주입) 또는 `--mode live-docker` (실 Docker `Valkey 8`/`PostgreSQL 18`/`settlebook-api` 강제 종료 포함).
   - **리포트**: 결과를 [`docs/reports/chaos-engineering/latest.json`](../reports/chaos-engineering/latest.json)과 [`CHAOS_REPORT.md`](../reports/chaos-engineering/CHAOS_REPORT.md)에 기록하고, 주간 통합 운영 리포트(`settlebook 주간 운영 리포트 및 이슈`)에 자동 병합한다.
   - **수정 및 회귀 자산화**: 정상 상태 편차(`verdict=FAIL`)가 발견되면 원인을 수정하고 해당 장애를 회귀 테스트와 `defects_discovered`/`remediations_applied` 기록에 영구 추가한 뒤 재실행해 `PASS`를 확인한다.

---

## 5. 어디까지이고 대가·한계는 무엇인가 (Limit & Trade-off)

1. **상용 쓰기 장애 주입 금지 (`prod_write_forbidden=true`)**: 상용 Cloud Run·Cloud SQL 환경은 실제 정산 원장이므로 파괴적 장애 주입을 수행하지 않는다. 모든 파괴적 실험은 격리된 로컬 Docker·Testcontainers·임시 디렉터리·CI 에뮬레이터에서만 수행하며, 상용은 비파괴 읽기 프로브와 카나리 `1%` 자동 롤백 경계로 보완한다.
2. **커널 수준 네트워크 패킷 드롭 한계**: `tc netem`·`eBPF` 기반 멀티 리전 패킷 손실은 서버리스 Cloud Run에서 직접 커널 접근이 불가하므로, 애플리케이션·시뮬레이터 계층 실패 패킷 주입(`503`/`504`/절단 본문/초대형 본문/타임아웃)과 컨테이너 강제 중지(`docker stop`/`SIGKILL`)로 등가 장애 모드를 검증한다.
3. **실행 비용 트레이드오프**: `ci.yml` 기본 검사에서는 `--mode fast` + `--check`(5초 이내)로 빠른 피드백을 유지하고, 전체 JVM·Testcontainers 카오스 테스트는 `backend-verify` 잡에서, 전체 통합 실측 리포트는 주간 워크플로와 로컬 `--mode full`로 갱신한다.
