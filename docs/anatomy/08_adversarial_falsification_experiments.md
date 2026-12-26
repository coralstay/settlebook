---
title: 08. 적대적 파괴 검증 16선 (비정상 경로 반증 및 Cycle 1 견고화 실험)
description: '1·2라운드 적대적 감사 10선과 무문맥 블라인드 비정상 경로(Unhappy Path) Cycle 1에서 실재현·봉쇄한 6대 런타임·Valkey·프록시 붕괴 시나리오 반증 실험 가이드'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-26'
---

# 08. 적대적 파괴 검증 16선 (비정상 경로 반증 및 Cycle 1 견고화 실험)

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
