// ---
// title: frontend/eslint.config.mjs
// description: 'Next.js 16 Core Web Vitals 및 TypeScript 규칙 기반 정적 린트 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 프런트엔드 훅 의존성 오류, 접근성 누락, 미사용 변수, Next.js 안티패턴을 빌드 단계 전에 차단해야 한다.
// [동작] eslint-config-next의 core-web-vitals·typescript 프리셋을 로드하고 .next·node_modules 산출물을 제외한다.
// [확인] npm --prefix frontend run lint 및 GitHub Actions frontend-verify 워크플로로 검증한다.
// [한계] 런타임 시각 회귀나 CSS 클래스 오타는 린터 범위 밖이다.

import nextCoreWebVitals from "eslint-config-next/core-web-vitals";
import nextTypescript from "eslint-config-next/typescript";

const eslintConfig = [
  ...nextCoreWebVitals,
  ...nextTypescript,
  {
    ignores: [".next/**", "out/**", "dist/**", "node_modules/**", "next-env.d.ts"],
  },
];

export default eslintConfig;
