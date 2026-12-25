---
title: 08. 적대적 파괴 검증 10선 (의도적 1줄 파괴 반증 실험)
description: '1·2라운드 적대적 감사에서 적발·수정한 36건의 실전 결함 중 10대 파괴 시나리오를 직접 깨고 복구하며 방어선 실효성을 반증하는 체크리스트'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-25'
---

# 08. 적대적 파괴 검증 10선 (의도적 1줄 파괴 반증 실험)

> 정상 경로 통과에서 멈추지 않고, 공격자 또는 장애 상황이 코드를 어떻게 깨뜨릴 수 있는지 10개 시나리오로 직접 반증한다. Settlebook 1·2라운드 적대적 감사에서 적발·수정한 36건의 결함 중 핵심 10건을 선별했다.

---

## 실전 파괴 시나리오 10선 (1줄 파괴 후 테스트 실패 확인 -> 원복)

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
