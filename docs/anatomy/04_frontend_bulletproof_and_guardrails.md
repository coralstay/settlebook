---
title: 04. Bulletproof React 프론트엔드 구조와 기계적 가드레일
description: 'Next.js 16 + React 19 + TypeScript 6 환경에서 ESLint 복잡도 상한(TS<=7/TSX<=8), 300줄 상한, 도메인별 API 분리, React 19 비동기 훅, Proxy 경로 탈출 방어 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-27'
---

# 04. Bulletproof React 프론트엔드 구조와 기계적 가드레일

> 코드 리뷰 구두 합의 대신 린트·타입·정적 아키텍처 테스트로 기계적 가드레일을 세우고, Next.js 16 + React 19 코드베이스를 `features/{components,hooks,model,index.ts}` 단위로 분리한 구조를 역추적한다.

---

## 기계적 가드레일 6원칙 (ESLint + `frontend-architecture.test.ts` 강제)

1. **Zero Warnings 기준선**: `eslint . --max-warnings 0`과 `tsc --noEmit` 0오류를 기본 게이트로 고정한다.
2. **React 19 Compiler 안전성**: `react-hooks/set-state-in-effect`와 `AbortController` 기반 수명 주기 격리로 경쟁 상태(Race Condition)를 제거한다.
3. **비결정성·보안 우회 금지**: 프로덕션 UI·훅에서 `Math.random`, `localStorage`, `@ts-ignore`, 원시 `fetch`/`window.fetch`, 외부 QR 이미지 호스트 호출을 정적 스캐너로 차단한다.
4. **도메인별 타입·API 분리**: 단일 `types.ts` 대신 `api/types/{auth,settlement,admin,experiment,analytics}.ts`로 쪼개고 배럴(Barrel)로 재노출한다.
5. **모듈 크기 300줄·순환 복잡도 상한(`ADR-0006`)**: `eslint.config.mjs`가 순수 TypeScript·훅 `complexity <= 7`, TSX 컴포넌트·페이지 `complexity <= 8`, `max-depth <= 2`, `max-params <= 5`를 오류로 차단하고 `frontend-architecture.test.ts`가 300줄 상한을 검증한다.
6. **프록시 경로 탈출·자격 증명 격리 방어 (`Cycle 4`)**: `proxy.ts`와 `runtime-proxy.ts`에서 퍼센트 인코딩·매트릭스 세미콜론·널 바이트·제어 문자(`..`, `..;`, `;`, `%2e`, `%2f`, `%5c`, `%3b`, `%00`, `0x00~0x1F`) 경로 탈출을 HTTP `400`으로 선차단하고, `/sim/*` 전 요청에서 최종 사용자 `Authorization`·`Cookie` 헤더를 무조건 제거하며, `SIM_MUTATION_REQUIRE_AUTH`와 `chaos_simulator` 권한을 Fail-Closed로 강제하고 업스트림 `429`/`503` 및 `Retry-After`를 `401`로 오분류하지 않고 보존한다.
7. **세션 동기화·리렌더 격리·CSS 최적화 (`Cycle 4`)**: `session-sync.ts`/`http-core.ts`의 단조 `authGeneration`으로 로그아웃/로그인 직후 지연 `refresh` 세션 부활을 차단하고, `useAuthSessionSync`는 React 19 Strict Mode 안전 `hydrationSettled`·`90~120s` 암호학적 지터 선제 갱신·일시 `503`/`429` 세션 보존·단일 `BroadcastChannel` 소유권을 강제한다. `AuthToastContext`와 `useSyncExternalStore` 텔레메트리 스토어 분리로 클릭·스크롤·토스트 발생 시 전역 리렌더를 제거하고, `layout.tsx` 가변 폰트 정적 weight 배열 제거로 CSS gzip을 `105 KB -> 36.6 KB(-65%)` 절감했다.

---

## 의존성 역추적 순서 (1단계 -> 5단계)

### 1단계: 기계적 가드레일 (린트 + 정적 아키텍처 테스트)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 1-1 | [eslint.config.mjs](../../frontend/eslint.config.mjs) | UI 원시 `fetch`·`Math.random`·하위 HTTP/gRPC 임포트 차단 + `ADR-0006` 복잡도 상한(`TS <= 7`, `TSX <= 8`, `max-depth <= 2`, `max-params <= 5`) |
| 1-2 | [frontend-architecture.test.ts](../../frontend/src/test/frontend-architecture.test.ts) | UI·TS 로직 모듈 300줄 상한, `@ts-ignore`/`Math.random`/`localStorage`/외부 QR 금지, SEO/GEO 라우트 존재 강제 |

### 2단계: React 19 비동기 공용 훅과 순수 유틸리티 (`hooks/`, `lib/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [use-async-resource.ts](../../frontend/src/hooks/use-async-resource.ts) · [use-async-resource.test.tsx](../../frontend/src/hooks/use-async-resource.test.tsx) | `queryKey` 변경 시 stale 데이터 격리, `AbortController` 취소, `enabled` 재활성화 epoch 관리, 동기 예외 포착 |
| 2-2 | [use-async-action.ts](../../frontend/src/hooks/use-async-action.ts) | 중복 클릭 방지(`isRunning`), 언마운트 후 상태 갱신 차단 |
| 2-3 | [qr-svg.ts](../../frontend/src/lib/qr-svg.ts) · [qr-matrix.ts](../../frontend/src/lib/qr/qr-matrix.ts) · [qr-reed-solomon.ts](../../frontend/src/lib/qr/qr-reed-solomon.ts) · [qr-svg.test.ts](../../frontend/src/lib/qr-svg.test.ts) | 외부 네트워크 호출 없이 브라우저 오프라인에서 TOTP QR 코드 SVG 직접 생성(파사드 + `lib/qr/*` 4모듈 분해) |
| 2-4 | [csv-download.ts](../../frontend/src/lib/csv-download.ts) · [csv-download.test.ts](../../frontend/src/lib/csv-download.test.ts) | MIME 타입 명시(`text/csv`, `application/json`) 및 UTF-8 BOM 처리 |

### 3단계: 도메인별 API 계약과 타입 분리 (`api/`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [auth.ts](../../frontend/src/api/types/auth.ts) · [settlement.ts](../../frontend/src/api/types/settlement.ts) · [admin.ts](../../frontend/src/api/types/admin.ts) · [experiment.ts](../../frontend/src/api/types/experiment.ts) · [analytics.ts](../../frontend/src/api/types/analytics.ts) | 도메인별 DTO 타입 분리 + [types.ts](../../frontend/src/api/types.ts) 배럴 재노출 |
| 3-2 | [http-core.ts](../../frontend/src/api/http-core.ts) · [http-error.ts](../../frontend/src/api/http-error.ts) · [session-sync.ts](../../frontend/src/api/session-sync.ts) · [client.ts](../../frontend/src/api/client.ts) · [admin-api.ts](../../frontend/src/api/admin-api.ts) · [settlement-api.ts](../../frontend/src/api/settlement-api.ts) | `authGeneration` 지연 갱신 폐기 · `401` 단일 비행 갱신(계정 보안 `/api/v1/auth/*` Bearer 챌린지 지원) · 일시 `503`/`429` 세션 보존 · 단일 `BroadcastChannel` · `SUPER_ADMIN` `tenantId` 자동 전파 · RFC 9457 평면 객체 엄격 파싱 |

### 4단계: 기능 모듈 분해 패턴 (훅 + 프레젠테이션 컴포넌트)

| 모듈 | 상태 훅 | 분해된 프레젠테이션 컴포넌트 |
| :--- | :--- | :--- |
| 계정 보안 / MFA | [use-account-security.ts](../../frontend/src/features/security/hooks/use-account-security.ts) | [account-security-modal.tsx](../../frontend/src/features/security/components/account-security-modal.tsx) · [totp-mfa-section.tsx](../../frontend/src/features/security/components/totp-mfa-section.tsx) · [active-sessions-section.tsx](../../frontend/src/features/security/components/active-sessions-section.tsx) |
| 동시성 실험실 | [use-concurrency-lab.ts](../../frontend/src/features/concurrency-lab/hooks/use-concurrency-lab.ts) · [concurrency-lab-helpers.ts](../../frontend/src/features/concurrency-lab/model/concurrency-lab-helpers.ts) | [concurrency-lab-console.tsx](../../frontend/src/features/concurrency-lab/components/concurrency-lab-console.tsx) · [axis-gauge-header.tsx](../../frontend/src/features/concurrency-lab/components/axis-gauge-header.tsx) · [variant-comparison-card.tsx](../../frontend/src/features/concurrency-lab/components/variant-comparison-card.tsx) · [run-history-timeline.tsx](../../frontend/src/features/concurrency-lab/components/run-history-timeline.tsx) |
| 회계기간 마감 | [use-accounting-period.ts](../../frontend/src/features/reconciliation/hooks/use-accounting-period.ts) · [period-validation.ts](../../frontend/src/features/reconciliation/model/period-validation.ts) | [accounting-period-panel.tsx](../../frontend/src/features/reconciliation/components/accounting-period-panel.tsx) · [period-audit-history-table.tsx](../../frontend/src/features/reconciliation/components/period-audit-history-table.tsx) · [manual-adjustment-form.tsx](../../frontend/src/features/reconciliation/components/manual-adjustment-form.tsx) |
| 운영·주문·대사 콘솔 | [use-admin-console.ts](../../frontend/src/features/admin/hooks/use-admin-console.ts) · [use-orders-console.ts](../../frontend/src/features/orders/hooks/use-orders-console.ts) · [use-reconciliation-console.ts](../../frontend/src/features/reconciliation/hooks/use-reconciliation-console.ts) | [admin/page.tsx](../../frontend/src/app/admin/page.tsx) · [orders/page.tsx](../../frontend/src/app/orders/page.tsx) · [reconciliation/page.tsx](../../frontend/src/app/reconciliation/page.tsx) · [tier1-recon-tab.tsx](../../frontend/src/features/reconciliation/components/tier1-recon-tab.tsx) |
| 규제·사용량·시뮬레이터 | [use-compliance-audit.ts](../../frontend/src/features/admin/hooks/use-compliance-audit.ts) · [use-simulator-deck.ts](../../frontend/src/features/simulator/hooks/use-simulator-deck.ts) | [compliance-audit-tab.tsx](../../frontend/src/features/admin/components/compliance-audit-tab.tsx) · [audit-summary-and-anomalies.tsx](../../frontend/src/features/admin/components/audit-summary-and-anomalies.tsx) · [immutable-audit-log-table.tsx](../../frontend/src/features/admin/components/immutable-audit-log-table.tsx) · [webhook-preset-grid.tsx](../../frontend/src/features/simulator/components/webhook-preset-grid.tsx) |

### 5단계: Next.js 16 Proxy 보안 경계 (`proxy.ts`, `runtime-proxy.ts`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 5-1 | [runtime-proxy.ts](../../frontend/src/lib/runtime-proxy.ts) · [runtime-proxy.test.ts](../../frontend/src/lib/runtime-proxy.test.ts) | `..`, `..;`, `;`, `%2e`, `%2f`, `%5c`, `%3b`, `%00`, ASCII 제어 문자 사전 거부(HTTP `400`) + `SIM_MUTATION_REQUIRE_AUTH` 기본 Fail-Closed + URL 조합 후 동일 오리진·접두사 재검증 |
| 5-2 | [proxy.ts](../../frontend/src/proxy.ts) · [proxy.test.ts](../../frontend/src/proxy.test.ts) | OWASP 보안 헤더 + 요청별 Nonce CSP, `/sim/*` 전 요청 `Authorization`·`Cookie` 무조건 제거, `chaos_simulator !== true` Fail-Closed(`403 feature-disabled`), 업스트림 `429`/`503` + `Retry-After` 보존 |

---

## 통과 확인 명령

```bash
npm --prefix frontend run lint
npm --prefix frontend run typecheck
npx --prefix frontend vitest run src/test/frontend-architecture.test.ts src/hooks/use-async-resource.test.tsx src/lib/qr-svg.test.ts src/proxy.test.ts
```

- **확인 기준**: ESLint 0 경고, TypeScript 0 오류, 아키텍처·훅·프록시 단위 테스트 전체 통과.
- **다음 장**: [05. 운영·실험실 분리 · 유입 포털 · 다중 화면 A/B · SEO/GEO](05_frontend_labs_ux_ab_and_seo_geo.md)
