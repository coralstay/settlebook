// ---
// title: frontend/eslint.config.mjs
// description: 'Next.js 16 + typescript-eslint strict + Lauren Tan 스타일 기계적 아키텍처 가드레일(UI 원시 fetch·Math.random·하위 전송 계층 직접 참조 차단)'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-22'
// ---
// [왜] 훅 의존성·React 19 Compiler 규칙·타입 인식 오류뿐 아니라, 잘못된 패턴을 범주 자체로 불가능하게 만드는
//   기계적 가드레일(UI 계층의 원시 fetch/eval/http-core 직접 참조 및 비암호학적 Math.random 금지)을 정적 린트에 고정한다.
// [동작] core-web-vitals·typescript·strictTypeChecked·stylisticTypeChecked 위에 UI 계층(src/components, src/app)의
//   원시 fetch/eval/하위 HTTP·gRPC 전송 계층 우회 임포트 금지와 Math.random 금지 규칙을 얹는다.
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
  // Mechanical guardrail 2: UI components, hooks & pages must route all I/O through @/api/client (never raw fetch or transport internals)
  {
    files: ["src/components/**/*.{ts,tsx}", "src/hooks/**/*.{ts,tsx}", "src/app/**/*.{ts,tsx}"],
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
