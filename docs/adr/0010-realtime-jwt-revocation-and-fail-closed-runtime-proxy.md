---
title: ADR-0010 실시간 JWT 세션 회수(sid/pwd_ver)·오프보딩 즉시 퇴출·프론트엔드 런타임 프록시 Fail-Closed 보안 경계
description: 'RS256 미만료 액세스 토큰의 0ms 실시간 회수, 퍼센트 인코딩 경로 정규화, MFA 1회용 복구코드 원자 소진, 오프보딩 캐시 즉시 퇴출 및 Next.js 프록시 /sim/* 자격 증명 제거·Fail-Closed 결정 기록'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2027-01-01'
updated_date: '2027-01-01'
---

# ADR-0010: 실시간 JSON Web Token 세션 회수(`sid`/`pwd_ver`) · 오프보딩 즉시 퇴출 · 프론트엔드 런타임 프록시 Fail-Closed 보안 경계

<!-- [왜] 무상태 RS256 액세스 토큰만 검증하면 권한 강등·로그아웃·비밀번호 변경·테넌트 오프보딩 후에도 만료 시간(최대 15분) 동안 탈취 토큰이 유효하게 남고, 원시 경로 매칭이나 Fail-Open 프록시 기본값은 퍼센트 인코딩 우회와 내부 시뮬레이터 자격 증명 유출을 허용한다. -->
<!-- [동작] 백엔드는 AccessTokenPrincipalVerifier(sid/pwd_ver 0ms DB/세대 대조), SecurityRequestPathNormalizer(PathContainer 정규화), FOR UPDATE 원자 MFA 복구코드 소진, BEFORE_COMMIT/AFTER_COMMIT 테넌트 오프보딩 캐시 즉시 퇴출을 적용하고, 프론트엔드는 proxy.ts/runtime-proxy.ts에서 /sim/* Authorization·Cookie 무조건 제거, Fail-Closed 기본값, 매트릭스 경로(..;) 차단, authGeneration 세션 부활 차단을 강제한다. -->
<!-- [확인] SecurityAndFinancialHardeningCycle2IntegrationTest, RateLimitFilterTest, proxy.test.ts, runtime-proxy.test.ts, auth-provider.test.tsx, console-shell.test.tsx로 검증한다. -->
<!-- [한계] 실시간 회수 대조는 보호 경로 요청마다 경량 세션·비밀번호 버전 조회 비용을 수반하며, AES-GCM/HMAC 키 자동 주기 회전은 후속 상용 전환 항목으로 남아 있다. -->

- **상태**: 채택 (`Accepted`)
- **일자**: 2026-12-26 (PR `#96` Cycle 2, PR `#98` Cycle 4)
- **관련 문서**:
  - [OWASP Top 10 · API Security · STRIDE 보안 감사 리포트](../security/owasp-audit-report.md)
  - [SaaS B2B 납품·보안·개인정보보호·KISA 규제 준수 명세서](../reference/SAAS_COMPLIANCE_AND_DELIVERY_STANDARD.md)
  - [08. 적대적 파괴 검증 해부도 (Cycle 2 · Cycle 4)](../anatomy/08_adversarial_falsification_experiments.md)

---

## 1. 왜 필요한가 (`Why`)

무문맥 블라인드 파괴 감사(Cycle 2·Cycle 4)에서 아래 네 가지 보안 경계 공백이 재현되었다.

1. **미만료 `RS256` JWT 회수 공백**: 관리자가 사용자를 강등·비활성화하거나 사용자가 로그아웃·비밀번호 변경을 수행해도 만료 전(최대 15분) 액세스 토큰이 계속 통과했다.
2. **퍼센트 인코딩 경로 필터 우회 및 `MFA` 동시성 결함**: 원시 `HttpServletRequest.getRequestURI()` 기반 경로 검사는 `/%61pi/v1/%61dmin/...` 요청이 속도 제한과 회수 검사를 우회할 수 있었고, 락 밖 사전 계산으로 동일 1회용 복구코드가 4스레드 동시 요청에서 `4/4` 성공했다.
3. **테넌트 오프보딩 `AFTER_COMMIT` 행 수준 보안 충돌**: `afterCompletion` 시점에는 PostgreSQL RLS 세션 컨텍스트가 이미 해제되어 `cache_versions` 갱신이 `SQLSTATE 42501`로 실패하고 CDN 퍼지가 중단되었다.
4. **프론트엔드 런타임 프록시 자격 증명 유출 및 Fail-Open**: Next.js 엣지 프록시가 `/sim/*` 경로로 최종 사용자의 `Authorization`/`Cookie`를 전달하거나, 환경변수 미설정 시 시뮬레이터 변경 API를 Fail-Open으로 통과시키고, 로그아웃 직후 지연 `refresh` 응답이 전 탭 세션을 부활시킬 수 있었다.

---

## 2. 어떻게 동작하는가 (`How`)

1. **백엔드 실시간 회수 및 경로 정규화**:
   - [AccessTokenPrincipalVerifier.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/AccessTokenPrincipalVerifier.java)와 [JwtTenantContextFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/JwtTenantContextFilter.java)가 `sid`(세션 식별자)와 `pwd_ver`(비밀번호 버전)를 실시간 검증하고, 세대 카운터로 캐시된 구 주체의 부활을 차단한다.
   - [SecurityRequestPathNormalizer.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/SecurityRequestPathNormalizer.java)가 Spring `PathContainer`로 비예약 퍼센트 인코딩을 정규화해 [ApiRateLimitFilter.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/infra/filter/ApiRateLimitFilter.java)와 권한 회수 필터에 일관 적용한다.
   - [SecondFactorVerificationService.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/security/application/SecondFactorVerificationService.java)가 `FOR UPDATE` 행 잠금 내에서 1회용 복구코드를 원자 소진한다.
2. **오프보딩 2단계 캐시 퇴출**:
   - [TenantOffboardingCacheInvalidator.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/caching/application/TenantOffboardingCacheInvalidator.java)가 `BEFORE_COMMIT`(RLS 활성 구간)에서 `cache_versions` 에포크를 증가시키고, `AFTER_COMMIT`에서 로컬 L4/중앙 Valkey 4종 퇴출과 Cloud CDN 태그 퍼지를 개별 격리 실행한다.
3. **프론트엔드 Fail-Closed 프록시 및 세션 격리**:
   - [proxy.ts](../../frontend/src/proxy.ts)와 [runtime-proxy.ts](../../frontend/src/lib/runtime-proxy.ts)가 `/sim/*` 요청의 `authorization`·`cookie` 헤더를 무조건 제거하고, `SIM_MUTATION_REQUIRE_AUTH !== "false"` 및 `chaos_simulator !== true`를 Fail-Closed 기본값으로 강제하며, `..;`·`%3b`·`%00` 경로 탈출을 `HTTP 400`으로 차단한다.
   - [use-auth-session-sync.ts](../../frontend/src/features/auth/hooks/use-auth-session-sync.ts)와 [console-shell.tsx](../../frontend/src/app/_components/console-shell.tsx)가 단조 `authGeneration` 카운터, `AbortController`, `90~120s` 지터 Web Lock, `<main key={tenantScopeKey}>` 강제 리마운트로 지연 세션 부활과 교차 테넌트 화면 잔상을 차단한다.

---

## 3. 무엇으로 확인하는가 (`Verify`)

- 백엔드: [SecurityAndFinancialHardeningCycle2IntegrationTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/SecurityAndFinancialHardeningCycle2IntegrationTest.java), [RateLimitFilterTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/security/infra/filter/RateLimitFilterTest.java), [WebhookSecretCipherTest.java](../../backend/settlebook-api/src/test/java/com/settlebook/api/security/application/WebhookSecretCipherTest.java).
- 프론트엔드: [proxy.test.ts](../../frontend/src/proxy.test.ts), [runtime-proxy.test.ts](../../frontend/src/lib/runtime-proxy.test.ts), [auth-provider.test.tsx](../../frontend/src/features/auth/components/auth-provider.test.tsx), [console-shell.test.tsx](../../frontend/src/app/_components/console-shell.test.tsx).

---

## 4. 어디까지이고 대가·한계는 무엇인가 (`Limit & Trade-off`)

- **대가**: 완전 무상태(Stateless) JWT 검증 대비 보안 민감 경로에서 경량 `sid`/`pwd_ver` 상태 확인 1회가 추가된다. 정산·회계 B2B 특성상 15분 회수 지연을 허용할 수 없어 의도적으로 즉시 회수 쪽을 선택했다.
- **한계**: `AES-256-GCM` 웹훅 암호화 키와 `HMAC` 시크릿의 무중단 주기 자동 회전 오케스트레이션은 상용 전환(Cutover) 후속 범위다.
