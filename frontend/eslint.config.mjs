// ---
// title: frontend/eslint.config.mjs
// description: 'Next.js 16 + typescript-eslint strict + Lauren Tan 기계적 아키텍처·순환 복잡도(TS<=7, TSX<=8, 깊이<=2, 인자<=5) 가드레일'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-23'
// ---
// [왜] 훅 의존성·React 19 Compiler 규칙·타입 인식 오류뿐 아니라, 잘못된 패턴을 범주 자체로 불가능하게 만드는
//   기계적 가드레일(UI 원시 fetch/eval/http-core 차단, Math.random 금지)과 ADR-0006 순환 복잡도 상한
//   (순수 TypeScript·훅 <= 7, TSX 컴포넌트·페이지 <= 8, 중첩 깊이 <= 2, 매개변수 <= 5)을 영구 정적 게이트로 고정한다.
// [동작] core-web-vitals·typescript·strictTypeChecked·stylisticTypeChecked 위에 보안·아키텍처 경계 규칙과
//   계층별 복잡도·중첩 깊이·매개변수 상한 오류 규칙을 얹는다.
// [확인] npm --prefix frontend run lint(--max-warnings 0) 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 런타임 시각 회귀나 CSS 클래스 오타는 린터 범위 밖이며 Vitest·Playwright 테스트가 보완한다.

import nextCoreWebVitals from "eslint-config-next/core-web-vitals";
import nextTypescript from "eslint-config-next/typescript";
import tseslint from "typescript-eslint";

const eslintConfig = [
  ...nextCoreWebVitals,
  ...nextTypescript,
  ...tseslint.configs.strictTypeChecked,
  ...tseslint.configs.stylisticTypeChecked,
  {
    languageOptions: {
      parserOptions: {
        projectService: true,
        tsconfigRootDir: import.meta.dirname,
      },
    },
    rules: {
      "@typescript-eslint/no-confusing-void-expression": ["error", { ignoreArrowShorthand: true }],
      "@typescript-eslint/restrict-template-expressions": ["error", { allowNumber: true }],
      "no-eval": "error",
      "no-implied-eval": "error",
      "no-new-func": "error",
    },
  },
  // Mechanical guardrail 1: Forbid non-cryptographic Math.random in production code
  {
    files: ["src/**/*.{ts,tsx}"],
    ignores: ["src/**/*.test.{ts,tsx}", "src/test/**"],
    rules: {
      "no-restricted-properties": [
        "error",
        {
          object: "Math",
          property: "random",
          message: "Use crypto.randomUUID() or Web Crypto API instead of Math.random().",
        },
      ],
    },
  },
  // Mechanical guardrail 2: UI components, features, hooks & pages must route all I/O through @/api/client (never raw fetch or transport internals)
  {
    files: ["src/components/**/*.{ts,tsx}", "src/features/**/*.{ts,tsx}", "src/hooks/**/*.{ts,tsx}", "src/app/**/*.{ts,tsx}"],
    ignores: ["src/**/*.test.{ts,tsx}", "src/app/api/**", "src/app/healthz/**"],
    rules: {
      "no-restricted-globals": [
        "error",
        {
          name: "fetch",
          message: "UI components, hooks, and pages must call @/api/client instead of raw fetch().",
        },
      ],
      "no-restricted-properties": [
        "error",
        {
          object: "Math",
          property: "random",
          message: "Use crypto.randomUUID() or Web Crypto API instead of Math.random().",
        },
        {
          object: "window",
          property: "fetch",
          message: "UI components, hooks, and pages must call @/api/client instead of window.fetch().",
        },
        {
          object: "globalThis",
          property: "fetch",
          message: "UI components, hooks, and pages must call @/api/client instead of globalThis.fetch().",
        },
        {
          object: "self",
          property: "fetch",
          message: "UI components, hooks, and pages must call @/api/client instead of self.fetch().",
        },
      ],
      "no-restricted-imports": [
        "error",
        {
          patterns: [
            {
              group: ["@/api/http-core", "**/api/http-core"],
              message: "Import through @/api/client instead of low-level http-core internals.",
            },
            {
              group: ["@/lib/grpc/*", "@/lib/cloudrun-iam", "**/lib/grpc/*", "**/lib/cloudrun-iam"],
              message: "Server-only transport helpers must not be imported into UI components, hooks, or pages.",
            },
          ],
        },
      ],
    },
  },
  // Mechanical guardrail 3A (ADR-0006): Pure TypeScript modules, API clients, route handlers & feature hooks (CC <= 7)
  {
    files: ["src/**/*.ts"],
    ignores: ["src/**/*.test.ts", "src/test/**", "src/api/types/**"],
    rules: {
      complexity: ["error", { max: 7, variant: "classic" }],
      "max-depth": ["error", 2],
      "max-params": ["error", 5],
    },
  },
  // Mechanical guardrail 3B (ADR-0006): TSX UI components & Next.js App Router pages (CC <= 8)
  {
    files: ["src/**/*.tsx"],
    ignores: ["src/**/*.test.tsx", "src/test/**"],
    rules: {
      complexity: ["error", { max: 8, variant: "classic" }],
      "max-depth": ["error", 2],
      "max-params": ["error", 5],
    },
  },
  {
    files: ["**/*.mjs", "**/*.mts"],
    ...tseslint.configs.disableTypeChecked,
  },
  {
    ignores: [
      ".next/**",
      "out/**",
      "dist/**",
      "node_modules/**",
      "next-env.d.ts",
      "coverage/**",
      "playwright-report/**",
      "test-results/**",
    ],
  },
];

export default eslintConfig;
