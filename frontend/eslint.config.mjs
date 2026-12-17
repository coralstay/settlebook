// ---
// title: frontend/eslint.config.mjs
// description: 'Next.js 16 Core Web Vitals + typescript-eslint strict·stylistic 타입 인식 규칙 기반 정적 린트 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-15'
// ---
// [왜] 훅 의존성·접근성·Next.js 안티패턴뿐 아니라 처리되지 않은 Promise, 불필요한 조건, 잘못된 템플릿 보간처럼
//   타입 정보가 있어야 잡히는 결함을 빌드 단계 전에 차단해야 한다.
// [동작] eslint-config-next core-web-vitals·typescript 프리셋 위에 typescript-eslint strictTypeChecked·
//   stylisticTypeChecked를 projectService(tsconfig.json)로 얹고, 화살표 단축 void 반환·숫자 템플릿 보간만 허용한다.
//   설정 파일(*.mjs·*.mts)은 타입 인식 규칙에서 제외한다.
// [확인] npm --prefix frontend run lint(--max-warnings 0) 및 GitHub Actions frontend-verify 잡으로 검증한다.
// [한계] 런타임 시각 회귀나 CSS 클래스 오타는 린터 범위 밖이며, 화면 순서·동작은 Vitest 회귀 테스트가 맡는다.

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
