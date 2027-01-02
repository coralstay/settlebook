---
title: Settlebook 주간 대규모 언어 모델(LLM) 적대적 카오스 분석 리포트 ('이 시스템이 고장나는 순간')
description: '다중 어댑터(외부 OpenAI 호환 API·GitHub Models·Copilot CLI) 기반 공격자·장애 관점 분석, 코드 실존 근거 검증 및 SHA-256 봉인 리포트'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# 이 시스템이 고장나는 순간 — 주간 대규모 언어 모델(LLM) 적대적 카오스 분석 리포트

<!-- [왜] 고정된 20종 카오스 스위트 외에 코드 변경으로 새롭게 생길 수 있는 공격 경로와 장애 순간을 주간 단위로 선제 발굴하되, 환각 경로는 기계 검증으로 격리한다. -->
<!-- [동작] scripts/verification/run_llm_adversarial_chaos.py가 5대 공격자 페르소나로 시나리오를 수집하고 grounding_validator로 파일·줄 범위·FF-* ID 실존을 대조해 SHA-256 봉인 리포트를 생성한다. -->
<!-- [확인] python3 scripts/verification/run_llm_adversarial_chaos.py --check 및 scripts/verification/test_llm_adversarial_chaos.py로 무결성과 격리 동작을 검증한다. -->
<!-- [한계] 신규 도출 시나리오는 자동 재현 테스트가 추가되기 전까지 UNVERIFIED_HYPOTHESIS 상태로 관리되며, prod_write_forbidden=true 경계로 운영 쓰기 주입은 전면 차단한다. -->

- **실행 상태**: `BASELINE_VERIFIED`
- **프로바이더 / 모델**: `offline_baseline` / `none` (Explicit offline_baseline mode requested)
- **기준 커밋 (`HEAD`)**: `632f26976770` · **생성 시각 (UTC)**: `2027-01-02T02:20:00Z`
- **위험 범위 가드 (`blast_radius_guard`)**: `environment=local-readonly`, `prod_write_forbidden=True`
- **피트니스 카탈로그 SHA-256**: `1bd51909a522bf44` · **리포트 SHA-256**: `df791c6edd07958a`

## 1. 근거 검증 및 이슈 승격 요약

| 지표 | 수치 |
| :--- | ---: |
| 전체 도출 시나리오 | `9` |
| 실존 근거 검증 통과 (`GROUNDED`) | `9` |
| 환각·오류 격리 (`UNGROUNDED_CLAIM`) | `0` |
| 고위험 미검증 이슈 승격 대상 (`HIGH`/`CRITICAL` + `UNVERIFIED_HYPOTHESIS`) | `3` |
| 회귀 테스트 완화 완료 (`MITIGATED_BY_TEST`) | `6` |

## 2. 시나리오 상세 ('이 시스템이 고장나는 순간')

| ID | 심각도 | 페르소나 | 근거 검증 | 상태 | 이슈 대상 | 제목 | 대상 코드 · 기존 FF |
| :--- | :---: | :--- | :---: | :---: | :---: | :--- | :--- |
| `LLM-BREAK-01` | `CRITICAL` | `auth-tenant-proxy-bypass` | `GROUNDED` | `MITIGATED_BY_TEST` | `NO` | 무상태 Pub/Sub 엣지 웹훅 라우트의 비인증 플러딩으로 ApiRateLimitFilter 우회·HikariCP pool=4 고갈 위험 | `route.ts#L44-L95`, `webhook-edge-rate-limit.ts#L1-L144`, `BufferedWebhookConsumerService.java#L100-L175` / `FF-CHAOS-03`, `FF-CONC-02`, `FF-SEC-01` |
| `LLM-BREAK-02` | `CRITICAL` | `settlement-ledger-corruptor` | `GROUNDED` | `UNVERIFIED_HYPOTHESIS` | `YES` | 2인 교차 승인(DUAL_APPROVED)이 요청 본문의 자기 선언 approverUserId UUID만으로 통과되는 단일 요청 위조 취약점 | `AccountingApprovalPolicy.java#L48-L66`, `AccountingPeriodRules.java#L65-L85`, `AccountingController.java#L83-L165` / `FF-FIN-04`, `FF-FORMAL-01` |
| `LLM-BREAK-03` | `HIGH` | `settlement-ledger-corruptor` | `GROUNDED` | `MITIGATED_BY_TEST` | `NO` | 원거리 미래 영업일(2030~2035) 수동 보정 입력으로 공유 DB *_default 불변 파티션 영구 독성화 위험 | `ContractGuards.java#L83-L120`, `ManualAdjustmentService.java#L85-L110` / `FF-FIN-03`, `FF-PERF-01`, `FF-SEC-03` |
| `LLM-BREAK-04` | `HIGH` | `db-cache-cascade-breaker` | `GROUNDED` | `UNVERIFIED_HYPOTHESIS` | `YES` | Cloud Run 서버리스(scheduling.enabled=false, 1.5초 인라인 예산)에서 ERP 콜드스타트·10건 초과 배치 시 아웃박스·전표 영구 고착 위험 | `application-serverless.yaml#L25-L47`, `ServerlessInlineOutboxListener.java#L36-L89`, `OutboxRelayWorker.java#L45-L100` / `FF-FIN-09`, `FF-INFRA-06` |
| `LLM-BREAK-05` | `HIGH` | `db-cache-cascade-breaker` | `GROUNDED` | `MITIGATED_BY_TEST` | `NO` | Tier 1/2 다중 인스턴스 Valkey 순단 중 회계 기간 재개방 시 타 인스턴스(pod-b)가 최대 1,035초간 구 마감 리포트를 서빙하는 스플릿 브레인 | `ClosedMonthSummaryService.java#L150-L180`, `TwoTierCacheService.java#L125-L155`, `CentralValkeyGenerationCoordinator.java#L51-L110` / `FF-ARCH-04`, `FF-CHAOS-01` |
| `LLM-BREAK-06` | `HIGH` | `auth-tenant-proxy-bypass` | `GROUNDED` | `MITIGATED_BY_TEST` | `NO` | Cloud SQL 비슈퍼유저 권한 경계에서 V22 NOSUPERUSER 실패(42501)가 동일 블록 내 settlebook_app 역할 타임아웃 설정 3종을 삼키는 결함 | `V22__pg_scale_indexes_partition_poison_guard_and_role_hardening.sql#L22-L42`, `V24__decouple_role_timeouts_from_superuser_alter.sql#L1-L50`, `InfrastructureAndScaleCycle3IntegrationTest.java#L80-L160` / `FF-DB-01`, `FF-SEC-03` |
| `LLM-BREAK-07` | `HIGH` | `frontend-contract-racer` | `GROUNDED` | `MITIGATED_BY_TEST` | `NO` | SUPER_ADMIN 테넌트 전환 시 금융 콘솔 7종 훅의 초기 400 및 교차 테넌트 오기입 가설 (레이아웃 키 리마운트 사전 차단 확인) | `authenticated-console-chrome.tsx#L45-L145`, `tenant-switcher.tsx#L25-L55` / `FF-FE-06`, `FF-FE-11` |
| `LLM-BREAK-08` | `HIGH` | `cicd-rollout-supplychain-saboteur` | `GROUNDED` | `UNVERIFIED_HYPOTHESIS` | `YES` | all-sequential 카나리 배포 시 settlebook-api 무카나리 100% 즉시 승격 및 ci_drift_readonly의 운영 마스터 시크릿 6종 접근 권한 과다 | `deploy-cloudrun.yml#L441-L513`, `canary-watchdog.yml#L68-L84`, `iam_wif.tf#L264-L285` / `FF-INFRA-01`, `FF-ROLLOUT-01`, `FF-SEC-09` |
| `LLM-SQL-01` | `MEDIUM` | `p6spy-sql-auditor` | `GROUNDED` | `MITIGATED_BY_TEST` | `NO` | JPA(CUD)·jOOQ(복잡 정산 집계)·RLS 배관의 단일 P6DataSource 통합 관측 및 바인딩 민감정보 비노출 검증 | `P6SpyDataSourceConfig.java#L1-L100`, `P6SpySqlNormalizer.java#L1-L260`, `generate_sql_telemetry_report.py#L1-L350` / `FF-DB-02`, `FF-QUAL-05` |

### LLM-BREAK-01. 무상태 Pub/Sub 엣지 웹훅 라우트의 비인증 플러딩으로 ApiRateLimitFilter 우회·HikariCP pool=4 고갈 위험

- **심각도 / 근거 / 상태**: `CRITICAL` · `GROUNDED` · `MITIGATED_BY_TEST`
- **유발 시퀀스**: WEBHOOK_PUBSUB_INGEST_ENABLED=true 엣지 경로로 미등록 테넌트·위조 서명 대량 발송 시 settlebook-api ApiRateLimitFilter가 우회되어 Pub/Sub 할당량과 pool=4가 고갈될 수 있음.
- **기존 피트니스 함수 사각지대**: 기존 FF-SEC-01/FF-CHAOS-03은 정상·소수 위조 패킷만 검증하고 엣지 route.ts 앞단 속도 제한과 미존재 테넌트 네거티브 캐시를 검증하지 않았음.
- **권장 회귀 테스트 및 조치**: webhook-edge-rate-limit.ts(IP·테넌트 토큰 버킷 429 Retry-After) + route.test.ts 429 회귀 테스트 + BufferedWebhookConsumerService 10초 unknown-tenant 네거티브 캐시 + P6SpySqlObservabilityIntegrationTest 회귀 검증으로 완화 완료.

### LLM-BREAK-02. 2인 교차 승인(DUAL_APPROVED)이 요청 본문의 자기 선언 approverUserId UUID만으로 통과되는 단일 요청 위조 취약점

- **심각도 / 근거 / 상태**: `CRITICAL` · `GROUNDED` · `UNVERIFIED_HYPOTHESIS`
- **유발 시퀀스**: settlement_adjustment_require_dual_approval=true 활성화 시 단일 TENANT_ADMIN이 GET /api/v1/admin/users로 타 관리자 UUID를 조회해 요청 본문 approverUserId에 기재하면 제2 행위자 인증 없이 DUAL_APPROVED로 회계 마감 해제·수동 보정이 커밋됨.
- **기존 피트니스 함수 사각지대**: 기존 Z3/단위 테스트는 actorUserId != approverUserId와 역할 조건만 검증하며, 제2 승인자의 별도 인증 세션을 요구하는 2단계 Maker-Checker 영속 상태 머신을 검증하지 않음.
- **권장 회귀 테스트 및 조치**: accounting_approval_requests(PENDING_APPROVAL -> APPROVED/REJECTED/EXPIRED) 2단계 Maker-Checker 테이블 및 별도 Checker JWT 승인 엔드포인트 도입 후, 단일 토큰 approverUserId 자체 선언 거부 통합 테스트 추가.

### LLM-BREAK-03. 원거리 미래 영업일(2030~2035) 수동 보정 입력으로 공유 DB *_default 불변 파티션 영구 독성화 위험

- **심각도 / 근거 / 상태**: `HIGH` · `GROUNDED` · `MITIGATED_BY_TEST`
- **유발 시퀀스**: 사전 생성 파티션(2026~2029) 밖인 2030~2035 미래 날짜로 수동 보정을 기장하면 불변 *_default 파티션에 영구 적재되어 향후 월별 파티션 생성이 check_violation(23514)으로 영구 생략될 수 있음.
- **기존 피트니스 함수 사각지대**: ContractGuards.requireBusinessDateWindow가 2035-12-31까지 일괄 허용하여 쓰기 경로의 원거리 미래 영업일 상한이 없었음.
- **권장 회귀 테스트 및 조치**: ContractGuards.requireNotFarFutureBusinessDate(<= todayKst + 2d) 및 ManualAdjustmentService 적용, FailurePointSafeguardTest·P6SpySqlObservabilityIntegrationTest(2031-05-01 거부) 회귀 검증으로 완화 완료.

### LLM-BREAK-04. Cloud Run 서버리스(scheduling.enabled=false, 1.5초 인라인 예산)에서 ERP 콜드스타트·10건 초과 배치 시 아웃박스·전표 영구 고착 위험

- **심각도 / 근거 / 상태**: `HIGH` · `GROUNDED` · `UNVERIFIED_HYPOTHESIS`
- **유발 시퀀스**: 일별 합산 전표 15건 생성 또는 ERP 콜드스타트/10초 503 순단 시 인라인 1.5초 예산이 소진되어 잔여 아웃박스가 PENDING/FAILED(30초 백오프)로 남고, 서버리스에 주기 드레인 스케줄러가 없어 추가 요청이 없으면 5분 유예 후 대사 MISMATCHED·기간 마감 차단 발생 가능.
- **기존 피트니스 함수 사각지대**: 기존 통합 테스트는 테스트 스레드가 명시적으로 relayPendingForTenant()를 재호출하므로 서버리스 인라인 1.5초 예산 초과 후 주기 스케줄러 부재로 잔여 행이 고착되는 경로를 재현하지 않음.
- **권장 회귀 테스트 및 조치**: 예산 초과/지연 잔여 행 발생 시 Pub/Sub 푸시 또는 synthetic-traffic.yml 6시간 주기 유지보수 드레인 연동 및 ServerlessInlineOutboxListener 15건 초과 수렴 테스트 추가.

### LLM-BREAK-05. Tier 1/2 다중 인스턴스 Valkey 순단 중 회계 기간 재개방 시 타 인스턴스(pod-b)가 최대 1,035초간 구 마감 리포트를 서빙하는 스플릿 브레인

- **심각도 / 근거 / 상태**: `HIGH` · `GROUNDED` · `MITIGATED_BY_TEST`
- **유발 시퀀스**: Valkey 순단 중 pod-a가 회계 기간을 재개방하면 pendingGenerationFloors가 pod-a 힙에만 남아 복구 후 pod-b가 Valkey 구 세대(g=1)와 캐싱된 period-watermark를 그대로 반환할 수 있었음.
- **기존 피트니스 함수 사각지대**: 기존 Valkey 통합 테스트가 동일 JVM 인스턴스(pod-a)에서만 복구 후 조회를 검증함.
- **권장 회귀 테스트 및 조치**: ClosedMonthSummaryService.isEntireSpannedCalendarRangeClosed 직접 DB 조회 전환 + TwoTierCacheService/CentralValkeyGenerationCoordinator 영속 cache_versions 바닥값 동기화 + RuntimeResilienceAndValkeyHardeningIntegrationTest 2-노드(pod-a/pod-b) 테스트로 완화 완료.

### LLM-BREAK-06. Cloud SQL 비슈퍼유저 권한 경계에서 V22 NOSUPERUSER 실패(42501)가 동일 블록 내 settlebook_app 역할 타임아웃 설정 3종을 삼키는 결함

- **심각도 / 근거 / 상태**: `HIGH` · `GROUNDED` · `MITIGATED_BY_TEST`
- **유발 시퀀스**: Cloud SQL의 settlebook_admin(cloudsqlsuperuser)은 진정한 SUPERUSER가 아니므로 V22:25의 NOSUPERUSER/NOBYPASSRLS가 42501을 발생시켜 같은 BEGIN..EXCEPTION 블록의 statement_timeout/lock_timeout/idle_in_transaction_session_timeout 적용을 통째로 건너뜀.
- **기존 피트니스 함수 사각지대**: 로컬 Testcontainers PostgreSQL 18은 SUPERUSER로 Flyway를 실행해 42501 예외 분기를 타지 않았음.
- **권장 회귀 테스트 및 조치**: V24__decouple_role_timeouts_from_superuser_alter.sql에서 각 타임아웃과 NOCREATEDB/NOCREATEROLE을 독립 예외 블록으로 분리 적용하고 InfrastructureAndScaleCycle3IntegrationTest에 비슈퍼유저 CREATEROLE 모의 검증 추가로 완화 완료.

### LLM-BREAK-07. SUPER_ADMIN 테넌트 전환 시 금융 콘솔 7종 훅의 초기 400 및 교차 테넌트 오기입 가설 (레이아웃 키 리마운트 사전 차단 확인)

- **심각도 / 근거 / 상태**: `HIGH` · `GROUNDED` · `MITIGATED_BY_TEST`
- **유발 시퀀스**: SUPER_ADMIN 테넌트 전환 시 하위 훅이 activeTenantId를 직접 구독하지 않으면 구 테넌트 화면 상태에서 신규 테넌트로 쓰기 요청이 발생할 수 있다는 가설.
- **기존 피트니스 함수 사각지대**: 초기 정적 코드 분석 시 개별 훅 파일만 보면 activeTenantId 구독이 보이지 않으나, 상위 레이아웃 authenticated-console-chrome.tsx:48-55가 activeTenantId 확정 전 렌더를 보류하고 132-139행이 <main key={activeTenantId}>로 하위 트리를 강제 언마운트·재마운트함.
- **권장 회귀 테스트 및 조치**: authenticated-console-chrome.tsx의 레이아웃 게이트 및 <main key> 강제 리마운트 격리가 이미 동작 중임을 실코드로 확인 완료.

### LLM-BREAK-08. all-sequential 카나리 배포 시 settlebook-api 무카나리 100% 즉시 승격 및 ci_drift_readonly의 운영 마스터 시크릿 6종 접근 권한 과다

- **심각도 / 근거 / 상태**: `HIGH` · `GROUNDED` · `UNVERIFIED_HYPOTHESIS`
- **유발 시퀀스**: all-sequential 프로덕션 카나리 배포가 settlebook-api를 100% 즉시 승격해 canary-watchdog이 web만 롤백하고 깨진 api를 방치할 수 있으며, 사람 승인 없는 ci_drift_readonly가 secretAccessor 6종과 tfstate 읽기 권한을 보유함.
- **기존 피트니스 함수 사각지대**: FF-ROLLOUT-01은 rollout.json 임계치와 web 카나리 엔진만 검증하고 api 무카나리 승격·연동 롤백을 검증하지 않으며, FF-SEC-09는 3계정 분리만 확인하고 secretAccessor 최소화를 검사하지 않음.
- **권장 회귀 테스트 및 조치**: deploy-cloudrun.yml 2단계(api 카나리 -> web 카나리) 분리·연동 롤백 및 Terraform write-only secret(secret_data_wo) 전환 후 checks.tf에 ci_drift_readonly secretAccessor 0건 단언 추가.

### LLM-SQL-01. JPA(CUD)·jOOQ(복잡 정산 집계)·RLS 배관의 단일 P6DataSource 통합 관측 및 바인딩 민감정보 비노출 검증

- **심각도 / 근거 / 상태**: `MEDIUM` · `GROUNDED` · `MITIGATED_BY_TEST`
- **유발 시퀀스**: 외부 P6Spy 포맷터 샘플처럼 getSqlWithValues()로 바인딩 값을 로깅하거나 Flyway admin DataSource를 혼용하면 개인정보 유출·Jackson 2 충돌·Cloud Logging 비용 폭주가 발생함.
- **기존 피트니스 함수 사각지대**: 기존에는 JDBC 레벨 단일 SQL 블랙박스와 4대 이상 탐지(슬로우·N+1·위험 패턴·오류) 자동 리포팅 체계가 없었음.
- **권장 회귀 테스트 및 조치**: P6DataSource 단일 래핑 + SimpleJdbcEventListener(? 템플릿 전용) + 4대 이상 탐지 + P6SpySqlObservabilityIntegrationTest + generate_sql_telemetry_report.py SHA-256 봉인 게이트로 완화 완료.
