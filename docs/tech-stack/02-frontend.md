---
title: settlebook 기술 스택 추적 — 02. 프론트엔드 · 브라우저 검증
description: 'Next.js 16, React 19, TypeScript 6, Tailwind CSS 4, Recharts, Lucide, Ajv, gRPC-Node, Node.js 24, ESLint, Vitest, Playwright 등 웹 콘솔·계약·종단 검증 기술'
authors: [coralstay]
license: Apache-2.0
status: draft
created_date: '2026-12-19'
updated_date: '2027-01-02'
---

# 02. 프론트엔드 · 브라우저 검증 (`settlebook`)

> 상위 지도: [`docs/tech-stack/README.md`](README.md) · 단일 정본: [`catalog.json`](catalog.json)

Next.js 16, React 19, TypeScript 6, Tailwind CSS 4, Recharts, Lucide, Ajv, gRPC-Node, Node.js 24, ESLint, Vitest, Playwright 등 웹 콘솔·계약·종단 검증 기술

## 목차

- [Next.js (`16.5.1` — 풀스택 React 프레임워크)](#nextjs-1651)
- [React (`19.3.1` — UI 컴포넌트 런타임)](#react-1931)
- [TypeScript (`6.0.3` — 정적 타입 시스템)](#typescript-603)
- [Tailwind CSS (`4.3.5` — 유틸리티 우선 CSS 엔진)](#tailwind-css-435)
- [Recharts (`3.11.3` — 데이터 시각화 (SVG 차트))](#recharts-3113)
- [Lucide React (`1.91.0` — 벡터 아이콘 라이브러리)](#lucide-react-1910)
- [Ajv & ajv-formats (`8.20.0 · 3.0.1` — JSON Schema 2020-12 계약 검증기)](#ajv--ajv-formats-8200--301)
- [@grpc/grpc-js & @grpc/proto-loader (`1.14.7 · 0.8.1` — Node.js 순수 JS gRPC 클라이언트)](#grpcgrpc-js--grpcproto-loader-1147--081)
- [Node.js 24 & Web Streams (`24 (node:24-alpine)` — 서버 JavaScript 런타임)](#nodejs-24--web-streams-24-node24-alpine)
- [ESLint & typescript-eslint (`10.16.0 · 8.75.0` — 프론트엔드 정적 분석 린터)](#eslint--typescript-eslint-10160--8750)
- [Vitest, Testing Library & fast-check (`5.1.2 · @testing-library/react 16.3.3 · fast-check 5.0.1` — 프론트엔드 단위 · 슬라이스 · 속성 기반 테스트)](#vitest-testing-library--fast-check-512--testing-libraryreact-1633--fast-check-501)
- [Playwright (`1.66.0` — 브라우저 종단(E2E) 테스트)](#playwright-1660)

---

## Next.js (`16.5.1`)

- **분류 · 역할**: `풀스택 React 프레임워크` — App Router, standalone 경량 컨테이너 출력, 런타임 백엔드 리버스 프록시(proxy.ts), gRPC-to-SSE Route Handler
- **왜 사용했는가 (Why)**: 운영 콘솔 7메뉴·실험실 5메뉴·공개 포털과 서버 측 보안 리버스 프록시(proxy.ts)·gRPC-to-SSE 중계를 단일 풀스택 배포 단위로 통합하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: App Router와 standalone 경량 빌드 출력으로 컨테이너 크기를 줄이고, proxy.ts에서 요청별 128비트 Nonce CSP·경로 탈출 차단·Cloud Run IAM OIDC 토큰 주입을 수행한다.
- **한계 · 대가 (Limit)**: standalone 미들웨어는 상대 Location 리다이렉트 시 ERR_INVALID_URL 오류가 나므로 신뢰 request.url 오리진 기반 절대 URL 변환 규약을 지켜야 한다.
- **공식 문서 루트**: [https://nextjs.org/docs](https://nextjs.org/docs)
- **오픈소스 저장소 (고정 기준 `v15.1.3`)**: [https://github.com/vercel/next.js](https://github.com/vercel/next.js)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/next.config.ts`](../../frontend/next.config.ts) | output: 'standalone', serverExternalPackages(@grpc), OWASP 보안 헤더 구성 |
| [`frontend/src/proxy.ts`](../../frontend/src/proxy.ts) | 런타임 INTERNAL_API_URL/INTERNAL_SIM_URL로 /api·/webhooks·/sim 동적 리라이트 |
| [`frontend/src/app/layout.tsx`](../../frontend/src/app/layout.tsx) | App Router 서버 컴포넌트 루트 레이아웃 및 next/font/google 최적화 |
| [`frontend/src/app/api/labs/grpc/stream/route.ts`](../../frontend/src/app/api/labs/grpc/stream/route.ts) | force-dynamic Route Handler로 서버 gRPC 스트림을 브라우저 SSE로 중계 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Standalone 출력 트레이싱 (output: standalone)** | [바로가기](https://nextjs.org/docs/app/api-reference/config/next-config-js/output) | 빌드 시 필요한 node_modules 파일만 정적 추적해 최소 런타임 server.js 번들 구성 |
| **Route Handlers 및 동적 스트리밍** | [바로가기](https://nextjs.org/docs/app/building-your-application/routing/route-handlers) | Web Request/Response 표준 API로 Node.js 백엔드 중계 및 ReadableStream SSE 전송 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **빌드 출력 파일 트레이싱 (collect-build-traces.ts)** | [소스 코드 보기](https://github.com/vercel/next.js/blob/v15.1.3/packages/next/src/build/collect-build-traces.ts#L26-L56) | standalone 번들에 포함할 의존성 그래프를 수집하고 제외 규칙을 적용하는 빌드 추적기 |
| **NextResponse 리라이트·헤더 확장 구현** | [소스 코드 보기](https://github.com/vercel/next.js/blob/v15.1.3/packages/next/src/server/web/spec-extension/response.ts#L36-L66) | 표준 Web Response를 확장해 프록시 리라이트·쿠키·보안 헤더를 주입하는 응답 객체 |

---

## React (`19.3.1`)

- **분류 · 역할**: `UI 컴포넌트 런타임` — 선언적 콘솔 UI, Context 기반 단일 플라이트 인증 상태 관리, 역할·기능 플래그 가드 컴포넌트
- **왜 사용했는가 (Why)**: 복잡한 정산·원장 T-계정·3자 대사·실험실 상태를 선언적 컴포넌트와 단방향 데이터 흐름으로 안정적으로 렌더링하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: AuthProvider 단일 플라이트 세션 갱신, 역할·테넌트 전환 시 <main key> 상태 격리, 커스텀 훅으로 비동기 경쟁 상태를 통제한다.
- **한계 · 대가 (Limit)**: 클라이언트 상태 관리와 비동기 effect가 커지면 경쟁 상태와 리렌더가 늘어나므로 ESLint 복잡도·300줄 상한·AbortController 규율로 제어한다.
- **공식 문서 루트**: [https://react.dev/reference/react](https://react.dev/reference/react)
- **오픈소스 저장소 (고정 기준 `v19.0.0`)**: [https://github.com/facebook/react](https://github.com/facebook/react)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/src/features/auth/components/auth-provider.tsx`](../../frontend/src/features/auth/components/auth-provider.tsx) | React Context + BroadcastChannel + Web Locks API 기반 다중 탭 세션 동기화 |
| [`frontend/src/app/_components/console-shell.tsx`](../../frontend/src/app/_components/console-shell.tsx) | 인증 하이드레이션 가드, 반응형 사이드바, 권한별 메뉴 분기 |
| [`frontend/src/lib/feature-flags.ts`](../../frontend/src/lib/feature-flags.ts) | /api/v1/capabilities 응답 기반 기본 기능 플래그 및 환경 판정 유틸리티 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Context를 통한 트리 상태 전파 (createContext)** | [바로가기](https://react.dev/reference/react/createContext) | prop drilling 없이 인증·권한·기능 플래그 상태를 하위 트리 전체에 구독 전달 |
| **외부 시스템 동기화 훅 (useEffect)** | [바로가기](https://react.dev/reference/react/useEffect) | BroadcastChannel·타이머·AbortController 수명을 컴포넌트 마운트/언마운트에 정렬 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **ReactContext 생성기 (ReactContext.js)** | [소스 코드 보기](https://github.com/facebook/react/blob/v19.0.0/packages/react/src/ReactContext.js#L19-L49) | Fiber 트리 전파용 Provider/Consumer 심볼과 현재 값 슬롯을 초기화하는 코어 구현 |
| **ReactHooks.useEffect 디스패처 연결** | [소스 코드 보기](https://github.com/facebook/react/blob/v19.0.0/packages/react/src/ReactHooks.js#L114-L144) | 현재 렌더링 중인 Fiber의 ReactCurrentDispatcher로 효과 훅을 위임하는 진입점 |

---

## TypeScript (`6.0.3`)

- **분류 · 역할**: `정적 타입 시스템` — 초엄격 타입 검사(noUncheckedIndexedAccess, exactOptionalPropertyTypes)로 프론트엔드-OpenAPI 계약 정합 보장
- **왜 사용했는가 (Why)**: OpenAPI 3.1 계약 필드·금액 타입·선택 속성 불일치를 브라우저 런타임 이전 컴파일 시점에 100% 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: strict, noUncheckedIndexedAccess, exactOptionalPropertyTypes 등 초엄격 컴파일러 옵션과 tsc --noEmit CI 게이트를 적용한다.
- **한계 · 대가 (Limit)**: 런타임 네트워크 JSON 자체는 검증하지 않으므로 테스트·E2E 단계의 Ajv2020 JSON Schema 검증과 결합해 빈틈을 메운다.
- **공식 문서 루트**: [https://www.typescriptlang.org/docs/](https://www.typescriptlang.org/docs/)
- **오픈소스 저장소 (고정 기준 `v5.7.2`)**: [https://github.com/microsoft/TypeScript](https://github.com/microsoft/TypeScript)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/tsconfig.json`](../../frontend/tsconfig.json) | strict + noUncheckedIndexedAccess + exactOptionalPropertyTypes + allowJs: false |
| [`frontend/src/api/types.ts`](../../frontend/src/api/types.ts) | OpenAPI 스키마와 1:1 대응하는 판별 유니언 및 인터페이스 계약 정의 |
| [`frontend/src/api/client.ts`](../../frontend/src/api/client.ts) | 제네릭 fetch 클라이언트 + AbortSignal.any 타임아웃 + RFC 9457 타입 오류 처리 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **TSConfig 엄격 모드 및 인덱스 접근 검사** | [바로가기](https://www.typescriptlang.org/tsconfig/#noUncheckedIndexedAccess) | 배열·맵 인덱스 접근 결과에 undefined를 강제 포함해 런타임 TypeError를 컴파일 단계에서 차단 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **TypeScript 컴파일러 TypeChecker 생성기** | [소스 코드 보기](https://github.com/microsoft/TypeScript/blob/v5.7.2/src/compiler/checker.ts#L1470-L1500) | 바인딩된 AST 심볼 테이블을 순회하며 구조적 서브타이핑과 제어 흐름 타입 좁히기를 수행 |

---

## Tailwind CSS (`4.3.5`)

- **분류 · 역할**: `유틸리티 우선 CSS 엔진` — CSS-first 설정(@import 'tailwindcss'), 클래스 기반 다크 모드(@custom-variant dark), 반응형 콘솔 스타일링
- **왜 사용했는가 (Why)**: 운영 콘솔의 다크·라이트 테마, 반응형 레이아웃, 일관된 디자인 토큰을 별도 런타임 CSS-in-JS 오버헤드 없이 유지하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: CSS-first(@import 'tailwindcss')와 @custom-variant dark 설정으로 사용된 유틸리티 클래스만 정적 CSS 번들(gzip 36.6 KiB)로 컴파일한다.
- **한계 · 대가 (Limit)**: 동적 문자열 조합 클래스명은 정적 스캐너가 누락할 수 있어 정적 조건부 매핑만 허용한다.
- **공식 문서 루트**: [https://tailwindcss.com/docs](https://tailwindcss.com/docs)
- **오픈소스 저장소 (고정 기준 `v4.3.5`)**: [https://github.com/tailwindlabs/tailwindcss](https://github.com/tailwindlabs/tailwindcss)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/postcss.config.mjs`](../../frontend/postcss.config.mjs) | @tailwindcss/postcss v4 PostCSS 플러그인 연결 |
| [`frontend/src/app/globals.css`](../../frontend/src/app/globals.css) | @import 'tailwindcss', @custom-variant dark 및 라이트/다크 CSS 변수 토큰 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Tailwind CSS v4 커스텀 변형 (@custom-variant)** | [바로가기](https://tailwindcss.com/docs/dark-mode) | 별도 JS 설정 파일 없이 CSS 지시문만으로 .dark 클래스 기반 테마 전환 규칙 선언 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Tailwind v4 CSS AST 컴파일러 (index.ts)** | [소스 코드 보기](https://github.com/tailwindlabs/tailwindcss/blob/v4.3.5/packages/tailwindcss/src/index.ts#L714-L744) | CSS 규칙과 테마 변수를 AST로 파싱하고 사용된 유틸리티 후보 클래스만 주문형 컴파일 |

---

## Recharts (`3.11.3`)

- **분류 · 역할**: `데이터 시각화 (SVG 차트)` — 일별 매출·수수료·정산액 추이 반응형 막대 차트 및 명시적 범례 순서 보장
- **왜 사용했는가 (Why)**: 일별 배달 매출·수수료·순정산액 추이와 A/B 전환 비교를 React 선언적 SVG 차트로 시각화하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 초기 번들 비대화를 막기 위해 next/dynamic(ssr: false)으로 지연 분할 로딩하고, Playwright E2E에서 축·범례·막대 순서를 검증한다.
- **한계 · 대가 (Limit)**: 청크 크기가 커서 루트('/')와 '/login' 초기 JS 청크 포함을 check_frontend_bundle_budget.py로 금지한다.
- **공식 문서 루트**: [https://recharts.github.io/en-US/api/](https://recharts.github.io/en-US/api/)
- **오픈소스 저장소 (고정 기준 `v3.11.3`)**: [https://github.com/recharts/recharts](https://github.com/recharts/recharts)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/src/features/overview/components/daily-sales-trend-chart.tsx`](../../frontend/src/features/overview/components/daily-sales-trend-chart.tsx) | ResponsiveContainer·BarChart·Bar·Legend(명시적 itemSorter로 알파벳 자동 정렬 교정) |
| [`frontend/e2e/dashboard.spec.ts`](../../frontend/e2e/dashboard.spec.ts) | Chromium 실렌더링 .recharts-wrapper SVG 막대·축 눈금·범례 색상 일치 E2E 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **BarChart API 및 반응형 컨테이너** | [바로가기](https://recharts.github.io/en-US/api/BarChart/) | D3 스케일 계산과 React 선언적 SVG 엘리먼트 합성을 결합한 차트 컴포넌트 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Recharts 3 BarChart 컴포넌트 진입점** | [소스 코드 보기](https://github.com/recharts/recharts/blob/v3.11.3/src/chart/BarChart.tsx#L15-L30) | CartesianChartProps를 받아 직교 좌표계 레이아웃과 막대 시리즈를 렌더링하는 래퍼 |

---

## Lucide React (`1.91.0`)

- **분류 · 역할**: `벡터 아이콘 라이브러리` — 트리 셰이킹 지원 SVG 아이콘으로 대시보드 KPI·내비게이션·테마 토글 표현
- **왜 사용했는가 (Why)**: 외부 CDN 폰트·아이콘 요청 없이 트리 셰이킹 가능한 경량 인라인 SVG 아이콘으로 엄격 CSP를 유지하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: 사용하는 개별 아이콘만 ES 모듈로 임포트해 번들에 포함시켜 외부 리소스 의존성을 0건으로 유지한다.
- **한계 · 대가 (Limit)**: 배럴 전체 임포트 시 번들이 커질 수 있어 개별 명명 임포트와 번들 크기 예산 게이트로 관리한다.
- **공식 문서 루트**: [https://lucide.dev/guide/](https://lucide.dev/guide/)
- **오픈소스 저장소 (고정 기준 `1.94.0`)**: [https://github.com/lucide-icons/lucide](https://github.com/lucide-icons/lucide)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/src/components/layout/console-sidebar.tsx`](../../frontend/src/components/layout/console-sidebar.tsx) | 사이드바 내비게이션·운영 메뉴 아이콘 임포트 |
| [`frontend/src/features/overview/components/overview-kpi-cards.tsx`](../../frontend/src/features/overview/components/overview-kpi-cards.tsx) | 정산·대사·보안 KPI 상태 아이콘 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **lucide-react 패키지 가이드** | [바로가기](https://lucide.dev/guide/packages/lucide-react) | 개별 아이콘을 순수 함수 컴포넌트로 내보내 번들러 트리 셰이킹으로 미사용 아이콘 제거 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **createLucideIcon SVG 팩토리** | [소스 코드 보기](https://github.com/lucide-icons/lucide/blob/1.94.0/packages/lucide-react/src/createLucideIcon.ts#L28-L54) | 아이콘 노드 배열을 표준 24x24 SVG React 엘리먼트로 감싸는 공통 팩토리 |

---

## Ajv & ajv-formats (`8.20.0 · 3.0.1`)

- **분류 · 역할**: `JSON Schema 2020-12 계약 검증기` — 프론트엔드 테스트 픽스처와 Playwright 모의 백엔드 요청/응답을 OpenAPI 계약에 대해 강제 검증
- **왜 사용했는가 (Why)**: 프론트엔드 단위 테스트 픽스처와 Playwright 모의 백엔드가 실제 OpenAPI 3.1 계약과 1필드라도 어긋나는 드리프트를 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: Ajv2020 + ajv-formats에 additionalProperties: false를 주입해 123개 전체 스키마와 모든 E2E /api 요청·응답·RFC 9457 오류를 실시간 검증한다.
- **한계 · 대가 (Limit)**: 테스트·E2E 검증 전용이며 브라우저 프로덕션 번들에는 포함하지 않아 런타임 크기와 성능을 보호한다.
- **공식 문서 루트**: [https://ajv.js.org/guide/getting-started.html](https://ajv.js.org/guide/getting-started.html)
- **오픈소스 저장소 (고정 기준 `v8.20.0`)**: [https://github.com/ajv-validator/ajv](https://github.com/ajv-validator/ajv)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/src/test/contract.ts`](../../frontend/src/test/contract.ts) | Ajv2020 + ajv-formats + int32/int64 포맷 및 additionalProperties: false 강제 |
| [`frontend/src/test/contract.test.ts`](../../frontend/src/test/contract.test.ts) | ISO/IEC/IEEE 29119-4 동치 분할·경계값 계약 검증기 자체 테스트 |
| [`frontend/e2e/support/mock-backend.ts`](../../frontend/e2e/support/mock-backend.ts) | Playwright 모든 HTTP 응답이 OpenAPI 3.1 계약과 100% 일치하는지 단언 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **JSON Schema Draft 2020-12 (Ajv2020)** | [바로가기](https://ajv.js.org/json-schema.html#draft-2020-12) | JSON Schema를 최적화된 JavaScript 검증 함수로 JIT 컴파일해 고속 스키마 검사 수행 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Ajv2020 Draft 2020-12 코어 클래스** | [소스 코드 보기](https://github.com/ajv-validator/ajv/blob/v8.20.0/lib/2020.ts#L10-L40) | AjvCore를 확장해 OpenAPI 3.1 호환 2020-12 메타 스키마와 키워드 집합을 등록 |

---

## @grpc/grpc-js & @grpc/proto-loader (`1.14.7 · 0.8.1`)

- **분류 · 역할**: `Node.js 순수 JS gRPC 클라이언트` — Next.js 서버에서 백엔드 gRPC 서버 스트림을 호출해 브라우저 SSE로 안전하게 중계
- **왜 사용했는가 (Why)**: Next.js 서버에서 백엔드 gRPC 서버 스트리밍 실험실 API를 네이티브 C++ 바이너리 의존 없이 호출하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: @grpc/proto-loader로 공유 proto 파일을 동적 로드하고 Bearer 메타데이터를 붙여 스트림을 수신한 뒤 Web ReadableStream SSE로 브라우저에 전달한다.
- **한계 · 대가 (Limit)**: 프론트엔드와 백엔드의 proto 파일 사본이 달라질 위험이 있어 experiment-client.test.ts가 바이트 동일성을 CI에서 강제한다.
- **공식 문서 루트**: [https://grpc.io/docs/languages/node/](https://grpc.io/docs/languages/node/)
- **오픈소스 저장소 (고정 기준 `5e0c170d4c3ccb7c027344663c009fde8db8bee9`)**: [https://github.com/grpc/grpc-node](https://github.com/grpc/grpc-node)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/src/lib/grpc/experiment-client.ts`](../../frontend/src/lib/grpc/experiment-client.ts) | experiment_lab.proto 동적 로드, Bearer Metadata 전달, gRPC->HTTP 상태 매핑 |
| [`frontend/src/app/api/labs/grpc/stream/route.ts`](../../frontend/src/app/api/labs/grpc/stream/route.ts) | StreamExperimentRun 서버 스트림을 SSE ReadableStream으로 변환 및 AbortSignal 취소 전파 |
| [`frontend/src/lib/grpc/experiment-client.test.ts`](../../frontend/src/lib/grpc/experiment-client.test.ts) | 로컬 loopback grpc.Server 대상 실제 와이어 프로토콜 통합 테스트 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Node.js gRPC 기본 가이드 (동적 proto 로딩)** | [바로가기](https://grpc.io/docs/languages/node/basics/) | 네이티브 C 애드온 없이 Node.js 내장 http2 모듈 위에서 gRPC 클라이언트·스트림 실행 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **@grpc/grpc-js Client 핵심 구현** | [소스 코드 보기](https://github.com/grpc/grpc-node/blob/5e0c170d4c3ccb7c027344663c009fde8db8bee9/packages/grpc-js/src/client.ts#L120-L150) | HTTP/2 채널 위에서 단항(makeUnaryRequest) 및 서버 스트림(makeServerStreamRequest)을 조율 |

---

## Node.js 24 & Web Streams (`24 (node:24-alpine)`)

- **분류 · 역할**: `서버 JavaScript 런타임` — Next.js 16 standalone 서버 실행, 표준 ReadableStream SSE 전송, npm audit 공급망 검사
- **왜 사용했는가 (Why)**: Next.js 16 standalone 운영 서버, Web Streams API, 그리고 프론트엔드 빌드·테스트·npm audit 도구 체인을 단일 LTS 런타임으로 실행하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: Alpine 기반 비루트 컨테이너에서 standalone server.js를 실행하고, 스트리밍 웹훅 프록시 256 KiB 상한 및 SSE 응답을 처리한다.
- **한계 · 대가 (Limit)**: 단일 스레드 이벤트 루프 특성상 CPU 집약 연산은 금지하며, 프록시 스트리밍·SSR 경량 중계에만 사용한다.
- **공식 문서 루트**: [https://nodejs.org/docs/latest-v24.x/api/](https://nodejs.org/docs/latest-v24.x/api/)
- **오픈소스 저장소 (고정 기준 `v24.0.0`)**: [https://github.com/nodejs/node](https://github.com/nodejs/node)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/Dockerfile`](../../frontend/Dockerfile) | node:24-alpine 3단계 멀티스테이지 빌드 및 런타임에서 npm/npx/corepack 제거 |
| [`frontend/src/app/api/labs/grpc/stream/route.ts`](../../frontend/src/app/api/labs/grpc/stream/route.ts) | 표준 Web ReadableStream으로 text/event-stream 프레임 스트리밍 |
| [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) | actions/setup-node v7.2.0(Node 24) 기반 프론트엔드 빌드·검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Node.js Web Streams API (ReadableStream)** | [바로가기](https://nodejs.org/docs/latest-v24.x/api/webstreams.html) | WHATWG 표준 백프레셔·취소(cancel) 훅을 지원하는 스트리밍 추상화 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Node.js 내부 ReadableStream 구현** | [소스 코드 보기](https://github.com/nodejs/node/blob/v24.0.0/lib/internal/webstreams/readablestream.js#L243-L273) | 컨트롤러 큐·리더 락·cancel() 프로미스 전파를 구현하는 WHATWG Web Streams 코어 |

---

## ESLint & typescript-eslint (`10.16.0 · 8.75.0`)

- **분류 · 역할**: `프론트엔드 정적 분석 린터` — 타입 정보 기반 엄격 린트(strictTypeChecked) 및 경고 0건(--max-warnings 0) 하드 게이트
- **왜 사용했는가 (Why)**: 프론트엔드 코드의 타입 안전성, Bulletproof React 계층 격리, 순환 복잡도(TS<=7/TSX<=8), 보안 금지 패턴(eval·Math.random·원시 fetch)을 자동 차단하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: Flat Config(eslint.config.mjs)에서 typescript-eslint strictTypeChecked와 15피처 경계 규칙을 --max-warnings 0 하드 게이트로 실행한다.
- **한계 · 대가 (Limit)**: 타입 정보 기반 린트는 실행 시간이 수 초 더 걸리며, 파일 줄 수·순환 의존 같은 구조 규칙은 frontend-architecture.test.ts가 보완한다.
- **공식 문서 루트**: [https://eslint.org/docs/latest/](https://eslint.org/docs/latest/)
- **오픈소스 저장소 (고정 기준 `v10.17.0`)**: [https://github.com/eslint/eslint](https://github.com/eslint/eslint)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/eslint.config.mjs`](../../frontend/eslint.config.mjs) | Flat config + eslint-config-next + typescript-eslint strictTypeChecked(projectService: true) |
| [`frontend/package.json`](../../frontend/package.json) | eslint . --max-warnings 0 스크립트 및 npm run verify 게이트 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **ESLint Flat Configuration 규격** | [바로가기](https://eslint.org/docs/latest/use/configure/configuration-files) | 명시적 ES 모듈 배열로 규칙·파서·플러그인 범위를 결정론적으로 합성 |
| **typescript-eslint 타입 인식 린팅** | [바로가기](https://typescript-eslint.io/getting-started/typed-linting/) | TypeScript TypeChecker 정보를 받아 부동 Promise·안전하지 않은 any 할당을 정적 차단 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **ESLint Linter AST 순회 엔진** | [소스 코드 보기](https://github.com/eslint/eslint/blob/v10.17.0/lib/linter/linter.js#L772-L802) | 소스를 ESTree AST로 파싱하고 등록된 규칙 리스너를 순회하며 진단 메시지를 수집 |

---

## Vitest, Testing Library & fast-check (`5.1.2 · @testing-library/react 16.3.3 · fast-check 5.0.1`)

- **분류 · 역할**: `프론트엔드 단위 · 슬라이스 · 속성 기반 테스트` — jsdom/node 이중 환경 테스트, fast-check 속성 기반 자동 축소(PBT), V8 커버리지 하한(줄 80%), 콘솔 경고 자동 실패 가드
- **왜 사용했는가 (Why)**: 프론트엔드 단위·컴포넌트·계약·fast-check 속성·아키텍처 19규칙 테스트를 빠른 병렬 실행과 v8 커버리지 하한으로 통합하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: jsdom 환경과 setup.ts 콘솔 경고 0건 가드, v8 커버리지 하한(줄 80%·분기 67%)을 CI frontend-verify에서 강제한다.
- **한계 · 대가 (Limit)**: jsdom은 실제 브라우저 레이아웃·CSP 헤더·네트워크 스택을 구현하지 못하므로 Playwright Chromium E2E로 보완한다.
- **공식 문서 루트**: [https://vitest.dev/guide/](https://vitest.dev/guide/)
- **오픈소스 저장소 (고정 기준 `v5.1.2`)**: [https://github.com/vitest-dev/vitest](https://github.com/vitest-dev/vitest)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/vitest.config.mts`](../../frontend/vitest.config.mts) | jsdom 환경, v8 커버리지 임계치(lines 80%, branches 67%), 자동 모의 복원 |
| [`frontend/src/test/setup.ts`](../../frontend/src/test/setup.ts) | console.error/console.warn 발생 시 즉시 테스트 실패 처리 및 DOM 정리 |
| [`frontend/src/app/_components/console-shell.test.tsx`](../../frontend/src/app/_components/console-shell.test.tsx) | Testing Library 접근성 역할 기반 컴포넌트 회귀 검증 |
| [`frontend/src/lib/property-invariants.test.ts`](../../frontend/src/lib/property-invariants.test.ts) | fast-check 속성당 500회 생성·자동 축소로 프록시 경로·오류 파서·환불 검증·타이머 불변식 검증 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Vitest V8 커버리지 및 임계치 게이트** | [바로가기](https://vitest.dev/guide/coverage) | V8 엔진 네이티브 바이트코드 카운터를 수집해 소스맵 역매핑으로 분기·줄 커버리지 판정 |
| **React Testing Library 접근성 중심 질의** | [바로가기](https://testing-library.com/docs/react-testing-library/intro/) | 내부 구현 대신 사용자가 상호작용하는 ARIA 역할·레이블 기준으로 UI 동작 검증 |
| **fast-check 속성 기반 테스팅(PBT) 및 축소(Shrinking)** | [바로가기](https://fast-check.dev/docs/introduction/getting-started/) | Arbitrary 생성기로 수백~수천 개 극단 입력을 비동기 탐색하고 실패 시 최소 반례로 자동 축소 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Vitest 코어 러너 클래스 (core.ts)** | [소스 코드 보기](https://github.com/vitest-dev/vitest/blob/v5.1.2/packages/vitest/src/node/core.ts#L81-L111) | Vite 모듈 변환 파이프라인 위에서 테스트 파일 수집·워커 풀 실행·리포팅을 총괄 |
| **React Testing Library render() 구현** | [소스 코드 보기](https://github.com/testing-library/react-testing-library/blob/v16.3.3/src/pure.js#L238-L268) | DOM 컨테이너에 컴포넌트를 마운트하고 쿼리 바인딩 및 사후 cleanup 레지스트리에 등록 |

---

## Playwright (`1.66.0`)

- **분류 · 역할**: `브라우저 종단(E2E) 테스트` — 실제 Next.js standalone 서버 + Chromium(데스크톱·모바일)에서 ARIA 스냅샷·동적 계획법 경로 전수 검증
- **왜 사용했는가 (Why)**: 실제 프로덕션 standalone 빌드와 Chromium 브라우저에서 Nonce CSP, OWASP 헤더, Core Web Vitals(CLS/LCP), 동적 계획법 100% 경로 커버리지를 검증하기 위해 채택했다.
- **어떻게 동작하는가 (How)**: standalone server.js를 기동하고 Ajv 계약 검증이 내장된 모의 백엔드 위에서 데스크톱·모바일 49개 E2E 시나리오를 retries=0으로 실행한다.
- **한계 · 대가 (Limit)**: 백엔드 응답을 모킹하므로 실제 Cloud Run·PostgreSQL 종단 동작은 synthetic-traffic.yml과 백엔드 Testcontainers가 보완한다.
- **공식 문서 루트**: [https://playwright.dev/docs/intro](https://playwright.dev/docs/intro)
- **오픈소스 저장소 (고정 기준 `v1.66.1`)**: [https://github.com/microsoft/playwright](https://github.com/microsoft/playwright)

### 우리 저장소 사용 위치

| 파일 경로 | 적용 내용 |
| :--- | :--- |
| [`frontend/playwright.config.ts`](../../frontend/playwright.config.ts) | desktop-chromium + Pixel 7 모바일 프로젝트 및 실제 standalone server.js webServer 구동 |
| [`frontend/e2e/auth-and-navigation.spec.ts`](../../frontend/e2e/auth-and-navigation.spec.ts) | toMatchAriaSnapshot 접근성 트리 및 권한별 네비게이션 검증 |
| [`frontend/e2e/dp-exhaustive-paths.spec.ts`](../../frontend/e2e/dp-exhaustive-paths.spec.ts) | 오일러 경로·Held-Karp 비트마스크·상태 전이 그래프 전수 회귀 테스트 |
| [`frontend/e2e/support/mock-backend.ts`](../../frontend/e2e/support/mock-backend.ts) | page.route 네트워크 인터셉터 + Ajv OpenAPI 0건 위반 강제 |

### 공식 문서 세부 기술 절

| 세부 기술 · 개념 | 공식 문서 절 링크 | 동작 원리 및 적용 포인트 |
| :--- | :--- | :--- |
| **Playwright 네트워크 인터셉트 (page.route)** | [바로가기](https://playwright.dev/docs/network) | 브라우저 프로토콜(CDP) 수준에서 HTTP 요청을 가로채 결정론적 모의 응답과 계약 단언 수행 |
| **ARIA 접근성 스냅샷 검증** | [바로가기](https://playwright.dev/docs/aria-snapshots) | CSS 클래스가 아닌 시맨틱 접근성 트리를 YAML 스냅샷으로 비교해 UI 구조 회귀 감지 |

### 오픈소스 구현 원리 · 예시 추적

| 추적 대상 | 고정 퍼머링크 (태그 / 커밋 해시) | 원리 및 코드 포인트 |
| :--- | :--- | :--- |
| **Page.route() 네트워크 라우팅 핸들러** | [소스 코드 보기](https://github.com/microsoft/playwright/blob/v1.66.1/packages/playwright-core/src/client/page.ts#L574-L604) | URL 매칭 패턴과 비동기 핸들러를 브라우저 컨텍스트 네트워크 파이프라인에 등록 |
