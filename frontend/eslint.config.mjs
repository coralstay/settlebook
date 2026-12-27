// ---
// title: frontend/eslint.config.mjs
// description: 'Next.js 16 + typescript-eslint strict + Bulletproof React 경계 + Lauren Tan 기계적 아키텍처·순환 복잡도(TS<=7, TSX<=8, 깊이<=2, 인자<=5) 가드레일'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-25'
// ---
// [왜] 훅 의존성·React 19 Compiler 규칙·타입 인식 오류뿐 아니라, 잘못된 패턴을 범주 자체로 불가능하게 만드는
//   기계적 가드레일(UI 원시 fetch/eval/http-core 차단, Math.random 금지, Bulletproof React 교차 기능 딥 임포트·
//   공유 계층 역의존 차단)과 ADR-0006 순환 복잡도 상한을 영구 정적 게이트로 고정한다.
// [동작] core-web-vitals·typescript·strictTypeChecked·stylisticTypeChecked 위에 보안·Bulletproof React 경계 규칙과
//   계층별 복잡도·중첩 깊이·매개변수 상한 오류 규칙을 얹는다.
// [확인] npm --prefix frontend run lint(--max-warnings 0) 및 src/test/frontend-architecture.test.ts로 검증한다.
// [한계] 런타임 시각 회귀나 CSS 클래스 오타는 린터 범위 밖이며 Vitest·Playwright 테스트가 보완한다.

import nextCoreWebVitals from "eslint-config-next/core-web-vitals";
import nextTypescript from "eslint-config-next/typescript";
import tseslint from "typescript-eslint";

const FEATURE_MODULES = [
  "admin",
  "analytics",
  "auth",
  "caching-lab",
  "concurrency-lab",
  "labs",
  "ledgers",
  "orders",
  "overview",
  "reconciliation",
  "rules",
  "security",
  "simulator",
  "tenants",
  "vouchers",
];

const TRANSPORT_FORBIDDEN_PATTERNS = [
  {
    group: ["@/api/http-core", "**/api/http-core"],
    message: "Import through @/api/client instead of low-level http-core internals.",
  },
  {
    group: ["@/lib/grpc/*", "@/lib/cloudrun-iam", "**/lib/grpc/*", "**/lib/cloudrun-iam"],
    message: "Server-only transport helpers must not be imported into UI components, hooks, or pages.",
  },
];

const FEATURE_BOUNDARY_OVERRIDES = FEATURE_MODULES.map((ownFeature) => {
  const otherFeatureDeepGroups = FEATURE_MODULES.filter((candidate) => candidate !== ownFeature).flatMap(
    (otherFeature) => [`@/features/${otherFeature}/*`, `@/features/${otherFeature}/**`]
  );
  return {
    files: [`src/features/${ownFeature}/**/*.{ts,tsx}`],
    ignores: ["src/**/*.test.{ts,tsx}"],
    rules: {
      "no-restricted-imports": [
        "error",
        {
          patterns: [
            ...TRANSPORT_FORBIDDEN_PATTERNS,
            {
              group: otherFeatureDeepGroups,
              message:
                "Cross-feature imports must go through the feature's Public API barrel (@/features/<domain>) (ADR-0008).",
            },
            {
              group: ["../../*", "../../**", "@/app", "@/app/*"],
              message:
                "Avoid cross-feature relative traversal and never import from src/app inside src/features (ADR-0008).",
            },
          ],
        },
      ],
    },
  };
});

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
  // Mechanical guardrail 2: UI components, features, hooks & pages must route all I/O through @/api/client
  {
    files: ["src/components/**/*.{ts,tsx}", "src/features/**/*.{ts,tsx}", "src/hooks/**/*.{ts,tsx}", "src/app/**/*.{ts,tsx}"],
    ignores: ["src/**/*.test.{ts,tsx}", "src/app/api/**", "src/app/health/**", "src/app/healthz/**"],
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
          patterns: TRANSPORT_FORBIDDEN_PATTERNS,
        },
      ],
    },
  },
  // Mechanical guardrail 2B (ADR-0008): Shared layers (components/hooks/lib/api) must never depend on features or app
  {
    files: ["src/components/**/*.{ts,tsx}", "src/hooks/**/*.{ts,tsx}", "src/lib/**/*.{ts,tsx}", "src/api/**/*.{ts,tsx}"],
    ignores: ["src/**/*.test.{ts,tsx}"],
    rules: {
      "no-restricted-imports": [
        "error",
        {
          patterns: [
            {
              group: ["@/features", "@/features/*", "@/features/**", "**/features/**"],
              message: "Shared layers (components/hooks/lib/api) must never import from src/features (ADR-0008).",
            },
            {
              group: ["@/app", "@/app/*", "@/app/**", "**/app/**"],
              message: "Shared layers must never import from src/app (ADR-0008).",
            },
          ],
        },
      ],
    },
  },
  // Mechanical guardrail 2C (ADR-0008): App Router pages must only import feature Public API barrels
  {
    files: ["src/app/**/*.{ts,tsx}"],
    ignores: ["src/**/*.test.{ts,tsx}", "src/app/api/**", "src/app/health/**", "src/app/healthz/**"],
    rules: {
      "no-restricted-imports": [
        "error",
        {
          patterns: [
            ...TRANSPORT_FORBIDDEN_PATTERNS,
            {
              group: ["@/features/*/*", "@/features/*/**"],
              message: "App Router files must import features exclusively through their Public API barrel (@/features/<domain>) (ADR-0008).",
            },
          ],
        },
      ],
    },
  },
  // Mechanical guardrail 2D (ADR-0008): Per-feature Bulletproof React cross-feature isolation
  ...FEATURE_BOUNDARY_OVERRIDES,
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
