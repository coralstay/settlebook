---
title: 08. 적대적 파괴 검증 24선 (비정상 경로 반증 및 Cycle 1·2 견고화 실험)
description: '1·2라운드 적대적 감사 10선과 무문맥 블라인드 비정상 경로(Unhappy Path) Cycle 1(6선)·Cycle 2(8선)에서 실재현·봉쇄한 런타임·보안·원장·전표·대사 붕괴 시나리오 반증 실험 가이드'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-26'
---

# 08. 적대적 파괴 검증 24선 (비정상 경로 반증 및 Cycle 1·2 견고화 실험)

> 정상 경로(Happy Path) 통과에서 멈추지 않고, **선행 작업 기억이 전혀 없는 무문맥(Zero-Context) 블라인드 파괴자**와 실부하·장애 주입을 통해 시스템이 정확히 어느 지점에서 무너지는지 재현한 뒤 근본 원인을 견고화하고 영구 회귀 테스트로 봉쇄한다.

---

## 1부. 핵심 불변식 1줄 파괴 시나리오 10선 (1·2라운드 감사)

각 항목의 방어 코드를 잠시 비활성화하거나 우회 입력을 주입해 검증 테스트가 실제로 실패(결함 포착)하는지 확인한 뒤 원복한다.

| 번호 | 공격 / 장애 시나리오 | 방어 위치 | 검증 테스트 |
| :--- | :--- | :--- | :--- |
| 1 | 프록시 경로 탈출 (`/sim/%2e%2e/api/v1/admin`, `\`, `%2f`) | [runtime-proxy.ts](../../frontend/src/lib/runtime-proxy.ts) · [proxy.ts](../../frontend/src/proxy.ts) | [proxy.test.ts](../../frontend/src/proxy.test.ts) |
| 2 | 비활성 피처 플래그(`chaos_simulator=false`) 상태에서 시뮬레이터 변경 API 직접 호출 | [proxy.ts](../../frontend/src/proxy.ts) | [proxy.test.ts](../../frontend/src/proxy.test.ts) |
| 3 | Cloud SQL `rolbypassrls = false` 환경에서 RLS 테이블을 건드리는 Flyway 백필 실행 | [V12__ddd_optimistic_locking_and_settlement_integrity.sql](../../backend/settlebook-api/src/main/resources/db/migration/V12__ddd_optimistic_locking_and_settlement_integrity.sql) | [SettlementIntegrityRegressionTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SettlementIntegrityRegressionTest.java) |
| 4 | 동시 관리자 사용자 변경 + 세션 해지 + 테넌트 오프보딩 간 AB-BA 교착(`SQLSTATE 40P01`) | [AdminService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/AdminService.java) · [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [TenantComplianceService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java) | [ComplianceHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ComplianceHardeningIntegrationTest.java) |
| 5 | 두 트랜잭션이 같은 주문·회계기간을 동시에 수정할 때 갱신 유실(`@Version` -> HTTP `409 Conflict`) | [GlobalExceptionHandler.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) | [SettlementIntegrityRegressionTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SettlementIntegrityRegressionTest.java) |
| 6 | A/B 리포트에서 한 세션이 `control`과 `treatment`에 동시 노출된 교차 오염 + 대량 행 힙 OOM | [UxAnalyticsRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java) | [UxAnalyticsIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UxAnalyticsIntegrationTest.java) |
| 7 | CSV 내보내기 셀 선행 유니코드 공백(`\u00A0`, `\uFEFF`) + `=HYPERLINK(...)` 수식 주입 | [CsvCellSanitizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/CsvCellSanitizer.java) | [UxAnalyticsIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UxAnalyticsIntegrationTest.java) |
| 8 | UX 클릭 추적 시 `mailto:` / `tel:` / 외부 URL / 주문 UUID 유출 + 옵트아웃 직후 언마운트 플러시 전송 | [tracker.ts](../../frontend/src/lib/ux-telemetry/tracker.ts) · [ux-telemetry-provider.tsx](../../frontend/src/features/analytics/components/ux-telemetry-provider.tsx) | [tracker.test.ts](../../frontend/src/lib/ux-telemetry/tracker.test.ts) |
| 9 | Cloud Run OIDC 인터셉터 토큰 만료 · 리다이렉트 SSRF · userinfo 포함 URL 주입 | [ErpClientConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java) | [VoucherDispatchSafeguardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/voucher/application/VoucherDispatchSafeguardTest.java) |
| 10 | Terraform `.tfvars` 블록 주석(`/* */`)·히어독(`<<EOF`)·중복 키·`localhost` 웹훅으로 전환 게이트 우회 | [check_prod_cutover_readiness.py](../../scripts/check_prod_cutover_readiness.py) | [test_check_prod_cutover_readiness.py](../../scripts/test_check_prod_cutover_readiness.py) |

---

## 2부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 1 (6선)

각 시나리오는 `1) 어떻게 무너졌는가 -> 2) 무엇으로 고쳤는가 -> 3) 어떤 테스트로 봉쇄했는가` 3단 순서로 읽는다.

| 번호 | 1) 재현된 붕괴 시나리오 (Unhappy Path) | 2) 근본 견고화 조치 (방어 위치) | 3) 영구 봉쇄 회귀 테스트 |
| :---: | :--- | :--- | :--- |
| 11 | **HikariCP `pool=4` 4스레드 동시 `/api/v1/auth/refresh` 자기 교착**: 외부 쓰기 트랜잭션 안에서 `TenantDirectoryService.findById`(`REQUIRES_NEW`)가 두 번째 커넥션을 요구해 `4/4` 동시 요청이 커넥션 풀을 영구 교착 | [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) · [TenantDirectoryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantDirectoryService.java) · [SessionTokenService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SessionTokenService.java) (`REQUIRED` 참여 조회 전환) | [PoolSaturationAndForwardedIpIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/PoolSaturationAndForwardedIpIntegrationTest.java) |
| 12 | **실풀 고갈 시 `HTTP 500` 209건 유출 (API + 웹훅 필터)**: `JpaTransactionManager`의 `CannotCreateTransactionException`과 `WebhookSignatureVerificationFilter` 예외가 `GlobalExceptionHandler`를 통과해 `503 Retry-After: 2` 대신 `500` 반환 | [DatabaseSaturationDetector.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/DatabaseSaturationDetector.java) · [GlobalExceptionHandler.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/GlobalExceptionHandler.java) · [WebhookSignatureVerificationFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java) (`503 Retry-After: 2` + `db_saturation_503`) | [DatabaseSaturationDetectorTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/kernel/DatabaseSaturationDetectorTest.java) · [PoolSaturationAndForwardedIpIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/PoolSaturationAndForwardedIpIntegrationTest.java) |
| 13 | **`X-Forwarded-For` 좌측 IP 회전으로 429 속도 제한 20/20 우회 및 감사 로그 IP 위조**: `forward-headers-strategy: framework`가 공격자 조작 좌측 IP를 신뢰해 로그인 무차별 대입 차단과 `security_audit_logs.client_ip` 무력화 | [application.yaml](../../backend/settlebook-api/src/main/resources/application.yaml) (`server.forward-headers-strategy: native` + Tomcat `RemoteIpValve` 우측 신뢰 프록시 박피) | [PoolSaturationAndForwardedIpIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/PoolSaturationAndForwardedIpIntegrationTest.java) |
| 14 | **서버리스 `inline-flush=true` 동시 웹훅 50스레드 풀 스탬피드 및 `PT0S` 90초 임대 고착**: 50건 무제한 인라인 중계로 `max 13.69s` 지연 발생 및 예산 초과 시 0초 지연 예외로 미처리 행 90초 잠김 | [ServerlessInlineOutboxListener.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/ServerlessInlineOutboxListener.java) · [OutboxRelayWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/application/OutboxRelayWorker.java) · [OutboxMessage.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/domain/OutboxMessage.java) (테넌트당 `Semaphore(1)` · 유계 배치 10 · 1,500ms 예산 · `releaseLeaseForImmediateRetry`) | [ServerlessInlineOutboxListenerTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ServerlessInlineOutboxListenerTest.java) |
| 15 | **중앙 Valkey(A안) 6대 장애 붕괴**: `50ms` GC 멈춤 시 `22,657`회 회로 차단기 오발, Fail-Open 중 무효화 유실, `FLUSHALL`/재기동 `0->1` 구데이터 오염, 손상 JSON 무한 미스, 사설 CA TLS·Tier 2 클러스터 미지원 | [CentralValkeyGenerationCoordinator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/CentralValkeyGenerationCoordinator.java) · [ValkeyClientFactory.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeyClientFactory.java) · [ValkeySharedKeyValueCacheAdapter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/infra/ValkeySharedKeyValueCacheAdapter.java) · [valkey.tf](../../infra/terraform/valkey.tf) (`MGET` 단일 RTT · `150ms` 타임아웃 · 조건부 Lua · 사설 CA PEM) | [RuntimeResilienceAndValkeyHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/RuntimeResilienceAndValkeyHardeningIntegrationTest.java) · [gcp_stack.tftest.hcl](../../infra/terraform/tests/gcp_stack.tftest.hcl) |
| 16 | **마감 월 캐시 동시 재개방(TOCTOU) 오염 및 500건 초과 월 무음 절단**: 6개 매장 × 3플랫폼 × 31일(`558`행) 조회 시 `LIMIT 500`으로 58행이 무음 절단되고 3열 tie-breaker 미정렬 발생 | [ClosedMonthSummaryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ClosedMonthSummaryService.java) · [SettlementReportRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/SettlementReportRepository.java) (단일 TX `closedThroughDate` 원자 재검증 · 5,000건 상한 우회 · 3열 결정적 정렬) | [RuntimeResilienceAndValkeyHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/RuntimeResilienceAndValkeyHardeningIntegrationTest.java) |

---

## 3부. 무문맥 블라인드 비정상 경로(Unhappy Path) 파괴·견고화 — Cycle 2 (8선)

보안·권한 회수·다중 인증 동시성·복식부기 오버플로·Pub/Sub 백프레셔·1/2계층 대사 결함 8종을 수정하고, 2차 블라인드 검증 에이전트 2기가 적출한 9건(퍼센트 인코딩 우회 P0·Spring `AFTER_COMMIT` RLS 충돌 P1·`HALF_OPEN` 헬스 프로브 소모 P1 등)까지 같은 사이클에서 일괄 봉쇄했다.

| 번호 | 1) 재현된 붕괴 시나리오 (Unhappy Path) | 2) 근본 견고화 조치 (방어 위치) | 3) 영구 봉쇄 회귀 테스트 |
| :---: | :--- | :--- | :--- |
| 17 | **미만료 RS256 JWT 회수 공백 및 퍼센트 인코딩(`/%61pi/...`, `/api/v1/%61dmin/...`) 필터 우회**: 강등·비활성화·비밀번호 변경·로그아웃·오프보딩 후 최대 15분간 구 토큰 유효, 원시 `getRequestURI()` 검사로 비예약 퍼센트 인코딩 경로가 `ApiRateLimitFilter`와 0ms DB 회수 우회 | [AccessTokenPrincipalVerifier.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java) · [JwtTenantContextFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java) · [SecurityRequestPathNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java) · [ApiRateLimitFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java) (`sid`/`pwd_ver` 0ms 검증 · `PathContainer` 정규화 · 세대 카운터 캐시 부활 차단) | [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) · [RateLimitFilterTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/security/infra/filter/RateLimitFilterTest.java) |
| 18 | **4스레드 동시 MFA 1회용 복구코드 재전송·교차 부활, 오프락 BCrypt TOCTOU 및 기활성 `/mfa/totp/verify` 백업코드 탈취**: 락 밖 사전 계산으로 동일 코드 `4/4` 성공·교차 소진 부활, 비밀번호 변경 경합 중 구 비밀번호 로그인 성공, 기활성 계정 재검증 시 비밀번호 없이 8개 평문 복구코드 재발급 | [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [SecondFactorVerificationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SecondFactorVerificationService.java) · [AccountSecurityService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccountSecurityService.java) (`FOR UPDATE` 원자 복구코드 소진 · `passwordHash/passwordChangedAt` 재검증 · `isTotpEnabled` 409 차단 + 실패 잠금) | [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |
| 19 | **테넌트 오프보딩 `AFTER_COMMIT` L4/Valkey 퇴출 무음 유실 및 `settlebook_app` `cache_versions` RLS 충돌(`42501`)**: `AbstractPlatformTransactionManager`의 `afterCompletion` 시점에는 PG RLS 컨텍스트가 해제되었으나 `isSynchronizationActive=true`가 남아 `cache_versions` 쓰기 실패 및 CDN 퍼지 중단 발생 | [TenantOffboardingCacheInvalidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TenantOffboardingCacheInvalidator.java) · [TwoTierCacheService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TwoTierCacheService.java) (`BEFORE_COMMIT` RLS 내 에포크 증가 + `AFTER_COMMIT` `evictNamespaceImmediately` 개별 격리 실행) | [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |
| 20 | **수동 보정 64비트 정수 오버플로(`5e18 KRW × 2`) 및 취소 웹훅 선행 잠금 누락**: 상한 부재로 `ReconciliationSnapshot` 합산 시 `ArithmeticException` 500 발생, `ORDER_CANCELLED`가 잠금 전에 `raw_events`를 삽입해 교착·지연 취소 영업일 경합 가능 | [AccountingPeriodService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/application/AccountingPeriodService.java) · [AccountingController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/accounting/api/AccountingController.java) · [DeliveryEventIngestionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) (건당 10조 원 상한 400 차단 · `ORDER_CANCELLED` 선행 잠금 획득 · 부분 환불 금액 충돌 409 + 교차일 멱등성 유지) | [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |
| 21 | **Pub/Sub 백프레셔 보류 NACK 폭풍 및 `HALF_OPEN` 자동 복구 워커의 정상 전표 `DEAD_LETTER` 희생**: ERP 장애 시 회로 차단기 개방 보류를 5회 NACK해 DLT 격리, 장기 장애 중 30초마다 `HALF_OPEN` 프로브로 정상 보류 전표 `attemptCount` 소진 | [PubSubVoucherSubscriber.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/outbox/infra/PubSubVoucherSubscriber.java) · [ErpVoucherGateway.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java) · [VoucherDispatchService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/VoucherDispatchService.java) · [DeferredVoucherRecoveryWorker.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/application/DeferredVoucherRecoveryWorker.java) (백프레셔 보류 ACK + `HALF_OPEN` 읽기 전용 헬스 프로브 + 재시도 전 조회 차단기 적용) | [PubSubVoucherSubscriberTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/outbox/application/PubSubVoucherSubscriberTest.java) · [VoucherDispatchSafeguardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/voucher/application/VoucherDispatchSafeguardTest.java) |
| 22 | **1계층 대사 진행 중 전표의 실금액 괴리 은폐 및 아웃박스 사서함(`DEAD_LETTER`) 사각지대**: 무관한 1건의 `PENDING` 전표가 `50,000 KRW` 미설명 괴리를 비경보(`alertable=false`)로 은폐하고, 사서함 아웃박스 건수가 미집계(또는 전표 `SENT` 복구 후 영구 오탐) | [ReconciliationSnapshot.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/domain/ReconciliationSnapshot.java) · [ReconciliationAggregationRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ReconciliationAggregationRepository.java) (유형별 `unexplainedLedgerVsErpDrift` 선판정 + 비전송 `deadLetterOutboxCount` 경보) | [DomainModelInvariantTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/DomainModelInvariantTest.java) · [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |
| 23 | **2계층 외부 정본 대사: T1->T2 찢어진 스냅샷 거짓 고아 경보, 진행 중 금액 변조 미검증, `idempotencyKey` 누락 수동 ERP 전표 무음 탈락**: 외부 수동 전표가 필터링되어 `MATCHED` 거짓 음성 발생, 동시 생성 전표는 거짓 고아 경보 유발 | [ReconciliationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ReconciliationService.java) · [ExternalReconciliationSourceRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/infra/ExternalReconciliationSourceRepository.java) · [ExternalReconciliationEvaluator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluator.java) · [ErpVoucherGateway.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpVoucherGateway.java) (T3 후검증 · 진행 중 금액 비교 · `MISSING_IDEMPOTENCY_KEY:` 합성 키 보존) | [ExternalReconciliationEvaluatorUnitTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/reconciliation/application/ExternalReconciliationEvaluatorUnitTest.java) · [VoucherDispatchSafeguardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/voucher/application/VoucherDispatchSafeguardTest.java) |
| 24 | **운영 평문 시크릿 Fail-Open, 동시 `ORDER_CANCELLED` 마감 경합, 하이픈 테넌트 포털 404, `ARCHIVED` 테넌트 보존 정리 누락**: 운영 암호화 키 누락 시 평문 저장, 취소 원시 이벤트-역분개 파티션 분리, `BURGER-LAB` 포털 404, 해지 테넌트 아웃박스·텔레메트리 영구 잔존 | [WebhookSecretCipher.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/WebhookSecretCipher.java) · [DeliveryEventIngestionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/ingestion/application/DeliveryEventIngestionService.java) · [AcquisitionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AcquisitionService.java) · [MaintenanceRetentionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/infra/MaintenanceRetentionRepository.java) | [WebhookSecretCipherTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/security/application/WebhookSecretCipherTest.java) · [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) |

---

## 최종 무캐시 전체 검증 체크리스트

모든 해부 장과 1줄 파괴·원복 실험을 마친 뒤 아래 명령이 모두 종료 코드 `0`으로 통과하는지 확인한다.

```bash
# 1. 백엔드 전체 무캐시 빌드 + 71 스위트 523건 + ArchUnit 49규칙 + JaCoCo + PITest + 런타임 라이선스
./backend/gradlew -p backend clean check pitest exportRuntimeLicenses --no-build-cache --rerun-tasks

# 2. 프론트엔드 ESLint(0경고) + TypeScript(0오류) + Vitest 307건 + Next.js 빌드 + Playwright E2E
npm --prefix frontend run verify
rm -rf frontend/.next && npm --prefix frontend run test:e2e

# 3. 오픈소스 라이선스 정책(deny=0, unknown=0) + 보안 스캔 + 인프라·스크립트·정적 사이트 검증
python3 scripts/check_license_policy.py \
  --policy license-policy.json \
  --root-license LICENSE \
  --npm-lockfile frontend/package-lock.json \
  --license-manifest backend/settlebook-api/build/reports/licenses/runtime-licenses.json \
  --license-manifest backend/external-simulator/build/reports/licenses/runtime-licenses.json
make lint
make security
make gcp-validate
make test-pricing
make sql-guard
python3 scripts/check_prod_cutover_readiness.py
make site-check

# 4. 기계 실측 리포트 및 docsync 정합성 재검증
make report-check
make tech-stack-check
make docsync-check
```

- **다음 장**: [09. 전체 코드베이스 의존성 역추적·복원 3단계 목표와 자가 점검](09_full_codebase_reconstruction_guide.md)
