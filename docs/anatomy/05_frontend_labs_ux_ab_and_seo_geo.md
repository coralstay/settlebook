---
title: 05. 운영·실험실 분리 · 유입 포털 · 다중 화면 A/B · SEO/GEO
description: '정산 서비스 7메뉴와 엔지니어링 실험실(/labs/*) 분리, 공개 유입 포털(/tenants/[tenantCode]), 0원 퍼스트파티 UX 태깅·2단계 노출, UiProfileTab·TenantSwitcher 및 SEO/GEO(/llms.txt) 해부'
authors: [coralstay, ai-antigravity]
license: Apache-2.0
status: draft
created_date: '2026-12-25'
updated_date: '2026-12-27'
---

# 05. 운영·실험실 분리 · 공개 유입 포털 · 다중 화면 A/B · SEO/GEO

> Settlebook 콘솔에서 정산 운영 메뉴(7개)와 엔지니어링 실험실(`/labs/*`)을 워크스페이스 단위로 분리하고, 테넌트 공개 유입 포털(`/tenants/[tenantCode]`), 0원 퍼스트파티 UX 태깅·2단계 노출(`useTenantExperimentSlot`), 표본 크기 계산기, `UiProfileTab`·`TenantSwitcher`, SEO/GEO(`/llms.txt`) 구현을 역추적한다.

---

## 워크스페이스 분리 및 데이터 흐름

- **정산 운영 워크스페이스(7개 메뉴)**: `/` 개요 대시보드, `/ledgers`, `/orders`, `/rules`, `/reconciliation`, `/vouchers`, `/admin`.
- **엔지니어링 실험실(`/labs/*` + 레거시 307 `Cache-Control: no-store` 리디렉션)**: `/labs` 허브, `/labs/concurrency` 동시성·락·3자 대사, `/labs/simulator` 웹훅·ERP 카오스, `/labs/ux-analytics` UX 태깅·A/B 리포트, `/labs/caching` 6계층 캐싱 검증.
- **수집 파이프라인**: 운영 화면 클릭·스크롤·분노 클릭·Web Vitals -> `POST /api/v1/analytics/events` -> PostgreSQL `V13~V18` + OpenFeature 코호트 -> `GET /api/v1/analytics/reports/ab-summary` + CSV/JSON 내보내기.

---

## 의존성 역추적 순서 (1단계 -> 4단계)

### 1단계: 정산 서비스 기능 vs 엔지니어링 실험실 메뉴 분리

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 1-1 | [nav-config.ts](../../frontend/src/components/layout/nav-config.ts) | `CORE_PRODUCT_NAV_ITEMS`(7개 정산 기능)와 `ENGINEERING_LAB_NAV_ITEMS`(실험실 메뉴) 단일 정본 정의 |
| 1-2 | [console-shell.tsx](../../frontend/src/app/_components/console-shell.tsx) · [authenticated-console-chrome.tsx](../../frontend/src/app/_components/authenticated-console-chrome.tsx) · [console-sidebar.tsx](../../frontend/src/components/layout/console-sidebar.tsx) · [tenant-switcher.tsx](../../frontend/src/features/auth/components/tenant-switcher.tsx) · [console-shell.test.tsx](../../frontend/src/app/_components/console-shell.test.tsx) | 상단 워크스페이스 전환기(`정산 운영` / `실험실`) 분리, `DynamicLoginScreen` 분할 + 보호 경로 크롬 병렬 프리로드, `<main key={tenantScopeKey}>` 교차 테넌트 격리(전환 시 `TenantSwitcher` 유지) |
| 1-3 | [feature-lab-matrix.ts](../../frontend/src/features/labs/model/feature-lab-matrix.ts) · [labs/page.tsx](../../frontend/src/app/labs/page.tsx) · [labs/page.test.tsx](../../frontend/src/app/labs/page.test.tsx) | 정산 기능 -> 동시성·락·균형 현상 -> 실험실 재현 매트릭스 카드 + `hasFeature` 게이팅 |
| 1-4 | [labs/concurrency/page.tsx](../../frontend/src/app/labs/concurrency/page.tsx) · [labs/simulator/page.tsx](../../frontend/src/app/labs/simulator/page.tsx) · [proxy.ts](../../frontend/src/proxy.ts) · [ExperimentController.java](../../backend/settlebook-api/src/main/java/com/settlebook/api/experiment/api/ExperimentController.java) | `/labs/*` · `/api/v1/labs/*` · `/api/labs/grpc/*` 네임스페이스 통합 및 레거시 `/concurrency-lab` · `/simulator` 비캐시 HTTP 307(`Cache-Control: no-store`, RFC 9110/9111/7538 근거) 리디렉션 |

### 2단계: 공개 유입 포털(`/tenants/[tenantCode]`), 퍼스트파티 UX 태깅 및 다중 화면 A/B 슬롯

외부 분석 SaaS(Google Analytics, Mixpanel 등) 없이 자체 수집하며 개인정보를 남기지 않는다.

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 2-1 | [acquisition.ts](../../frontend/src/lib/ux-telemetry/acquisition.ts) · [acquisition.test.ts](../../frontend/src/lib/ux-telemetry/acquisition.test.ts) · [use-public-tenant-portal.ts](../../frontend/src/features/tenants/hooks/use-public-tenant-portal.ts) | 테넌트별 공개 유입 포털: 익명 방문자 ID 생성(`X-Settlebook-Visitor`), UTM·referrer 호스트 수집, 테넌트 브랜드명·강조색·랜딩 카피 렌더링 |
| 2-2 | [tracker.ts](../../frontend/src/lib/ux-telemetry/tracker.ts) · [tracker.test.ts](../../frontend/src/lib/ux-telemetry/tracker.test.ts) · [web-vitals.ts](../../frontend/src/features/analytics/model/web-vitals.ts) | `data-track-id` 우선 추출, 내부 상대 경로만 허용, 스크롤 깊이(`25/50/75/100%`), `RageClickDetector`, 네이티브 `PerformanceObserver` Web Vitals |
| 2-3 | [ux-telemetry-provider.tsx](../../frontend/src/features/analytics/components/ux-telemetry-provider.tsx) · [use-telemetry-queue.ts](../../frontend/src/features/analytics/hooks/use-telemetry-queue.ts) · [use-telemetry-dom-listeners.ts](../../frontend/src/features/analytics/hooks/use-telemetry-dom-listeners.ts) · [use-tenant-experiment-slot.ts](../../frontend/src/features/analytics/hooks/use-tenant-experiment-slot.ts) · [use-tenant-experiment-slot.test.tsx](../../frontend/src/features/analytics/hooks/use-tenant-experiment-slot.test.tsx) | `useUxTelemetryActions` + `useSyncExternalStore` 분리로 클릭·스크롤 전역 리렌더 0건, 테넌트 전환 시 대기 큐 초기화, `subscribeWebVitals` 선등록 + `keepalive` 우회로 탭 닫기 시 최종 LCP/INP/CLS 손실 차단, `SUPER_ADMIN` `activeTenantId` 지원 |
| 2-4 | [page.tsx](../../frontend/src/app/page.tsx) · [orders/page.tsx](../../frontend/src/app/orders/page.tsx) · [reconciliation/page.tsx](../../frontend/src/app/reconciliation/page.tsx) · [ui-profile-tab.tsx](../../frontend/src/features/admin/components/ui-profile-tab.tsx) | `/`, `/orders`, `/reconciliation` 3개 화면 지정 슬롯에 `useTenantExperimentSlot` 연결 + `/admin` `UiProfileTab`에서 브랜드·팔레트·기능 권한 7종 편집 |

### 3단계: UX 태깅 + 유입 퍼널 + 표본 계산기 + A/B 수명 주기 콘솔 (`/labs/ux-analytics`)

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 3-1 | [analytics-api.ts](../../frontend/src/api/analytics-api.ts) · [use-ux-ab-report.ts](../../frontend/src/features/analytics/hooks/use-ux-ab-report.ts) · [sample-size.ts](../../frontend/src/features/analytics/model/sample-size.ts) · [sample-size.test.ts](../../frontend/src/features/analytics/model/sample-size.test.ts) | A/B 리포트·유입 퍼널 조회, 실험 `PATCH`/`archive`/`restore`, 2표본 비율 검정력(80% Power, alpha 0.05) 최소 표본·소요일 계산기 |
| 3-2 | [tenant-experiment-registry-card.tsx](../../frontend/src/features/analytics/components/tenant-experiment-registry-card.tsx) · [create-tenant-experiment-form.tsx](../../frontend/src/features/analytics/components/create-tenant-experiment-form.tsx) · [edit-tenant-experiment-form.tsx](../../frontend/src/features/analytics/components/edit-tenant-experiment-form.tsx) · [experiment-rollout-control-card.tsx](../../frontend/src/features/analytics/components/experiment-rollout-control-card.tsx) · [ab-comparison-panel.tsx](../../frontend/src/features/analytics/components/ab-comparison-panel.tsx) · [acquisition-funnel-card.tsx](../../frontend/src/features/analytics/components/acquisition-funnel-card.tsx) · [sample-size-calculator-card.tsx](../../frontend/src/features/analytics/components/sample-size-calculator-card.tsx) · [live-tag-stream-card.tsx](../../frontend/src/features/analytics/components/live-tag-stream-card.tsx) | 300줄·복잡도 8 가드레일 준수 폼/상세 분리, SRM 카이제곱 경고 배너, UTM 채널별 유입-로그인 전환 퍼널, 실시간 태그 스트림 |
| 3-3 | [labs/ux-analytics/page.tsx](../../frontend/src/app/labs/ux-analytics/page.tsx) · [labs/ux-analytics/page.test.tsx](../../frontend/src/app/labs/ux-analytics/page.test.tsx) | 수집 On/Off 토글, CSV/JSON 리포트 내보내기, 테넌트별 실험 CRUD·퍼널·SRM 통합 대시보드 |

### 4단계: 검색·생성형 엔진 최적화(SEO/GEO) 및 E2E 전수 경로 검증

| 순서 | 파일 | 핵심 설계 포인트 |
| :--- | :--- | :--- |
| 4-1 | [site-config.ts](../../frontend/src/lib/seo/site-config.ts) · [site-config.test.ts](../../frontend/src/lib/seo/site-config.test.ts) | XSS 이스케이프 적용 Schema.org JSON-LD (`WebSite`, `SoftwareApplication`, `FAQPage`) |
| 4-2 | [llms-content.ts](../../frontend/src/lib/seo/llms-content.ts) · [llms.txt/route.ts](../../frontend/src/app/llms.txt/route.ts) · [llms-full.txt/route.ts](../../frontend/src/app/llms-full.txt/route.ts) | `llmstxt.org` 표준 GEO 라우트 핸들러 (Next.js standalone 404 회피 + `Content-Security-Policy: default-src 'none'`) |
| 4-3 | [layout.tsx](../../frontend/src/app/layout.tsx) · [robots.ts](../../frontend/src/app/robots.ts) · [sitemap.ts](../../frontend/src/app/sitemap.ts) · [manifest.ts](../../frontend/src/app/manifest.ts) | Nonce 부여 JSON-LD, 크롤러 제어, 공개 경로 사이트맵, 라우트별 메타데이터 |
| 4-4 | [dp-state-graph.ts](../../frontend/src/test/dp-state-graph.ts) · [dp-exhaustive-paths.spec.ts](../../frontend/e2e/dp-exhaustive-paths.spec.ts) · [labs-ux-and-seo.spec.ts](../../frontend/e2e/labs-ux-and-seo.spec.ts) | 전체 라우트 방향 전이 오일러 순회 + `/labs`, `/labs/ux-analytics`, `/llms.txt`, `/robots.txt`, `/sitemap.xml` 종단간(E2E) 검증 |

---

## 통과 확인 명령

```bash
npm --prefix frontend run verify
npm --prefix frontend run test:e2e
```

- **확인 기준**: Vitest `364/364` (`57` 스위트) 통과, Next.js 프로덕션 빌드 통과(가변 폰트 CSS gzip `36.6 KB`), Playwright 종단간 테스트 전체 통과.
- **다음 장**: [06. 전 계층(L1~L6) 캐싱 전략 · Key-Only 풀링 · 1초 읽기 Fail-Fast](06_end_to_end_caching_and_fail_fast.md)
