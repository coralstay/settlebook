---
title: 03. 보안 · 규제 준수 · B2B 운영 · 유입·A/B·UI 프로필 백엔드
description: '전역 자문 락 계층(Global Advisory Lock Hierarchy), JWT 회전·TOTP MFA, B2B 온보딩·계량, 커널 도메인 이벤트, 유입 귀속(V17)·A/B SRM(V18)·UI 프로필(V19) 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2027-01-02'
---

# 03. 보안 · 규제 준수 · B2B 운영 · 유입 귀속 · A/B · UI 프로필 백엔드

> 전역 자문 락 계층(Global Advisory Lock Hierarchy), RS256 다중 키 회전·`sid`/`pwd_ver` 실시간 회수·`PathContainer` 경로 정규화·TOTP 다중 인증·웹훅 HMAC 검증, 오프보딩 `BEFORE_COMMIT`/`AFTER_COMMIT` 캐시·CDN 무효화, Cloud Run OIDC 서비스 간 인증, 순수 커널 도메인 이벤트, 유입 귀속(V17)·2단계 A/B 노출 및 SRM(V18)·테넌트 UI 프로필(V19)을 역추적한다.

---

## 핵심 불변식: 전역 자문 락 계층 (Global Advisory Lock Hierarchy)

교착 상태(`SQLSTATE 40P01`)를 구조적으로 제거하기 위해 모든 인증·관리자·컴플라이언스 트랜잭션은 아래 단방향 순서로만 잠금을 획득한다.

```text
1. tenant-offboard:<tenantId>
 -> 2. admin-users:<tenantId>
 -> 3. user-sessions:<userId> (ID 오름차순; 로그인·리프레시는 SHARED, 변경·폐기는 EXCLUSIVE)
 -> 4. refresh-family:<familyId>
 -> 5. users 행 잠금 (ID 오름차순)
 -> 6. refresh_tokens 행 갱신
```

---

## 의존성 역추적 순서 (1단계 -> 4단계)

### 1단계: 인증, 실시간 JWT 회수, TOTP 다중 인증, 웹훅 서명 및 속도 제한 (`security/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 1-1 | [SecurityConfig.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/config/SecurityConfig.java) · [SecurityRequestPathNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java) · [ApiRateLimitFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java) | API·Swagger 체인 공통 `ApiRateLimitFilter` + `JwtTenantContextFilter` 배치, Spring `PathContainer` 디코딩 정규화로 퍼센트 인코딩(`/%61pi/...`) 속도 제한·회수 우회 차단, 비밀번호 변경·MFA 검증 `auth` 티어 편입 |
| 1-2 | [AccessTokenPrincipalVerifier.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java) · [JwtTenantContextFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java) | 서명 통과 JWT의 `enabled`·`role`·`tenantActive`·`pwd_ver`·`sid` 활성 세션을 실시간 검증(쓰기·관리자·`/me`·`/sessions`·`/export.csv` 0ms DB 직접 검증, 일반 읽기 5초 세대 가드 캐시로 부활 레이스 차단) |
| 1-3 | [AuthService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AuthService.java) · [SessionTokenService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SessionTokenService.java) · [SecondFactorVerificationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SecondFactorVerificationService.java) · [RefreshTokenRevocationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/RefreshTokenRevocationService.java) | 오프락 BCrypt 전후 `passwordHash`/`passwordChangedAt` 스냅샷 재검증(TOCTOU 차단), `FOR UPDATE` 하 1회용 복구코드 원자 소진(4스레드 재전송·교차 부활 차단), `user-sessions` 공유 락 직렬화 |
| 1-4 | [AccountSecurityService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccountSecurityService.java) · [TotpAuthenticator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/TotpAuthenticator.java) | RFC 6238 TOTP 등록·검증(기활성 계정 `/mfa/totp/verify` 409 차단 + 오입력 5회 잠금), 단조 증가 `passwordChangedAt`, 비밀번호 변경·전체 로그아웃 시 `PrincipalAccessChangedEvent` 발행 |
| 1-5 | [WebhookCredentialResolver.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/WebhookCredentialResolver.java) · [WebhookSecretCipher.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/crypto/WebhookSecretCipher.java) · [WebhookSignatureVerificationFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/WebhookSignatureVerificationFilter.java) | HMAC-SHA256 상수 시간 비교, `prod`/비데모 `serverless` AES-256-GCM 키 미설정 시 Fail-Fast 기동 차단, 이중 키 무중단 로테이션 |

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
| 3-1 | [UserAuthenticatedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/UserAuthenticatedEvent.java) · [TenantOnboardedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/TenantOnboardedEvent.java) · [PrincipalAccessChangedEvent.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/kernel/event/PrincipalAccessChangedEvent.java) · [TenantOffboardingCacheInvalidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TenantOffboardingCacheInvalidator.java) | 외부 프레임워크 무의존 순수 Java `record` 도메인 이벤트; 테넌트 오프보딩 시 `BEFORE_COMMIT` RLS 내 `cache_versions` 에포크 증가 + `AFTER_COMMIT` 즉시 L4·Valkey 퇴출 및 Cloud CDN 태그 퍼지 |
| 3-2 | [FeatureKey.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/FeatureKey.java) · [FeatureFlagDefinition.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/FeatureFlagDefinition.java) · [FeatureFlagService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/application/FeatureFlagService.java) · [CapabilitiesController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/api/CapabilitiesController.java) · [ProgrammableOpenFeatureProvider.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/infra/ProgrammableOpenFeatureProvider.java) | CNCF OpenFeature 기반 코호트 결정론적 버킷 배정 + `SUPER_ADMIN` 전용 `?tenantId=` 컨텍스트 전환 기능 평가 |
| 3-3 | [UxTelemetryEventEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/UxTelemetryEventEntity.java) · [AcquisitionTouchEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/AcquisitionTouchEntity.java) · [VisitorIdentityLinkEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/VisitorIdentityLinkEntity.java) · [TenantAbExperimentEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/persistence/TenantAbExperimentEntity.java) | `analytics` 컨텍스트 전용 영속성 격리(`analytics/infra/persistence/`), 추가 전용 텔레메트리·유입 터치·신원 연결 + JSONB 변형 페이로드 |
| 3-4 | [PublicAcquisitionController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/PublicAcquisitionController.java) · [AcquisitionService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AcquisitionService.java) · [AcquisitionRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/AcquisitionRepository.java) · [AcquisitionIdentityStitchingListener.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AcquisitionIdentityStitchingListener.java) | 비인증 `/api/v1/public/tenants/{tenantCode}` 유입 부트스트랩·터치 기록 + `UserAuthenticatedEvent` 구독을 통한 익명 방문자-로그인 사용자 신원 연결 |
| 3-5 | [UxAnalyticsViews.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsViews.java) · [UxAnalyticsRepository.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/infra/UxAnalyticsRepository.java) · [AbExperimentStatistics.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/AbExperimentStatistics.java) | 순수 jOOQ SQL 집계(Intent-to-Treat 노출 분모 + 대상 CTA 필터링 + 교차 버킷 제외) 및 피어슨 카이제곱 SRM 검정 |
| 3-6 | [UxAnalyticsService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/UxAnalyticsService.java) · [TenantExperimentRegistryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/TenantExperimentRegistryService.java) · [ExperimentRolloutControlService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/application/ExperimentRolloutControlService.java) · [UxAnalyticsController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/analytics/api/UxAnalyticsController.java) | 실험 레지스트리 CRUD와 런타임 롤아웃 제어 분리, 2단계 노출(`ASSIGNED`/`VIEWED`), [ExperimentRolloutOverrideLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/ExperimentRolloutOverrideLookup.java) · [TenantExperimentRegistryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/TenantExperimentRegistryLookup.java) 포트 |
| 3-7 | [TenantUiProfileEntity.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/domain/tenant/TenantUiProfileEntity.java) · [TenantUiProfileLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/feature/domain/TenantUiProfileLookup.java) · [TenantUiProfileService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantUiProfileService.java) · [TenantDirectoryLookup.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/tenancy/domain/TenantDirectoryLookup.java) · [TenantDirectoryService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/admin/application/TenantDirectoryService.java) | 데이터베이스 기반 테넌트 UI 프로필, `TenantDirectoryLookup` 읽기 전용 포트를 통한 컨텍스트 협업, 허용 팔레트 5종·7개 기능 권한 관리 |

### 4단계: 통합·계약 테스트, 가드레일 워치독 및 OpenAPI 3.1 스냅샷 동기화

| 순서 | 테스트 / 계약 파일 | 검증 대상 |
| :--- | :--- | :--- |
| 4-1 | [ComplianceHardeningIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/ComplianceHardeningIntegrationTest.java) · [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java) · [TenantUiProfileIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/TenantUiProfileIntegrationTest.java) | 테넌트 온보딩·오프보딩, 실시간 RS256 회수·퍼센트 인코딩 차단·4스레드 MFA 복구코드 원자성·오프보딩 L4/CDN 퇴출, 사용량 계량, 테넌트 UI 프로필 |
| 4-2 | [AcquisitionAttributionIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/AcquisitionAttributionIntegrationTest.java) · [UxAnalyticsIntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/UxAnalyticsIntegrationTest.java) | 공개 `/tenants/{tenantCode}` 유입·신원 연결·퍼널 집계, 2단계 노출, 실험 `PATCH`/`archive`/`restore`, SRM·교차 버킷 제외, 행 수준 보안 격리 |
| 4-3 | [DtoContractGuardTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/DtoContractGuardTest.java) · [OpenApiContractSnapshotTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/OpenApiContractSnapshotTest.java) · [settlebook-v1.openapi.json](../../contracts/openapi/settlebook-v1.openapi.json) | 요청/응답 DTO 널 안전성·경계값 및 OpenAPI 3.1.0 1:1 스냅샷 일치 |
| 4-4 | [evaluate_ab_guardrail.py](../../scripts/ops/evaluate_ab_guardrail.py) · [ab-guardrail-watchdog.yml](../../.github/workflows/ab-guardrail-watchdog.yml) · [SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md](../reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md) | SRM 위반 즉시 롤백 게이트 + 다중 테넌트 일괄 순회 워치독 + 개인정보보호법·KISA 추적표 |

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
