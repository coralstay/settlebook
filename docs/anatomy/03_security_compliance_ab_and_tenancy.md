---
title: 03. 보안 · 규제 준수 · B2B 운영 · 유입·A/B·UI 프로필 백엔드
description: '전역 자문 락 계층(Global Advisory Lock Hierarchy), JWT 회전·TOTP MFA, B2B 온보딩·계량, 커널 도메인 이벤트, 유입 귀속(V17)·A/B SRM(V18)·UI 프로필(V19) 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-25'
---

# 03. 보안 · 규제 준수 · B2B 운영 · 유입 귀속 · A/B · UI 프로필 백엔드

> 전역 자문 락 계층(Global Advisory Lock Hierarchy), RS256 다중 키 회전·TOTP 다중 인증·웹훅 HMAC 검증, Cloud Run OIDC 서비스 간 인증, 순수 커널 도메인 이벤트, 유입 귀속(V17)·2단계 A/B 노출 및 SRM(V18)·테넌트 UI 프로필(V19)을 역추적한다.

---

## 핵심 불변식: 전역 자문 락 계층 (Global Advisory Lock Hierarchy)

교착 상태(`SQLSTATE 40P01`)를 구조적으로 제거하기 위해 모든 인증·관리자·컴플라이언스 트랜잭션은 아래 단방향 순서로만 잠금을 획득한다.

```text
1. tenant-offboard:<tenantId>
 -> 2. admin-users:<tenantId>
 -> 3. user-sessions:<userId> (ID 오름차순)
 -> 4. refresh-family:<familyId>
 -> 5. users 행 잠금 (ID 오름차순)
 -> 6. refresh_tokens 행 갱신
```

---

## 의존성 역추적 순서 (1단계 -> 4단계)

### 1단계: 인증, 세션 회전, TOTP 다중 인증, 웹훅 서명 및 속도 제한 (`security/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 1-1 | [SecurityConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) · [ApiRateLimitFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java) | 경로별 역할 기반 접근 제어(RBAC), 전용 `analytics` 속도 제한 티어(60회/분, 버스트 20) 분리 |
| 1-2 | [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [SessionTokenService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SessionTokenService.java) · [SecondFactorVerificationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SecondFactorVerificationService.java) · [RefreshTokenRevocationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/RefreshTokenRevocationService.java) | 로그인 오케스트레이터와 토큰 수명주기·2단계 검증 책임 분리, Refresh Token Family 재사용 탐지 및 전역 락 순서 준수 |
| 1-3 | [AccountSecurityService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccountSecurityService.java) · [TotpAuthenticator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/TotpAuthenticator.java) | RFC 6238 TOTP(Time-Based One-Time Password) 등록·검증, 활성 세션 개별 해지 |
| 1-4 | [WebhookCredentialResolver.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/WebhookCredentialResolver.java) · [WebhookSignatureVerificationFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java) | HMAC-SHA256 상수 시간 비교, `toString()` 비밀키 마스킹, 이중 키 무중단 로테이션 |

### 2단계: B2B 테넌트 원자적 온보딩, 오프보딩, 사용량 계량, Cloud Run OIDC (`admin/`, `voucher/`, `audit/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [TenantOnboardingService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantOnboardingService.java) | `SUPER_ADMIN` 전용 단일 트랜잭션 온보딩: 테넌트 + 최초 관리자 + 기본 매장 + KST 자정 기준 초기 규칙 + 웹훅 시크릿 원자 생성 |
| 2-2 | [TenantComplianceService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantComplianceService.java) · [AdminService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/AdminService.java) · [AdminRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/infra/AdminRepository.java) | 개인정보보호법 파기/오프보딩 상태 전이(`TenantEntity.transitionStatus`), 월별 주문·원장·전표·사용자 사용량 계량(`usage-meter`) |
| 2-3 | [AdminController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/api/AdminController.java) · [AdminViews.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/AdminViews.java) · [SecurityAuditService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/audit/application/SecurityAuditService.java) | `POST /api/v1/admin/tenants/onboard`, `GET /api/v1/admin/compliance/usage-meter`, 불변 보안 감사 기록 |
| 2-4 | [ErpClientProperties.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientProperties.java) · [ErpClientConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/voucher/infra/ErpClientConfig.java) | GCP Metadata Server Cloud Run OIDC ID 토큰 캐싱(`AtomicReference`), JWT `exp - 60s` 선제 갱신, 401/403 1회 재시도, `Redirect.NEVER` 서버 측 요청 위조(SSRF) 방어 |

### 3단계: 순수 커널 이벤트, 유입 귀속(`V17`), A/B 수명 주기·SRM(`V18`), 테넌트 UI 프로필(`V19`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [UserAuthenticatedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/UserAuthenticatedEvent.java) · [TenantOnboardedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/TenantOnboardedEvent.java) | 외부 프레임워크 무의존 순수 Java `record` 도메인 이벤트, 개인정보 제외, 트랜잭션 커밋 후 발행 |
| 3-2 | [FeatureKey.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/FeatureKey.java) · [FeatureFlagDefinition.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/FeatureFlagDefinition.java) · [FeatureFlagService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java) · [CapabilitiesController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/api/CapabilitiesController.java) · [ProgrammableOpenFeatureProvider.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/ProgrammableOpenFeatureProvider.java) | CNCF OpenFeature 기반 코호트 결정론적 버킷 배정 + `SUPER_ADMIN` 전용 `?tenantId=` 컨텍스트 전환 기능 평가 |
| 3-3 | [UxTelemetryEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/UxTelemetryEventEntity.java) · [AcquisitionTouchEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/AcquisitionTouchEntity.java) · [VisitorIdentityLinkEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/VisitorIdentityLinkEntity.java) · [TenantAbExperimentEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/TenantAbExperimentEntity.java) | `analytics` 컨텍스트 전용 영속성 격리(`analytics/infra/persistence/`), 추가 전용 텔레메트리·유입 터치·신원 연결 + JSONB 변형 페이로드 |
| 3-4 | [PublicAcquisitionController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java) · [AcquisitionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AcquisitionService.java) · [AcquisitionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java) · [AcquisitionIdentityStitchingListener.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AcquisitionIdentityStitchingListener.java) | 비인증 `/api/v1/public/tenants/{tenantCode}` 유입 부트스트랩·터치 기록 + `UserAuthenticatedEvent` 구독을 통한 익명 방문자-로그인 사용자 신원 연결 |
| 3-5 | [UxAnalyticsViews.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsViews.java) · [UxAnalyticsRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java) · [AbExperimentStatistics.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) | 순수 jOOQ SQL 집계(Intent-to-Treat 노출 분모 + 대상 CTA 필터링 + 교차 버킷 제외) 및 피어슨 카이제곱 SRM 검정 |
| 3-6 | [UxAnalyticsService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java) · [TenantExperimentRegistryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/TenantExperimentRegistryService.java) · [ExperimentRolloutControlService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/ExperimentRolloutControlService.java) · [UxAnalyticsController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java) | 실험 레지스트리 CRUD와 런타임 롤아웃 제어 분리, 2단계 노출(`ASSIGNED`/`VIEWED`), [ExperimentRolloutOverrideLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/ExperimentRolloutOverrideLookup.java) · [TenantExperimentRegistryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/TenantExperimentRegistryLookup.java) 포트 |
| 3-7 | [TenantUiProfileEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantUiProfileEntity.java) · [TenantUiProfileLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/TenantUiProfileLookup.java) · [TenantUiProfileService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantUiProfileService.java) · [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) · [TenantDirectoryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantDirectoryService.java) | 데이터베이스 기반 테넌트 UI 프로필, `TenantDirectoryLookup` 읽기 전용 포트를 통한 컨텍스트 협업, 허용 팔레트 5종·7개 기능 권한 관리 |

### 4단계: 통합·계약 테스트, 가드레일 워치독 및 OpenAPI 3.1 스냅샷 동기화

| 순서 | 테스트 / 계약 파일 | 검증 대상 |
| :--- | :--- | :--- |
| 4-1 | [ComplianceHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ComplianceHardeningIntegrationTest.java) · [TenantUiProfileIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/TenantUiProfileIntegrationTest.java) | 테넌트 온보딩·오프보딩, 사용량 계량, TOTP MFA, 테넌트 UI 프로필 조회·수정·기능 권한 반영 |
| 4-2 | [AcquisitionAttributionIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/AcquisitionAttributionIntegrationTest.java) · [UxAnalyticsIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UxAnalyticsIntegrationTest.java) | 공개 `/tenants/{tenantCode}` 유입·신원 연결·퍼널 집계, 2단계 노출, 실험 `PATCH`/`archive`/`restore`, SRM·교차 버킷 제외, 행 수준 보안 격리 |
| 4-3 | [DtoContractGuardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/DtoContractGuardTest.java) · [OpenApiContractSnapshotTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/OpenApiContractSnapshotTest.java) · [settlebook-v1.openapi.json](../../contracts/openapi/settlebook-v1.openapi.json) | 요청/응답 DTO 널 안전성·경계값 및 OpenAPI 3.1.0 1:1 스냅샷 일치 |
| 4-4 | [evaluate_ab_guardrail.py](../../scripts/evaluate_ab_guardrail.py) · [ab-guardrail-watchdog.yml](../../.github/workflows/ab-guardrail-watchdog.yml) · [SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md](../SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | SRM 위반 즉시 롤백 게이트 + 다중 테넌트 일괄 순회 워치독 + 개인정보보호법·KISA 추적표 |

---

## 통과 확인 명령

```bash
./backend/gradlew -p backend :settlebook-api:test \
  --tests "com.settlebook.api.ComplianceHardeningIntegrationTest" \
  --tests "com.settlebook.api.AcquisitionAttributionIntegrationTest" \
  --tests "com.settlebook.api.UxAnalyticsIntegrationTest" \
  --tests "com.settlebook.api.TenantUiProfileIntegrationTest" \
  --tests "com.settlebook.api.DtoContractGuardTest" \
  --tests "com.settlebook.api.OpenApiContractSnapshotTest"
```

- **확인 기준**: 6개 통합·계약 스위트 전체 통과, 실패 0건.
- **다음 장**: [04. Bulletproof React 프론트엔드 구조와 기계적 가드레일](04_frontend_bulletproof_and_guardrails.md)
