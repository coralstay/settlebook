---
title: 'B5. 다중 테넌트 온보딩 · 규칙 버전 · 규제 감사 · 오프보딩'
description: '고객사 수명주기, 버전 관리 정산 규칙, 개인정보 보호 접속기록 점검, 즉시 파기·캐시 퇴출'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-02'
---

# B5. 다중 테넌트 온보딩 · 규칙 버전 · 규제 감사 · 오프보딩

<!-- [왜] B2B SaaS 환경에서 고객사별 계약 규칙 변경 이력을 보존하고, 개인정보 보호법·클라우드컴퓨팅법의 접속기록 점검·데이터 이식·즉시 파기 의무를 코드로 충족해야 한다. -->
<!-- [동작] SUPER_ADMIN 온보딩으로 고객사·점포·관리자를 생성하고, 버전 관리 정산 규칙·AES-256-GCM 웹훅 비밀키·UI 프로필·개인정보 보호법 접속기록 월간 점검·테넌트 이식 내보내기·해지 오프보딩을 관리한다. -->
<!-- [확인] ./backend/gradlew -p backend :settlebook-api:test --tests '*ComplianceHardeningIntegrationTest*', python3 scripts/verification/verify_formal_invariants_z3.py --check 및 python3 scripts/docs/sync_use_cases.py --check --strict로 검증한다. -->
<!-- [한계] 상용 고객사 전환 시 자동 주기 키 회전(KMS)과 별도 공용 도메인 연결이 추가로 필요하다. -->

> 관점: **1. 비즈니스 유즈케이스 관점** · 상위 허브: [`docs/specs/slices/README.md`](README.md) · 단일 정본: [`catalog.json`](../use-cases/catalog.json)

**요약**: SUPER_ADMIN 온보딩으로 고객사·점포·관리자를 생성하고, 버전 관리 정산 규칙·AES-256-GCM 웹훅 비밀키·UI 프로필·개인정보 보호법 접속기록 월간 점검·테넌트 이식 내보내기·해지 오프보딩을 관리한다.

## 1. 흐름 도식

```mermaid
flowchart LR
  SA["SUPER_ADMIN"] -->|"온보딩"| Onb["TenantOnboardingService"]
  Onb --> TA["TENANT_ADMIN"]
  TA --> Rules["TenantRuleController (버전 불변 규칙)"]
  TA --> Audit["AdminComplianceController (접속기록·이식·오프보딩)"]
  Audit -->|"해지 시"| Evict["비식별 파기 + 캐시 에포크 즉시 퇴출"]
```

## 2. 왜 필요하고 어떻게 동작하는가 (`Why · How`)

- **왜 필요한가**: B2B SaaS 환경에서 고객사별 계약 규칙 변경 이력을 보존하고, 개인정보 보호법·클라우드컴퓨팅법의 접속기록 점검·데이터 이식·즉시 파기 의무를 코드로 충족해야 한다.
- **동작 순서**:
  1. AdminController가 SUPER_ADMIN 전용 테넌트 온보딩과 TENANT_ADMIN 점포·사용자·웹훅 비밀키 회전·UI 프로필 설정을 제공한다.
  2. TenantRuleController가 버전별 정산 규칙(SettlementRuleSpec) 미리보기와 신규 불변 버전 발행을 처리한다.
  3. AdminComplianceController가 개인정보 접속기록 조회·이상행위 5종 탐지·월간 점검 서명·CSV 내보내기·사용량 계량·테넌트 이식·오프보딩 파기를 수행한다.
  4. 오프보딩 시 TenantComplianceService가 개인정보 비식별 파기와 동시에 BEFORE_COMMIT 캐시 에포크 증가 및 AFTER_COMMIT 즉시 퇴출을 트리거한다.

## 3. 관여 액터 및 코드 진입 카드 (5~9개 핵심 파일)

### 관여 액터

- **플랫폼 총괄 관리자 (SUPER_ADMIN)** (`ROLE_SUPER_ADMIN`) — RS256 JWT + TOTP MFA + X-Tenant-Id 전환
- **고객사 정산·보안 관리자 (TENANT_ADMIN)** (`ROLE_TENANT_ADMIN`) — RS256 JWT + TOTP MFA + PostgreSQL FORCE RLS
- **재무 읽기 전용 검토자 (FINANCE_VIEWER)** (`ROLE_FINANCE_VIEWER`) — RS256 JWT + 읽기 전용 @PreAuthorize 가드
- **공개 방문자 · CI/CD 운영 자동화 (GitHub Actions OIDC)** (`PUBLIC_AND_CICD`) — 비인증 공개 포털 / 최소 권한 WIF 3계정 (deployer · rollback · drift-ro)

### 핵심 코드 파일 (실행·의존 순서)

- [`AdminController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java`)
- [`AdminComplianceController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminComplianceController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminComplianceController.java`)
- [`TenantOnboardingService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java`)
- [`TenantComplianceService.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java`)
- [`TenantRuleController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/settlement/api/TenantRuleController.java`)
- [`SettlementRuleSpec.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/settlement/domain/rule/SettlementRuleSpec.java`)
- [`MaintenanceController.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/maintenance/api/MaintenanceController.java`)
- [`SecurityAuditAnomalyAnalyzer.java`](../../../backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditAnomalyAnalyzer.java) (`backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditAnomalyAnalyzer.java`)

## 4. 연결된 계약 · 테이블 · 워크플로 · 화면

| 자산 분류 | 연결 항목 |
| :--- | :--- |
| **API 경로** | `/api/v1/admin/tenants/onboard`, `/api/v1/admin/stores`, `/api/v1/admin/stores/{storeId}`, `/api/v1/admin/users`, `/api/v1/admin/users/{userId}`, `/api/v1/admin/users/{userId}/unlock`, `/api/v1/admin/users/{userId}/reset-mfa`, `/api/v1/admin/ui-profile`, `/api/v1/admin/webhook-secrets`, `/api/v1/admin/webhook-secrets/rotate`, `/api/v1/admin/ops/status`, `/api/v1/admin/audit-logs`, `/api/v1/admin/audit-logs/summary`, `/api/v1/admin/audit-logs/inspections`, `/api/v1/admin/audit-logs/export.csv`, `/api/v1/admin/compliance/usage-meter`, `/api/v1/admin/compliance/tenant-export`, `/api/v1/admin/compliance/offboard`, `/api/v1/admin/maintenance/retention`, `/api/v1/rules`, `/api/v1/rules/effective`, `/api/v1/rules/preview`, `/api/v1/public/tenants/{tenantCode}` |
| **PostgreSQL 18 테이블** | `tenants`, `users`, `stores`, `tenant_settlement_rules`, `tenant_webhook_secrets`, `tenant_ui_profiles`, `security_audit_logs` |
| **GitHub Actions 워크플로** | 없음 |
| **Next.js 화면 라우트** | `/admin`, `/rules`, `/tenants/[tenantCode]` |

## 5. 정형 검증 · 테스트 명령 · 정본 문서 · 참고 도서

- **정형 · 아키텍처 불변식**:
  - `Z3:rbac_super_admin_exclusive_onboard`
  - `Z3:rbac_admin_routes_deny_anonymous_and_viewer`
  - `Z3:royalty_tier_monotonicity_and_disjointness`
- **즉시 검증 명령**:
  ```bash
  ./backend/gradlew -p backend :settlebook-api:test --tests '*ComplianceHardeningIntegrationTest*'
  python3 scripts/verification/verify_formal_invariants_z3.py --check
  ```
- **연계 정본 문서**:
  - [`docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md`](../../../docs/reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)
  - [`docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md`](../../../docs/adr/0010-realtime-jwt-revocation-and-fail-closed-runtime-proxy.md)
  - [`docs/anatomy/03_security_compliance_ab_and_tenancy.md`](../../../docs/anatomy/03_security_compliance_ab_and_tenancy.md)
- **1차 참고 도서 · 기준 원전**:
  - Building Secure and Reliable Systems — 최소 권한·테넌트 격리·감사 로깅
  - Cloud Native (보리스 숄 외) — 6.3 보안 강화(계정·테넌트 분리, RBAC, 비밀정보 저장)

## 6. 적용 경계 및 한계

- 상용 고객사 전환 시 자동 주기 키 회전(KMS)과 별도 공용 도메인 연결이 추가로 필요하다.
